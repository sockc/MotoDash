package com.sockc.motodash

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.flow.MutableStateFlow

data class AdvancedState(val run:CapacityRun?=null,val reports:List<CapacityRun> = emptyList(),
    val bins:Map<Int,MeasuredBin> = emptyMap(),val error:String?=null,
    val dischargeHeld:Boolean=false,val dischargeHeldExact:Boolean=false,val dischargeHoldSince:Long?=null)
/** Per-pack checkpoint. Sample and UI calls serialized; no GPS requests or BMS writes. */
object AdvancedStore{
    val state=MutableStateFlow<Map<String,AdvancedState>>(emptyMap())
    private val last=mutableMapOf<String,MeasureSample>()
    // Exact prior detector snapshot, before a possible stationary external-charge onset.
    // It is only offered after PersistentChargeTracker confirms an actual session.
    private val dischargeBoundary=mutableMapOf<String,CapacityRun>()
    private val dischargeFallback=mutableMapOf<String,CapacityRun>()
    private data class Endpoint(val sample:MeasureSample,val observation:ChargeCounterObservation)
    private val endpoints=mutableMapOf<String,Endpoint>()
    private val persisted=mutableMapOf<String,Long>()
    private var activePack:String?=null
    @Synchronized fun invalidate(){state.value=emptyMap();last.clear();dischargeBoundary.clear();dischargeFallback.clear();endpoints.clear();persisted.clear();activePack=null}
    private fun prefs(c:Context)=c.getSharedPreferences("motodash_advanced_v1",Context.MODE_PRIVATE)
    private fun JSONObject.n(k:String)=if(isNull(k))null else optDouble(k).takeIf{it.isFinite()}
    internal fun runJson(r:CapacityRun)=JSONObject().apply{
        put("start",r.start);put("end",r.end);put("charge",r.charge);put("rated",r.rated);put("ss",r.startSoc);put("es",r.endSoc)
        put("sa",r.startAh);put("ea",r.endAh);put("si",r.startIn?:JSONObject.NULL);put("so",r.startOut?:JSONObject.NULL)
        put("ei",r.endIn?:JSONObject.NULL);put("eo",r.endOut?:JSONObject.NULL);put("gaps",r.gaps);put("valid",r.validCounters);put("finished",r.finished)
        put("trackingGaps",r.trackingGaps);put("omittedGaps",r.omittedGaps)
        put("gapEvidence",JSONArray().apply{r.gapEvidence.forEach{g->put(JSONArray().put(g.start).put(g.end).put(g.input?:JSONObject.NULL).put(g.output?:JSONObject.NULL).put(g.verified))}})
        put("sv",r.startVoltage?:JSONObject.NULL);put("ev",r.endVoltage?:JSONObject.NULL)
        put("detectorProof",r.detectorProof?.let(DetectorEvidence::proofJson)?:JSONObject.NULL)
        put("counterSource",r.counterSource?:JSONObject.NULL);put("endUnconfirmed",r.endUnconfirmed)
        put("outAh",r.totals.outAh);put("inAh",r.totals.inAh);put("outWh",r.totals.outWh);put("inWh",r.totals.inWh);put("sec",r.totals.seconds)
    }
    internal fun parseRun(j:JSONObject)=CapacityRun(j.getLong("start"),j.getLong("end"),j.getBoolean("charge"),j.getDouble("rated"),
        j.getInt("ss"),j.getInt("es"),j.getDouble("sa"),j.getDouble("ea"),j.n("si"),j.n("so"),j.n("ei"),j.n("eo"),
        Measure(j.getDouble("outAh"),j.getDouble("inAh"),j.getDouble("outWh"),j.getDouble("inWh"),j.getDouble("sec")),j.getInt("gaps"),j.getBoolean("valid"),j.getBoolean("finished"),j.optBoolean("trackingGaps"),parseGaps(j),j.optInt("omittedGaps").also{require(it>=0)},j.n("sv"),j.n("ev"),j.optJSONObject("detectorProof")?.let{runCatching{DetectorEvidence.proof(it)}.getOrNull()},
        j.optString("counterSource","").takeIf{it.matches(Regex("[0-9a-f]{64}"))},j.optBoolean("endUnconfirmed"))
    private fun parseGaps(j:JSONObject):List<CapacityGap>{
        val a=j.optJSONArray("gapEvidence")?:return emptyList()
        require(a.length()<=512)
        return List(a.length()){i->val g=a.getJSONArray(i);require(g.length()==5)
            val x=g.getLong(0);val y=g.getLong(1);require(x>0&&y>x)
            fun n(k:Int)=if(g.isNull(k))null else g.getDouble(k).also{require(it.isFinite()&&it>=0)}
            val input=n(2);val output=n(3);val verified=g.getBoolean(4)
            require(!verified||input!=null&&output!=null)
            CapacityGap(x,y,input,output,verified)
        }.also{require(it.zipWithNext().all{(x,y)->x.end<=y.start})}
    }
    @Synchronized fun load(c:Context,k:String):AdvancedState{
        state.value[k]?.let{return it}
        val s=runCatching{
            val j=JSONObject(prefs(c).getString(k,null)?:"{}")
            val reports=j.optJSONArray("reports")?:JSONArray()
            val bins=j.optJSONObject("bins")?:JSONObject()
            AdvancedState(j.optJSONObject("run")?.let(::parseRun),List(reports.length()){parseRun(reports.getJSONObject(it))},
                bins.keys().asSequence().associate{key->val a=bins.getJSONArray(key);key.toInt() to MeasuredBin(a.getDouble(0),a.getDouble(1),a.getDouble(2),a.getLong(3))},
                dischargeHeld=j.optBoolean("dischargeHeld"),dischargeHeldExact=j.optBoolean("dischargeHeldExact"),dischargeHoldSince=j.optLong("dischargeHoldSince",0L).takeIf{it>0L}).also{
                    require(!it.dischargeHeld||it.run?.charge==false)
                    require(!it.dischargeHeldExact||it.dischargeHeld)
                    require(it.dischargeHeld==(it.dischargeHoldSince!=null))
                }
        }.getOrElse{AdvancedState(error="容量检测数据读取失败，未覆盖原记录")}
        state.value=state.value+(k to s);return s
    }
    private fun save(c:Context,k:String,s:AdvancedState,durable:Boolean=false):Boolean{
        if(s.error!=null)return false
        val j=JSONObject().put("run",s.run?.let(::runJson)?:JSONObject.NULL).put("dischargeHeld",s.dischargeHeld).put("dischargeHeldExact",s.dischargeHeldExact).put("dischargeHoldSince",s.dischargeHoldSince?:JSONObject.NULL)
        j.put("reports",JSONArray().apply{s.reports.forEach{put(runJson(it))}})
        val bins=JSONObject();s.bins.forEach{(i,b)->bins.put(i.toString(),JSONArray().put(b.km).put(b.wh).put(b.seconds).put(b.count))}
        j.put("bins",bins)
        val edit=prefs(c).edit().putString(k,j.toString())
        return if(durable)edit.commit()else {edit.apply();true}
    }
    private fun counterSource(k:String,p:MeasureSample):String?=endpoints[k]?.takeIf{it.sample==p}?.observation?.source?.takeIf{it.matches(Regex("[0-9a-f]{64}"))}
    private fun beginProof(k:String,p:MeasureSample):DetectorRunProof?=endpoints[k]?.takeIf{it.sample==p}?.observation?.let{DetectorEvidence.begin(it.source,it.boot,p)}
    @Synchronized fun start(c:Context,k:String,charge:Boolean,rated:Double):Boolean{
        val s=load(c,k);val p=last[k]?:return false
        if(s.error!=null||s.run!=null||k!=activePack||android.os.SystemClock.elapsedRealtime()-p.at !in 0..3000||
            !rated.isFinite()||rated<=0||!charge&&stationaryInput(p))return false
        val b=p.battery
        val r=CapacityRun(p.wall,p.wall,charge,rated,b.soc,b.soc,b.remaining,b.remaining,b.counters.chargeAh,b.counters.dischargeAh,b.counters.chargeAh,b.counters.dischargeAh,trackingGaps=true,startVoltage=b.voltage,endVoltage=b.voltage,detectorProof=beginProof(k,p),counterSource=counterSource(k,p))
        val n=s.copy(run=r,dischargeHeld=false,dischargeHeldExact=false,dischargeHoldSince=null);if(!save(c,k,n,true))return false;state.value=state.value+(k to n);dischargeBoundary.remove(k);dischargeFallback.remove(k);return true
    }
    /** Exact physical endpoint used by the existing capacity detector. No reconstruction of a prior charge. */
    @Synchronized internal fun checkpoint(c:Context,k:String,wall:Long,rated:Double):CapacityPromptAnchor?{
        val p=last[k]?:return null
        if(activePack!=k||p.wall!=wall||android.os.SystemClock.elapsedRealtime()-p.at !in 0..3000||!rated.isFinite()||rated<=0)return null
        val b=p.battery
        val s=load(c,k);if(s.error!=null)return null
        if(!b.remaining.isFinite()||!b.voltage.isFinite()||b.soc !in 0..100)return null
        val r=CapacityRun(p.wall,p.wall,false,rated,b.soc,b.soc,b.remaining,b.remaining,b.counters.chargeAh,b.counters.dischargeAh,b.counters.chargeAh,b.counters.dischargeAh,
            trackingGaps=true,startVoltage=b.voltage,endVoltage=b.voltage,detectorProof=beginProof(k,p),counterSource=counterSource(k,p))
        return CapacityPromptAnchor(r,s.run?.takeIf{it.charge&&it.end==wall})
    }
    private fun stationaryInput(p:MeasureSample)=!p.riding&&p.speed?.kmh?.let{it>=2}!=true&&p.battery.current<-.1&&p.battery.power< -10
    @Synchronized internal fun dischargeCheckpoint(c:Context,k:String,since:Long):CapacityRun?{
        val live=last[k]?:return null
        if(activePack!=k||!stationaryInput(live))return null
        val state=load(c,k);val run=state.run?:return null
        if(state.dischargeHeld)return run.takeIf{state.dischargeHeldExact&&state.dischargeHoldSince==since&&!it.charge&&it.end<=since}
        return dischargeBoundary[k]?.takeIf{!run.charge&&it.start==run.start&&!it.finished&&it.end<=since&&it.end<=run.end}
    }
    /** The qualified external-charge tracker has confirmed the onset. Freeze the actual
     * pre-charge detector endpoint, not a charging sample. An ignored reminder must not
     * mix a subsequent charge into the pending discharge test. Durable before publishing. */
    @Synchronized internal fun holdDischarge(c:Context,k:String,since:Long,previousAnchor:CapacityRun?=null):CapacityRun?{
        val s=load(c,k);val run=s.run?.takeIf{!it.charge}?:return null
        val anchor=dischargeCheckpoint(c,k,since)?:previousAnchor?.takeIf{!it.charge&&!it.finished&&it.start==run.start&&it.end<=since&&it.end<=run.end}
        if(s.dischargeHeld)return anchor?.takeIf{s.dischargeHeldExact&&s.dischargeHoldSince==since&&it==run}
        val live=last[k]?.takeIf{activePack==k&&stationaryInput(it)}?:return null
        // When the onset falls into an offline gap there is no exact endpoint. Preserve
        // the last observed detector state, but do not offer automatic settlement.
        val held=anchor?:dischargeFallback[k]?.takeIf{it.start==run.start&&it.end<=live.wall}?:run
        val n=s.copy(run=held,dischargeHeld=true,dischargeHeldExact=anchor!=null,dischargeHoldSince=since)
        if(!save(c,k,n,true))return null
        state.value=state.value+(k to n);dischargeBoundary.remove(k);dischargeFallback.remove(k)
        return anchor
    }
    /** Save the actual pre-charge checkpoint and optionally start a distinct charge run
     * at a fresh accepted sample. One durable AdvancedStore commit; never backfill. */
    @Synchronized internal fun confirmDischargeEndpoint(c:Context,k:String,anchor:CapacityRun,startCharge:Boolean,rated:Double):Boolean{
        if(anchor.charge||anchor.finished||anchor.start<=0||anchor.end<anchor.start)return false
        val s=load(c,k);if(s.error!=null)return false
        val finished=anchor.copy(finished=true)
        if(s.reports.any{it==finished}){
            // Retry after the durable detector commit but before the reminder commit.
            return !startCharge||s.run?.let{it.charge&&it.start>=anchor.end}==true
        }
        val run=s.run?.takeIf{!it.charge&&it.start==anchor.start&&it.end>=anchor.end}?:return false
        if(s.dischargeHeld&&(!s.dischargeHeldExact||run!=anchor))return false
        val p=last[k]?.takeIf{activePack==k&&android.os.SystemClock.elapsedRealtime()-it.at in 0..3000&&stationaryInput(it)&&it.wall>=anchor.end}?:return false
        if(!rated.isFinite()||rated<=0||s.reports.any{!it.charge&&it.start==run.start})return false
        val b=p.battery
        if(!b.remaining.isFinite()||!b.voltage.isFinite()||b.soc !in 0..100)return false
        val next=if(startCharge)CapacityRun(p.wall,p.wall,true,rated,b.soc,b.soc,b.remaining,b.remaining,
            b.counters.chargeAh,b.counters.dischargeAh,b.counters.chargeAh,b.counters.dischargeAh,trackingGaps=true,
            startVoltage=b.voltage,endVoltage=b.voltage,detectorProof=beginProof(k,p),counterSource=counterSource(k,p))else null
        val n=s.copy(run=next,reports=listOf(finished)+s.reports,dischargeHeld=false,dischargeHeldExact=false,dischargeHoldSince=null)
        if(!save(c,k,n,true))return false
        state.value=state.value+(k to n);dischargeBoundary.remove(k);dischargeFallback.remove(k)
        return true
    }
    @Synchronized internal fun startChargingPrompt(c:Context,k:String,rated:Double):Boolean{
        val p=last[k]?:return false
        if(p.riding||p.speed?.kmh?.let{it>=2}==true||p.battery.current>=-.1||p.battery.power>=-10)return false
        return start(c,k,true,rated)
    }
    /** Commit a charge result only as actually measured up to this endpoint and optionally start the
     * existing discharge detector at the same endpoint. Never rebase an unrelated active run. */
    @Synchronized internal fun confirmChargeEndpoint(c:Context,k:String,anchor:CapacityPromptAnchor,discharge:Boolean,sameOpenCharge:Boolean):Boolean{
        if(activePack!=null&&activePack!=k)return false
        val s=load(c,k);if(s.error!=null)return false
        val a=anchor.dischargeStart
        if(a.charge||a.start!=a.end||a.finished||a.start<=0)return false
        if(discharge&&s.run?.let{!it.charge&&it.start==a.start}==true)return true // retry after durable commit
        val charge=anchor.chargeRun
        if(!discharge&&charge!=null&&s.reports.any{it.charge&&it.start==charge.start&&it.end==charge.end&&it.finished}&&s.run?.start!=charge.start)return true
        // A persisted anchor is evidence, not proof that charging has not restarted.
        // Revalidate the selected pack's fresh physical sample before creating any new run.
        val live=last[k]?.takeIf{activePack==k&&android.os.SystemClock.elapsedRealtime()-it.at in 0..3000}?:return false
        if(live.wall<a.start)return false
        val moving=live.riding||live.speed?.kmh?.let{it>=2}==true
        if(!moving&&live.battery.current<-.1&&live.battery.power< -10)return false
        if(sameOpenCharge&&!moving&&a.startIn?.let{old->live.battery.counters.chargeAh?.let{it-old>.02}}==true)return false
        val matching=s.run?.let{it.charge&&charge!=null&&charge.start==it.start&&charge.end==a.start}==true
        if(discharge&&s.run!=null&&!matching)return false
        val reports=if(matching&&charge!=null&&s.reports.none{it.start==charge.start&&it.charge})
            listOf(charge.copy(finished=true))+s.reports else s.reports
        val n=s.copy(run=if(discharge)a else if(matching)null else s.run,reports=reports,dischargeHeld=if(discharge||matching)false else s.dischargeHeld,
            dischargeHeldExact=if(discharge||matching)false else s.dischargeHeldExact,
            dischargeHoldSince=if(discharge||matching)null else s.dischargeHoldSince)
        if(n!=s){
            if(!save(c,k,n,true))return false
            state.value=state.value+(k to n)
        }
        // A delayed acceptance has no measured intervals between the recorded anchor and the next
        // sample. Suppress the old integration baseline; the existing detector records this gap.
        if(discharge&&last[k]?.wall!=a.start){last.remove(k);endpoints.remove(k)}
        return true
    }
    /** Match the actual live detector endpoint against the exact engine sample, not just timestamps or SOC. */
    @Synchronized internal fun detectorAnchor(c:Context,source:String,s:EngineSample,rated:Double,runStart:Long?=null):DetectorAnchor?{
        if(activePack!=source)return null
        val endpoint=endpoints[source]?:return null
        val p=last[source]?:return null
        val b=p.battery
        if(endpoint.sample!=p||endpoint.observation.source!=source||endpoint.observation.boot!=s.bootCount||
            p.at!=s.at||p.wall!=s.wall||b.current!=s.current||b.voltage!=s.voltage||b.remaining!=s.remaining||
            b.soc!=s.soc||b.counters.chargeAh!=s.inAh||b.counters.dischargeAh!=s.outAh||(b.hasProtection||!b.protectionKnown)!=s.protection)return null
        val all=load(c,source);if(all.error!=null||all.dischargeHeld)return null
        // At full anchor only a running detector is eligible. At lower, an exact same-run report is also eligible.
        val candidates=listOfNotNull(all.run)+(if(runStart!=null)all.reports.filter{it.finished&&it.start==runStart&&it.end==s.wall}else emptyList())
        return candidates.filter{runStart==null||it.start==runStart}.mapNotNull{DetectorEvidence.anchor(it,s,source,rated)}.distinct().singleOrNull()
    }
    @Synchronized fun finish(c:Context,k:String){
        val s=load(c,k);val r=s.run?:return
        val fresh=activePack==k&&last[k]?.let{android.os.SystemClock.elapsedRealtime()-it.at in 0..3000}==true
        val finished=if(s.dischargeHeld)r.copy(finished=true,endUnconfirmed=r.endUnconfirmed||!s.dischargeHeldExact) else r.finishAt(System.currentTimeMillis(),fresh)
        val n=s.copy(run=null,reports=(listOf(finished)+s.reports),dischargeHeld=false,dischargeHeldExact=false,dischargeHoldSince=null)
        // The stop/settle action should be durable before the UI can start another run.
        if(!save(c,k,n,true))return
        state.value=state.value+(k to n);dischargeBoundary.remove(k);dischargeFallback.remove(k)
    }
    @Synchronized fun pause(c:Context){
        activePack?.let{k->state.value[k]?.let{save(c,k,it)};last.remove(k);dischargeBoundary.remove(k);dischargeFallback.remove(k)};activePack=null
    }
    @Synchronized internal fun invalidateInterval(c:Context,k:String){pause(c);endpoints.remove(k)}
    @Synchronized internal fun invalidateAllIntervals(c:Context){pause(c);endpoints.clear()}
    @Synchronized internal fun sample(c:Context,k:String,p:MeasureSample,observation:ChargeCounterObservation?=null){
        if(activePack!=k){pause(c);activePack=k}
        val s=load(c,k);if(s.error!=null)return
        val old=last[k];if(old!=null&&p.at==old.at)return
        val prior=endpoints[k]
        val sourceChanged=prior!=null&&observation!=null&&prior.observation.source!=observation.source
        val priorBoot=prior?.observation?.boot;val currentBoot=observation?.boot
        val changedBoot=priorBoot!=null&&currentBoot!=null&&priorBoot!=currentBoot
        last[k]=p
        if(observation==null)endpoints.remove(k)else endpoints[k]=Endpoint(p,observation)
        val missingIdentityBoundary=old!=null&&((prior==null)!=(observation==null))
        val m=if(sourceChanged||changedBoot||missingIdentityBoundary)null else AdvancedMeasure.between(old,p)
        var r=s.run
        if(s.dischargeHeld||r==null||r.charge||!stationaryInput(p))dischargeFallback.remove(k)
        else if(old==null||!stationaryInput(old))dischargeFallback[k]=r
        if(s.dischargeHeld||sourceChanged||changedBoot||r==null||r.charge||!stationaryInput(p))dischargeBoundary.remove(k)
        else if(old!=null&&!stationaryInput(old)&&m!=null&&old.wall==r.end&&p.wall>old.wall){
            // No interpolation or counter reconstruction at the direction reversal.
            // If the onset was missed, keep the existing run and require manual review.
            dischargeBoundary[k]=r
        }
        if(r!=null&&!s.dischargeHeld&&p.wall>=r.end){
            val sourceVerified=r.counterSource!=null&&r.counterSource==observation?.source&&!sourceChanged
            val verified=sourceVerified&&prior!=null&&observation!=null&&prior.sample.wall==r.end&&
                prior.sample.battery.counters.chargeAh==r.endIn&&prior.sample.battery.counters.dischargeAh==r.endOut&&
                prior.observation.source.isNotBlank()&&prior.observation.source==observation.source&&
                prior.observation.qualified&&observation.qualified&&EngineGapClock.proven(prior.sample.wall,prior.sample.at,prior.observation.boot,
                    p.wall,p.at,observation.boot,true)
            val proof=DetectorEvidence.advance(r,old,p,m,observation?.source,observation?.boot)
            // Original snapshots remain available, but counter differences spanning an
            // unknown or changed acquisition identity are not detector measurements.
            val advanced=r.advance(p,m,verified,sourceVerified)
            r=advanced.copy(detectorProof=proof,validCounters=advanced.validCounters&&sourceVerified)
        }
        var bins=s.bins
        val i=AdvancedMeasure.bin(old,p)
        if(m!=null&&i!=null&&old!=null){
            val previous=bins[i]?:MeasuredBin()
            val km=(old.speed!!.kmh+p.speed!!.kmh)/2*m.seconds/3600
            bins=bins+(i to previous.copy(km=previous.km+km,wh=previous.wh+m.outWh-m.inWh,seconds=previous.seconds+m.seconds,count=previous.count+1))
        }
        val n=s.copy(run=r,bins=bins)
        if(n!=s){state.value=state.value+(k to n)
            if(r!=null||p.at-(persisted[k]?:0)>=5000){save(c,k,n);persisted[k]=p.at}
        }
    }
}
