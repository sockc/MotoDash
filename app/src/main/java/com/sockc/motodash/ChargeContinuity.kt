package com.sockc.motodash

/** Read-only projection. Raw session IDs and measured quantities remain unchanged in SQLite.
 * Only observed link loss followed by positive charge-counter progress, no meaningful
 * discharge, no intervening ride, and a short gap is a candidate. Plug state is unobserved.
 */
object ChargeContinuity {
    const val GAP_MS=30*60*1000L
    fun canJoin(a:SessionRecord,b:SessionRecord):Boolean{
        if(a.kind!=SessionKind.CHARGE||b.kind!=SessionKind.CHARGE||!a.gapEnd||a.pack!=b.pack||
            b.start-a.end !in 0..GAP_MS||b.startSoc<a.endSoc||a.endSoc>=100)return false
        val ci=a.endIn?:return false;val ni=b.startIn?:return false
        val co=a.endOut?:return false;val no=b.startOut?:return false
        if(b.endIn==null||b.endOut==null||a.startIn==null||a.startOut==null)return false
        return ni-ci>0.001&&no-co in 0.0..0.02&&ni-ci<=100.0
    }
    fun group(rows:List<SessionRecord>):List<SessionRecord>{
        val out=mutableListOf<SessionRecord>()
        rows.distinctBy{it.id}.sortedBy{it.start}.forEach{b->
            val a=out.lastOrNull()
            if(a!=null&&canJoin(a,b)){
                out[out.lastIndex]=a.copy(end=b.end,seconds=a.seconds+b.seconds,dischargeWh=a.dischargeWh+b.dischargeWh,
                    chargeWh=a.chargeWh+b.chargeWh,chargeAh=a.chargeAh+b.chargeAh,dischargeAh=if(a.dischargeAh!=null&&b.dischargeAh!=null)a.dischargeAh+b.dischargeAh else null,
                    endSoc=b.endSoc,maxDelta=maxOf(a.maxDelta,b.maxDelta),maxTemp=maxOf(a.maxTemp,b.maxTemp),
                    gpsMissing=a.gpsMissing||b.gpsMissing,endIn=b.endIn,endOut=b.endOut,gapEnd=b.gapEnd,
                    evidence=if(a.evidence!=null&&b.evidence!=null)a.evidence.merge(b.evidence)else null,segments=(a.segments.ifEmpty{listOf(a.id)}+b.segments.ifEmpty{listOf(b.id)}))
            }else out+=b
        }
        return out.asReversed()
    }
    fun counterGap(r:SessionRecord):Double?=if(r.segments.size<2)null else AdvancedMeasure.delta(r.startIn,r.endIn)?.minus(r.chargeAh)
}
