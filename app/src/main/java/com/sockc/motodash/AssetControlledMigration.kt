package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import android.os.StatFs
import android.util.AtomicFile
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.Observer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

internal data class AssetControlledMigrationState(
    val running:Boolean=false,val held:Boolean=false,val phase:String="",val report:String?=null,val error:String?=null
)

/** Snapshot identity is local-only. The journal contains hashes and the run ID, never
 * a device address, grant, wallpaper, or a user setting. The journal precedes every
 * write to real asset metadata and is kept until explicitly rolled back or a future
 * separately validated acquisition cutover; an incomplete or unreadable file blocks. */
internal data class AssetControlledIntent(
    val run:AssetId,val sourceSha:String,val rawSha:String,val profileSha:String,val presenceSha:String,
    val report:String?=null
){
    init{require(listOf(sourceSha,rawSha,profileSha,presenceSha).all(AssetRules::validPack));require(report==null||report.length<=32000)}
    fun encode()=JSONObject().put("format","MotoDashControlledStage1").put("run",run.value)
        .put("source",sourceSha).put("raw",rawSha).put("profile",profileSha).put("presence",presenceSha)
        .put("report",report?:JSONObject.NULL).toString()
    companion object{
        fun decode(raw:String):AssetControlledIntent{
            require(raw.length<=64000)
            val j=JSONObject(raw)
            require(j.keys().asSequence().toSet()==setOf("format","run","source","raw","profile","presence","report"))
            require(j.getString("format")=="MotoDashControlledStage1")
            return AssetControlledIntent(AssetId.parse(j.getString("run")),j.getString("source"),j.getString("raw"),
                j.getString("profile"),j.getString("presence"),if(j.isNull("report"))null else j.getString("report"))
        }
    }
}
internal class AssetControlledJournal(private val file:File){
    private fun atomic()=AtomicFile(file)
    fun held()=file.exists()||File(file.path+".bak").exists()||File(file.path+".new").exists()
    fun read():AssetControlledIntent?{
        if(!held())return null
        return atomic().openRead().use{AssetControlledIntent.decode(it.bufferedReader(Charsets.UTF_8).readText())}
    }
    fun write(intent:AssetControlledIntent){
        val a=atomic();val s=a.startWrite()
        try{s.write(intent.encode().toByteArray(Charsets.UTF_8));s.fd.sync();a.finishWrite(s)}
        catch(t:Throwable){a.failWrite(s);throw t}
        check(read()==intent){"维护记录保存未核验"}
    }
    fun release(){atomic().delete();check(!held()){"维护记录清理失败，保持停采集"}}
}

/** RC9 writes additive metadata into the original SessionStore only after a new
 * full isolated preflight. No raw row, preference, hardware relation cache, local
 * consent, counter baseline or user_version is modified by this object. */
