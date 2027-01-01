package com.sockc.motodash

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlinx.coroutines.*

/** Local-only cutover. The RC10 journal is retained as a downgrade fence.
 * No process may fall back to legacy capture after the new latch exists. */
internal object AssetRuntimeCutover {
    enum class Phase { LEGACY, STARTING, INITIAL, PREPARING, ACTIVE, PAUSED, RECOVERY }
    @Volatile private var phase=Phase.LEGACY
    val usesAssetPaths get()=phase!=Phase.LEGACY
    val active get()=phase==Phase.ACTIVE
    val admitted get()=phase==Phase.ACTIVE||phase==Phase.PREPARING||phase==Phase.INITIAL
    val status get()=phase
    private fun latch(c:Context)=AssetControlledJournal(File(c.filesDir,"asset-runtime-cutover-v1.json"))
    private fun legacy(c:Context)=AssetControlledJournal(File(c.filesDir,"asset-controlled-stage-v1.json"))
    private fun receipt(c:Context):AssetControlledIntent {
        val i=checkNotNull(latch(c).read()){"本机启用凭证缺失"}
        val old=checkNotNull(legacy(c).read()){"原迁移保护凭证缺失"}
        validateReceipt(i,old)
        return i
    }
    internal fun validateReceipt(i:AssetControlledIntent,old:AssetControlledIntent){
        check(i.copy(report=null)==old.copy(report=null)){"本机迁移凭证不一致"}
        check(i.report in setOf("INITIAL","PREPARING","ACTIVE","PAUSED")){"启用状态无法核验"}
    }
    private fun persist(c:Context,i:AssetControlledIntent,p:Phase){
        check(p in setOf(Phase.INITIAL,Phase.PREPARING,Phase.ACTIVE,Phase.PAUSED))
        // Block new and queued callbacks before touching durable storage.
        if(p!=Phase.ACTIVE)phase=p
        latch(c).write(i.copy(report=p.name))
        phase=p
    }
    fun initialize(c:Context){
        if(!latch(c).held())return
        phase=Phase.STARTING
        CoroutineScope(SupervisorJob()+Dispatchers.IO).launch{
            val result=runCatching{
                val i=receipt(c)
                if(i.report=="ACTIVE"){
                    verifyCache(c,i)
                    Phase.ACTIVE
                }else if(i.report=="PAUSED")Phase.PAUSED else Phase.RECOVERY
            }
            withContext(Dispatchers.Main.immediate){
                phase=result.getOrDefault(Phase.RECOVERY)
                AssetCatalogService.revision.value++
                AssetControlledMigration.refresh(c)
                if(phase==Phase.ACTIVE)AutoWake.assetStartupReady(c.applicationContext)
            }
        }
    }
    private fun verifyOwner(db:SQLiteDatabase,i:AssetControlledIntent){
        check(db.rawQuery("SELECT run_id,state,source_sha FROM asset_migration_run WHERE id=1",null).use{q->
            q.moveToFirst()&&q.getString(0)==i.run.value&&q.getString(1)=="VERIFIED"&&q.getString(2)==i.sourceSha
        }){"正式采集迁移凭证不匹配"}
    }
    private fun verifyCache(c:Context,i:AssetControlledIntent){
        check(AssetRestoreGuard.pending(c)==null&&!AssetSwitchCacheReplay.pending(c)){"恢复或缓存回写尚未完成"}
        SessionStore.backupAccess(c){db->
            verifyOwner(db,i)
            check(AssetSwitchJournal.read(db)?.pending==false){"资产切换记录尚未确认"}
            val plan=AssetSwitchPlan.read(db,System.currentTimeMillis())
            val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
            check(AssetVehicleProfiles.cacheId(c)==plan.vehicle&&AssetAutomationProfiles.cacheId(c)==plan.vehicle){"车辆配置缓存不匹配"}
            check(p.getString("address",null)==plan.intent.targets.bmsAddress&&p.getString(VehicleProbeService.SAVED_ADDRESS,null)==plan.intent.targets.vehicleAddress){"连接目标缓存不匹配"}
            AssetProjectionCache.install(db,verifiedStarting=phase==Phase.STARTING)
        }
    }
    fun begin(c:Context,i:AssetControlledIntent,guard:()->Unit,verifyAfter:()->Unit){
        check(!usesAssetPaths&&!latch(c).held())
        guard()
        persist(c,i,Phase.INITIAL)
        resume(c,guard,verifyAfter)
    }
    fun requiresInitialProof(c:Context)=receipt(c).report=="INITIAL"
    fun resume(c:Context,guard:()->Unit,verifyAfter:()->Unit={}){
        check(usesAssetPaths&&phase!=Phase.STARTING)
        val i=receipt(c)
        guard()
        persist(c,i,if(i.report=="INITIAL")Phase.INITIAL else Phase.PREPARING)
        try{
            SessionStore.backupAccess(c){db->
                verifyOwner(db,i)
                if(AssetSwitchJournal.read(db)==null){
                    // Only the initial transition may create the first intent.
                    // On later retries the acknowledged/pending journal survives.
                    val plan=AssetSwitchPlan.read(db,System.currentTimeMillis())
                    val catalog=AssetCatalog.read(AssetRepository(db))
                    check(CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis()).canRide)
                    AssetBackupMetadata.transaction(db){AssetSwitchJournal.write(db,catalog,plan.intent.targets)}
                }
            }
            guard()
            AssetSwitchCoordinator.replay(c,forceProfile=false)
            guard()
            verifyCache(c,i)
            verifyAfter()
            guard()
            persist(c,i,Phase.ACTIVE)
        }catch(t:Throwable){
            phase=Phase.RECOVERY
            throw t
        }
    }
    fun pause(c:Context,guard:()->Unit){
        check(active)
        val i=receipt(c)
        guard()
        persist(c,i,Phase.PAUSED)
        AssetCaptureRuntime.retireForSwitch()
    }
    fun audit(c:Context):String{
        val i=receipt(c)
        return SessionStore.backupAccess(c){db->
            verifyOwner(db,i)
            fun count(sql:String)=db.rawQuery(sql,null).use{check(it.moveToFirst());it.getLong(0)}
            val scoped=AssetHistoryIndex.exists(db,"asset_capture_scopes")
            val scopes=if(scoped)count("SELECT count(*) FROM asset_capture_scopes")else 0L
            fun sessions(kind:String)=if(!scoped)0L else count("SELECT count(*) FROM sessions s JOIN asset_capture_scopes a ON s.pack=a.storage_key WHERE s.kind='"+kind+"'")
            "MotoDash "+BuildConfig.VERSION_NAME+" ("+BuildConfig.VERSION_CODE+") 多资产采集诊断\n"+
                "状态："+description()+"\n原始 SQLite 行 SHA-256（开启前）："+i.rawSha+
                "\n新采集范围："+scopes+"\n新版骑行会话："+sessions("RIDE")+"\n新版充电会话："+sessions("CHARGE")+
                "\n会话数量为数据库实读；具体归属、连接及历史请结合对应诊断。"
        }
    }
    fun description():String=when(phase){
        Phase.LEGACY->"旧采集"
        Phase.STARTING->"正在核验本机采集凭证"
        Phase.INITIAL,Phase.PREPARING->"正在回写资产连接目标"
        Phase.ACTIVE->"多资产采集已启用"
        Phase.PAUSED->"新版采集已暂停 · 历史保留"
        Phase.RECOVERY->"新版采集待恢复 · 禁止旧采集"
    }
}

class MotoDashApplication:Application(){
    override fun onCreate(){
        super.onCreate()
        AssetRuntimeCutover.initialize(this)
        AutoWake.initializeProjection(this)
    }
}
