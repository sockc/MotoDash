package com.sockc.motodash

/** A user confirmation is distinct from an inferred BMS charge segment. */
data class ChargeBill(val gridKwh:Double?,val paid:Double?,val rate:Double?){
    init {require(gridKwh==null||gridKwh.isFinite()&&gridKwh>0&&gridKwh<=10000)
        require(paid==null||paid.isFinite()&&paid in 0.0..1000000.0)
        require(rate==null||rate.isFinite()&&rate in 0.0..10000.0)}
    val estimatedFee get()=if(paid==null&&gridKwh!=null&&rate!=null)gridKwh*rate else null
    fun encode()=listOf(gridKwh,paid,rate).joinToString("|"){it?.toString()?:""}
    companion object{
        fun decode(s:String):ChargeBill{require(s.length<=128);val p=s.split("|");require(p.size==3);fun value(i:Int)=p[i].takeIf{it.isNotEmpty()}?.toDouble()
            return ChargeBill(value(0),value(1),value(2))}
    }
}
data class ChargeCycle(val endingId:String,val previousEnd:Long,val end:Long,val km:Double,val netAh:Double?,val netWh:Double,val rideCount:Int,val unconfirmed:Boolean,val actualCostPer100:Double?)
object ChargeAccounting{
    fun efficiency(r:SessionRecord,b:ChargeBill):Double?{
        val grid=b.gridKwh?:return null
        val wall=(r.end-r.start)/1000.0
        if(r.kind!=SessionKind.CHARGE||wall<=0||r.seconds/wall<0.8||r.gpsMissing||r.gapEnd||r.segments.size>1)return null
        val net=(r.chargeWh-r.dischargeWh)/1000
        return (net/grid*100).takeIf{it in 0.0..100.0}
    }
    fun cycles(rows:List<SessionRecord>,bills:Map<String,ChargeBill>):List<ChargeCycle>{
        val out=mutableListOf<ChargeCycle>()
        rows.groupBy{it.pack}.values.forEach{rs->
            val ordered=rs.sortedBy{it.start}
            val confirmed=ordered.filter{it.kind==SessionKind.CHARGE&&it.id in bills}
            confirmed.zipWithNext().forEach{(a,b)->
                if(b.start<a.end)return@forEach
                val between=ordered.filter{it.id!=a.id&&it.id!=b.id&&it.start<b.start&&it.end>a.end}
                val rides=between.filter{it.kind==SessionKind.RIDE&&it.start>=a.end&&it.end<=b.start}
                val unknown=between.any{it.kind==SessionKind.CHARGE||it !in rides}
                val km=rides.sumOf{it.km};val wh=rides.sumOf{it.netWh}
                val net=rides.mapNotNull{it.netAh}.takeIf{it.size==rides.size&&it.isNotEmpty()}?.sum()
                // A fill-to-fill comparison only with similar final SOC, no other recorded charging,
                // all rides high-confidence, and actual paid fee. Not proof against off-device charging.
                val cost=bills[b.id]?.paid?.takeIf{km>0&&rides.isNotEmpty()&&!unknown&&rides.all{it.usable}&&kotlin.math.abs(a.endSoc-b.endSoc)<=2}
                    ?.let{it*100/km}
                out+=ChargeCycle(b.id,a.end,b.end,km,net,wh,rides.size,unknown,cost)
            }
        }
        return out.sortedByDescending{it.end}
    }
}
