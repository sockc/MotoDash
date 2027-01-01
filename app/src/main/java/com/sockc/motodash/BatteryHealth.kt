package com.sockc.motodash

import kotlin.math.abs
data class BmsCounters(val soh:Int?=null,val cycleAh:Double?=null,val dischargeAh:Double?=null,val chargeAh:Double?=null,val dischargeSeconds:Long?=null,val chargeSeconds:Long?=null,val lastChargeSeconds:Long?=null,val chargeRemainingMinutes:Int?=null)
data class CellSnapshot(val at:Long,val soc:Int,val current:Double,val cells:List<Int>){
    val band get()=(soc.coerceIn(0,100)/20).coerceAtMost(4)
    val delta get()=(cells.maxOrNull()?:0)-(cells.minOrNull()?:0)
}
data class CellRank(val index:Int,val lowCount:Int,val highCount:Int,val meanOffset:Double,val maxBelowMean:Double)
data class CellWindowResult(val rows:List<CellSnapshot>,val truncated:Boolean)
data class CellAnalysis(val samples:Int,val maxDelta:Int,val ranks:List<CellRank>,val meanDelta:Double?=null,val p95Delta:Int?=null)
object BatteryHealth{
    const val PERIOD_MS=60000L
    const val WINDOW_MS=7*86400000L
    fun snapshot(at:Long,b:Battery):CellSnapshot? =
        if(abs(b.current)<=2.0&&b.cells.size in 2..32&&b.cells.all{it in 500..5000})
            CellSnapshot(at,b.soc,b.current,b.cells.toList()) else null
    fun analyze(rows:List<CellSnapshot>,count:Int,band:Int):CellAnalysis{
        val valid=rows.filter{it.cells.size==count&&count in 2..32&&it.band==band&&abs(it.current)<=2.0&&it.cells.all{v->v in 500..5000}}
        if(valid.isEmpty())return CellAnalysis(0,0,emptyList())
        val ranks=List(count){i->
            var low=0;var high=0;var sum=0.0;var below=0.0
            valid.forEach{s->
                val mean=s.cells.average();val offset=s.cells[i]-mean
                sum+=offset;below=maxOf(below,-offset)
                if(s.delta>=5){
                    if(s.cells[i]==s.cells.minOrNull())low++
                    if(s.cells[i]==s.cells.maxOrNull())high++
                }
            }
            CellRank(i+1,low,high,sum/valid.size,below)
        }.sortedWith(compareByDescending<CellRank>{it.lowCount}.thenBy{it.meanOffset}.thenBy{it.index})
        val deltas=valid.map{it.delta}.sorted()
        return CellAnalysis(valid.size,deltas.last(),ranks,deltas.average(),deltas[(kotlin.math.ceil(deltas.size*0.95).toInt()-1).coerceAtLeast(0)])
    }
}
object AntArchiveCodec{
    fun encode(values:List<AntLogValue>)=values.joinToString(";"){"${it.code}:${it.raw}"}
    fun decode(text:String):List<AntLogValue> = if(text.isEmpty())emptyList() else text.split(";").map{v->
        val parts=v.split(":");require(parts.size==2);AntLogValue(parts[0].toInt(),parts[1].toInt())
    }
    // Reused log indices are retained if runtime, event or snapshot content changes.
    fun key(log:AntLog)="${log.index}|${log.event}|${log.runtimeSeconds}|${encode(log.values)}"
}
