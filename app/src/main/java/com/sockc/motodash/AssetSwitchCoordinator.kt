package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Local durable intent. SQLite publishes the asset relation and exact target
 * together. The legacy preferences are a cache; a failed cache commit leaves
 * capture blocked. No Root grant or launch budget is modified by this journal. */
internal data class AssetSwitchIntent(val revision:String,val targets:AssetConnectionTargets,val pending:Boolean)
internal object AssetSwitchJournal{
    const val TABLE="asset_switch_journal"
    fun prepare(db:SQLiteDatabase)=db.execSQL("""CREATE TABLE IF NOT EXISTS asset_switch_journal(
        id INTEGER PRIMARY KEY CHECK(id=1),revision TEXT NOT NULL,bms_address TEXT,vehicle_address TEXT,vehicle_name TEXT,
        pending INTEGER NOT NULL CHECK(pending IN (0,1)))""")
    fun write(db:SQLiteDatabase,c:AssetCatalog,t:AssetConnectionTargets){
        check(db.inTransaction());prepare(db)
        check(db.insertWithOnConflict(TABLE,null,ContentValues().apply{
            put("id",1);put("revision",c.revision);put("bms_address",t.bmsAddress)
            put("vehicle_address",t.vehicleAddress);put("vehicle_name",t.vehicleName);put("pending",1)
        },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
    }
    fun read(db:SQLiteDatabase):AssetSwitchIntent?{
        if(!AssetHistoryIndex.exists(db,TABLE))return null
        return db.rawQuery("SELECT revision,bms_address,vehicle_address,vehicle_name,pending FROM "+TABLE+" WHERE id=1",null).use{q->
            if(!q.moveToFirst())null else AssetSwitchIntent(q.getString(0),AssetConnectionTargets(q.getString(1),q.getString(2),q.getString(3)),q.getInt(4)!=0)
        }
    }
    fun acknowledge(db:SQLiteDatabase,revision:String){
        check(db.update(TABLE,ContentValues().apply{put("pending",0)},"id=1 AND revision=? AND pending=1",arrayOf(revision))==1)
    }
}
/** One immutable plan read while the session DB worker owns the catalog snapshot.
 * Never manufacture an installed battery from paired legacy device addresses. */
internal data class AssetSwitchPlan(val intent:AssetSwitchIntent,val vehicle:AssetId?,val profile:String?){
    companion object{
        fun read(db:SQLiteDatabase,at:Long):AssetSwitchPlan{
            val repo=AssetRepository(db)
            val catalog=AssetCatalog.read(repo)
            val targets=AssetConnectionTargets.from(CaptureTopology.resolve(repo,at),catalog)
            val journal=AssetSwitchJournal.read(db)
            val intent=if(journal?.pending==true){
                require(journal.revision==catalog.revision&&journal.targets==targets){"待恢复关系已变化"}
                journal
            }else AssetSwitchIntent(catalog.revision,targets,false)
            val vehicle=catalog.selection.vehicle
            val profile=vehicle?.let{requireNotNull(AssetVehicleProfiles.read(db,it)){"当前车辆配置尚未建立"}}
            profile?.let(AssetVehicleProfiles::decode)
            return AssetSwitchPlan(intent,vehicle,profile)
        }
    }
    /** Acknowledge only the exact plan which was actually replayed. */
    fun acknowledge(db:SQLiteDatabase,at:Long){
        val current=read(db,at)
        check(current==this){"回写期间资产关系或配置已变化"}
        if(intent.pending)AssetSwitchJournal.acknowledge(db,intent.revision)
    }
}

/** Shared cache replay kernel. SQLite is authoritative; the local pending
 * marker is committed before any cache writes, and cleared only after the DB
 * intent is acknowledged. The same path is used with namespaced local files in
 * isolated acceptance tests, without BLE, Root, or system presence registration. */
internal object AssetSwitchCacheReplay{
    private const val FILE="asset_switch_local"
    private const val PENDING="pending"
    private const val REPLAY_PROFILE="replay_profile"
    private fun prefs(c:Context)=c.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    fun pending(c:Context)=prefs(c).getBoolean(PENDING,false)
    fun hold(c:Context){check(prefs(c).edit().putBoolean(PENDING,true).commit()){"切换保护写入失败"}}
    fun release(c:Context){check(prefs(c).edit().remove(PENDING).remove(REPLAY_PROFILE).commit()){"切换保护释放失败"}}
    private fun main(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    private fun syncTargets(c:Context,t:AssetConnectionTargets){
        val p=main(c)
        val edit=p.edit()
        if(t.bmsAddress==null)edit.remove("address")else edit.putString("address",t.bmsAddress)
        if(t.vehicleAddress==null)edit.remove(VehicleProbeService.SAVED_ADDRESS).remove(VehicleProbeService.SAVED_NAME)
        else edit.putString(VehicleProbeService.SAVED_ADDRESS,t.vehicleAddress).putString(VehicleProbeService.SAVED_NAME,t.vehicleName?:"小牛")
        check(edit.commit()){"连接缓存保存失败，保持采集关闭"}
        check(p.getString("address",null)==t.bmsAddress&&p.getString(VehicleProbeService.SAVED_ADDRESS,null)==t.vehicleAddress&&
            p.getString(VehicleProbeService.SAVED_NAME,null)==t.vehicleAddress?.let{t.vehicleName?:"小牛"}){"连接缓存回读不一致"}
    }
    private fun verifyDisplay(c:Context,vehicle:AssetId?,profile:AssetVehicleProfiles.Payload){
        val seen=main(c).all.filterKeys(ConfigBackup::instrumentKey)
        check(seen==profile.settings&&AssetVehicleProfiles.cacheId(c)==vehicle){"仪表配置回读不一致"}
        for(name in listOf("aa_wall_day.jpg","aa_wall_night.jpg")){
            val file=File(c.filesDir,name);val expected=profile.images[name]
            check(if(expected==null)!file.exists() else file.isFile&&file.readBytes().contentEquals(expected)){"壁纸回读不一致"}
        }
    }
    private fun verifyAutomation(c:Context,vehicle:AssetId?,s:AssetAutomationSettings){
        val p=main(c)
        val near=c.getSharedPreferences(AssetAutomationProfiles.PRESENCE_FILE,Context.MODE_PRIVATE)
        check(AssetAutomationProfiles.cacheId(c)==vehicle&&p.getBoolean("auto_connect",true)==s.phoneAuto&&
            p.getBoolean("aa_auto_wake",true)==s.carAuto&&p.getString(AssetAutomationProfiles.MODE_CACHE,null)==s.phoneMode.name&&
            near.getInt("threshold",-70)==s.presenceThreshold&&near.getInt("seconds",3)==s.presenceConfirm&&
            near.getBoolean("reboot",true)==s.presenceReboot&&near.getBoolean("aa_coop",true)==s.presenceAa){"自动连接参数回读不一致"}
    }
    fun replay(c:Context,plan:()->AssetSwitchPlan,forceProfile:Boolean=false,
        beforeCache:(Boolean)->Unit,applyAutomation:(AssetId?,AssetAutomationSettings?)->Unit,
        publishAndAcknowledge:(AssetSwitchPlan)->Unit):AssetSwitchPlan{
        hold(c)
        val selected=plan()
        val raw=selected.profile?:AssetVehicleProfiles.empty()
        val payload=AssetVehicleProfiles.decode(raw)
        // A crash may occur after a cache ID has been written but before its
        // readback succeeded. Persist the need to replay BOTH profile halves
        // until the final acknowledgement, rather than trusting that ID.
        val applyProfile=forceProfile||prefs(c).getBoolean(REPLAY_PROFILE,false)||
            AssetVehicleProfiles.cacheId(c)!=selected.vehicle||AssetAutomationProfiles.cacheId(c)!=selected.vehicle
        if(applyProfile)check(prefs(c).edit().putBoolean(REPLAY_PROFILE,true).commit()){"配置回写保护保存失败"}
        val targetsChanged=main(c).getString("address",null)!=selected.intent.targets.bmsAddress||
            main(c).getString(VehicleProbeService.SAVED_ADDRESS,null)!=selected.intent.targets.vehicleAddress
        beforeCache(applyProfile||targetsChanged)
        if(applyProfile){
            AssetVehicleProfiles.applyCache(c,selected.vehicle,raw)
            verifyDisplay(c,selected.vehicle,payload)
        }
        syncTargets(c,selected.intent.targets)
        if(applyProfile){
            applyAutomation(selected.vehicle,payload.automation)
            verifyAutomation(c,selected.vehicle,payload.automation?:AssetAutomationSettings())
        }
        check(AssetVehicleProfiles.cacheId(c)==selected.vehicle&&AssetAutomationProfiles.cacheId(c)==selected.vehicle)
        publishAndAcknowledge(selected)
        release(c)
        return selected
    }
}

internal object AssetSwitchCoordinator{
    private val busy=AtomicBoolean(false)
    fun connectionAllowed(c:Context):Boolean{
        if(AssetOperationFence.blocksConnections()||AssetPreflightRunner.state.value.running||AssetRestoreGuard.pending(c)!=null||AssetControlledMigration.connectionBlocked(c))return false
        if(!AssetCaptureRuntime.ENABLED)return true
        if(!AssetActivationPolicy.READY||!AssetMigration.RUNTIME_ENABLED)return false
        return !busy.get()&&!AssetSwitchCacheReplay.pending(c)&&AssetRestoreGuard.pending(c)==null
    }
    fun bmsAllowed(c:Context,address:String):Boolean{
        if(!connectionAllowed(c))return false
        if(!AssetCaptureRuntime.ENABLED)return true
        return runCatching{SessionStore.backupAccess(c){db->AssetSwitchJournal.read(db)?.pending!=true&&CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis()).bms?.address==address.uppercase(java.util.Locale.ROOT)}}.getOrDefault(false)
    }
    private fun stationary()=!MonitorService.data.value.active&&!VehicleProbeService.state.value.active&&!MonitorService.data.value.aaConnected&&!AutoWake.carVisible.value&&
        !MonitorService.manualRide.value&&!MonitorService.data.value.recording&&
        !NiuAutoSession.rootBusy.get()&&!NiuAutoSession.hold(SystemClock.elapsedRealtime())&&
        !LocalBackup.state.value.busy&&!ConfigBackup.state.value.busy&&!AssetPreflightRunner.state.value.running&&!AssetCaptureRuntime.hasOpenSessions()
    private fun pendingOpenCharge(c:Context):Boolean{
        val snap=SessionStore.assetHistory(c)
        return snap.records.any{r->r.kind==SessionKind.CHARGE&&r.evidence?.chargeProof?.open==true&&
            snap.index.session(r).confirmed&&snap.index.scopes[r.pack]?.until==null}
    }
    suspend fun apply(c:Context,expected:String,command:AssetCommand):Result<AssetCatalog> = withContext(Dispatchers.Main.immediate){
        if(!AssetCatalogService.available()||AssetRestoreGuard.pending(c)!=null)return@withContext Result.failure(IllegalStateException("资产功能未启用或备份恢复待完成"))
        // History-only selection never raises the connection fence.
        if(command is AssetCommand.ViewBattery){
            if(busy.get()||AssetPreflightRunner.state.value.running||!AssetOperationFence.tryEnter(AssetOperationFence.Owner.VIEW))return@withContext Result.failure(IllegalStateException("资产校验中"))
            return@withContext try{runCatching{withContext(Dispatchers.IO){
                require(!AssetSwitchCacheReplay.pending(c))
                SessionStore.backupAccess(c){db->
                    require(AssetSwitchJournal.read(db)?.pending!=true){"上次切换待恢复"}
                    val next=AssetCatalogTransaction.apply(db,expected,command,System.currentTimeMillis(),false)
                    AssetProjectionCache.install(db)
                    next
                }
            }}}finally{AssetOperationFence.leave(AssetOperationFence.Owner.VIEW)}
        }
        if(!AssetOperationFence.tryEnter(AssetOperationFence.Owner.SWITCH))return@withContext Result.failure(IllegalStateException("已有资产操作"))
        if(!busy.compareAndSet(false,true)){AssetOperationFence.leave(AssetOperationFence.Owner.SWITCH);return@withContext Result.failure(IllegalStateException("已有资产操作"))}
        try{
            require(stationary()){"请停车、结束充电并停止监控后操作"}
            val oldScope=NiuVehicleScope.selected(c)
            val next=withContext(Dispatchers.IO){AssetControlledMigration.disconnected(c){guard->
                guard();AssetControlledMigration.rejectUnfinished(c)
                require(!AssetSwitchCacheReplay.pending(c)){"上次切换待恢复"}
                require(!pendingOpenCharge(c)){"存在未完成充电会话，请先核验结束"}
                if(command is AssetCommand.ImportCloudVehicle)require(!NiuCloudStore.boundIdentity(c,command.identity)){"该云端车辆已绑定其他档案，请先核对"}
                if(command is AssetCommand.ClaimCloudVehicle){
                    val catalog=AssetCatalogService.read(c)?:error("当前资产未就绪")
                    val verifiedScope=NiuCloudScope.resolve(c,catalog,UnifiedEnergy.pack(MonitorService.data.value))
                    val legacy=verifiedScope?.let{AssetCloudIdentity.originalLegacyScope(c,it)}?.let{NiuCloudStore.read(c,it){false}}
                    val sameLegacy=legacy!=null&&AssetCloudIdentity.hash(legacy.endpoint,legacy.cloudVehicle)==command.identity
                    require(!NiuCloudStore.boundIdentity(c,command.identity,command.id.value,sameLegacy)){"该云端车辆已绑定其他档案，请先核对"}
                }
                AssetSwitchCacheReplay.hold(c)
                val result=try{
                    val cache=AssetVehicleProfiles.cacheId(c)
                    val instrument=cache?.let{AssetVehicleProfiles.capture(c)}
                    SessionStore.backupAccess(c){db->
                        val old=AssetRepository(db).selection().vehicle
                        require(cache==old&&AssetAutomationProfiles.cacheId(c)==old){"当前车辆配置尚未核验"}
                        require(AssetSwitchJournal.read(db)?.pending!=true){"上次切换待恢复"}
                        AssetCatalogTransaction.apply(db,expected,command,System.currentTimeMillis(),true){catalog,targets->
                            if(old!=null&&instrument!=null)AssetVehicleProfiles.save(db,old,instrument,System.currentTimeMillis())
                            catalog.selection.vehicle?.let{id->if(AssetVehicleProfiles.read(db,id)==null)AssetVehicleProfiles.save(db,id,AssetVehicleProfiles.empty(),System.currentTimeMillis())}
                            AssetSwitchJournal.write(db,catalog,targets)
                            guard()
                        }
                    }
                }catch(e:Throwable){
                    // No asset transaction committed on validation failure.
                    val pending=SessionStore.backupAccess(c){db->AssetSwitchJournal.read(db)?.pending==true}
                    if(!pending)AssetSwitchCacheReplay.release(c)
                    throw e
                }
                guard();AssetControlledMigration.rejectUnfinished(c);replay(c)
                result
            }}
            if(oldScope!=NiuVehicleScope.selected(c))NiuAutoSession.revokeRuntime("车辆绑定切换 · 原运行授权已结束")
            val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
            MonitorService.verifiedVehicleSpeed.value=null
            MonitorService.data.value=Dashboard(chosen=p.getString("address",null),status="资产已选择 · 等待连接",bmsLink=BmsLinkState.IDLE,bmsFamily=BmsDeviceProfile.saved(c,p.getString("address",null)),bmsJkVariant=BmsDeviceProfile.savedVariant(c,p.getString("address",null))?.name).withSavedJkIdentity(c,p.getString("address",null))
            VehicleProbeService.state.value=VehicleState(selectedAddress=p.getString(VehicleProbeService.SAVED_ADDRESS,null),selectedName=p.getString(VehicleProbeService.SAVED_NAME,null))
            Result.success(next)
        }catch(e:Throwable){Result.failure(e)}finally{busy.set(false);AssetOperationFence.leave(AssetOperationFence.Owner.SWITCH)}
    }
    internal fun replay(c:Context,forceProfile:Boolean=false){
        check(AssetActivationPolicy.READY&&AssetCaptureRuntime.ENABLED&&AssetMigration.RUNTIME_ENABLED)
        check(AssetOperationFence.held()&&AssetOperationFence.quiescent())
        AssetSwitchCacheReplay.replay(c,
            plan={SessionStore.backupAccess(c){db->AssetSwitchPlan.read(db,System.currentTimeMillis())}},
            forceProfile=forceProfile,
            beforeCache={changed->
                // Every attempted replay invalidates queued service requests and the old
                // capture epoch. Even A -> B -> A cannot revive old tokens.
                check(AssetOperationFence.quiescent())
                AutoWake.invalidatePending(manualStop=false)
                AssetCaptureRuntime.retireForSwitch()
                NiuVehicleScope.invalidate()
                // Do not copy or automatically re-arm local presence consent.
                if(changed){
                    val p=c.getSharedPreferences(AssetAutomationProfiles.PRESENCE_FILE,Context.MODE_PRIVATE)
                    if(p.getBoolean("enabled",false))SmartPresence.disable(c,"车辆或电池绑定已切换 · 请重新布防")
                    check(!p.getBoolean("enabled",false)&&p.edit().commit()){"原靠近唤醒授权尚未撤销"}
                }
            },
            applyAutomation={vehicle,settings->AssetAutomationProfiles.applyVerifiedCache(c,vehicle,settings)},
            publishAndAcknowledge={plan->
                SessionStore.backupAccess(c){db->
                    check(AssetSwitchPlan.read(db,System.currentTimeMillis())==plan){"回写期间资产关系已变化"}
                    AssetProjectionCache.install(db)
                }
                SmartPresence.vehicleBindingChanged(c)
                SessionStore.backupAccess(c){db->plan.acknowledge(db,System.currentTimeMillis())}
            })
    }
    /** Only a verified local catalog can be reconciled after restore. A fresh
     * foreign backup must not invent a local migration receipt or grant. */
    internal fun reconcileRestore(c:Context){
        check(AssetOperationFence.held()&&AssetOperationFence.quiescent())
        SessionStore.backupAccess(c){db->
            check(db.rawQuery("SELECT state FROM asset_migration_run WHERE id=1",null).use{it.moveToFirst()&&it.getString(0)=="VERIFIED"})
        }
        replay(c,true)
        NiuAutoSession.revokeRuntime("备份恢复 · 等待本机重新核验")
        AssetCatalogService.revision.value++
    }
    suspend fun recover(c:Context):Result<Unit> = withContext(Dispatchers.Main.immediate){
        if(!AssetCatalogService.available()||AssetRestoreGuard.pending(c)!=null||!stationary()||!AssetOperationFence.tryEnter(AssetOperationFence.Owner.SWITCH))
            return@withContext Result.failure(IllegalStateException("请停止监控后恢复"))
        if(!busy.compareAndSet(false,true)){AssetOperationFence.leave(AssetOperationFence.Owner.SWITCH);return@withContext Result.failure(IllegalStateException("已有资产操作"))}
        try{
            withContext(Dispatchers.IO){AssetControlledMigration.disconnected(c){guard->guard();AssetControlledMigration.rejectUnfinished(c);replay(c)}}
            NiuAutoSession.revokeRuntime("已恢复资产连接目标 · 等待重新核验")
            Result.success(Unit)
        }catch(e:Throwable){Result.failure(e)}finally{busy.set(false);AssetOperationFence.leave(AssetOperationFence.Owner.SWITCH)}
    }
}

