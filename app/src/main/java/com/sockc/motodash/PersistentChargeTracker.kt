package com.sockc.motodash

import java.util.UUID
import kotlin.math.abs

enum class ChargePhase { CHARGING, PAUSED, COMPLETE, REVIEW }
data class ChargeProof(
    val phase:ChargePhase=ChargePhase.CHARGING,val pausedSeconds:Double=0.0,val offlineSeconds:Double=0.0,
    val gaps:Int=0,val recoveredAh:Double=0.0,val referenceAh:Double=0.0,val gapChargeSeconds:Long=0,
    val unknownGaps:Int=0,val inferred:Boolean=false
){
    val open get()=phase==ChargePhase.CHARGING||phase==ChargePhase.PAUSED
}
/** Qualification is sampled with the actual physical endpoint, not read later from an
 * unrelated engine checkpoint. Source is the bound acquisition scope (legacy device key
 * when asset capture is dormant); it is never persisted or inferred from a name/RSSI. */
internal data class ChargeCounterObservation(val source:String,val boot:Long?,val qualified:Boolean)
internal data class ChargeUpdate(val record:SessionRecord,val point:SessionPoint?)
/** Separate from the ride tracker. SQLite summary and optional actual sample are written atomically.
 * Rehydrated records never reuse the old sample as an integration baseline. */
