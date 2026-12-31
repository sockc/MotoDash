package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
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
internal object AssetSwitchCoordinator{
    private const val FILE="asset_switch_local"
    private const val PENDING="pending"
    private val busy=AtomicBoolean(false)
    private fun prefs(c:Context)=c.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    fun connectionAllowed(c:Context):Boolean{
        if(AssetOperationFence.blocksConnections()||AssetPreflightRunner.state.value.running||AssetRestoreGuard.pending(c)!=null)return false
        if(!AssetCaptureRuntime.ENABLED)return true
        if(!AssetActivationPolicy.READY||!AssetMigration.RUNTIME_ENABLED)return false
        return !busy.get()&&!prefs(c).getBoolean(PENDING,false)&&AssetRestoreGuard.pending(c)==null
    }
    fun bmsAllowed(c:Context,address:String):Boolean{
        if(!AssetCaptureRuntime.ENABLED)return true
        if(!connectionAllowed(c))return false
        return runCatching{SessionStore.backupAccess(c){db->CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis()).bms?.address==address.uppercase(java.util.Locale.ROOT)}}.getOrDefault(false)
    }
    private fun stationary()=!MonitorService.data.value.active&&!VehicleProbeService.state.value.active&&
        !MonitorService.manualRide.value&&!MonitorService.data.value.recording&&
        !NiuAutoSession.rootBusy.get()&&!NiuAutoSession.hold(SystemClock.elapsedRealtime())&&
        !LocalBackup.state.value.busy&&!ConfigBackup.state.value.busy&&!AssetPreflightRunner.state.value.running&&!AssetCaptureRuntime.hasOpenSessions()
    private fun syncTargets(c:Context,t:AssetConnectionTargets):Boolean{
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val edit=p.edit()
        if(t.bmsAddress==null)edit.remove("address")else edit.putString("address",t.bmsAddress)
        if(t.vehicleAddress==null)edit.remove(VehicleProbeService.SAVED_ADDRESS).remove(VehicleProbeService.SAVED_NAME)
        else edit.putString(VehicleProbeService.SAVED_ADDRESS,t.vehicleAddress).putString(VehicleProbeService.SAVED_NAME,t.vehicleName?:"小牛")
        return edit.commit()
    }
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
                require(!prefs(c).getBoolean(PENDING,false))
                SessionStore.backupAccess(c){db->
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
            val next=withContext(Dispatchers.IO){
                require(!prefs(c).getBoolean(PENDING,false)){"上次切换待恢复"}
                require(!pendingOpenCharge(c)){"存在未完成充电会话，请先核验结束"}
                check(prefs(c).edit().putBoolean(PENDING,true).commit())
                val result=try{
                    val cache=AssetVehicleProfiles.cacheId(c)
                    val instrument=if(command is AssetCommand.SelectVehicle&&cache!=null)AssetVehicleProfiles.capture(c)else null
                    SessionStore.backupAccess(c){db->
                        val old=AssetRepository(db).selection().vehicle
                        if(command is AssetCommand.SelectVehicle&&old!=null)require(cache==old){"当前车辆仪表配置尚未核验"}
                        AssetCatalogTransaction.apply(db,expected,command,System.currentTimeMillis(),true){catalog,targets->
                            if(old!=catalog.selection.vehicle){
                                if(old!=null&&instrument!=null)AssetVehicleProfiles.save(db,old,instrument,System.currentTimeMillis())
                                catalog.selection.vehicle?.let{id->if(AssetVehicleProfiles.read(db,id)==null)AssetVehicleProfiles.save(db,id,AssetVehicleProfiles.empty(),System.currentTimeMillis())}
                            }
                            AssetSwitchJournal.write(db,catalog,targets)
                        }
                    }
                }catch(e:Throwable){
                    // No asset transaction committed on validation failure.
                    val pending=SessionStore.backupAccess(c){db->AssetSwitchJournal.read(db)?.pending==true}
                    if(!pending)prefs(c).edit().remove(PENDING).commit()
                    throw e
                }
                replay(c)
                result
            }
            if(oldScope!=NiuVehicleScope.selected(c))NiuAutoSession.revokeRuntime("车辆绑定切换 · 原运行授权已结束")
            val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
            MonitorService.verifiedVehicleSpeed.value=null
            MonitorService.data.value=Dashboard(chosen=p.getString("address",null),status="资产已选择 · 等待连接")
            VehicleProbeService.state.value=VehicleState(selectedAddress=p.getString(VehicleProbeService.SAVED_ADDRESS,null),selectedName=p.getString(VehicleProbeService.SAVED_NAME,null))
            Result.success(next)
        }catch(e:Throwable){Result.failure(e)}finally{busy.set(false);AssetOperationFence.leave(AssetOperationFence.Owner.SWITCH)}
    }
    internal fun replay(c:Context,forceProfile:Boolean=false){
        check(AssetActivationPolicy.READY&&AssetCaptureRuntime.ENABLED&&AssetMigration.RUNTIME_ENABLED)
        check(AssetOperationFence.held()&&AssetOperationFence.quiescent())
        NiuVehicleScope.invalidate()
        val (intent,profile)=SessionStore.backupAccess(c){db->
            val catalog=AssetCatalog.read(AssetRepository(db))
            val targets=AssetConnectionTargets.from(CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis()),catalog)
            val journal=AssetSwitchJournal.read(db)
            val intent=if(journal?.pending==true){require(journal.revision==catalog.revision&&journal.targets==targets){"待恢复关系已变化"};journal}
            else AssetSwitchIntent(catalog.revision,targets,false)
            val id=catalog.selection.vehicle
            val raw=id?.let{AssetVehicleProfiles.read(db,it)}
            intent to (id to raw)
        }
        val applyDisplay=forceProfile||AssetVehicleProfiles.cacheId(c)!=profile.first
        val applyAutomation=forceProfile||AssetAutomationProfiles.cacheId(c)!=profile.first
        val switched=AssetVehicleProfiles.cacheId(c)!=profile.first||AssetAutomationProfiles.cacheId(c)!=profile.first
        val targetsChanged=AutoWake.saved(c)!=intent.targets.bmsAddress||AutoWake.vehicle(c)!=intent.targets.vehicleAddress
        // Close stale queued wakes while the existing switch fence is held.
        if(switched||targetsChanged||forceProfile)AutoWake.invalidatePending()
        // Explicitly revoke old active presence consent on a changed vehicle.
        // No restored profile is allowed to arm or copy that consent.
        if(switched&&SmartPresence.settings(c).enabled)SmartPresence.disable(c,"车辆已切换 · 请重新布防")
        if(applyDisplay)AssetVehicleProfiles.applyCache(c,profile.first,profile.second?:AssetVehicleProfiles.empty())
        check(syncTargets(c,intent.targets)){"连接缓存保存失败，保持采集关闭"}
        if(applyAutomation)AssetAutomationProfiles.applyVerifiedCache(c,profile.first,
            profile.second?.let{AssetVehicleProfiles.decode(it).automation})
        SessionStore.backupAccess(c){db->AssetProjectionCache.install(db)}
        SmartPresence.vehicleBindingChanged(c)
        SessionStore.backupAccess(c){db->if(intent.pending)AssetSwitchJournal.acknowledge(db,intent.revision)}
        check(prefs(c).edit().remove(PENDING).commit())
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
            withContext(Dispatchers.IO){replay(c)}
            NiuAutoSession.revokeRuntime("已恢复资产连接目标 · 等待重新核验")
            Result.success(Unit)
        }catch(e:Throwable){Result.failure(e)}finally{busy.set(false);AssetOperationFence.leave(AssetOperationFence.Owner.SWITCH)}
    }
}

