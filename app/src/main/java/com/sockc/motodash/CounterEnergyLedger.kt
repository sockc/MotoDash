package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The two additive tables live in the existing archive, on its existing IO
 * worker. Immutable measured blocks and comparison windows are portable;
 * boot/process continuity checkpoints are local-only. A restore without a
 * checkpoint starts AFTER the newest durable row, never replays that period. */
internal object CounterEnergyLedger{
    const val TABLE="asset_counter_energy"
    const val CHECKPOINT="asset_counter_checkpoint"
    val revision=MutableStateFlow(0L)
    fun prepare(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS $TABLE(
            pack TEXT NOT NULL CHECK(length(pack)=64),start INTEGER NOT NULL CHECK(start>0),end INTEGER NOT NULL CHECK(end>start),
            kind TEXT NOT NULL,period INTEGER NOT NULL CHECK(period>0 AND period<=start),payload TEXT NOT NULL,
            PRIMARY KEY(pack,start,end,kind))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS asset_counter_energy_end ON $TABLE(pack,end)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS $CHECKPOINT(
            pack TEXT PRIMARY KEY CHECK(length(pack)=64),device TEXT NOT NULL CHECK(length(device)=64),
            last_at INTEGER NOT NULL CHECK(last_at>0),payload TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS asset_counter_checkpoint_device ON $CHECKPOINT(device,last_at)")
    }
    private fun safeKey(key:String)=AssetRules.validPack(key)
    /** Actual capture scope AND device handle are supplied before asynchronous
     * work. No late callback can use the currently selected asset to write. */
    fun recordBatch(db:SQLiteDatabase,frames:List<CounterEnergyFrame>,closePack:String?=null,process:String?=null,invalid:Boolean=false,invalidateBefore:Boolean=false):List<CounterEnergyRecord>{
        check(db.inTransaction())
        prepare(db)
        val pack=frames.firstOrNull()?.pack?:closePack?:return emptyList()
        require(safeKey(pack)&&frames.all{it.valid&&it.pack==pack&&it.device==frames.first().device&&it.family==frames.first().family})
        val first=frames.firstOrNull()
        var old=db.rawQuery("SELECT payload FROM $CHECKPOINT WHERE pack=?",arrayOf(pack)).use{q->
            if(q.moveToFirst())CounterEnergyCodec.checkpoint(q.getString(0)) else null
        }
        if(invalidateBefore&&old!=null)old=old!!.copy(invalidBoundary=true)
        val lastEnd=db.rawQuery("SELECT MAX(end) FROM $TABLE WHERE pack=?",arrayOf(pack)).use{q->
            check(q.moveToFirst());if(q.isNull(0))null else q.getLong(0)
        }
        if(first!=null&&old!=null){
            val a=old!!.previous
            require(a.pack==pack)
            // Reject reuse of an older saved endpoint after the same physical
            // board was observed in another binding. Device key is a hashed
            // connection identity, not a battery ID or an exported address.
            val intervening=db.rawQuery("SELECT 1 FROM $CHECKPOINT WHERE device=? AND pack<>? AND last_at>? LIMIT 1",
                arrayOf(first.device,pack,a.wall.toString())).use{it.moveToFirst()}
            if(intervening||a.device!=first.device||a.family!=first.family){
                if(first.wall<=a.wall)return emptyList()
                old=null
            }
        }
        if(old!=null&&lastEnd!=null)require(old!!.previous.wall>=lastEnd){"Counter checkpoint predates durable evidence"}
        // Compact adjacent physical integration intervals on this worker. No
        // extra timer, per-frame SQL write, archive replay or new collector.
        val out=mutableListOf<CounterEnergyRecord>()
        var online:CounterEnergyRecord?=null
        fun flush(){online?.let{out+=it};online=null}
        fun append(r:CounterEnergyRecord){
            if(r.kind!=CounterEnergyKind.ONLINE){flush();out+=r;return}
            val a=online
            if(a!=null&&a.end==r.start&&a.period==r.period&&
                (a.parking.seconds>0)==(r.parking.seconds>0)&&
                kotlin.math.abs(a.online.seconds+r.online.seconds-(r.end-a.start)/1000.0)<=2.0){
                online=a.copy(end=r.end,online=a.online+r.online,parking=a.parking+r.parking,parkingEndSoc=r.parkingEndSoc)
            }else{flush();online=r}
        }
        var last=old?.previous?.wall?:lastEnd?:0L
        for(frame in frames){
            if(frame.wall<=last){
                // Old same-process frames can be a replay. A genuinely newer
                // monotonic sample with a non-increasing wall clock is different:
                // fence the durable witness even if we cannot insert a row yet.
                val previous=old?.previous
                if(previous!=null&&(
                    (previous.wall==frame.wall&&previous!=frame)||
                    frame.elapsed>previous.elapsed||
                    frame.boot!=previous.boot||
                    frame.process!=previous.process
                ))old=old!!.copy(invalidBoundary=true)
                continue
            }
            val anchor=old?.anchor?.wall
            val result=CounterEnergyPolicy.step(old,frame)
            old=result.state;result.rows.forEach(::append)
            // A witness anchor is a hard integration block edge, so portable
            // validation can recompute covered quantities without prorating.
            if(anchor!=null&&result.state.anchor.wall!=anchor)flush()
            last=frame.wall
        }
        flush()
        if(closePack==pack&&old!=null&&old!!.previous.process==process)
            old=old!!.copy(cleanClose=true,invalidBoundary=old!!.invalidBoundary||invalid)
        val inserted=mutableListOf<CounterEnergyRecord>()
        for(r in out){
            val payload=CounterEnergyCodec.record(r)
            val where=arrayOf(r.pack,r.start.toString(),r.end.toString(),r.kind.name)
            val prior=db.rawQuery("SELECT payload FROM $TABLE WHERE pack=? AND start=? AND end=? AND kind=?",where).use{q->
                if(q.moveToFirst())q.getString(0)else null
            }
            if(prior!=null){require(prior==payload){"Conflicting counter evidence"};continue}
            val v=ContentValues().apply{
                put("pack",r.pack);put("start",r.start);put("end",r.end);put("kind",r.kind.name);put("period",r.period);put("payload",payload)
            }
            db.insertOrThrow(TABLE,null,v)
            if(r.kind!=CounterEnergyKind.ONLINE)inserted+=r
        }
        old?.let{s->
            val values=ContentValues().apply{put("pack",pack);put("device",s.previous.device);put("last_at",s.previous.wall);put("payload",CounterEnergyCodec.checkpoint(s))}
            check(db.insertWithOnConflict(CHECKPOINT,null,values,SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
        }
        return inserted
    }
    /** Receipt for already-accounted existing session recovery. It may be
     * associated only with a pending comparison of the same captured scope. */
    fun noteChargeCoverage(db:SQLiteDatabase,pack:String,cover:CounterEnergyChargeCover,process:String){
        check(db.inTransaction())
        require(cover.start>0&&cover.end>cover.start&&cover.ah.isFinite()&&cover.ah>0&&cover.sessionId.isNotBlank())
        prepare(db)
        val old=db.rawQuery("SELECT payload FROM $CHECKPOINT WHERE pack=?",arrayOf(pack)).use{q->
            if(q.moveToFirst())CounterEnergyCodec.checkpoint(q.getString(0))else null
        }?:return
        if(old.previous.process!=process||old.gapStart==null||old.gapEnd==null||old.gapUnsafe)return
        if(cover.start>=old.gapEnd||cover.end<=old.gapStart)return // unrelated coverage
        if(old.chargeCovers.any{it==cover})return
        // The receipt must match this actual missing physical interval, not
        // merely an overlapping timer/sample window. If partition is unclear,
        // mark the entire pending residual reference-only.
        val exact=old.gapCount==1&&cover.start==old.gapStart&&cover.end==old.gapEnd&&cover.end<=old.previous.wall
        val next=if(!exact||old.chargeCovers.isNotEmpty())old.copy(gapUnsafe=true) else old.copy(chargeCovers=listOf(cover))
        val values=ContentValues().apply{put("payload",CounterEnergyCodec.checkpoint(next))}
        check(db.update(CHECKPOINT,values,"pack=?",arrayOf(pack))==1)
    }
    fun read(c:Context,keys:Set<String>):CounterEnergySummary=BmsArchiveStore.backupAccess(c){read(it,keys)}
    internal fun read(db:SQLiteDatabase,keys:Set<String>):CounterEnergySummary{
        if(keys.isEmpty()||!AssetHistoryIndex.exists(db,TABLE))return CounterEnergySummary()
        require(keys.all(::safeKey))
        var m=Measure();var parked=Measure();var i=0.0;var o=0.0;var ri=0.0;var ro=0.0
        var start:Long?=null;var end:Long?=null;var segments=0;var unresolved=0;var comparisons=0;var compensated=0;var onlineCount=0;var pendingCount=0;var coveredChargeAh=0.0
        val recent=java.util.PriorityQueue<CounterEnergyRecord>(compareBy{it.end});val parking=mutableListOf<ParkingSpan>()
        var active:Pair<String,ParkingSpan>?=null
        fun closeParking(){active?.second?.let{parking+=it};active=null}
        keys.sorted().chunked(400).forEach{batch->
            db.rawQuery("SELECT payload FROM $TABLE WHERE pack IN ("+batch.joinToString(","){"?"}+") ORDER BY pack,start,end,kind",batch.toTypedArray()).use{q->
                while(q.moveToNext()){
                    val r=CounterEnergyCodec.record(q.getString(0));segments++
                    start=minOf(start?:r.start,r.start);end=maxOf(end?:r.end,r.end)
                    if(r.kind==CounterEnergyKind.ONLINE){
                        onlineCount++;m+=r.online;parked+=r.parking
                        if(r.parking.seconds>0){
                            val a=active
                            if(a?.first==r.pack&&a.second.end==r.start)active=r.pack to ParkingSpan(a.second.start,r.end,a.second.wh+r.parking.outWh,a.second.ah+r.parking.outAh,a.second.startSoc,r.parkingEndSoc)
                            else{closeParking();active=r.pack to ParkingSpan(r.start,r.end,r.parking.outWh,r.parking.outAh,r.parkingStartSoc,r.parkingEndSoc)}
                        }else closeParking()
                    }else{
                        recent+=r;if(recent.size>100)recent.poll()
                        if(r.inputAh!=null&&r.outputAh!=null)comparisons++
                        if(r.compensated){compensated++;coveredChargeAh+=r.coveredChargeAh;i+=r.inputAh?:0.0;o+=r.outputAh?:0.0;ri+=r.uncertaintyIn;ro+=r.uncertaintyOut
                            if(r.kind==CounterEnergyKind.UNCLASSIFIED||r.uncertaintyIn+r.uncertaintyOut>0)unresolved++
                        }else{
                            ri+=r.inputAh?:0.0;ro+=r.outputAh?:0.0;unresolved++
                        }
                    }
                }
            }
            if(AssetHistoryIndex.exists(db,CHECKPOINT))db.rawQuery("SELECT payload FROM "+CHECKPOINT+" WHERE pack IN ("+batch.joinToString(","){"?"}+")",batch.toTypedArray()).use{q->
                while(q.moveToNext())if(CounterEnergyCodec.checkpoint(q.getString(0)).gapStart!=null)pendingCount++
            }
        }
        closeParking()
        return CounterEnergySummary(m.inAh,m.outAh,m.inWh,m.outWh,i,o,ri,ro,parked.outAh,parked.outWh,parked.seconds,
            recent.sortedByDescending{it.end},start,end,segments,unresolved,parking.sortedByDescending{it.end},i,o,comparisons,compensated,onlineCount,pendingCount,coveredChargeAh)
    }
    /** Validate portable rows against the exact scope window and prove no
     * duplicated online or compensated comparison intervals on restore. */
    fun validate(db:SQLiteDatabase,index:AssetHistoryIndex){
        if(!AssetHistoryIndex.exists(db,TABLE))return
        val lastOnline=mutableMapOf<String,Long>();val lastWitness=mutableMapOf<String,Long>()
        db.rawQuery("SELECT pack,start,end,kind,period,payload FROM $TABLE ORDER BY pack,start,end,kind",null).use{q->
            while(q.moveToNext()){
                val r=CounterEnergyCodec.record(q.getString(5))
                require(r.pack==q.getString(0)&&r.start==q.getLong(1)&&r.end==q.getLong(2)&&r.kind.name==q.getString(3)&&r.period==q.getLong(4))
                require(index.scopes[r.pack]?.scope?.source==CaptureSource.BMS&&index.containsEvidence(r.pack,r.start,r.end)){"能量区间来源未确认"}
                val fence=if(r.kind==CounterEnergyKind.ONLINE)lastOnline else lastWitness
                require(r.start>=(fence[r.pack]?:0L)){"重复或重叠能量区间"}
                fence[r.pack]=r.end
                if(r.compensated){
                    var coverage=Measure()
                    db.rawQuery("SELECT payload FROM $TABLE WHERE pack=? AND kind='ONLINE' AND start<? AND end>? ORDER BY start",
                        arrayOf(r.pack,r.end.toString(),r.start.toString())).use{x->
                        while(x.moveToNext()){
                            val b=CounterEnergyCodec.record(x.getString(0))
                            require(b.start>=r.start&&b.end<=r.end){"补偿窗口与在线块边界冲突"}
                            coverage+=b.online
                        }
                    }
                    require(kotlin.math.abs(coverage.inAh-r.comparedOnlineIn)<=1e-7&&
                        kotlin.math.abs(coverage.outAh-r.comparedOnlineOut)<=1e-7){"补偿覆盖量回读不一致"}
                }
            }
        }
    }
}
internal object CounterEnergyCodec{
    private fun JSONObject.n(k:String,v:Any?)=put(k,v?:JSONObject.NULL)
    private fun JSONObject.d(k:String)=if(isNull(k))null else getDouble(k)
    private fun JSONObject.l(k:String)=if(isNull(k))null else getLong(k)
    private fun measure(m:Measure)=JSONArray(listOf(m.outAh,m.inAh,m.outWh,m.inWh,m.seconds))
    private fun measure(a:JSONArray)=Measure(a.getDouble(0),a.getDouble(1),a.getDouble(2),a.getDouble(3),a.getDouble(4)).also{
        require(a.length()==5&&listOf(it.outAh,it.inAh,it.outWh,it.inWh,it.seconds).all{v->v.isFinite()&&v>=0})
    }
    private fun frame(f:CounterEnergyFrame)=JSONObject().put("pack",f.pack).put("device",f.device).put("family",f.family.name)
        .put("wall",f.wall).put("elapsed",f.elapsed).n("boot",f.boot).put("process",f.process).put("current",f.current).put("voltage",f.voltage)
        .n("input",f.input).n("output",f.output).n("chargeSec",f.chargeSeconds).n("dischargeSec",f.dischargeSeconds)
        .put("soc",f.soc).put("remaining",f.remaining).put("capacity",f.capacity).n("cycleCount",f.cycleCount).n("throughput",f.throughput).put("stationary",f.stationary)
    private fun frame(j:JSONObject)=CounterEnergyFrame(j.getString("pack"),j.getString("device"),BmsFamily.valueOf(j.getString("family")),
        j.getLong("wall"),j.getLong("elapsed"),j.l("boot"),j.getString("process"),j.getDouble("current"),j.getDouble("voltage"),
        j.d("input"),j.d("output"),j.l("chargeSec"),j.l("dischargeSec"),j.getInt("soc"),j.getDouble("remaining"),j.getDouble("capacity"),
        j.d("cycleCount"),j.d("throughput"),j.getBoolean("stationary")).also{require(it.valid)}
    fun checkpoint(s:CounterEnergyCheckpoint)=JSONObject().put("v",1).put("previous",frame(s.previous)).put("anchor",frame(s.anchor))
        .put("period",s.period).put("observed",measure(s.observed)).put("synced",s.synchronized).put("marginIn",s.marginIn).put("marginOut",s.marginOut)
        .n("gapStart",s.gapStart).n("gapEnd",s.gapEnd).put("gapCount",s.gapCount).put("unsafe",s.gapUnsafe).put("closed",s.cleanClose)
        .put("invalid",s.invalidBoundary).n("stationarySince",s.stationarySince)
        .put("chargeCovers",JSONArray().also{a->s.chargeCovers.forEach{a.put(JSONArray(listOf(it.start,it.end,it.ah,it.sessionId)))}}).toString()
    fun checkpoint(raw:String):CounterEnergyCheckpoint{
        val j=JSONObject(raw);require(j.getInt("v")==1)
        return CounterEnergyCheckpoint(frame(j.getJSONObject("previous")),frame(j.getJSONObject("anchor")),j.getLong("period"),
            measure(j.getJSONArray("observed")),j.getBoolean("synced"),j.getDouble("marginIn"),j.getDouble("marginOut"),j.l("gapStart"),j.l("gapEnd"),
            j.getInt("gapCount"),j.getBoolean("unsafe"),j.getBoolean("closed"),j.getBoolean("invalid"),j.l("stationarySince"),
            j.optJSONArray("chargeCovers")?.let{a->List(a.length()){n->val q=a.getJSONArray(n);CounterEnergyChargeCover(q.getLong(0),q.getLong(1),q.getDouble(2),q.getString(3))}}?:emptyList()).also{
            require(it.anchor.pack==it.previous.pack&&it.anchor.device==it.previous.device&&it.anchor.family==it.previous.family&&
                it.anchor.wall<=it.previous.wall&&it.period in 1..it.anchor.wall&&it.gapCount>=0&&
                listOf(it.marginIn,it.marginOut).all{v->v.isFinite()&&v>=0}&&
                (it.gapStart==null)==(it.gapEnd==null)&&((it.gapStart==null)==(it.gapCount==0))&&
                (it.gapStart==null||it.gapStart>=it.anchor.wall&&it.gapEnd!!>it.gapStart&&it.gapEnd<=it.previous.wall)&&
                it.chargeCovers.size<=32&&it.chargeCovers.all{c->c.start>=it.anchor.wall&&c.end>c.start&&c.end<=it.previous.wall&&c.ah.isFinite()&&c.ah>0&&c.sessionId.isNotBlank()})
        }
    }
    fun record(r:CounterEnergyRecord)=JSONObject().put("v",1).put("pack",r.pack).put("start",r.start).put("end",r.end).put("kind",r.kind.name)
        .n("input",r.inputAh).n("output",r.outputAh).n("session",r.sessionId).put("online",measure(r.online)).put("parking",measure(r.parking))
        .put("period",r.period).n("in0",r.baselineIn).n("out0",r.baselineOut).n("in1",r.endIn).n("out1",r.endOut)
        .n("gapStart",r.gapStart).n("gapEnd",r.gapEnd).put("gapCount",r.gapCount)
        .put("observedIn",r.comparedOnlineIn).put("observedOut",r.comparedOnlineOut).put("uncertaintyIn",r.uncertaintyIn).put("uncertaintyOut",r.uncertaintyOut)
        .put("reason",r.reason).put("coveredChargeAh",r.coveredChargeAh).n("parkingSoc0",r.parkingStartSoc).n("parkingSoc1",r.parkingEndSoc).toString()
    fun record(raw:String):CounterEnergyRecord{
        val j=JSONObject(raw);require(j.getInt("v")==1)
        return CounterEnergyRecord(j.getString("pack"),j.getLong("start"),j.getLong("end"),CounterEnergyKind.valueOf(j.getString("kind")),
            j.d("input"),j.d("output"),if(j.isNull("session"))null else j.getString("session"),measure(j.getJSONArray("online")),measure(j.getJSONArray("parking")),
            j.getLong("period"),j.d("in0"),j.d("out0"),j.d("in1"),j.d("out1"),j.l("gapStart"),j.l("gapEnd"),j.getInt("gapCount"),
            j.getDouble("observedIn"),j.getDouble("observedOut"),j.getDouble("uncertaintyIn"),j.getDouble("uncertaintyOut"),j.getString("reason"),j.optDouble("coveredChargeAh",0.0),j.l("parkingSoc0")?.toInt(),j.l("parkingSoc1")?.toInt()).also{
            require(AssetRules.validPack(it.pack)&&it.start>0&&it.end>it.start&&it.period in 1..it.start&&it.gapCount>=0&&it.reason.length<=100&&
                listOf(it.inputAh,it.outputAh,it.baselineIn,it.baselineOut,it.endIn,it.endOut,it.comparedOnlineIn,it.comparedOnlineOut,it.uncertaintyIn,it.uncertaintyOut,it.coveredChargeAh)
                    .all{v->v==null||v.isFinite()&&v>=0}&&(it.gapStart==null)==(it.gapEnd==null)&&
                (it.gapStart==null||it.gapStart>=it.start&&it.gapEnd!!>it.gapStart&&it.gapEnd<=it.end)&&
                ((it.gapStart==null)==(it.gapCount==0)))
            require((it.parkingStartSoc==null)==(it.parkingEndSoc==null)&&listOf(it.parkingStartSoc,it.parkingEndSoc).all{s->s==null||s in 0..100}&&
                (it.parking.seconds>0||it.parkingStartSoc==null))
            if(it.kind==CounterEnergyKind.ONLINE)require(it.inputAh==null&&it.outputAh==null&&it.gapCount==0&&
                it.online.seconds>0&&it.online.seconds<=(it.end-it.start)/1000.0+2&&
                it.parking.seconds<=it.online.seconds&&it.parking.outAh<=it.online.outAh&&it.parking.outWh<=it.online.outWh&&it.parking.inAh==0.0&&it.parking.inWh==0.0)
            else require(it.online==Measure()&&it.parking==Measure())
            if(it.compensated){
                require(it.kind==CounterEnergyKind.UNCLASSIFIED&&it.gapCount>0&&it.inputAh!=null&&it.outputAh!=null)
                val d=CounterReconciliation.between(it.start,it.end,it.baselineIn,it.baselineOut,it.endIn,it.endOut)
                require(d!=null&&it.inputAh+it.uncertaintyIn+it.coveredChargeAh<=maxOf(0.0,d.input-it.comparedOnlineIn)+1e-7&&
                    it.outputAh+it.uncertaintyOut<=maxOf(0.0,d.output-it.comparedOnlineOut)+1e-7)
            }
        }
    }
}