internal class PersistentChargeTracker(private val ids:()->String={UUID.randomUUID().toString()}){
    private var record:SessionRecord?=null
    private var previous:SessionSample?=null
    private var lastSaved=0L
    private var persisted=false
    private data class Endpoint(val session:String,val sample:SessionSample,val observation:ChargeCounterObservation)
    private var endpoint:Endpoint?=null
    private fun remember(s:SessionSample,observation:ChargeCounterObservation?){
        endpoint=record?.let{r->observation?.let{Endpoint(r.id,s,it)}}
    }
    /** A conflicting physical interval has no qualified endpoint even if the session stays open. */
    fun invalidateInterval():ChargeUpdate?=detach().also{endpoint=null}
    internal val captureRecord get()=record // Includes the unqualified initial interval for asset switch protection.
    val active get()=record?.takeIf{it.qualified&&previous!=null&&it.evidence?.chargeProof?.phase==ChargePhase.CHARGING}
    val present get()=record?.takeIf{it.qualified&&previous!=null&&it.evidence?.chargeProof?.open==true}
    fun restore(r:SessionRecord?){
        // Only a previously qualified, explicitly open saved charge is a
        // resumable session. An unqualified/imported or finalized history
        // record cannot become a live charge after a process restart.
        record=r?.takeIf{it.kind==SessionKind.CHARGE&&it.qualified&&it.seconds.isFinite()&&
            it.id.isNotBlank()&&it.pack.isNotBlank()&&it.start>0L&&it.end>it.start&&it.evidence?.chargeProof?.open==true}
        previous=null;endpoint=null;persisted=record!=null;lastSaved=record?.end?:0
    }
    fun detach():ChargeUpdate?{
        val r=record;val p=previous;previous=null
        return r?.takeIf{it.qualified&&p!=null}?.let{persisted=true;ChargeUpdate(it,p?.let{point(r,it)})}
    }
    private fun point(r:SessionRecord,s:SessionSample)=SessionPoint(r.id,((s.wall-r.start)/1000).coerceAtLeast(0),s.delta,s.temperature,s.wall,s.voltage,s.current,s.power,s.speed,s.soc,s.remaining)
    private fun strong(s:SessionSample)=s.power< -100&&s.current< -1
    private fun charging(s:SessionSample)=s.power< -10&&s.current< -.1
    private fun idle(s:SessionSample)=abs(s.current)<=.2&&abs(s.power)<=20
    private fun start(s:SessionSample,observation:ChargeCounterObservation?){
        record=SessionRecord(ids(),s.pack,SessionKind.CHARGE,s.wall,s.wall,startSoc=s.soc,maxDelta=s.delta,maxTemp=s.temperature,
            dischargeAh=0.0,startIn=s.cumIn,endIn=s.cumIn,startOut=s.cumOut,endOut=s.cumOut,gapEnd=true,
            evidence=SessionEvidence.start(s.copy(fix=null)).copy(chargeProof=ChargeProof(),centeredBins=false))
        previous=s;lastSaved=0L;persisted=false;remember(s,observation)
    }
    private fun close(phase:ChargePhase):ChargeUpdate?{
        val r=record;val p=previous;record=null;previous=null;endpoint=null
        return r?.takeIf{it.qualified||persisted}?.let{
            val closed=it.copy(gapEnd=phase==ChargePhase.REVIEW,evidence=it.evidence?.let{e->e.copy(chargeProof=e.chargeProof?.copy(phase=phase))})
            ChargeUpdate(closed,p?.let{sample->point(closed,sample)})
        }
    }
    fun step(s:SessionSample?,riding:Boolean,verifiedCounters:Boolean,billed:Set<String> = emptySet(),observation:ChargeCounterObservation?=null):List<ChargeUpdate>{
        if(s==null)return listOfNotNull(detach())
        val out=mutableListOf<ChargeUpdate>()
        if(!s.power.isFinite()||!s.current.isFinite()||s.wall<=0)return out
        var r=record
        // Explicit external-charge confirmation freezes its existing ID and order.
        if(r!=null&&(r.id in billed||r.pack!=s.pack)){close(ChargePhase.COMPLETE)?.let(out::add);r=null}
        val moving=riding||s.speed?.let{it>=2}==true
        if(moving||s.current>1&&s.power>100){
            close(if(r!=null&&(previous==null||s.wall-r.end>2500))ChargePhase.REVIEW else ChargePhase.COMPLETE)?.let(out::add);return out
        }
        if(r==null){
            if(strong(s))start(s,observation)
            return out
        }
        val p=previous
        if(p!=null&&s.elapsed==p.elapsed)return out
        val dt=s.elapsed-(p?.elapsed?:s.elapsed)
        val wall=s.wall-r.end
        val prior=endpoint
        val sourceChanged=prior!=null&&observation!=null&&prior.observation.source!=observation.source
        val priorBoot=prior?.observation?.boot;val currentBoot=observation?.boot
        val changedBoot=priorBoot!=null&&currentBoot!=null&&priorBoot!=currentBoot
        val adjacent=p!=null&&dt in 1..2500&&wall>0&&abs(wall-dt)<=2000&&!sourceChanged&&!changedBoot
        if(adjacent&&p!=null&&(listOf(p.cumIn to s.cumIn,p.cumOut to s.cumOut).any{(a,b)->a!=null&&b!=null&&b<a}||
            p.chargeCounterSeconds?.let{a->s.chargeCounterSeconds?.let{it<a}}==true)){
            close(ChargePhase.REVIEW)?.let(out::add)
            if(strong(s))start(s,observation)
            return out
        }
        var proof=checkNotNull(r.evidence?.chargeProof)
        var measured=Measure()
        if(!adjacent){
            val delta=CounterReconciliation.between(r.end,s.wall,r.endIn,r.endOut,s.cumIn,s.cumOut)
            val a=r.evidence?.lastChargeSeconds;val b=s.chargeCounterSeconds
            val counterTime=if(a!=null&&b!=null&&(b-a) in 0..(wall.coerceAtLeast(0)/1000+5))b-a else null
            // A short missing interval with a counter-less read-only board
            // can retain the qualified logical charge as INFERRED, not as
            // recovered energy. A long gap with a valid positive charge-time
            // witness may retain the old qualified session as inferred only;
            // without that witness require review, never a forced merge.
            val noCounters=listOf(r.endIn,r.endOut,s.cumIn,s.cumOut).all{it==null}
            val shortUnsupported=noCounters&&wall in 1..120000L&&proof.open&&
                (charging(s)||idle(s))&&!sourceChanged&&!changedBoot
            val longWithoutChargeWitness=wall>ChargeContinuity.GAP_MS&&
                (delta==null||delta.input<=.001000001||counterTime==null||counterTime<=0L)
            if(sourceChanged||wall<=0||longWithoutChargeWitness||
                delta==null&&!shortUnsupported||delta?.output?.let{it>.02}==true||a!=null&&b!=null&&counterTime==null){
                close(ChargePhase.REVIEW)?.let(out::add)
                if(strong(s))start(s,observation)
                return out
            }
            // The saved session wall/counters must be EXACTLY the live physical endpoint.
            // A restored record has no in-process endpoint and remains reference-only;
            // an old engine qualification flag alone cannot reclassify a reboot/clock change.
            // Before the gap, the session's cumulative input must already
            // cover the online integral and all prior reported gap evidence.
            // Otherwise a delayed publication can pay that old online debt
            // on reconnect: preserve it as reference instead of counting twice.
            val beforeCounter=AdvancedMeasure.delta(r.startIn,r.endIn)
            val settledBefore=beforeCounter!=null&&beforeCounter+.001000001>=r.chargeAh+proof.recoveredAh+proof.referenceAh
            val verifiedGap=delta!=null&&settledBefore&&verifiedCounters&&prior!=null&&observation!=null&&prior.session==r.id&&
                prior.sample.pack==r.pack&&prior.sample.wall==r.end&&prior.sample.cumIn==r.endIn&&prior.sample.cumOut==r.endOut&&
                prior.observation.source.isNotBlank()&&prior.observation.source==observation.source&&
                prior.observation.qualified&&observation.qualified&&counterTime!=null&&
                (delta.input<=.001000001||counterTime>0L&&charging(prior.sample)&&charging(s))&&
                EngineGapClock.proven(prior.sample.wall,prior.sample.elapsed,prior.observation.boot,s.wall,s.elapsed,observation.boot,true)
            proof=proof.copy(offlineSeconds=proof.offlineSeconds+wall/1000.0,gaps=proof.gaps+1,
                recoveredAh=proof.recoveredAh+if(verifiedGap)delta!!.input else 0.0,
                referenceAh=proof.referenceAh+(if(verifiedGap)0.0 else (delta?.input?:0.0)),
                gapChargeSeconds=proof.gapChargeSeconds+(counterTime?:0),
                unknownGaps=proof.unknownGaps+if(!verifiedGap||counterTime==null)1 else 0,inferred=true)
        }else if(p!=null){
            val hours=dt/3600000.0
            if(charging(p)&&charging(s)){
                measured=Measure((p.current.coerceAtLeast(0.0)+s.current.coerceAtLeast(0.0))/2*hours,
                    ((-p.current).coerceAtLeast(0.0)+(-s.current).coerceAtLeast(0.0))/2*hours,
                    (p.power.coerceAtLeast(0.0)+s.power.coerceAtLeast(0.0))/2*hours,
                    ((-p.power).coerceAtLeast(0.0)+(-s.power).coerceAtLeast(0.0))/2*hours,dt/1000.0)
            }else if(idle(p)&&idle(s))proof=proof.copy(pausedSeconds=proof.pausedSeconds+dt/1000.0)
        }
        val oldPhase=proof.phase
        proof=proof.copy(phase=if(charging(s))ChargePhase.CHARGING else ChargePhase.PAUSED,inferred=proof.inferred||oldPhase==ChargePhase.PAUSED&&charging(s))
        val evidence=r.evidence!!.sample(s.copy(fix=null),p,0.0,0.0,!adjacent).copy(chargeProof=proof)
        val updated=r.copy(end=s.wall,seconds=r.seconds+measured.seconds,chargeAh=r.chargeAh+measured.inAh,chargeWh=r.chargeWh+measured.inWh,
            dischargeAh=(r.dischargeAh?:0.0)+measured.outAh,dischargeWh=r.dischargeWh+measured.outWh,endSoc=s.soc,endIn=s.cumIn,endOut=s.cumOut,
            maxDelta=maxOf(r.maxDelta,s.delta),maxTemp=maxOf(r.maxTemp,s.temperature),evidence=evidence)
        record=updated;previous=s;remember(s,observation)
        if(updated.qualified&&(!persisted||s.wall-lastSaved>=15000||!adjacent||oldPhase!=proof.phase)){
            persisted=true;lastSaved=s.wall;out+=ChargeUpdate(updated,point(updated,s))
        }
        return out
    }
}
