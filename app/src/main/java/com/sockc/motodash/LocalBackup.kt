package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

data class BackupPreview(val newSessions:Int,val existingSessions:Int,val modelConflicts:Int)
data class BackupStatus(val busy:Boolean=false,val message:String="",val preview:BackupPreview?=null)
object LocalBackup{
    val state=MutableStateFlow(BackupStatus())
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var decision:CompletableDeferred<Boolean>?=null
    @Synchronized fun confirm(yes:Boolean){decision?.complete(yes)}
    private suspend fun preview(context:Context,ids:Set<String>,models:Int):Boolean{
        val existing=SessionStore.backupAccess(context){db->db.rawQuery("SELECT id FROM sessions",null).use{c->var n=0;while(c.moveToNext())if(c.getString(0) in ids)n++;n}}
        val d=CompletableDeferred<Boolean>();synchronized(this){decision=d;state.value=BackupStatus(true,"已校验文件，等待确认",BackupPreview(ids.size-existing,existing,models))}
        return try{withTimeoutOrNull(300000){d.await()}==true}finally{synchronized(this){decision=null}}
    }
    private const val MAX_BYTES=32*1024*1024
    private data class Table(val name:String,val cols:List<String>,val types:String)
    private val sessions=Table("sessions","id pack kind start end seconds km discharge charge ah soc0 soc1 delta temp speed gps_missing discharge_ah covered_seconds moving_seconds paired_wh paired_ah estimated_seconds start_in end_in start_out end_out gap_end evidence".split(" "),"SSSIIRRRRRIIIIRINNNQQNNNNNIX")
    private val points=Table("points","id second delta temp at voltage current power speed soc remaining".split(" "),"SIIINNQQNNN")
    private val logs=Table("logs","pack fingerprint idx event runtime snapshot captured".split(" "),"SSIIISI")
    private val cells=Table("cells","pack at soc current voltages".split(" "),"SIIRS")
    private val telemetry=Table("telemetry","pack at voltage current power soc remaining delta temp mos cells event speed source cum_in cum_out ah_change integrated_ah".split(" "),"SIRRIIRIIISSNSNNQQ")
    private val tables=listOf(sessions,points,logs,cells,telemetry)
    private fun keyColumns(t:Table)=when(t){sessions->listOf("id");points->listOf("id","second");logs->listOf("pack","fingerprint");cells->listOf("pack","at");else->listOf("pack","at","event")}
    private fun exactRow(db:SQLiteDatabase,t:Table,v:ContentValues)=AssetRestoreRows.exactExisting(db,t.name,t.cols,t.types,keyColumns(t),v)
    private fun stopped()=AssetOperationFence.quiescent()
    @Synchronized fun start(context:Context,uri:Uri,importing:Boolean){
        if(state.value.busy||ConfigBackup.state.value.busy||AssetPreflightRunner.state.value.running)return
        if(importing&&AssetControlledMigration.connectionBlocked(context)){state.value=BackupStatus(message="受控资产迁移验收期间不可恢复历史；请完成或回退迁移");return}
        if(!importing&&AssetRestoreGuard.pending(context)!=null){state.value=BackupStatus(message="资产恢复未完成，请重试同一备份后再导出");return}
        if(importing&&!stopped()){state.value=BackupStatus(message="请先停止 BMS 与小牛监控");return}
        val owner=if(importing||stopped())AssetOperationFence.Owner.HISTORY_BACKUP else AssetOperationFence.Owner.HISTORY_EXPORT
        if(!AssetOperationFence.tryEnter(owner))return
        if(owner==AssetOperationFence.Owner.HISTORY_BACKUP&&!stopped()){AssetOperationFence.leave(owner);return}
        state.value=BackupStatus(true,if(importing)"正在校验并恢复…" else "正在备份…")
        val app=context.applicationContext
        scope.launch{
            val result=runCatching{if(importing)restore(app,uri) else export(app,uri,owner==AssetOperationFence.Owner.HISTORY_EXPORT)}
            val refreshed=try{runCatching{if(importing){SessionStore.load(app);BmsArchiveStore.refreshAfterRestore()}}}finally{AssetOperationFence.leave(owner)}
            state.value=BackupStatus(message=if(refreshed.isFailure)"恢复后的刷新未完成，请重新打开 App" else result.getOrElse{"操作未完整完成，请检查文件并重试；未删除现有记录"})
        }
    }
    private val models=listOf("motodash_advanced_v1","range_learning","motodash_alarm_history",ChargeBills.FILE,ChargeGrouping.FILE,BatteryEngineStore.FILE,NoticeCenter.FILE)
    private fun modelKey(file:String,key:String)=when(file){
        "motodash_advanced_v1"->packPattern.matches(key)
        "range_learning"->Regex("range4_[0-9a-f]{64}_(GPS|FUSED|VEHICLE)").matches(key)
        "motodash_alarm_history"->key=="events"
        NoticeCenter.FILE->key=="rows"
        ChargeBills.FILE,ChargeGrouping.FILE->ChargeBills.validKey(key)
        BatteryEngineStore.FILE->packPattern.matches(key)||key.endsWith("_mode")&&packPattern.matches(key.removeSuffix("_mode"))
        else->false
    }
    private fun digest()=java.security.MessageDigest.getInstance("SHA-256")
    private fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(java.util.Locale.ROOT,it.toInt() and 255)}
    private fun export(context:Context,uri:Uri,live:Boolean):String{
        val md=digest();var count=0L
        val assets=SessionStore.backupAccess(context){AssetBackupMetadata.hasCatalog(it)}
        if(live){
            require(!assets&&!AssetCaptureRuntime.ENABLED){"资产档案备份需停止监控"}
            return exportLiveLegacy(context,uri)
        }
        if(assets)AssetVehicleProfiles.flushCurrent(context)
        context.contentResolver.openOutputStream(uri,"wt")!!.bufferedWriter(Charsets.UTF_8).use{w->
            fun line(obj:JSONObject){val s=obj.toString()+"\n";md.update(s.toByteArray(Charsets.UTF_8));w.write(s)}
            line(JSONObject().put("format","MotoDashStream").put("version",if(assets)10 else 9))
            fun table(d:SQLiteDatabase,t:Table){
                d.rawQuery("SELECT "+t.cols.joinToString(",")+" FROM "+t.name,null).use{c->
                    while(c.moveToNext()){
                        val row=JSONArray();t.types.forEachIndexed{i,type->row.put(when(type){'S'->c.getString(i);'X'->if(c.isNull(i))JSONObject.NULL else c.getString(i);'I'->c.getLong(i);'N','Q'->if(c.isNull(i))JSONObject.NULL else c.getDouble(i);else->c.getDouble(i)})}
                        line(JSONObject().put("table",t.name).put("row",row));count++
                    }
                }
            }
            SessionStore.backupAccess(context){d->listOf(sessions,points).forEach{table(d,it)}
                if(assets)AssetBackupMetadata.export(d,false){r->line(r.json());count++}
            }
            BmsArchiveStore.backupAccess(context){d->listOf(logs,cells,telemetry).forEach{table(d,it)}
                if(assets)AssetBackupMetadata.export(d,true){r->line(r.json());count++}
            }
            models.forEach{f->context.getSharedPreferences(f,Context.MODE_PRIVATE).all.forEach{(k,v)->
                if(modelKey(f,k)&&v is String){line(JSONObject().put("model",f).put("key",k).put("value",v));count++}
            }}
            w.write(JSONObject().put("end",count).put("sha256",hex(md.digest())).toString()+"\n")
        }
        return "备份完成 · $count 行及模型 · SHA-256 校验"
    }
    /** Sequential, independently consistent per-store snapshots. Copy only
     * committed raw history on each owning worker; stream to external storage
     * after releasing both workers. No live-session mutation or BLE pause. */
    private fun exportLiveLegacy(context:Context,uri:Uri):String{
        val file=java.io.File.createTempFile("motodash-live-history-",".db",context.cacheDir)
        try{
            fun bytes(db:SQLiteDatabase)=java.io.File(db.path).length()+java.io.File(db.path+"-wal").length()
            val needed=SessionStore.backupAccess(context){bytes(it)}+BmsArchiveStore.backupAccess(context){bytes(it)}
            require(android.os.StatFs(context.cacheDir.absolutePath).availableBytes>=maxOf(64L*1024*1024,needed*3)){"快照空间不足"}
            SQLiteDatabase.openOrCreateDatabase(file,null).use{snapshot->
                SessionStore.backupAccess(context){db->
                    require(!AssetBackupMetadata.hasCatalog(db))
                    AssetPreflightRunner.clone(db,snapshot,listOf("sessions","points"))
                }
                BmsArchiveStore.backupAccess(context){db->AssetPreflightRunner.clone(db,snapshot,listOf("logs","cells","telemetry"))}
                // Model preferences are their own immutable snapshots; not a
                // claim that independent databases share one physical timestamp.
                val modelSnapshots=models.associateWith{context.getSharedPreferences(it,Context.MODE_PRIVATE).all}
                val md=digest();var count=0L
                context.contentResolver.openOutputStream(uri,"wt")!!.bufferedWriter(Charsets.UTF_8).use{w->
                    fun line(obj:JSONObject){val text=obj.toString()+"\n";md.update(text.toByteArray(Charsets.UTF_8));w.write(text)}
                    line(JSONObject().put("format","MotoDashStream").put("version",9))
                    tables.forEach{t->
                        snapshot.rawQuery("SELECT "+t.cols.joinToString(",")+" FROM "+t.name,null).use{q->
                            while(q.moveToNext()){
                                val row=JSONArray();t.types.forEachIndexed{i,type->row.put(when(type){'S'->q.getString(i);'X'->if(q.isNull(i))JSONObject.NULL else q.getString(i);'I'->q.getLong(i);'N','Q'->if(q.isNull(i))JSONObject.NULL else q.getDouble(i);else->q.getDouble(i)})}
                                line(JSONObject().put("table",t.name).put("row",row));count++
                            }
                        }
                    }
                    modelSnapshots.forEach{(f,entries)->entries.forEach{(k,v)->if(modelKey(f,k)&&v is String){line(JSONObject().put("model",f).put("key",k).put("value",v));count++}}}
                    w.write(JSONObject().put("end",count).put("sha256",hex(md.digest())).toString()+"\n")
                }
                return "监控中备份完成 · $count 行及模型 · 各库独立快照，当前会话仅含已保存记录"
            }
        }finally{SQLiteDatabase.deleteDatabase(file)}
    }
    private suspend fun restore(context:Context,uri:Uri):String{
        require(!AssetControlledMigration.connectionBlocked(context)){"受控迁移尚未结束"}
        if(!AssetCaptureRuntime.ENABLED)require(SessionStore.backupAccess(context){!AssetBackupMetadata.hasCatalog(it)}){"资产档案已存在；请完成受控迁移回退后再恢复旧备份"}
        // Copy to private storage, validate complete stream before writing anything.
        val temp=java.io.File.createTempFile("motodash-restore-",".tmp",context.cacheDir)
        var seenFile:java.io.File?=null
        var seen:SQLiteDatabase?=null
        try{
            context.contentResolver.openInputStream(uri)!!.use{input->temp.outputStream().use{input.copyTo(it)}}
            val header=temp.bufferedReader(Charsets.UTF_8).use{it.readLine()}?:error("空文件")
            val h=runCatching{JSONObject(header)}.getOrNull()
            if(h?.optString("format")!="MotoDashStream"){
                require(!AssetCaptureRuntime.ENABLED&&AssetRestoreGuard.pending(context)==null){"旧备份缺少资产归属"}
                return restoreLegacy(context,Uri.fromFile(temp))
            }
            val version=requireNotNull(h).getInt("version");require(version in 5..10)
            val isAsset=version==10
            require(isAsset||AssetRestoreGuard.pending(context)==null){"上次资产恢复未完成"}
            require(isAsset||!AssetCaptureRuntime.ENABLED){"旧备份缺少资产身份；请先在迁移前恢复"}
            val md=digest();var count=0L;var ended=false;var streamSha=""
            if(isAsset){
                seenFile=java.io.File.createTempFile("motodash-asset-keys-",".db",context.cacheDir)
                seen=SQLiteDatabase.openOrCreateDatabase(requireNotNull(seenFile),null)
                AssetRestoreRows.prepareKeys(requireNotNull(seen))
            }
            val ids=HashSet<String>();var modelConflicts=0
            fun validateModel(o:JSONObject){
                val f=o.getString("model");val k=o.getString("key");require(modelKey(f,k))
                val v=o.getString("value")
                seen?.let{AssetRestoreRows.rememberKey(it,"model:"+f,listOf(k))}
                val old=context.getSharedPreferences(f,Context.MODE_PRIVATE).getString(k,null)
                if(old!=null&&old!=v)modelConflicts++
                when(f){
                    NoticeCenter.FILE->{NoticeCenter.decodeBackup(v);old?.let{NoticeCenter.mergeBackup(it,v)}}
                    BatteryEngineStore.FILE->{if(k.endsWith("_mode"))BatterySource.valueOf(v)else BatteryEngineCodec.decode(v)}
                    ChargeBills.FILE->ChargeBill.decode(v)
                    ChargeGrouping.FILE->ChargeLink.decode(v)
                    "motodash_alarm_history"->{val a=JSONArray(v);for(i in 0 until a.length()){val e=a.getJSONObject(i);require(packPattern.matches(e.getString("pack"))&&e.getLong("at")>0);Reminder.valueOf(e.getString("kind"));e.getInt("value");e.getInt("threshold")}}
                    "motodash_advanced_v1"->{val j=JSONObject(v);val reports=j.optJSONArray("reports")?:JSONArray();fun run(r:JSONObject){require(r.getLong("start")>0&&r.getLong("end")>=r.getLong("start"));r.getBoolean("charge");require(r.getDouble("rated") in 1.0..1000.0);listOf("outAh","inAh","outWh","inWh","sec").forEach{require(r.getDouble(it).let{n->n.isFinite()&&n>=0})}}
                        j.optJSONObject("run")?.let{run(it);AdvancedStore.parseRun(it)};for(i in 0 until reports.length()){val r=reports.getJSONObject(i);run(r);AdvancedStore.parseRun(r)}
                        val bins=j.optJSONObject("bins")?:JSONObject();bins.keys().forEach{k->require(k.toInt() in 0..21);val a=bins.getJSONArray(k);require(a.length()==4&&a.getDouble(0)>=0&&a.getDouble(1).isFinite()&&a.getDouble(2)>=0&&a.getLong(3)>=0)}}
                    else->{val j=JSONObject(v);require(j.optJSONArray("bins")!=null&&j.optJSONArray("recent")!=null)}
                }
            }
            seen?.beginTransaction()
            try{temp.bufferedReader(Charsets.UTF_8).useLines{lines->lines.forEachIndexed{i,l->
                require(!ended)
                val o=JSONObject(l)
                if(i==0){require(o.getString("format")=="MotoDashStream")}
                else if(o.has("end")){
                    require(o.getLong("end")==count&&o.getString("sha256")==hex(md.digest()));streamSha=o.getString("sha256");ended=true;return@forEachIndexed
                }else if(o.has("table")){
                    val t=tables.single{it.name==o.getString("table")};val v=values(t,o.getJSONArray("row"),version)
                    seen?.let{AssetRestoreRows.rememberKey(it,t.name,keyColumns(t).map{key->v.getAsString(key)})}
                    if(t==sessions)require(ids.add(v.getAsString("id")))
                    if(t==points)require(v.getAsString("id") in ids)
                    count++
                }else if(o.has("asset_table")){require(isAsset);AssetBackupMetadata.parse(o);count++}
                else{validateModel(o);count++}
                md.update((l+"\n").toByteArray(Charsets.UTF_8))
            }};seen?.setTransactionSuccessful()}finally{seen?.endTransaction()}
            require(ended&&stopped())
            fun eachAsset(emit:(AssetBackupMetadata.Row)->Unit){
                temp.bufferedReader(Charsets.UTF_8).useLines{lines->lines.drop(1).forEach{l->val o=JSONObject(l);if(o.has("asset_table"))emit(AssetBackupMetadata.parse(o))}}
            }
            if(isAsset){
                val index=AssetBackupMetadata.validate(::eachAsset)
                require(modelConflicts==0){"资产模型已存在不同版本，请先保留当前备份"}
                require(AssetCatalogService.available()){"资产备份已校验；正式恢复入口尚未开放"}
                require(SessionStore.backupAccess(context){db->AssetHistoryIndex.exists(db,"asset_migration_run")&&db.rawQuery("SELECT state FROM asset_migration_run WHERE id=1",null).use{it.moveToFirst()&&it.getString(0)=="VERIFIED"}}){"本机尚未完成资产迁移；暂不支持直接导入异机资产档案"}
                require(AssetRestoreGuard.pending(context)?.let{it==streamSha}!=false)
                fun checkRows(db:SQLiteDatabase,allowed:List<Table>,archive:Boolean){
                    require(AssetBackupMetadata.compatible(db,archive,::eachAsset)){"本机资产档案与备份不一致"}
                    temp.bufferedReader(Charsets.UTF_8).useLines{lines->lines.drop(1).forEach{l->
                        val o=JSONObject(l);val t=allowed.firstOrNull{it.name==o.optString("table")}?:return@forEach
                        val v=values(t,o.getJSONArray("row"),version)
                        exactRow(db,t,v)
                        val pack=v.getAsString("pack")
                        val sw=pack?.let{index.scopes[it]}
                        if(sw!=null)when(t){
                            sessions->{val record=SessionRecord(v.getAsString("id"),pack!!,SessionKind.valueOf(v.getAsString("kind")),v.getAsLong("start"),v.getAsLong("end"),startSoc=v.getAsInteger("soc0"),maxDelta=v.getAsInteger("delta"),maxTemp=v.getAsInteger("temp"));require(index.session(record).confirmed)}
                            logs->require(sw.contains(v.getAsLong("captured")))
                            cells,telemetry->require(sw.contains(v.getAsLong("at")))
                            else->Unit
                        }
                    }}
                }
                SessionStore.backupAccess(context){checkRows(it,listOf(sessions,points),false)}
                BmsArchiveStore.backupAccess(context){checkRows(it,listOf(logs,cells,telemetry),true)}
            }
            if(!preview(context,ids,modelConflicts))return "已取消恢复，未修改历史"
            require(stopped())
            if(isAsset)AssetRestoreGuard.begin(context,streamSha)
            var added=0L;var skipped=0L
            fun restoreTables(d:SQLiteDatabase,allowed:List<Table>,archive:Boolean){
                if(isAsset){if(archive)AssetBackupMetadata.prepareArchive(d)else AssetBackupMetadata.prepareSession(d)}
                d.beginTransaction()
                try{
                    val inserted=HashSet<String>()
                    temp.bufferedReader(Charsets.UTF_8).useLines{lines->lines.drop(1).forEach{l->
                        val o=JSONObject(l);val t=allowed.firstOrNull{it.name==o.optString("table")}?:return@forEach
                        val v=values(t,o.getJSONArray("row"),version)
                        if(t==points&&v.getAsString("id") !in inserted&&!isAsset){skipped++;return@forEach}
                        if(isAsset){
                            // Validate again inside the destination transaction, including
                            // rows that may have changed while confirmation was pending.
                            if(exactRow(d,t,v))skipped++ else{
                                d.insertOrThrow(t.name,null,v)
                                check(exactRow(d,t,v)){"原始记录写入回读失败"}
                                added++
                            }
                        }else if(d.insertWithOnConflict(t.name,null,v,SQLiteDatabase.CONFLICT_IGNORE)!=-1L){
                            added++;if(t==sessions)inserted.add(v.getAsString("id"))
                        }else skipped++
                    }}
                    if(isAsset){if(archive)AssetBackupMetadata.applyArchive(d,::eachAsset)else AssetBackupMetadata.applySession(d,::eachAsset)}
                    d.setTransactionSuccessful()
                }finally{d.endTransaction()}
            }
            SessionStore.backupAccess(context){restoreTables(it,listOf(sessions,points),false)}
            BmsArchiveStore.backupAccess(context){restoreTables(it,listOf(logs,cells,telemetry),true)}
            temp.bufferedReader(Charsets.UTF_8).useLines{lines->lines.drop(1).forEach{l->
                val o=JSONObject(l);if(!o.has("model"))return@forEach
                val f=o.getString("model");val k=o.getString("key");val v=o.getString("value")
                val p=context.getSharedPreferences(f,Context.MODE_PRIVATE);val old=p.getString(k,null)
                if(isAsset)require(old==null||old==v){"资产模型在恢复期间发生冲突"}
                if(old==null){check(p.edit().putString(k,v).commit());added++}
                else if(old==v)skipped++
                else if(f=="motodash_alarm_history"){
                    val a=JSONArray(old);val b=JSONArray(v)
                    val combined=(List(a.length()){a.getJSONObject(it)}+List(b.length()){b.getJSONObject(it)})
                        .distinctBy{listOf(it.getString("pack"),it.getLong("at"),it.getString("kind"),it.getInt("value"),it.getInt("threshold"))}.sortedBy{it.getLong("at")}
                    val merged=JSONArray();combined.forEach{merged.put(it)};check(p.edit().putString(k,merged.toString()).commit());added++
                }else if(f==NoticeCenter.FILE){
                    check(p.edit().putString(k,NoticeCenter.mergeBackup(old,v)).commit());added++
                }else if(f=="motodash_advanced_v1"){
                    val a=JSONObject(old);val b=JSONObject(v)
                    val ar=a.optJSONArray("reports")?:JSONArray();val br=b.optJSONArray("reports")?:JSONArray()
                    val combined=(List(ar.length()){ar.getJSONObject(it)}+List(br.length()){br.getJSONObject(it)})
                        .distinctBy{it.getLong("start") to it.getBoolean("charge")}.sortedByDescending{it.getLong("start")}
                    val merged=JSONArray();combined.forEach{merged.put(it)};a.put("reports",merged)
                    // Same speed bins are cumulative and may overlap. Only restore absent bins.
                    val bins=a.optJSONObject("bins")?:JSONObject();val incoming=b.optJSONObject("bins")?:JSONObject()
                    incoming.keys().forEach{key->if(!bins.has(key))bins.put(key,incoming.getJSONArray(key))}
                    a.put("bins",bins)
                    val run=b.optJSONObject("run")
                    if(a.isNull("run")&&run!=null&&combined.none{it.getLong("start")==run.getLong("start")&&it.getBoolean("charge")==run.getBoolean("charge")})a.put("run",run)
                    check(p.edit().putString(k,a.toString()).commit());added++
                }else skipped++ // Range aggregates may overlap; retain existing model. 
            }}
            AdvancedStore.invalidate();RangeLearningStore.invalidate();BatteryEngineStore.invalidate();AlarmHistory.invalidate();NoticeCenter.invalidate();NoticeCenter.load(context);ChargeBills.load(context);ChargeGrouping.load(context)
            if(isAsset){
                AssetSwitchCoordinator.reconcileRestore(context)
                AssetRestoreGuard.complete(context,streamSha)
            }
            return "恢复完成 · 新增 $added · 跳过 $skipped（已有模型不覆盖）"
        }finally{seen?.close();seenFile?.let{SQLiteDatabase.deleteDatabase(it)};temp.delete()}
    }
    private fun read(context:Context,uri:Uri):JSONObject{
        val bytes=context.contentResolver.openInputStream(uri)!!.use{input->
            val out=ByteArrayOutputStream();val b=ByteArray(8192);var n=0
            while(input.read(b).also{n=it}!=-1){require(out.size()+n<=MAX_BYTES);out.write(b,0,n)}
            out.toByteArray()
        }
        return JSONObject(String(bytes,Charsets.UTF_8)).also{require(it.getString("format")=="MotoDashHistory"&&it.getInt("version") in 1..4)}
    }
    private val packPattern=Regex("[0-9a-f]{64}")
    private val idPattern=Regex("[0-9a-fA-F-]{36}")
    private fun values(t:Table,row:JSONArray,version:Int):ContentValues{
        val count=if(t==sessions)when(version){1->16;2->17;3,4->22;5->27;else->t.cols.size}else if(t==points&&version<5)4 else if(t==telemetry&&version<4)14 else t.cols.size
        require(row.length()==count)
        val v=ContentValues()
        t.types.forEachIndexed{i,type->
            val name=t.cols[i]
            val x=if(i>=count){if(name=="gap_end")0 else JSONObject.NULL} else row.get(i)
            when(type){
                'S'->{require(x is String&&x.length<=8192);v.put(name,x)}
                'X'->{if(x===JSONObject.NULL)v.putNull(name) else {require(x is String);EvidenceCodec.decode(x);v.put(name,x)}}
                'I'->{require(x is Number&&x.toDouble().isFinite()&&x.toDouble()==x.toLong().toDouble());v.put(name,x.toLong())}
                'N','Q'->{if(x===JSONObject.NULL)v.putNull(name) else {require(x is Number&&x.toDouble().isFinite()&&(type=='Q'||x.toDouble()>=0));v.put(name,x.toDouble())}}
                else->{require(x is Number&&x.toDouble().isFinite());v.put(name,x.toDouble())}
            }
        }
        if("pack" in t.cols)require(packPattern.matches(v.getAsString("pack")))
        if("id" in t.cols)require(idPattern.matches(v.getAsString("id")))
        when(t){
            sessions->{
                require(v.getAsString("kind") in listOf("RIDE","CHARGE")&&v.getAsLong("start")>0&&v.getAsLong("end")>=v.getAsLong("start"))
                listOf("seconds","km","discharge","charge","ah","speed").forEach{require(v.getAsDouble(it)>=0)}
                require(v.getAsLong("soc0") in 0..100&&v.getAsLong("soc1") in 0..100&&v.getAsLong("gps_missing") in 0..1)
            }
            points->require(v.getAsLong("second")>=0&&v.getAsLong("delta") in 0..4500)
            logs->{
                val values=AntArchiveCodec.decode(v.getAsString("snapshot"))
                require(v.getAsLong("idx") in 1..65535&&v.getAsLong("event") in 0..255&&v.getAsLong("runtime") in 0..0xffffffffL&&v.getAsLong("captured")>0)
                require(values.size<=61&&values.all{it.code in 0..255&&it.raw in -32768..65535})
                require(v.getAsString("fingerprint")==AntArchiveCodec.key(AntLog(v.getAsInteger("idx"),v.getAsInteger("event"),v.getAsLong("runtime"),values)))
            }
            telemetry->{
                require(v.getAsLong("at")>0&&v.getAsLong("soc") in 0..100&&v.getAsDouble("voltage") in 1.0..200.0&&v.getAsDouble("remaining") in 0.0..1000.0)
                val vs=v.getAsString("cells").split(",").map{it.toInt()}
                require(vs.size in 2..32&&vs.all{it in 500..5000})
                require(v.getAsString("source") in listOf("","GPS","FUSED","VEHICLE")&&(v.getAsDouble("speed")?.let{it in 0.0..216.0}!=false))
            }
            cells->{
                val vs=v.getAsString("voltages").split(",").map{it.toInt()}
                require(v.getAsLong("at")>0&&v.getAsLong("soc") in 0..100&&kotlin.math.abs(v.getAsDouble("current"))<=2&&vs.size in 2..32&&vs.all{it in 500..5000})
            }
        }
        return v
    }
    private suspend fun restoreLegacy(context:Context,uri:Uri):String{
        val root=read(context,uri)
        val all=tables.associateWith{t->val a=if(t==telemetry&&root.getInt("version")<3)JSONArray() else root.getJSONArray(t.name);require(a.length()<=250000);List(a.length()){i->values(t,a.getJSONArray(i),root.getInt("version"))}}
        val ids=all.getValue(sessions).map{it.getAsString("id")}.toSet()
        require(ids.size==all.getValue(sessions).size&&all.getValue(points).all{it.getAsString("id") in ids})
        check(stopped())
        if(!preview(context,ids,0))return "已取消恢复，未修改历史"
        check(stopped())
        var imported=0;var skipped=0
        fun insert(d:SQLiteDatabase,t:Table,v:ContentValues):Boolean{
            val ok=d.insertWithOnConflict(t.name,null,v,SQLiteDatabase.CONFLICT_IGNORE)!=-1L
            if(ok)imported++ else skipped++
            return ok
        }
        SessionStore.backupAccess(context){d->
            d.beginTransaction()
            try{
                val newIds=mutableSetOf<String>()
                all.getValue(sessions).forEach{v->if(insert(d,sessions,v))newIds+=v.getAsString("id")}
                all.getValue(points).forEach{v->if(v.getAsString("id") in newIds)insert(d,points,v) else skipped++}
                d.setTransactionSuccessful()
            }finally{d.endTransaction()}
        }
        BmsArchiveStore.backupAccess(context){d->
            d.beginTransaction()
            try{listOf(logs,cells,telemetry).forEach{t->all.getValue(t).forEach{v->insert(d,t,v)}};d.setTransactionSuccessful()}finally{d.endTransaction()}
        }
        return "恢复完成 · 新增 $imported 行 · 跳过 $skipped 行（保留已有记录）"
    }
}


