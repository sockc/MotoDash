package com.sockc.motodash

/** Accepted notifications on the selected speed channel only. Bounded length buckets,
 * no payload or protocol inference. Includes long intervals excluded by CandidateSpeedStats. */
data class FrameContinuity(
    val lastRx:Long=-1,val lastValid:Long=-1,val rxCount:Long=0,val validCount:Long=0,
    val rxMaxGap:Long=0,val speedMaxGap:Long=0,val rxOver3s:Long=0,val speedOver3s:Long=0,
    val speedOver10s:Long=0,val shapes:Map<String,Long> = emptyMap()
){
    fun step(t:Long,kind:String,length:Int):FrameContinuity{
        if(t<0||t<lastRx)return this
        val rxGap=if(lastRx>=0)t-lastRx else 0L
        val valid=kind=="CANDIDATE"
        val speedGap=if(valid&&lastValid>=0)t-lastValid else 0L
        val shape=kind+":"+(if(length in 0..64)length.toString() else "65+")
        return copy(lastRx=t,lastValid=if(valid)t else lastValid,rxCount=rxCount+1,validCount=validCount+if(valid)1 else 0,
            rxMaxGap=maxOf(rxMaxGap,rxGap),speedMaxGap=maxOf(speedMaxGap,speedGap),
            rxOver3s=rxOver3s+if(rxGap>=3000)1 else 0,speedOver3s=speedOver3s+if(speedGap>=3000)1 else 0,
            speedOver10s=speedOver10s+if(speedGap>=10000)1 else 0,
            shapes=shapes+(shape to ((shapes[shape]?:0L)+1)))
    }
    fun report()="FRAME_CONTINUITY rx=$rxCount valid=$validCount rxMaxGapMs=$rxMaxGap speedMaxGapMs=$speedMaxGap rxGaps3s=$rxOver3s speedGaps3s=$speedOver3s speedGaps10s=$speedOver10s shapes="+shapes.entries.sortedByDescending{it.value}.take(12).joinToString(","){"${it.key}=${it.value}"}
}

/** Observed one-second collector ticks, not packet times. Never changes displayed speed.
 * Count only losses after valid native speed, while native speed is expected. */
internal class SpeedContinuity {
    private var seen=false
    private var gapAt=-1L
    private var lastAt=-1L
    private var count=0L
    private var total=0L
    private var maximum=0L
    private var source:String?=null
    private var sourceKnown=false
    private var sourceObserved=false
    private var switches=0L
    val sourceChanges:Long? get()=switches.takeIf{sourceObserved}
    fun reset(){seen=false;gapAt=-1;lastAt=-1;count=0;total=0;maximum=0;source=null;sourceKnown=false;sourceObserved=false;switches=0}
    fun observe(t:Long,expected:Boolean,fresh:Boolean,selected:String?):String?{
        if(t<0||t<lastAt){reset();return null}
        lastAt=t
        if(!expected){
            val result=close(t,"END_OF_DEMAND")
            seen=false;sourceKnown=false;source=null
            return result
        }
        // Missing speed is not a source and is never a fabricated zero or
        // a source handoff. Preserve the last measured source across a gap.
        if(selected=="VEHICLE"||selected=="GPS"||selected=="FUSED"){
            if(sourceKnown&&source!=selected)switches++
            sourceKnown=true;sourceObserved=true;source=selected
        }
        if(fresh){seen=true;return close(t,"RESTORED")}
        if(seen&&gapAt<0){gapAt=t;count++;return "SPEED_GAP_BEGIN source=${selected?:"NONE"}"}
        return null
    }
    private fun close(t:Long,reason:String):String?{
        if(gapAt<0)return null
        val duration=(t-gapAt).coerceAtLeast(0)
        total+=duration;maximum=maxOf(maximum,duration);gapAt=-1
        return "SPEED_GAP_END reason=$reason durationMs=$duration"
    }
    fun report(t:Long):String{
        val open=if(gapAt>=0)(t-gapAt).coerceAtLeast(0)else 0L
        return "SPEED_CONTINUITY losses=$count totalObservedMs=${total+open} maxObservedMs=${maxOf(maximum,open)} openMs=$open sourceChanges=${sourceChanges?:"UNKNOWN"}"
    }
}


/** Keep the last nonempty snapshot during reconnects, never merge counters
 * from different transports or vehicles. Explicitly label the prior session. */
internal class LastFrameEvidence {
    private var target:String?=null
    private var session=0L
    private var snapshot:FrameContinuity?=null
    fun reset(){target=null;session=0L;snapshot=null}
    fun observe(address:String?,transport:Long,frames:FrameContinuity){
        if(address!=target){reset();target=address}
        if(address!=null&&frames.rxCount>0){session=transport;snapshot=frames}
    }
    fun report(address:String?,transport:Long,frames:FrameContinuity):String{
        val current=frames.report()
        val prior=snapshot
        return if(address!=null&&address==target&&frames.rxCount==0L&&session!=transport&&prior!=null)
            "$current PREVIOUS_NONEMPTY session=$session "+prior.report()
        else current
    }
}
