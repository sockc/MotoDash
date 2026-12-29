package com.sockc.motodash

import kotlin.math.abs

/** Logical groups are projections only. All underlying SQLite IDs and curves survive. */
data class ChargeLink(val previousId:String,val join:Boolean){
    fun encode()=previousId+"|"+if(join)"1" else "0"
    companion object{
        fun decode(s:String):ChargeLink{
            val p=s.split("|");require(p.size==2&&ChargeBills.validKey(p[0])&&p[1] in listOf("0","1"))
            return ChargeLink(p[0],p[1]=="1")
        }
    }
}
data class ChargeBreakdown(val measuredSeconds:Double,val wallSeconds:Double,val missingSeconds:Double,
    val gapCount:Int,val counterGapAh:Double?,val bmsChargeSeconds:Long?,val gapChargeSeconds:Long?,
    val persistedPauseSeconds:Double?=null,val persistedOfflineSeconds:Double?=null,
    val recoveredAh:Double?=null,val referenceAh:Double?=null,val unknownGaps:Int=0,val inferred:Boolean=false,val phase:ChargePhase?=null)
object ChargeContinuity {
    const val GAP_MS=6*60*60*1000L
    const val MANUAL_GAP_MS=24*60*60*1000L
    fun adjacent(a:SessionRecord,b:SessionRecord)=a.kind==SessionKind.CHARGE&&b.kind==SessionKind.CHARGE&&a.pack==b.pack&&
        b.start-a.end in 0..MANUAL_GAP_MS
    private fun progress(a:Double?,b:Double?)=if(a!=null&&b!=null&&a.isFinite()&&b.isFinite()&&b>=a)b-a else null
    fun gapAh(a:SessionRecord,b:SessionRecord):Double?{
        val gap=b.start-a.end
        val inAh=progress(a.endIn,b.startIn)?:return null
        val outAh=progress(a.endOut,b.startOut)?:return null
        if(gap<0||outAh>0.02||inAh>gap/3600000.0*200+0.02)return null
        return inAh
    }
    fun gapTime(a:SessionRecord,b:SessionRecord):Long?{
        val x=a.evidence?.lastChargeSeconds?:return null
        val y=b.evidence?.firstChargeSeconds?:return null
        return (y-x).takeIf{it>=0&&it<=(b.start-a.end)/1000+5}
    }
    fun canJoin(a:SessionRecord,b:SessionRecord):Boolean{
        if(a.evidence?.chargeProof!=null||b.evidence?.chargeProof!=null)return false
        if(!adjacent(a,b)||!a.gapEnd||b.start-a.end>GAP_MS||b.startSoc<a.endSoc-1||a.endSoc>=100)return false
        if(progress(a.startIn,a.endIn)==null||progress(b.startIn,b.endIn)==null||
            progress(a.startOut,a.endOut)==null||progress(b.startOut,b.endOut)==null)return false
        val gap=gapAh(a,b)?:return false
        // New time counters, when available, must not contradict continuity.
        if(a.evidence?.lastChargeSeconds!=null&&b.evidence?.firstChargeSeconds!=null&&gapTime(a,b)==null)return false
        return gap>0.001
    }
    fun rawIds(r:SessionRecord)=r.segments.ifEmpty{listOf(r.id)}
    fun group(rows:List<SessionRecord>,links:Map<String,ChargeLink> = emptyMap(),billed:Set<String> = emptySet(),joinAllowed:(SessionRecord,SessionRecord)->Boolean={_,_->true}):List<SessionRecord>{
        val out=mutableListOf<SessionRecord>()
        // A different pack must not interrupt this pack's continuity. A ride in the same pack must.
        rows.distinctBy{it.id}.groupBy{it.pack}.values.forEach{rs->
            var previous:SessionRecord?=null
            val per=mutableListOf<SessionRecord>()
            rs.sortedWith(compareBy<SessionRecord>{it.start}.thenBy{it.end}.thenBy{it.id}).forEach{b->
                val a=previous
                val decision=links[b.id]?.takeIf{it.previousId==a?.id}
                val join=a!=null&&b.id !in billed&&adjacent(a,b)&&joinAllowed(a,b)&&rs.none{it.kind==SessionKind.RIDE&&it.start<b.start&&it.end>a.end}&&when(decision?.join){true->true;false->false;null->canJoin(a,b)}
                if(join){
                    val p=per.last()
                    per[per.lastIndex]=p.copy(end=b.end,seconds=p.seconds+b.seconds,dischargeWh=p.dischargeWh+b.dischargeWh,
                        chargeWh=p.chargeWh+b.chargeWh,chargeAh=p.chargeAh+b.chargeAh,dischargeAh=if(p.dischargeAh!=null&&b.dischargeAh!=null)p.dischargeAh+b.dischargeAh else null,
                        endSoc=b.endSoc,maxDelta=maxOf(p.maxDelta,b.maxDelta),maxTemp=maxOf(p.maxTemp,b.maxTemp),
                        gpsMissing=p.gpsMissing||b.gpsMissing,endIn=b.endIn,endOut=b.endOut,gapEnd=b.gapEnd,
                        evidence=if(p.evidence!=null&&b.evidence!=null)p.evidence.merge(b.evidence)else null,segments=rawIds(p)+rawIds(b))
                }else per+=b
                previous=b
            }
            out+=per
        }
        return out.sortedByDescending{it.start}
    }
    fun breakdown(r:SessionRecord,raw:List<SessionRecord>):ChargeBreakdown{
        val byId=raw.associateBy{it.id}
        val parts=rawIds(r).mapNotNull{byId[it]}
        val gaps=parts.zipWithNext()
        val ah=gaps.mapNotNull{(a,b)->gapAh(a,b)}.sum().takeIf{gaps.isNotEmpty()&&gaps.all{(a,b)->gapAh(a,b)!=null}}
        val time=gaps.mapNotNull{(a,b)->gapTime(a,b)}.sum().takeIf{gaps.isNotEmpty()&&gaps.all{(a,b)->gapTime(a,b)!=null}}
        val wall=((r.end-r.start)/1000.0).coerceAtLeast(0.0)
        val actual=parts.mapNotNull{p->val a=p.evidence?.firstChargeSeconds;val b=p.evidence?.lastChargeSeconds
            if(a!=null&&b!=null&&(b-a) in 0..((p.end-p.start)/1000+5))b-a else null}
        val proofs=parts.mapNotNull{it.evidence?.chargeProof}
        val allNew=parts.isNotEmpty()&&proofs.size==parts.size
        return ChargeBreakdown(r.seconds,wall,(wall-r.seconds).coerceAtLeast(0.0),gaps.size+proofs.sumOf{it.gaps},ah,
            if(parts.isNotEmpty()&&actual.size==parts.size&&(gaps.isEmpty()||time!=null))actual.sum()+(time?:0) else null,
            if(proofs.isNotEmpty())proofs.sumOf{it.gapChargeSeconds}+(time?:0) else time,
            proofs.takeIf{allNew}?.sumOf{it.pausedSeconds},proofs.takeIf{allNew}?.sumOf{it.offlineSeconds},
            proofs.takeIf{it.isNotEmpty()}?.sumOf{it.recoveredAh},proofs.takeIf{it.isNotEmpty()}?.sumOf{it.referenceAh},
            proofs.sumOf{it.unknownGaps},proofs.any{it.inferred},proofs.lastOrNull()?.phase)
    }
    fun counterGap(r:SessionRecord):Double?=if(r.segments.size<2)null else AdvancedMeasure.delta(r.startIn,r.endIn)?.minus(r.chargeAh)
}
/** Pause evidence is deliberately bounded to actually observed adjacent near-idle samples. */
class ChargePauseEvidence(private val gaps:List<Pair<Long,Long>>){
    private var last:BatteryLogPoint?=null
    private var paused=0.0
    private var known=0.0
    private fun same(a:Double?,b:Double?)=a!=null&&b!=null&&a.isFinite()&&b.isFinite()&&abs(a-b)<=0.001000001
    fun accept(p:BatteryLogPoint){
        val a=last
        if(a!=null&&a.at==p.at){if(p.event=="连接/恢复")last=null;return}
        last=p
        if(a==null||p.event=="连接/恢复"||p.at-a.at !in 1..45000L||gaps.none{(s,e)->a.at>=s&&p.at<=e})return
        val seconds=(p.at-a.at)/1000.0
        known+=seconds
        if(abs(a.current)<=0.2&&abs(p.current)<=0.2&&abs(a.power.toLong())<=20&&abs(p.power.toLong())<=20&&
            same(a.cumIn,p.cumIn)&&same(a.cumOut,p.cumOut))paused+=seconds
    }
    fun result()=PauseResult(paused,known)
}
data class PauseResult(val pauseSeconds:Double,val observedGapSeconds:Double)
