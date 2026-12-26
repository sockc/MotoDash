package com.sockc.motodash

/** Observe an online cessation, not charger faults, plug state or a confirmed external charge. */
internal class ChargeStopObservation{
    private var last:Long?=null
    private var since:Long?=null
    private var idle:Long?=null
    private var armed=false
    fun reset(){last=null;since=null;idle=null;armed=false}
    fun step(t:Long,current:Double,power:Int,soc:Int,ride:Boolean):Boolean{
        if(last?.let{t-it !in 1..2500L}==true)reset()
        last=t
        if(ride){since=null;idle=null;armed=false;return false}
        if(current< -1.0&&power< -100){
            if(since==null)since=t
            if(t-checkNotNull(since)>=30000)armed=true
            idle=null
            return false
        }
        since=null
        if(!armed)return false
        if(kotlin.math.abs(current)<=0.2&&kotlin.math.abs(power.toLong())<=20){
            if(idle==null)idle=t
            if(t-checkNotNull(idle)>=10000){
                idle=null;armed=false;return soc<90
            }
        }else{
            idle=null
            if(current>0.2||power>20)armed=false
        }
        return false
    }
}
