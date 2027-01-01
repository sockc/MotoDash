package com.sockc.motodash

/** Host projection and an active Dash car screen are independent evidence.
 * An explicit stop cancels queued work through AutoWake.requestEpoch; a new
 * connection opportunity is issued only on the next disconnected→connected edge. */
internal data class AaWakeState(val projected:Boolean?=null,val screen:Boolean=false,val epoch:Long=0){
    val connected get()=projected==true||screen
    fun update(projected:Boolean?=this.projected,screen:Boolean=this.screen):AaWakeState{
        val next=copy(projected=projected,screen=screen)
        return if(next.connected!=connected)next.copy(epoch=epoch+1)else next
    }
    fun accepts(ticket:Long)=connected&&ticket==epoch
    companion object{
        // Only the verified local startup barrier is retryable here. This is
        // not a BMS reconnect loop or an override of paused/failed migration.
        fun startupDelay(attempt:Int):Long?=listOf(500L,1000L,2000L,4000L,4000L).getOrNull(attempt)
        fun screenRetryEligible(screen:Boolean,used:Boolean,epochMatches:Boolean,targetMatches:Boolean,decision:String)=
            screen&&!used&&epochMatches&&targetMatches&&(decision.startsWith("SERVICE_START_REJECTED:")||decision=="SERVICE_FOREGROUND_FAILED")
    }
}

data class WakeSourceReceipt(val decision:String="—",val atMs:Long=-1,val requests:Int=0,val failures:Int=0)
internal fun Map<WakeSource,WakeSourceReceipt>.recordWake(source:WakeSource,decision:String,at:Long,request:Boolean=false,failure:Boolean=false):
    Map<WakeSource,WakeSourceReceipt>{
    val old=get(source)?:WakeSourceReceipt()
    return this+(source to old.copy(decision=decision,atMs=at,requests=old.requests+if(request)1 else 0,failures=old.failures+if(failure)1 else 0))
}
