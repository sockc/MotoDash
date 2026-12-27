package com.sockc.motodash

/** Counter deltas are independent evidence, never measured Wh or SOC. Unknown/rollback
 * counters fail closed. Bound uses the ANT signed-current protocol range, not a pack rating. */
internal object CounterReconciliation {
    data class Delta(val input:Double,val output:Double)
    fun between(start:Long,end:Long,in0:Double?,out0:Double?,in1:Double?,out1:Double?):Delta? {
        if(end<=start)return null
        val values=listOf(in0,out0,in1,out1)
        if(values.any{it==null||!it.isFinite()||it<0})return null
        val i=in1!!-in0!!;val o=out1!!-out0!!
        if(i<0||o<0||!i.isFinite()||!o.isFinite()||i+o>(end-start)/3600000.0*3276.8+.1)return null
        return Delta(i,o)
    }
}
