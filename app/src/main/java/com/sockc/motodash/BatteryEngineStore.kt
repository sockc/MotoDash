package com.sockc.motodash

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.json.JSONArray

/** Private per-device checkpoint. A restarted process always starts with a gap, never replays an interval. */
object BatteryEngineStore {
    const val FILE="motodash_battery_engine_v1"
    val state=MutableStateFlow<Map<String,EngineState>>(emptyMap())
    val modeRevision=MutableStateFlow(0L)
    private val loaded=mutableSetOf<String>()
    private val lastPersist=mutableMapOf<String,Long>()
    private var activePack:String?=null
    private var bootIdentityLoaded=false
    private var bootIdentityValue:Long?=null
    /** Android boot count is read once per service process. Permission/OS denial leaves it unknown. */
    @Synchronized fun bootIdentity(c:Context):Long?{
        if(!bootIdentityLoaded){
            bootIdentityLoaded=true
            bootIdentityValue=runCatching{android.provider.Settings.Global.getLong(c.contentResolver,"boot_count")}.getOrNull()?.takeIf{it>=0}
        }
        return bootIdentityValue
    }
    private val origins=mutableMapOf<String,String>()
    private fun valid(pack:String?)=pack!=null&&pack.matches(Regex("[0-9a-f]{64}"))
    @Synchronized fun load(c:Context,pack:String?):EngineState?{
        if(!valid(pack))return null
        val k=pack!!
        if(loaded.add(k)){
            val v=runCatching{c.getSharedPreferences(FILE,Context.MODE_PRIVATE).getString(k,null)?.let{raw->
                val decoded=BatteryEngineCodec.decode(raw)
                JSONObject(raw).optString("assetSource").takeIf{AssetRules.validPack(it)}?.let{origins[k]=it}
                decoded
            }}.getOrNull()
            if(v!=null)state.value=state.value+(k to v)
        }
        return state.value[k]
    }
    @Synchronized fun invalidate(){loaded.clear();lastPersist.clear();origins.clear();activePack=null;state.value=emptyMap();modeRevision.value++}
    private fun persist(c:Context,pack:String,s:EngineState){
        val encoded=BatteryEngineCodec.encode(s)
        val body=origins[pack]?.let{JSONObject(encoded).put("assetSource",it).toString()}?:encoded
        c.getSharedPreferences(FILE,Context.MODE_PRIVATE).edit().putString(pack,body).apply()
        lastPersist[pack]=s.last.at
    }
    @Synchronized fun pause(c:Context){
        activePack?.let{k->state.value[k]?.let{persist(c,k,it)}}
        activePack=null
    }
    /** A rejected/conflicting physical sample breaks the current estimation interval.
     * No raw capacity or counters from that sample enter this checkpoint. */
    @Synchronized fun invalidateInterval(c:Context,pack:String?){
        if(!valid(pack))return
        val k=pack!!
        if(activePack==k)activePack=null
        val previous=load(c,k)?:return
        val next=BatteryEngine.invalidateInterval(previous)
        state.value=state.value+(k to next)
        persist(c,k,next)
    }
    @Synchronized fun sample(c:Context,pack:String?,sample:EngineSample,rated:Double){
        if(!valid(pack)||!sample.valid)return
        val k=pack!!
        if(activePack!=null&&activePack!=k)pause(c)
        val old=load(c,k)
        val next=BatteryEngine.step(old,sample,rated,activePack==k)?:return
        if(next===old)return
        activePack=k
        state.value=state.value+(k to next)
        if(old==null||old.events!=next.events||lastPersist[k]?.let{sample.at-it in 0..4999}!=true)persist(c,k,next)
    }
    @Synchronized internal fun sampleAsset(c:Context,scope:CaptureScope,sample:EngineSample,rated:Double){
        if(scope.source!=CaptureSource.BMS||!sample.valid)return
        val k=AssetModelKeys.engine(scope)?:return
        if(activePack!=null&&activePack!=k)pause(c)
        val old=load(c,k)
        val origin=scope.storageKey
        val changed=origins[k]!=origin
        // A stale callback cannot overwrite a later battery model state.
        if(old!=null&&((activePack==k&&!changed&&sample.at<=old.last.at)||(changed&&sample.wall<old.last.wall)))return
        val next=if(changed)AssetBatteryEngine.rebase(old,sample,rated)else BatteryEngine.step(old,sample,rated,activePack==k)?:return
        if(next===old)return
        origins[k]=origin;activePack=k
        state.value=state.value+(k to next)
        if(changed||old==null||old.events!=next.events||lastPersist[k]?.let{sample.at-it in 0..4999}!=true)persist(c,k,next)
    }
    fun mode(c:Context,pack:String?):BatterySource{
        if(!valid(pack))return BatterySource.FUSION
        return runCatching{BatterySource.valueOf(c.getSharedPreferences(FILE,Context.MODE_PRIVATE).getString(pack+"_mode","FUSION")!!)}.getOrDefault(BatterySource.FUSION)
    }
    fun setMode(c:Context,pack:String?,mode:BatterySource){
        if(valid(pack)){c.getSharedPreferences(FILE,Context.MODE_PRIVATE).edit().putString(pack+"_mode",mode.name).apply();modeRevision.value++}
    }
    fun display(c:Context,pack:String?,raw:Battery?,rawAt:Long?,live:Boolean)=BatteryEngine.display(load(c,pack),raw,rawAt,mode(c,pack),live)
    @Synchronized fun anchor(c:Context,pack:String?,full:Boolean,now:Long):Boolean{
        if(!valid(pack)||activePack!=pack)return false
        val k=pack!!
        val old=load(c,k)?:return false
        if(now-old.last.at !in 0..2999)return false
        var next=(if(full)BatteryEngine.full(old)else BatteryEngine.lower(old))?:return false
        val source=origins[k]?:k
        if(full){
            val detector=AdvancedStore.detectorAnchor(c,source,old.last,old.rated)
            next=next.copy(cycle=next.cycle?.copy(detectorStart=detector))
        }else{
            val cycle=old.cycle
            val start=cycle?.detectorStart
            if(cycle!=null&&start!=null&&start.source==source){
                val end=AdvancedStore.detectorAnchor(c,source,old.last,old.rated,start.runStart)
                val evidence=next.capacityEvidence.lastOrNull()
                if(evidence!=null){
                    val link=DetectorEvidence.link(start,end,cycle,evidence,old.capacityEvidence)
                    if(link!=null)next=next.copy(capacityEvidence=next.capacityEvidence.dropLast(1)+evidence.copy(detector=link))
                }
            }
        }
        state.value=state.value+(k to next);persist(c,k,next);return true
    }
}
object BatteryEngineCodec {
    private fun JSONObject.n(k:String,v:Double?)=put(k,v?:JSONObject.NULL)
    private fun JSONObject.d(k:String):Double?=if(isNull(k))null else getDouble(k).also{require(it.isFinite())}
    private fun JSONObject.l(k:String):Long?=if(isNull(k))null else getLong(k)
    private fun JSONObject.i(k:String):Int?=if(isNull(k))null else getInt(k)
    private fun JSONObject.b(k:String):Boolean?=if(isNull(k))null else getBoolean(k)
    private fun JSONArray.optionalDouble(i:Int):Double?=if(i>=length()||isNull(i))null else getDouble(i).also{require(it.isFinite())}
    private fun JSONArray.optionalLong(i:Int):Long?=if(i>=length()||isNull(i))null else getLong(i)
    private fun JSONArray.optionalInt(i:Int):Int?=if(i>=length()||isNull(i))null else getInt(i)
    private fun nullable(v:Any?):Any=v?:JSONObject.NULL
    private fun amount(m:EngineAmounts)=JSONArray(listOf(m.input,m.output,m.inWh,m.outWh))
    private fun amount(a:JSONArray):EngineAmounts{
        require(a.length()==4);val v=(0..3).map{a.getDouble(it).also{n->require(n.isFinite()&&n>=0)}}
        return EngineAmounts(v[0],v[1],v[2],v[3])
    }
    private fun sample(s:EngineSample)=JSONObject().put("wall",s.wall).put("at",s.at).put("current",s.current).put("voltage",s.voltage)
        .put("soc",s.soc).put("remaining",s.remaining).put("capacity",s.capacity).n("i",s.inAh).n("o",s.outAh).put("cells",s.cells)
        .put("temp",s.temp?:JSONObject.NULL).put("protection",s.protection)
        .put("deltaMv",nullable(s.deltaMv)).put("minMv",nullable(s.minMv)).put("maxMv",nullable(s.maxMv)).n("speed",s.speed)
        .put("riding",s.riding).put("charging",s.charging).put("bootCount",nullable(s.bootCount))
    private fun sample(j:JSONObject)=EngineSample(j.getLong("wall"),j.getLong("at"),j.getDouble("current"),j.getDouble("voltage"),j.getInt("soc"),
        j.getDouble("remaining"),j.getDouble("capacity"),j.d("i"),j.d("o"),j.getInt("cells"),if(j.isNull("temp"))null else j.getInt("temp"),j.getBoolean("protection"),
        j.i("deltaMv"),j.i("minMv"),j.i("maxMv"),j.d("speed"),j.optBoolean("riding"),j.optBoolean("charging"),j.l("bootCount")).also{require(it.valid&&it.remaining in 0.0..1000.0&&it.capacity in 0.0..1000.0&&it.inAh?.let{n->n>=0}!=false&&it.outAh?.let{n->n>=0}!=false)}
    private fun jump(e:EngineJumpEvidence)=JSONObject().put("before",sample(e.before)).put("after",sample(e.after)).put("kind",e.kind.name)
        .put("classification",e.classification.name).put("context",e.context.name).n("integratedAh",e.integratedAh).n("counterNet",e.counterNet)
        .n("independentBefore",e.independentBefore).n("independentAfter",e.independentAfter).put("voltageStable",e.voltageStable)
        .put("deltaStable",nullable(e.deltaStable)).put("temperatureStable",nullable(e.temperatureStable))
    private fun jump(j:JSONObject)=EngineJumpEvidence(sample(j.getJSONObject("before")),sample(j.getJSONObject("after")),
        EngineJumpKind.valueOf(j.getString("kind")),EngineJumpClass.valueOf(j.getString("classification")),EngineContext.valueOf(j.getString("context")),
        j.d("integratedAh"),j.d("counterNet"),j.d("independentBefore"),j.d("independentAfter"),j.getBoolean("voltageStable"),j.b("deltaStable"),j.b("temperatureStable"))
    private fun <T> array(items:List<T>,f:(T)->Any)=JSONArray().also{a->items.forEach{a.put(f(it))}}
    fun encode(s:EngineState)=JSONObject().put("v",1).put("gapProofPolicy",87).put("last",sample(s.last)).put("rated",s.rated).n("remaining",s.remaining)
        .put("basis",s.basis.name).put("confidence",s.confidence.name).put("measured",amount(s.measured)).put("recovered",amount(s.recovered)).put("reference",amount(s.reference))
        .put("verifiedIn",s.verifiedIn).put("verifiedOut",s.verifiedOut).put("unknownGaps",s.unknownGaps).put("sinceFull",s.sinceFull)
        .put("lastFullAt",nullable(s.lastFullAt)).put("correctionSteps",s.correctionSteps).put("correctionNetAh",s.correctionNetAh)
        .put("witness",s.witness?.let{JSONObject().put("start",sample(it.start)).put("totals",amount(it.totals))}?:JSONObject.NULL)
        .put("cycle",s.cycle?.let{JSONObject().put("start",it.start).put("measured",amount(it.measured)).put("recovered",amount(it.recovered)).put("invalid",it.invalid).put("gaps",it.recoveredGaps).put("detectorStart",it.detectorStart?.let(DetectorEvidence::anchorJson)?:JSONObject.NULL)}?:JSONObject.NULL)
        .put("rest",s.rest?.let{JSONArray(listOf(it.since,it.voltage,it.temp,nullable(it.sinceElapsed),nullable(it.deltaMv)))}?:JSONObject.NULL)
        .put("capacityEvidence",array(s.capacityEvidence){JSONArray(listOf(it.start,it.end,it.ah,it.observedAh,it.recoveredAh,it.rated,it.recoveredGaps,it.detector?.let(DetectorEvidence::linkJson)?:JSONObject.NULL))})
        .put("restEvidence",array(s.restEvidence){JSONArray(listOf(it.at,it.cycle,it.voltage,it.temp,it.remaining,nullable(it.capacity),it.qualified,nullable(it.restMs),nullable(it.deltaMv)))})
        .put("events",array(s.events){JSONObject().put("at",it.at).put("kind",it.kind).put("reason",it.reason).n("before",it.before).n("after",it.after).n("input",it.input).n("output",it.output).put("previousAt",it.previousAt?:JSONObject.NULL).put("jump",it.jump?.let(::jump)?:JSONObject.NULL)}).toString()
    fun decode(raw:String):EngineState{
        require(raw.length<=300000)
        val j=JSONObject(raw);require(j.getInt("v")==1)
        val rated=j.getDouble("rated");require(rated in 1.0..1000.0)
        fun <T> items(k:String,max:Int,f:(JSONArray,Int)->T):List<T>{val a=j.getJSONArray(k);require(a.length()<=max);return List(a.length()){f(a,it)}}
        val ce=items("capacityEvidence",20){a,i->val x=a.getJSONArray(i);CapacityEvidence(x.getLong(0),x.getLong(1),x.getDouble(2),x.getDouble(3),x.getDouble(4),x.getDouble(5),x.getInt(6)).also{require(it.start>0&&it.end>=it.start&&it.ah in rated*.5..rated*1.5&&it.observedAh.isFinite()&&it.recoveredAh>=0&&it.recoveredAh.isFinite()&&it.rated==rated&&it.recoveredGaps>=0)}.let{e->e.copy(detector=x.optJSONObject(7)?.let{j->runCatching{DetectorEvidence.link(j,e)}.getOrNull()})}}
        val re=items("restEvidence",240){a,i->val x=a.getJSONArray(i);RestEvidence(x.getLong(0),x.getLong(1),x.getDouble(2),x.getInt(3),x.getDouble(4),x.optionalDouble(5),x.optBoolean(6,false),x.optionalLong(7),x.optionalInt(8)).also{
            require(it.at>0&&it.cycle>0&&it.voltage in 1.0..200.0&&it.remaining in 0.0..1500.0&&it.capacity?.let{v->v in 1.0..1500.0}!=false&&
                (!it.qualified||it.capacity!=null&&it.restMs?.let{t->t>=300000}==true))
        }}
        val events=items("events",120){a,i->val x=a.getJSONObject(i);EngineEvent(x.getLong("at"),x.getString("kind"),x.getString("reason"),x.d("before"),x.d("after"),x.d("input"),x.d("output"),if(x.isNull("previousAt"))null else x.getLong("previousAt"),x.optJSONObject("jump")?.let(::jump)).also{require(it.at>0&&it.kind.length<=80&&it.reason.length<=240)}}
        // Legacy v1 checkpoints can retain flags across an unproved earlier gap.
        // Preserve all recorded quantities, anchor, models and events, but requalify counters.
        val currentGapPolicy=j.optInt("gapProofPolicy",0)==87
        val priorIn=j.getBoolean("verifiedIn")
        val priorOut=j.getBoolean("verifiedOut")
        val priorWitness=j.optJSONObject("witness")?.let{CounterWitness(sample(it.getJSONObject("start")),amount(it.getJSONArray("totals")))}
        val s=EngineState(sample(j.getJSONObject("last")),rated,j.d("remaining"),BatteryBasis.valueOf(j.getString("basis")),BatteryConfidence.valueOf(j.getString("confidence")),
            amount(j.getJSONArray("measured")),amount(j.getJSONArray("recovered")),amount(j.getJSONArray("reference")),currentGapPolicy&&priorIn,currentGapPolicy&&priorOut,
            priorWitness.takeIf{currentGapPolicy},
            j.optJSONObject("cycle")?.let{EngineCycle(it.getLong("start"),amount(it.getJSONArray("measured")),amount(it.getJSONArray("recovered")),it.getBoolean("invalid"),it.getInt("gaps"),it.optJSONObject("detectorStart")?.let{j->runCatching{DetectorEvidence.anchor(j)}.getOrNull()}?.takeIf{a->a.wall==it.getLong("start")})},
            ce,j.optJSONArray("rest")?.let{EngineRest(it.getLong(0),it.getDouble(1),it.getInt(2),it.optionalLong(3),it.optionalInt(4))},re,events,j.getInt("unknownGaps"),j.getBoolean("sinceFull"),
            j.l("lastFullAt"),j.optLong("correctionSteps",0L),j.d("correctionNetAh")?:0.0)
        require(s.remaining?.let{it in 0.0..s.capacity}!=false&&s.unknownGaps>=0&&s.cycle?.let{it.start>0&&it.recoveredGaps>=0}!=false&&
            s.correctionSteps>=0&&s.correctionNetAh.isFinite()&&s.lastFullAt?.let{it>0}!=false)
        return s
    }
}
