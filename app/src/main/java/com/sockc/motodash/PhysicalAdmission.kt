package com.sockc.motodash

/** Hold an acquisition millisecond open until the monotonic clock has moved past it.
 * This ensures the first copy is not integrated or published before a second, conflicting
 * copy in the same millisecond can be observed. Identical decoded measurements are one sample. */
internal class PhysicalAdmission<T>(private val same:(T,T)->Boolean,private val emit:(Long,List<T>)->Unit){
    private var at:Long?=null
    private val values=mutableListOf<T>()
    fun offer(time:Long,value:T){
        flush(time)
        if(at==null)at=time
        if(time!=at)return // the caller uses a single monotonic receive clock
        if(values.none{same(it,value)})values+=value
    }
    fun flush(now:Long){
        val t=at?:return
        if(now<=t)return
        finish()
    }
    /** The source is closing, so no other callback can enter the bucket. */
    fun finish(){
        val t=at?:return
        val bucket=values.toList()
        clear()
        emit(t,bucket)
    }
    fun clear(){at=null;values.clear()}
    val pending get()=at!=null
}
