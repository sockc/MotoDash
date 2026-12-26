package com.sockc.motodash

/** Offline structural audit of the observed official-client exchange, not authentication. */
internal data class ChargerHandshakeEvidence(
    val starts:Int=0,
    val firstCompleted:Int=0,
    val responseCompleted:Int=0,
    val followupCompleted:Int=0,
    val statusAfterFollowup:Int=0
){
    operator fun plus(other:ChargerHandshakeEvidence)=ChargerHandshakeEvidence(
        starts+other.starts,firstCompleted+other.firstCompleted,responseCompleted+other.responseCompleted,
        followupCompleted+other.followupCompleted,statusAfterFollowup+other.statusAfterFollowup)
}

/** The parser stores only structural counters. No opaque payload values, keys or commands. */
internal class ChargerHandshakeEvidenceTracker {
    private data class Expected(val rx:Boolean,val type:Int,val part:Int,val len:Int,val marker:Int=-1){
        fun matches(directionRx:Boolean,b:ByteArray):Boolean{
            if(directionRx!=rx)return false
            if(type==-1)return b.size==1&&b[0].toInt()==6
            fun u(i:Int)=b[i].toInt() and 255
            if(b.size!=20||u(0)!=0x55||u(1)!=type||u(2)!=part||u(3)!=len)return false
            if(b.drop(4+len).any{it.toInt()!=0})return false
            return when(part){
                0->(u(4) or (u(5) shl 8))==marker
                255->u(4)==4
                else->true
            }
        }
    }
    private fun envelope(rx:Boolean,type:Int,size:Int):List<Expected> = buildList{
        add(Expected(rx,type,0,2,size));add(Expected(!rx,-1,0,0))
        var remaining=size;var part=1
        while(remaining>0){
            val n=minOf(remaining,16);add(Expected(rx,type,part++,n));remaining-=n
        }
        add(Expected(rx,type,255,1));add(Expected(!rx,-1,0,0))
    }
    private val first=envelope(true,1,136)
    private val response=envelope(false,2,100)
    private val followup=envelope(true,5,1)
    private val expected=first+response+followup
    private var index=0
    var evidence=ChargerHandshakeEvidence();private set
    fun gap(){index=0}
    fun accept(rx:Boolean,body:ByteArray){
        if(index==expected.size){
            if(!expected[0].matches(rx,body))return
            index=0
        }
        if(!expected[index].matches(rx,body)){
            index=0
            if(!expected[0].matches(rx,body))return
        }
        if(index==0)evidence=evidence.copy(starts=evidence.starts+1)
        index++
        when(index){
            first.size->evidence=evidence.copy(firstCompleted=evidence.firstCompleted+1)
            first.size+response.size->evidence=evidence.copy(responseCompleted=evidence.responseCompleted+1)
            expected.size->evidence=evidence.copy(followupCompleted=evidence.followupCompleted+1)
        }
    }
    fun status(){if(index==expected.size)evidence=evidence.copy(statusAfterFollowup=evidence.statusAfterFollowup+1)}
}
