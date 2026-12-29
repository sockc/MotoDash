package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/** A real-device read-only rehearsal. Copies the user's actual legacy DBs,
 * runs the existing RC2 migration and reconstructs raw+asset history in fresh
 * private temporary databases. Never opens production migration or capture. */
internal data class AssetPreflightState(val running:Boolean=false,val phase:String="",val report:String?=null,val error:String?=null)
internal object AssetPreflightRunner{
    val state=MutableStateFlow(AssetPreflightState())
    private val worker=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val sessionTables=listOf("sessions","points")
    private val archiveTables=listOf("logs","cells","telemetry")
    private fun stopped()=!MonitorService.data.value.active&&!VehicleProbeService.state.value.active&&!MonitorService.manualRide.value&&
        !NiuAutoSession.rootBusy.get()&&!NiuAutoSession.hold(android.os.SystemClock.elapsedRealtime())&&
        !LocalBackup.state.value.busy&&!ConfigBackup.state.value.busy
    @Synchronized fun start(c:Context){
        if(state.value.running)return
        if(!stopped()){state.value=AssetPreflightState(error="请先停车，结束充电并停止原车及 BMS 监控");return}
        state.value=AssetPreflightState(true,"准备隔离副本")
        val app=c.applicationContext
        worker.launch{
            val directory=File(app.cacheDir,"asset-preflight-"+UUID.randomUUID().toString())
            val result=runCatching{
                require(directory.mkdirs())
                verify(app,directory){phase->state.value=AssetPreflightState(true,phase)}
            }
            val cleaned=directory.deleteRecursively()
            state.value=result.fold({report->if(cleaned)AssetPreflightState(report=report)else AssetPreflightState(error="临时副本未清理，请勿继续启用资产功能")},{error->
                AssetPreflightState(error="验收未通过："+(error.message?.take(160)?:"未知错误")+"；原始数据未修改")
            })
        }
    }
    private fun open(file:File)=SQLiteDatabase.openOrCreateDatabase(file,null)
    private fun schema(source:SQLiteDatabase,target:SQLiteDatabase,tables:List<String>){
        tables.forEach{table->
            val ddl=source.rawQuery("SELECT sql FROM sqlite_master WHERE type='table' AND name=?",arrayOf(table)).use{q->require(q.moveToFirst());q.getString(0)}
            target.execSQL(ddl)
        }
        target.version=source.version
    }
    private fun copyRows(source:SQLiteDatabase,target:SQLiteDatabase,tables:List<String>){
        AssetBackupMetadata.transaction(target){
            tables.forEach{table->
                source.rawQuery("SELECT * FROM "+table,null).use{q->
                    while(q.moveToNext()){
                        val v=ContentValues()
                        for(i in 0 until q.columnCount){
                            val key=q.getColumnName(i)
                            when(q.getType(i)){
                                Cursor.FIELD_TYPE_NULL->v.putNull(key)
                                Cursor.FIELD_TYPE_INTEGER->v.put(key,q.getLong(i))
                                Cursor.FIELD_TYPE_FLOAT->v.put(key,q.getDouble(i))
                                Cursor.FIELD_TYPE_STRING->v.put(key,q.getString(i))
                                Cursor.FIELD_TYPE_BLOB->v.put(key,q.getBlob(i))
                                else->error("unsupported SQLite type")
                            }
                        }
                        target.insertOrThrow(table,null,v)
                    }
                }
            }
        }
    }
    private fun clone(source:SQLiteDatabase,target:SQLiteDatabase,tables:List<String>){
        schema(source,target,tables);copyRows(source,target,tables)
    }
    private fun replayLegacy(file:File,session:SQLiteDatabase,archive:SQLiteDatabase){
        fun replay(db:SQLiteDatabase,tables:List<String>){
            AssetBackupMetadata.transaction(db){
                file.bufferedReader(Charsets.UTF_8).useLines{lines->lines.drop(1).forEach{line->
                    val o=JSONObject(line);val name=o.optString("source")
                    if(name !in tables)return@forEach
                    val row=o.getJSONObject("payload");val v=ContentValues()
                    row.keys().asSequence().filterNot{it.startsWith("_source_")}.forEach{key->
                        val typed=row.getJSONArray(key)
                        when(typed.getString(0)){
                            "null"->v.putNull(key)
                            "i"->v.put(key,typed.getString(1).toLong())
                            "f"->v.put(key,java.lang.Double.valueOf(typed.getString(1)))
                            "s"->v.put(key,typed.getString(1))
                            "blob"->v.put(key,android.util.Base64.decode(typed.getString(1),android.util.Base64.NO_WRAP))
                            else->error("unsupported typed backup row")
                        }
                    }
                    db.insertOrThrow(name,null,v)
                }}
            }
        }
        replay(session,sessionTables);replay(archive,archiveTables)
    }
    fun verify(c:Context,directory:File,progress:(String)->Unit={}):String{
        // The two stores are drained independently. Do not nest worker waits:
        // a legacy archive notice may need a session-store read.
        SessionStore.backupAccess(c){Unit};BmsArchiveStore.backupAccess(c){Unit}
        fun bytes(db:SQLiteDatabase)=File(db.path).length()+File(db.path+"-wal").length()
        val rawBytes=SessionStore.backupAccess(c){bytes(it)}+BmsArchiveStore.backupAccess(c){bytes(it)}
        val required=maxOf(64L*1024*1024,rawBytes*10+8L*1024*1024)
        require(android.os.StatFs(directory.absolutePath).availableBytes>=required){"储存空间不足以安全建立隔离副本"}
        val shadow=open(File(directory,"session-shadow.db"));val archive=open(File(directory,"archive-shadow.db"))
        val restored=open(File(directory,"session-restore.db"));val restoredArchive=open(File(directory,"archive-restore.db"))
        val after=open(File(directory,"session-after.db"));val afterArchive=open(File(directory,"archive-after.db"))
        try{
            progress("复制原始数据库")
            SessionStore.backupAccess(c){db->require(!AssetBackupMetadata.hasCatalog(db)){"本机已有资产档案，请勿重复迁移"};clone(db,shadow,sessionTables)}
            BmsArchiveStore.backupAccess(c){db->clone(db,archive,archiveTables)}
            val source=LegacySqliteSource.forContext(c,shadow,archive)
            val before=LegacyDigest.manifest(source)
            progress("隔离迁移与原始证据校验")
            val now=System.currentTimeMillis()
            val receipt=AssetMigration.stage(shadow,source,File(directory,"preflight-backup"),now)
            check(receipt.manifest==before&&receipt.owned+receipt.references==before.counts.values.sum())
            val backup=File(File(directory,"preflight-backup"),receipt.backupName)
            LegacyMigrationBackup.verify(backup,before)
            check(LegacyDigest.manifest(source)==before)
            // Preserve the exact existing default instrument profile only in the shadow.
            receipt.vehicle?.let{id->AssetVehicleProfiles.save(shadow,id,AssetVehicleProfiles.capture(c),now)}
            progress("从备份重建原始数据及资产关系")
            schema(shadow,restored,sessionTables);schema(archive,restoredArchive,archiveTables)
            replayLegacy(backup,restored,restoredArchive)
            val meta=File(directory,"asset-metadata.jsonl")
            meta.bufferedWriter(Charsets.UTF_8).use{w->
                AssetBackupMetadata.export(shadow,false){r->w.write(r.json().toString());w.newLine()}
                AssetBackupMetadata.export(archive,true){r->w.write(r.json().toString());w.newLine()}
            }
            fun each(emit:(AssetBackupMetadata.Row)->Unit){meta.bufferedReader(Charsets.UTF_8).useLines{lines->lines.forEach{emit(AssetBackupMetadata.parse(JSONObject(it)))}}}
            AssetBackupMetadata.prepareSession(restored);AssetBackupMetadata.prepareArchive(restoredArchive)
            repeat(2){
                AssetBackupMetadata.transaction(restored){AssetBackupMetadata.applySession(restored,::each)}
                AssetBackupMetadata.transaction(restoredArchive){AssetBackupMetadata.applyArchive(restoredArchive,::each)}
            }
            check(AssetBackupMetadata.compatible(restored,false,::each)&&AssetBackupMetadata.compatible(restoredArchive,true,::each))
            check(AssetCatalog.read(AssetRepository(shadow))==AssetCatalog.read(AssetRepository(restored)))
            check(LegacyDigest.manifest(LegacySqliteSource.forContext(c,restored,restoredArchive))==before)
            // Test mutation constraint on the restored copy only. Never guess the
            // actual physical installation of migrated legacy vehicles/batteries.
            val catalog=AssetCatalog.read(AssetRepository(restored))
            val preservedOwnerCount=restored.rawQuery("SELECT COUNT(*) FROM asset_record_owners",null).use{q->q.moveToFirst();q.getLong(0)}
            val synthetic=VehicleAsset(name="隔离验收临时车辆",nominalMv=72000,createdAt=now+1)
            val added=AssetCatalogTransaction.apply(restored,catalog.revision,AssetCommand.AddVehicle(synthetic),now+1,true)
            check(runCatching{AssetCatalogTransaction.apply(restored,added.revision,AssetCommand.SelectVehicle(synthetic.id),now+2,false)}.isFailure)
            val switched=AssetCatalogTransaction.apply(restored,added.revision,AssetCommand.SelectVehicle(synthetic.id),now+2,true){cat,t->AssetSwitchJournal.write(restored,cat,t)}
            check(switched.selection.vehicle==synthetic.id&&switched.selection.monitoredBattery==null)
            check(restored.rawQuery("SELECT COUNT(*) FROM asset_record_owners",null).use{q->q.moveToFirst();q.getLong(0)}==preservedOwnerCount)
            check(LegacyDigest.manifest(LegacySqliteSource.forContext(c,restored,restoredArchive))==before)
            progress("核对原始数据未变化")
            SessionStore.backupAccess(c){db->clone(db,after,sessionTables)}
            BmsArchiveStore.backupAccess(c){db->clone(db,afterArchive,archiveTables)}
            val current=LegacyDigest.manifest(LegacySqliteSource.forContext(c,after,afterArchive))
            check(current==before){"验收期间原始数据或设置发生变化，请保持停止监控后重试"}
            return buildString{
                appendLine("MotoDash "+BuildConfig.VERSION_NAME+" ("+BuildConfig.VERSION_CODE+") 资产升级隔离验收")
                appendLine("结果：PASS（本机实际数据副本；未启用迁移或采集切换）")
                appendLine("原始记录 SHA-256："+before.digest)
                for(k in listOf("sessions","points","logs","cells","telemetry"))appendLine(k+"："+(before.counts[k]?:0L))
                appendLine("骑行："+(before.totals["rides"]?:"0")+" 次 · "+(before.totals["ride_km"]?:"0")+" km")
                appendLine("充入："+(before.totals["charges"]?:"0")+" 次 · "+(before.totals["charge_ah"]?:"0")+" Ah")
                appendLine("归属 / 源引用："+receipt.owned+" / "+receipt.references)
                appendLine("默认车辆："+if(receipt.vehicle!=null)"有"else "无")
                appendLine("默认电池："+if(receipt.battery!=null)"有"else "无")
                appendLine("原始数据库、设置及本机授权：一致")
                appendLine("备份回放两次、资产关系及切换保护：通过")
                appendLine("实际车辆 BLE、BMS、充电与 Android Auto：未测试")
                appendLine("真实迁移与采集开关：关闭")
            }.trim()
        }finally{afterArchive.close();after.close();restoredArchive.close();restored.close();archive.close();shadow.close()}
    }
}
