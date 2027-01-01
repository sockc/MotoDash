package com.sockc.motodash

/** No decoder changes. Monotonic admission for already validated native readings,
 * and apply the existing asset-pairing guard before selecting a fallback. */
internal object NativeSpeedPublication {
    fun newer(at:Long,previousAt:Long,now:Long)=at>0L&&at>previousAt&&now>=at&&now-at<=2999L
    fun mayDisplay(reading:SpeedReading,now:Long,mode:SpeedMode,paired:Boolean)=
        mode!=SpeedMode.GPS&&paired&&reading.source==SpeedSource.VEHICLE&&reading.fresh(now)
    fun selectAllowed(mode:SpeedMode,now:Long,gps:SpeedReading?,native:SpeedReading?,fused:SpeedReading?,
                      allowed:(SpeedSource)->Boolean)=SpeedSelector.choose(mode,now,
        gps?.takeIf{allowed(it.source)},native?.takeIf{allowed(it.source)},fused?.takeIf{allowed(it.source)})
    /** Raw packet counts are preserved in diagnostics; old packets cannot turn
     * the diagnostic latest reading backwards or fabricate new timing evidence. */
    fun diagnostics(old:CandidateSpeedStats,result:NiuSpeedCandidate.Result,at:Long,gps:Double?,age:Long?,live:Boolean):CandidateSpeedStats{
        val next=old.step(result,at,gps,age)
        return if(result.kind==NiuSpeedCandidate.Kind.CANDIDATE&&!live)
            next.copy(latest=old.latest,latestAt=old.latestAt,latestReference=old.latestReference,latestReferenceAge=old.latestReferenceAge,
                intervalCount=old.intervalCount,intervalTotal=old.intervalTotal,lastInterval=old.lastInterval)
        else next
    }
}