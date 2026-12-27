package com.sockc.motodash

import kotlin.math.floor
import kotlin.math.abs

internal data class CellCondition(val socBand:Int,val temperature:Int,val currentBand:Int){
    val label get()="${temperature}–${temperature+5}°C · "+when(currentBand){
        0->"|I| ≤2 A"
        else->{val n=abs(currentBand);val low=2+(n-1)*10;val high=low+10
            (if(currentBand>0)"放电 "else "充入 ")+"${low}–${high} A"}
    }
}
internal data class ComparedCells(val condition:CellCondition,val samples:Int,val meanOffsets:List<Double>,val meanDelta:Double)
/** Actual timestamped telemetry only; independent of legacy snapshots with no temperature. */
internal class ComparableCells(private val count:Int,private val band:Int){
    private class Stats(val offsets:DoubleArray,var count:Int=0,var delta:Double=0.0,var last:Long=-60000)
    private val groups=mutableMapOf<CellCondition,Stats>()
    fun accept(p:BatteryLogPoint){
        if(p.soc !in 0..100||(p.soc/20).coerceAtMost(4)!=band||p.temp !in -40..100||!p.current.isFinite()||abs(p.current)>3276.8)return
        val cells=p.cells.split(",").map{it.toIntOrNull()?:return}
        if(count !in 2..32||cells.size!=count||cells.any{it !in 500..5000})return
        val n=if(abs(p.current)<=2)0 else (1+floor((abs(p.current)-2)/10).toInt())*(if(p.current>0)1 else -1)
        val key=CellCondition(band,Math.floorDiv(p.temp,5)*5,n)
        val stat=groups.getOrPut(key){Stats(DoubleArray(count))}
        if(p.at-stat.last<60000)return
        stat.last=p.at;stat.count++
        val mean=cells.average()
        cells.forEachIndexed{i,v->stat.offsets[i]+=v-mean}
        stat.delta+=cells.maxOrNull()!!-cells.minOrNull()!!
    }
    fun result()=groups.map{(k,v)->ComparedCells(k,v.count,v.offsets.map{it/v.count},v.delta/v.count)}.sortedByDescending{it.samples}
}