internal object AssetControlledStage{
    private const val OWNER="asset_controlled_stage"
    private const val RUN="asset_migration_run"
    private val rawTables=setOf("sessions","points","logs","cells","telemetry")
    private val allowedTables=listOf(OWNER,"asset_migration_refs","asset_migration_packs",RUN,
        "asset_vehicle_profiles","asset_capture_scopes","asset_record_owners","asset_legacy_pack_aliases",
        "asset_selection","asset_installations","asset_bindings","asset_events","asset_empty_tombstones",
        "asset_devices","asset_batteries","asset_vehicles","asset_meta")
    data class Proof(val manifest:LegacyManifest,val rawSha:String)
    fun proof(source:LegacyAssetSource):Proof{
        val md=LegacyDigest.newDigest()
        val manifest=LegacyDigest.manifest(source){if(it.source in rawTables)LegacyDigest.line(md,it.json)}
        return Proof(manifest,LegacyDigest.hex(md.digest()))
    }
    fun tables(db:SQLiteDatabase):Set<String> = db.rawQuery(
        "SELECT name FROM sqlite_master WHERE type='table' AND substr(name,1,6)='asset_'",null
    ).use{q->buildSet{while(q.moveToNext())add(q.getString(0))}}
    fun pristine(db:SQLiteDatabase)=tables(db).isEmpty()
    /** No raw writes and no archive copy when maintenance never reached SQLite. */
    fun releaseUncommitted(db:SQLiteDatabase,journal:AssetControlledJournal,guard:()->Unit={}):Boolean{
        guard();if(!pristine(db))return false
        check(journal.held())
        guard();journal.release();return true
    }
    private fun count(db:SQLiteDatabase,name:String)=if(!AssetHistoryIndex.exists(db,name))0L else
        db.rawQuery("SELECT COUNT(*) FROM "+name,null).use{it.moveToFirst();it.getLong(0)}
    private data class Owner(val id:String,val phase:String,val source:String)
    private fun owner(db:SQLiteDatabase):Owner?=if(!AssetHistoryIndex.exists(db,RUN))null else
        db.rawQuery("SELECT run_id,state,source_sha FROM "+RUN+" WHERE id=1",null).use{q->
            if(q.moveToFirst())Owner(q.getString(0),q.getString(1),q.getString(2))else null
        }
    private fun metadataSha(db:SQLiteDatabase):String{
        val md=LegacyDigest.newDigest()
        AssetBackupMetadata.export(db,false){LegacyDigest.line(md,it.json().toString())}
        // Include local receipt and schema sentinel not present in portable metadata.
        listOf("asset_meta",RUN).forEach{table->
            db.rawQuery("SELECT * FROM "+table+" ORDER BY id",null).use{q->
                while(q.moveToNext()){
                    val row=JSONArray().put(table)
                    for(i in 0 until q.columnCount)row.put(if(q.isNull(i))JSONObject.NULL else q.getString(i))
                    LegacyDigest.line(md,row.toString())
                }
            }
        }
        return LegacyDigest.hex(md.digest())
    }
    private fun marker(db:SQLiteDatabase,intent:AssetControlledIntent){
        check(db.inTransaction())
        db.execSQL("CREATE TABLE "+OWNER+"(id INTEGER PRIMARY KEY CHECK(id=1),run_id TEXT NOT NULL,meta_sha TEXT NOT NULL,raw_sha TEXT NOT NULL,profile_sha TEXT NOT NULL,presence_sha TEXT NOT NULL)")
        db.insertOrThrow(OWNER,null,ContentValues().apply{
            put("id",1);put("run_id",intent.run.value);put("meta_sha",metadataSha(db));put("raw_sha",intent.rawSha)
            put("profile_sha",intent.profileSha);put("presence_sha",intent.presenceSha)
        })
    }
    internal fun verified(db:SQLiteDatabase,intent:AssetControlledIntent){
        check(tables(db).all{it in allowedTables}){"存在其他资产数据，停止操作"}
        check(owner(db)==Owner(intent.run.value,"VERIFIED",intent.sourceSha)){"迁移记录不属于本次维护"}
        check(count(db,"asset_capture_scopes")==0L){"已存在新采集范围，不允许回退旧入口"}
        check(AssetHistoryIndex.exists(db,OWNER)){"迁移提交凭证缺失"}
        val metadata=metadataSha(db)
        db.rawQuery("SELECT run_id,meta_sha,raw_sha,profile_sha,presence_sha FROM "+OWNER+" WHERE id=1",null).use{q->
            check(q.moveToFirst()&&q.getString(0)==intent.run.value&&q.getString(1)==metadata&&q.getString(2)==intent.rawSha&&
                q.getString(3)==intent.profileSha&&q.getString(4)==intent.presenceSha){"资产元数据指纹不匹配"}
        }
    }
    private fun canResumePrepared(db:SQLiteDatabase,intent:AssetControlledIntent){
        check(tables(db).all{it in allowedTables}){"存在其他资产数据，停止操作"}
        val mark=owner(db)
        check(mark==null||mark==Owner(intent.run.value,"PREPARED",intent.sourceSha)){"迁移记录不属于本次维护"}
        check(count(db,OWNER)==0L&&!AssetBackupMetadata.hasCatalog(db)){"存在未识别的资产行，停止操作"}
        if(AssetHistoryIndex.exists(db,"asset_selection")){
            db.rawQuery("SELECT 1 FROM asset_selection WHERE vehicle_id IS NOT NULL OR monitored_battery_id IS NOT NULL OR viewed_battery_id IS NOT NULL",null)
                .use{check(!it.moveToFirst()){"资产选择已变化"}}
        }
    }
    /** Production and isolated fault-injection use this exact staging path.
     * PREPARED is bound to the journal token. The per-vehicle profile and metadata
     * fingerprint commit atomically with VERIFIED, never afterwards. */
    fun stage(db:SQLiteDatabase,source:LegacyAssetSource,intent:AssetControlledIntent,profile:String,backupDir:File,now:Long,
              guard:()->Unit={},faultAt:Long?=null,faultBeforeCommit:Boolean=false):AssetMigrationReceipt{
        check(LegacyDigest.sha(profile)==intent.profileSha)
        val before=proof(source)
        check(before.manifest.digest==intent.sourceSha&&before.rawSha==intent.rawSha){"历史或设置已变化，请回退后重新验收"}
        if(owner(db)?.phase=="VERIFIED")verified(db,intent)else canResumePrepared(db,intent)
        val r=AssetMigration.stage(db,source,backupDir,now,faultAt,intent.run){receipt->
            guard()
            receipt.vehicle?.let{AssetVehicleProfiles.save(db,it,profile,now)}
            marker(db,intent)
            if(faultBeforeCommit)error("Simulated metadata commit interruption")
            guard()
        }
        check(r.run==intent.run&&r.manifest==before.manifest&&proof(source)==before)
        verified(db,intent)
        return r
    }
    /** The user explicitly confirms the physical installation TODAY. Legacy
     * record owners, aliases and saved devices are not converted to confirmed history. */
    fun confirmInstallation(db:SQLiteDatabase,source:LegacyAssetSource,intent:AssetControlledIntent,now:Long,
        guard:()->Unit={}):CaptureTopology{
        check(!db.inTransaction())
        val before=proof(source)
        check(before.manifest.digest==intent.sourceSha&&before.rawSha==intent.rawSha){"原始历史或配置已变化"}
        verified(db,intent)
        val repo=AssetRepository(db,true)
        db.beginTransaction()
        try{
            guard()
            val catalog=AssetCatalog.read(repo)
            val vehicle=catalog.vehicles.single{it.id==catalog.selection.vehicle&&it.archivedAt==null}
            val battery=catalog.batteries.single{it.id==catalog.selection.monitoredBattery&&it.archivedAt==null}
            val bms=catalog.devices.single{it.kind==HardwareKind.BMS&&it.archivedAt==null&&it.normalizedAddress==source.defaults.batteryAddress}
            val ble=catalog.devices.single{it.kind==HardwareKind.VEHICLE_BLE&&it.archivedAt==null&&it.normalizedAddress==source.defaults.vehicleAddress}
            require(bms.normalizedAddress!=null&&ble.normalizedAddress!=null&&bms.normalizedAddress!=ble.normalizedAddress)
            require(catalog.bound(bms.id)?.owner==AssetRef(AssetKind.BATTERY,battery.id)&&
                catalog.bound(ble.id)?.owner==AssetRef(AssetKind.VEHICLE,vehicle.id)){"保存设备绑定与当前资产不一致"}
            require(battery.nominalMv!=null&&battery.ratedMah!=null&&battery.nominalMv==source.defaults.nominalMv&&battery.ratedMah==source.defaults.ratedMah&&
                (vehicle.nominalMv==null||vehicle.nominalMv==battery.nominalMv)){"电池额定参数未确认"}
            val previous=catalog.installations
            if(previous.isEmpty())repo.install(BatteryInstallation(vehicle=vehicle.id,battery=battery.id,from=now))
            else require(previous.size==1&&catalog.installed(vehicle.id)?.battery==battery.id){"已有其他安装关系，保持停采集"}
            val topology=CaptureTopology.resolve(repo,now)
            require(topology.canRide&&topology.bms?.address==bms.normalizedAddress&&topology.vehicle?.address==ble.normalizedAddress&&
                topology.bms?.scope?.installation!=null&&topology.bms?.scope?.installation==topology.vehicle?.scope?.installation)
            // Atomically renew the RC9 ownership fingerprint for precisely this
            // confirmed relation. A killed process can retry or roll back safely.
            check(db.update(OWNER,ContentValues().apply{put("meta_sha",metadataSha(db))},"id=1 AND run_id=?",arrayOf(intent.run.value))==1)
            check(proof(source)==before){"原始数据发生变化"}
            verified(db,intent)
            guard();db.setTransactionSuccessful()
            return topology
        }finally{db.endTransaction()}
    }
    /** Explicit abort of the staged metadata, NOT deletion/recovery of user history.
     * The original catalog was absent at admission. Refuse foreign, changed or post-
     * capture metadata. Current raw rows are fingerprinted within the same transaction;
     * it is safe to preserve newer settings/history rather than restoring stale copies. */
    fun rollback(db:SQLiteDatabase,source:LegacyAssetSource,intent:AssetControlledIntent?,guard:()->Unit={}):Proof{
        val before=proof(source)
        if(pristine(db))return before
        requireNotNull(intent){"维护记录损坏；无法确认资产归属，保持停采集"}
        if(owner(db)?.phase=="VERIFIED")verified(db,intent)else canResumePrepared(db,intent)
        check(!db.inTransaction());db.setForeignKeyConstraintsEnabled(true)
        val version=db.version
        db.beginTransaction()
        try{
            guard()
            // Drop only the RC9-owned, empty-before-admission tables. Drop their
            // own triggers first (including cross-table guards), never a raw trigger.
            val existing=tables(db)
            val triggers=db.rawQuery("SELECT name,tbl_name FROM sqlite_master WHERE type='trigger'",null).use{q->
                buildList{while(q.moveToNext())if(q.getString(1) in existing)add(q.getString(0))}
            }
            triggers.forEach{n->
                require(n.matches(Regex("^[a-zA-Z0-9_]+$")))
                db.execSQL("DROP TRIGGER "+n)
            }
            allowedTables.forEach{name->if(name in existing)db.execSQL("DROP TABLE "+name)}
            check(pristine(db)&&db.version==version)
            db.rawQuery("PRAGMA foreign_key_check",null).use{check(!it.moveToFirst())}
            check(proof(source).rawSha==before.rawSha){"原始记录校验失败"}
            guard();db.setTransactionSuccessful()
        }finally{db.endTransaction()}
        return before
    }
}

