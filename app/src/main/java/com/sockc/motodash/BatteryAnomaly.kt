package com.sockc.motodash

import kotlin.math.abs

/** Read-only projection. A jump is an observed BMS value change, never a charge transaction. */
internal data class BatteryJump(val before:BatteryLogPoint?,val after:BatteryLogPoint,val likelyCalibration:Boolean){
    val changeAh:Double? get()=before?.let{after.remaining-it.remaining}?:after.ahChange?.takeIf{it.isFinite()}
}
internal enum class BatteryAnomalyKind{CALIBRATION,JUMP,BMS,COUNTER,OTHER}
internal data class BatteryAnomaly(val kind:BatteryAnomalyKind,val point:BatteryLogPoint,val jumps:List<BatteryJump> = emptyList()){
    val start:Long get()=jumps.firstOrNull()?.let{it.before?.at?:it.after.at}?:point.at
    val end:Long get()=jumps.lastOrNull()?.after?.at?:point.at
    val changeAh:Double? get()=if(jumps.isEmpty())null else if(jumps.size==1)jumps[0].changeAh
        else jumps.first().before?.let{jumps.last().after.remaining-it.remaining}
    val startSoc:Int? get()=jumps.firstOrNull()?.before?.soc
    val endSoc:Int? get()=jumps.lastOrNull()?.after?.soc
}

/** Ordered SQL stream, one timestamp bucket. Copies of pre/post evidence are not counted as triggers. */
internal class BatteryAnomalyBuilder(private val window:HistoryWindow){
    private val output=mutableListOf<BatteryAnomaly>()
    private val bucket=mutableListOf<BatteryLogPoint>()
    private var previous:BatteryLogPoint?=null
    private var active:Int?=null
    private fun nearZero(p:BatteryLogPoint)=p.current.isFinite()&&abs(p.current)<=0.2&&abs(p.power.toLong())<=20L
    private fun sameCounter(a:Double?,b:Double?)=a!=null&&b!=null&&a.isFinite()&&b.isFinite()&&abs(a-b)<=0.001000001
    private fun counters(a:BatteryLogPoint,b:BatteryLogPoint)=sameCounter(a.cumIn,b.cumIn)&&sameCounter(a.cumOut,b.cumOut)
    private fun continuity(a:BatteryLogPoint,b:BatteryLogPoint)=b.at-a.at in 1..45000L&&nearZero(a)&&nearZero(b)&&counters(a,b)
    private fun samePhysical(a:BatteryLogPoint,b:BatteryLogPoint)=a.voltage==b.voltage&&a.current==b.current&&a.power==b.power&&a.soc==b.soc&&a.remaining==b.remaining&&a.cumIn==b.cumIn&&a.cumOut==b.cumOut
    private fun jumpLabel(p:BatteryLogPoint)=p.event in setOf("SOC/Ah 跳变","SOC 跳变","Ah 异常")
    fun accept(p:BatteryLogPoint){
        if(bucket.isNotEmpty()&&bucket.first().at!=p.at)flush()
        bucket+=p
    }
    private fun flush(){
        if(bucket.isEmpty())return
        val physical=bucket.firstOrNull{jumpLabel(it)}?:bucket.first()
        val conflict=bucket.any{!samePhysical(physical,it)}
        val reconnect=bucket.any{it.event=="连接/恢复"}
        val old=previous
        if(conflict||reconnect||old==null||!continuity(old,physical))active=null
        val before=old?.takeIf{!conflict&&!reconnect&&physical.at-it.at in 1..2500L}
        if(physical.at in window.from..window.to){
            val jump=bucket.filter{jumpLabel(it)}.minByOrNull{if(it.event=="SOC/Ah 跳变")0 else if(it.event=="SOC 跳变")1 else 2}
            if(jump!=null){
                val delta=before?.let{jump.remaining-it.remaining}
                val calibration=before!=null&&!conflict&&nearZero(before)&&nearZero(jump)&&counters(before,jump)&&
                    jump.integratedAh?.let{it.isFinite()&&abs(it)<=0.02}==true&&delta?.let{it.isFinite()&&abs(it)>0.2}==true
                val j=BatteryJump(before,jump,calibration)
                val group=active?.let{output[it]}
                val last=group?.jumps?.lastOrNull()
                val join=calibration&&group!=null&&last!=null&&before!=null&&
                    jump.at-last.after.at in 1..120000L&&jump.at-group.start<=600000L&&
                    counters(last.after,before)&&abs(last.after.remaining-before.remaining)<=0.002&&
                    last.after.soc==before.soc&&(last.changeAh?:0.0)*(delta?:0.0)>0
                if(join){
                    val k=active!!
                    val g=checkNotNull(group)
                    output[k]=g.copy(jumps=g.jumps+j)
                }else{
                    output+=BatteryAnomaly(if(calibration)BatteryAnomalyKind.CALIBRATION else BatteryAnomalyKind.JUMP,jump,listOf(j))
                    active=if(calibration)output.lastIndex else null
                }
            }
            bucket.filter{it.event.startsWith("BMS ")}.distinctBy{it.event}.forEach{r->
                val kind=when{r.event.startsWith("BMS 离线")||r.event.startsWith("BMS 累计")->BatteryAnomalyKind.COUNTER;r.event.startsWith("BMS 充入停止")->BatteryAnomalyKind.OTHER;else->BatteryAnomalyKind.BMS}
                output+=BatteryAnomaly(kind,r)
                if(kind==BatteryAnomalyKind.COUNTER)active=null
            }
        }
        // A contradictory timestamp never becomes the baseline of a later calibration.
        previous=physical.takeUnless{conflict}
        bucket.clear()
    }
    fun result():List<BatteryAnomaly>{flush();return output.sortedByDescending{it.end}}
}