internal object AssetControlledMigration{
    val state=MutableStateFlow(AssetControlledMigrationState())
    private val worker=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private fun journal(c:Context)=AssetControlledJournal(File(c.filesDir,"asset-controlled-stage-v1.json"))
    fun connectionBlocked(c:Context)=if(AssetRuntimeCutover.usesAssetPaths)!AssetRuntimeCutover.active else journal(c).held()
    @Synchronized fun refresh(c:Context){
        if(state.value.running)return
        if(AssetRuntimeCutover.usesAssetPaths){state.value=AssetControlledMigrationState(held=!AssetRuntimeCutover.active,phase=AssetRuntimeCutover.description());return}
        val j=journal(c)
        if(!j.held()){
            if(state.value.held)state.value=AssetControlledMigrationState()
            return
        }
        state.value=runCatching{val i=checkNotNull(j.read());AssetControlledMigrationState(
            held=true,phase=if(i.report==null)"上次受控迁移待恢复" else "元数据迁移通过 · 等待下一阶段",report=i.report
        )}.getOrElse{AssetControlledMigrationState(held=true,error="维护记录无法核验；请重试或回退，不要开启监控")}
    }
    internal fun installationReport(report:String?)=report?.let{it.contains("RC10 安装及切换准备验收")||it.contains("安装与备份核验")}==true
    @Synchronized fun start(c:Context)=launch(c,false)
    @Synchronized fun rollback(c:Context)=launch(c,true)
    @Synchronized fun confirmInstallation(c:Context)=launch(c,false,true)
    @Synchronized fun activate(c:Context)=launch(c,false,activate=true)
    @Synchronized fun pause(c:Context)=launch(c,false,pause=true)
    @Synchronized fun resume(c:Context)=launch(c,false,resume=true)
    private fun launch(c:Context,rollback:Boolean,admission:Boolean=false,activate:Boolean=false,pause:Boolean=false,resume:Boolean=false){
        check(Looper.myLooper()==Looper.getMainLooper())
        if(state.value.running)return
        val app=c.applicationContext
        val held=connectionBlocked(app)
        if((rollback||admission||activate)&&!held){state.value=AssetControlledMigrationState(error="请先完成受控真实迁移");return}
        if((AssetCaptureRuntime.ENABLED||AssetMigration.RUNTIME_ENABLED)&&!pause&&!resume){
            state.value=AssetControlledMigrationState(held=held,error="新版采集已建立，不允许撤销旧迁移保护");return
        }
        if(AssetRestoreGuard.pending(app)!=null||LocalBackup.state.value.busy||ConfigBackup.state.value.busy||AssetPreflightRunner.state.value.running||
            !AssetOperationFence.quiescent()||AutoWake.carVisible.value||MonitorService.data.value.aaConnected){
            state.value=AssetControlledMigrationState(held=held,error="请停车，结束充电及容量检测，断开车机并停止所有监控");return
        }
        if(!AssetOperationFence.tryEnter(AssetOperationFence.Owner.CUTOVER))return
        if(!AssetOperationFence.quiescent()){
            AssetOperationFence.leave(AssetOperationFence.Owner.CUTOVER);return
        }
        AutoWake.invalidatePending()
        // UI and all connection entry points are fenced before IO or observer work.
        // "held" includes the running UI lock; durable hold starts only after fresh preflight.
        state.value=AssetControlledMigrationState(running=true,held=true,phase=if(rollback)"核验回退条件" else "核验车机与停止状态")
        worker.launch{
            val dir=File(app.cacheDir,"asset-controlled-"+UUID.randomUUID())
            val result=runCatching{
                cleanTemps(app.cacheDir)
                check(dir.mkdirs())
                disconnected(app){guard->
                    guard()
                    if(!rollback)rejectUnfinished(app)
                    when{
                        activate->performActivation(app,dir,guard)
                        pause->{AssetRuntimeCutover.pause(app,guard);AssetRuntimeCutover.audit(app)}
                        resume->{
                            val initial=AssetRuntimeCutover.requiresInitialProof(app)
                            val expected=checkNotNull(journal(app).read()).rawSha
                            AssetRuntimeCutover.resume(app,guard){
                                if(initial)snapshot(app,dir,guard,rawOnly=true){_,source->check(AssetControlledStage.proof(source).rawSha==expected){"原始 SQLite 行指纹不一致，继续阻断"}}
                            }
                            AssetRuntimeCutover.audit(app)
                        }
                        rollback->performRollback(app,dir,guard)
                        admission->performAdmission(app,dir,guard)
                        else->performStage(app,dir,guard)
                    }
                }
            }
            val cleaned=runCatching{dir.deleteRecursively()}.getOrDefault(false)
            val durable=connectionBlocked(app)
            // Publish only a truthful report; a failure after commit still owns the
            // durable hold, and next start/rollback verifies it after a restart.
            val next=result.fold(
                {report->AssetControlledMigrationState(held=durable,phase=if(rollback)"已恢复旧采集入口" else if(admission)"安装及备份验收通过 · 等待采集切换" else "元数据迁移通过 · 等待下一阶段",
                    report=report,error=if(cleaned)null else "临时副本未清理，重试维护前请先检查储存空间")},
                {err->AssetControlledMigrationState(held=durable,report=runCatching{journal(app).read()?.report}.getOrNull(),error="维护未完成："+
                    (err.cause?.message?:err.message?:err.javaClass.simpleName).take(180)+
                    if(durable)if(AssetRuntimeCutover.usesAssetPaths)"；新版采集已阻断，请核验恢复" else "；采集仍关闭，请重试或回退" else "；未建立受控迁移记录")}
            )
            withContext(Dispatchers.Main.immediate){
                // Any queued wake generated during maintenance belongs to the fenced epoch.
                if(!durable)AutoWake.invalidatePending()
                AssetOperationFence.leave(AssetOperationFence.Owner.CUTOVER)
                AssetCatalogService.revision.value++
                state.value=if(AssetRuntimeCutover.usesAssetPaths)next.copy(phase=AssetRuntimeCutover.description())else next
            }
        }
    }
    internal suspend fun <T> disconnected(c:Context,block:(()->Unit)->T):T{
        val status=AtomicReference<Int?>(null)
        val observer=Observer<Int>{status.set(it)}
        val live=withContext(Dispatchers.Main.immediate){
            CarConnection(c).type.also{it.observeForever(observer)}
        }
        try{
            withTimeoutOrNull(6000){while(status.get()==null)delay(100)}?:error("无法核验 Android Auto 是否已断开")
            fun guard(){
                check(status.get()==CarConnection.CONNECTION_TYPE_NOT_CONNECTED&&!AutoWake.carVisible.value&&!MonitorService.data.value.aaConnected&&
                    AssetOperationFence.held()&&AssetOperationFence.quiescent()&&AssetRestoreGuard.pending(c)==null){"Android Auto 或监控状态已变化，停止维护"}
            }
            guard();return block(::guard)
        }finally{withContext(Dispatchers.Main.immediate){live.removeObserver(observer)}}
    }
    internal fun rejectUnfinished(c:Context){
        ChargeBills.load(c)
        val open=SessionStore.all(c).groupBy{it.pack}.values.any{rows->
            val latest=rows.maxOf{it.start}
            rows.any{it.start==latest&&it.kind==SessionKind.CHARGE&&it.evidence?.chargeProof?.open==true&&it.id !in ChargeBills.state.value}
        }
        require(!open){"有未结束的充电会话，请先恢复监控并确认结束"}
        require(AdvancedStore.state.value.values.none{it.run!=null}){"有进行中或离线等待的容量检测，请先结束"}
        c.getSharedPreferences("motodash_advanced_v1",Context.MODE_PRIVATE).all.forEach{(key,value)->
            if(AssetRules.validPack(key)){
                val j=JSONObject(value as? String?:error("容量检测数据待核验"))
                require(j.isNull("run")||!j.has("run")){"有进行中或离线等待的容量检测，请先结束"}
            }
        }
    }
    private fun cleanTemps(cache:File){
        val entries=cache.listFiles()?:error("无法读取临时目录")
        require(entries.filter{it.isDirectory&&it.name.startsWith("asset-controlled-")&&runCatching{
            UUID.fromString(it.name.removePrefix("asset-controlled-")).toString()==it.name.removePrefix("asset-controlled-")
        }.getOrDefault(false)}.all{it.deleteRecursively()}){"上次临时副本未清理"}
    }
    private fun progress(c:Context,text:String){state.value=AssetControlledMigrationState(running=true,held=true,phase=text)}
    private fun presenceSha(c:Context):String{
        val j=JSONObject()
        // Preserve stored consent/binding and configured choices. The scan
        // generation, visit state and diagnostic timestamps are operational
        // facts that may naturally advance even while acquisition is fenced.
        val stable=setOf("enabled","address","binding","bound_bms","threshold","seconds","reboot","aa_coop")
        c.getSharedPreferences(AssetAutomationProfiles.PRESENCE_FILE,Context.MODE_PRIVATE).all
            .filterKeys{it in stable}.toSortedMap().forEach{(k,v)->
            val value=when(v){
                is String->JSONArray().put("s").put(v)
                is Boolean->JSONArray().put("b").put(v)
                is Int->JSONArray().put("i").put(v)
                is Long->JSONArray().put("l").put(v.toString())
                is Float->JSONArray().put("f").put(java.lang.Float.toHexString(v))
                is Set<*>->JSONArray().put("set").put(JSONArray(v.map{it.toString()}.sorted()))
                else->error("智能唤醒设置无法核验")
            }
            j.put(k,value)
        }
        return LegacyDigest.sha(j.toString())
    }
    private fun <T> snapshot(c:Context,dir:File,guard:()->Unit,rawOnly:Boolean=false,action:(SQLiteDatabase,LegacyAssetSource)->T):T{
        // Independently drain both workers; do not nest calls to the two worker executors.
        SessionStore.backupAccess(c){Unit};BmsArchiveStore.backupAccess(c){Unit}
        guard()
        val tmp=File(dir,"archive-"+UUID.randomUUID()+".db")
        return try{
            SQLiteDatabase.openOrCreateDatabase(tmp,null).use{archive->
                BmsArchiveStore.backupAccess(c){db->AssetPreflightRunner.clone(db,archive,listOf("logs","cells","telemetry"))}
                guard()
                SessionStore.backupAccess(c){db->
                    guard()
                    // Rollback can establish raw-row identity without parsing a
                    // damaged or changed setting/wallpaper. Never restore prefs.
                    val source=if(rawOnly)LegacySqliteSource(db,archive,emptyMap(),LegacyDefaults(null,null,null,null,null,false))
                        else LegacySqliteSource.forContext(c,db,archive)
                    action(db,source)
                }
            }
        }finally{SQLiteDatabase.deleteDatabase(tmp)}
    }
    private fun requireStageSpace(c:Context){
        val bytes=SessionStore.backupAccess(c){db->File(db.path).length()+File(db.path+"-wal").length()}+
            BmsArchiveStore.backupAccess(c){db->File(db.path).length()+File(db.path+"-wal").length()}
        require(StatFs(c.filesDir.absolutePath).availableBytes>=maxOf(64L*1024*1024,bytes*6+16L*1024*1024)){"储存空间不足以安全建立迁移备份"}
    }
    private fun performStage(c:Context,dir:File,guard:()->Unit):String{
        val j=journal(c)
        var intent=j.read()
        if(intent==null){
            requireStageSpace(c)
            progress(c,"重新验收当前真实历史副本")
            snapshot(c,dir,guard){db,_->require(AssetControlledStage.pristine(db)){"存在原有资产表，不能建立新的受控迁移"}}
            val pre=File(dir,"preflight").apply{check(mkdirs())}
            val report=AssetPreflightRunner.verify(c,pre){p->progress(c,p);guard()}
            check(pre.deleteRecursively()){"临时副本清理失败"}
            val expected=report.lineSequence().firstOrNull{it.startsWith("原始记录 SHA-256：")}?.substringAfter("：")
                ?:error("隔离验收指纹缺失")
            requireStageSpace(c)
            // Anchor the durable connection hold to the newly rehearsed exact data.
            snapshot(c,dir,guard){db,source->
                check(AssetControlledStage.pristine(db))
                val before=AssetControlledStage.proof(source)
                check(before.manifest.digest==expected){"隔离验收后数据变化，请重新验收"}
                val profile=AssetVehicleProfiles.capture(c);val presence=presenceSha(c)
                guard()
                intent=AssetControlledIntent(AssetId.new(),before.manifest.digest,before.rawSha,LegacyDigest.sha(profile),presence)
                j.write(checkNotNull(intent))
            }
        }
        val actual=checkNotNull(intent)
        progress(c,"建立持久备份并提交实际资产元数据")
        requireStageSpace(c)
        val backupDir=File(c.filesDir,"asset-controlled-backup")
        val result=snapshot(c,dir,guard){db,source->
            val profile=AssetVehicleProfiles.capture(c)
            check(LegacyDigest.sha(profile)==actual.profileSha&&presenceSha(c)==actual.presenceSha){"仪表或智能唤醒设置已变化"}
            AssetControlledStage.stage(db,source,actual,profile,backupDir,System.currentTimeMillis(),
                guard={guard();check(LegacyDigest.sha(AssetVehicleProfiles.capture(c))==actual.profileSha&&presenceSha(c)==actual.presenceSha){"设置已变化"}})
        }
        progress(c,"核对真实原始记录、设置和授权")
        snapshot(c,dir,guard){_,source->
            val current=AssetControlledStage.proof(source)
            check(current.manifest==result.manifest&&current.rawSha==actual.rawSha){"实际数据已变化，保持停采集"}
            check(LegacyDigest.sha(AssetVehicleProfiles.capture(c))==actual.profileSha&&presenceSha(c)==actual.presenceSha){"设置已变化，保持停采集"}
        }
        LegacyMigrationBackup.verify(File(backupDir,result.backupName),result.manifest)
        guard()
        val confirmation=SessionStore.backupAccess(c){db->AssetRc10Admission.summary(AssetCatalog.read(AssetRepository(db)))}
        val report=buildString{
            appendLine("MotoDash "+BuildConfig.VERSION_NAME+" ("+BuildConfig.VERSION_CODE+") 受控真实资产元数据迁移验收")
            appendLine("结果：PASS（实际 SessionStore 增量元数据；新旧采集暂停）")
            appendLine("原始记录 SHA-256："+result.manifest.digest)
            appendLine("原始 SQLite 行 SHA-256："+actual.rawSha)
            for(k in listOf("sessions","points","logs","cells","telemetry"))appendLine(k+"："+(result.manifest.counts[k]?:0L))
            val totals=result.manifest.totals
            appendLine("骑行："+(totals["rides"]?:"0")+" 次 · "+(totals["ride_km"]?:"0")+" km")
            appendLine("充入："+(totals["charges"]?:"0")+" 次 · "+(totals["charge_ah"]?:"0")+" Ah")
            appendLine("归属 / 源引用："+result.owned+" / "+result.references)
            appendLine("默认车辆："+if(result.vehicle!=null)"有"else "无")
            appendLine("默认电池："+if(result.battery!=null)"有"else "无")
            appendLine("实际私有备份及元数据指纹：核验通过")
            appendLine("原始历史、配置、壁纸与本机授权参数：一致（授权仅比对，不迁移）")
            appendLine("历史未确认归属保留；不会推断历史安装关系")
            appendLine(confirmation)
            appendLine("车辆配置已写入元数据；连接缓存未回写")
            appendLine("新资产采集和正式操作：关闭；旧连接入口暂停")
            appendLine("实车采集切换：未测试。可回退本次元数据迁移，恢复旧采集入口。")
        }.trim()
        j.write(actual.copy(report=report))
        return report
    }
    private fun performAdmission(c:Context,dir:File,guard:()->Unit):String{
        val j=journal(c)
        val original=checkNotNull(j.read()){"维护记录缺失"}
        require(original.report?.contains("结果：PASS")==true){"请先完成元数据迁移核验"}
        requireStageSpace(c)
        progress(c,"确认本次实际安装关系")
        val now=System.currentTimeMillis()
        val topology=snapshot(c,dir,guard){db,source->
            check(LegacyDigest.sha(AssetVehicleProfiles.capture(c))==original.profileSha&&presenceSha(c)==original.presenceSha)
            val before=AssetControlledStage.proof(source)
            check(before.manifest.digest==original.sourceSha&&before.rawSha==original.rawSha)
            LegacyMigrationBackup.verify(File(File(c.filesDir,"asset-controlled-backup"),"legacy-"+original.sourceSha+".jsonl"),before.manifest)
            guard()
            AssetControlledStage.confirmInstallation(db,source,original,now,guard)
        }
        progress(c,"建立实际资产关系备份并验证独立恢复")
        val backupDir=File(c.filesDir,"asset-controlled-backup")
        val receipt=SessionStore.backupAccess(c){db->
            guard()
            AssetRc10Admission.backupAndRehearse(c,db,topology,original.run,now,backupDir,dir,guard)
        }
        snapshot(c,dir,guard){_,source->
            val current=AssetControlledStage.proof(source)
            check(current.manifest.digest==original.sourceSha&&current.rawSha==original.rawSha)
            check(LegacyDigest.sha(AssetVehicleProfiles.capture(c))==original.profileSha&&presenceSha(c)==original.presenceSha)
        }
        guard()
        val report=buildString{
            appendLine("MotoDash "+BuildConfig.VERSION_NAME+" ("+BuildConfig.VERSION_CODE+") 安装与备份核验")
            appendLine("结果：PASS（实际安装关系元数据；新旧采集暂停）")
            appendLine("原始记录 SHA-256："+original.sourceSha)
            appendLine("原始 SQLite 行 SHA-256："+original.rawSha)
            appendLine("安装关系：已由用户确认当前车辆、电池及两个保存的蓝牙设备；仅从确认时刻生效")
            appendLine("实际资产备份 SHA-256："+receipt)
            appendLine("实际资产档案备份及独立副本恢复、重复恢复：通过")
            appendLine("实际连接目标匹配、隔离缓存回写与重读、旧回调拒绝：通过")
            appendLine("原始历史、配置、壁纸、本机授权：指纹一致")
            appendLine("真实连接缓存未改写；无 BLE、GPS 或原车启动")
            appendLine("采集切换：尚未启用；可安全回退本次安装及新增元数据")
        }.trim()
        j.write(original.copy(report=report))
        return report
    }
    private fun performActivation(c:Context,dir:File,guard:()->Unit):String{
        val original=checkNotNull(journal(c).read())
        val report=checkNotNull(original.report)
        check(installationReport(report)&&report.contains("结果：PASS")){"请先通过实际安装及备份验收"}
        val sha=checkNotNull(report.lineSequence().firstOrNull{it.startsWith("实际资产备份 SHA-256：")}).substringAfter("：")
        val backup=File(File(c.filesDir,"asset-controlled-backup"),"rc10-"+original.run.value+"-assets.jsonl")
        val digest=LegacyDigest.newDigest()
        backup.inputStream().use{input->val bytes=ByteArray(65536);while(true){val n=input.read(bytes);if(n<0)break;digest.update(bytes,0,n)}}
        check(LegacyDigest.hex(digest.digest())==sha){"实际资产备份指纹已变化"}
        snapshot(c,dir,guard){db,source->
            val proof=AssetControlledStage.proof(source)
            check(proof.rawSha==original.rawSha&&proof.manifest.digest==original.sourceSha)
            check(LegacyDigest.sha(AssetVehicleProfiles.capture(c))==original.profileSha&&presenceSha(c)==original.presenceSha)
            LegacyMigrationBackup.verify(File(File(c.filesDir,"asset-controlled-backup"),"legacy-"+original.sourceSha+".jsonl"),proof.manifest)
            AssetControlledStage.verified(db,original)
            check(CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis()).canRide)
        }
        guard()
        AssetRuntimeCutover.begin(c,original,guard){
            snapshot(c,dir,guard,rawOnly=true){_,source->check(AssetControlledStage.proof(source).rawSha==original.rawSha){"启用后的原始 SQLite 行指纹异常"}}
        }
        return AssetRuntimeCutover.audit(c)+"\n启用前后原始 SQLite 行指纹一致。"
    }
    private fun performRollback(c:Context,dir:File,guard:()->Unit):String{
        val j=journal(c)
        require(j.held())
        // A journal can precede the very first metadata write (e.g. storage
        // failure). If the actual session catalog is still pristine, no rollback
        // touches SQLite rows, so requiring a fresh large archive copy is unsafe.
        val empty=SessionStore.backupAccess(c){db->
            AssetControlledStage.releaseUncommitted(db,j,guard)
        }
        if(empty)return "已核验实际数据库不存在任何新增资产表；仅解除维护暂停，未修改原始历史、设置或授权。未进行原始行指纹复验；数据库防降级屏障保留。"
        val actual=runCatching{j.read()}.getOrNull()
        actual?.let{AssetRc10Admission.cleanScratch(c,it.run)}
        progress(c,"核验原始记录并撤销本次元数据")
        val presenceBefore=runCatching{presenceSha(c)}.getOrNull()
        // Optional full fingerprints are informative, never a prerequisite for
        // aborting metadata when settings or wallpaper are no longer readable.
        val fullBefore=runCatching{snapshot(c,dir,guard){_,source->AssetControlledStage.proof(source).manifest.digest}}.getOrNull()
        val before=snapshot(c,dir,guard,rawOnly=true){db,source->AssetControlledStage.rollback(db,source,actual,guard)}
        snapshot(c,dir,guard,rawOnly=true){db,source->
            val p=AssetControlledStage.proof(source)
            check(AssetControlledStage.pristine(db)&&p.rawSha==before.rawSha){"原始记录校验失败，保持停采集"}
            p
        }
        val fullAfter=runCatching{snapshot(c,dir,guard){_,source->AssetControlledStage.proof(source).manifest.digest}}.getOrNull()
        val settingsSame=fullBefore!=null&&fullBefore==fullAfter&&presenceBefore!=null&&runCatching{presenceSha(c)}.getOrNull()==presenceBefore
        // Raw data is retained as-is; preferences/consent are never replayed from backup.
        guard();j.release()
        return "已安全撤销本次新增资产元数据并核验原始 SQLite 行不变："+before.rawSha+
            "\n原始历史、现有设置及本机授权均未被回写。"+
            if(settingsSame)"当前设置及智能唤醒授权参数指纹一致。已有私有备份不删除；可手动恢复旧版采集，数据库防降级屏障保留。"
            else "同期设置指纹未完全确认一致，保留当前设置。已有私有备份不删除；可手动恢复旧版采集，数据库防降级屏障保留。"
    }
}
