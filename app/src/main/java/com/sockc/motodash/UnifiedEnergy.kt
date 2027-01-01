package com.sockc.motodash

/** A projection only: no integrations, database writes, or learning side effects. */
internal data class EnergyPrediction(
    val availableWh:Double?, val overall:RangePrediction, val recent:RangePrediction,
    val overallKm:Double?, val recentKm:Double?, val bands:Map<Int,SpeedBin>,
    val bandKm:List<Pair<Int,Double?>>,val referenceBands:Set<Int>
)
internal object UnifiedEnergy {
    fun predict(display:BatteryDisplay,prefs:RidePreferences,profile:RangeProfile?,historical:Double?,wall:Long):EnergyPrediction {
        val overall=DynamicRange.overall(profile,historical)
        val recent=RangePrediction(profile?.recentReference,profile?.recentReference!=null&&profile?.recentConsumption==null)
        val bands=(20..80 step 10).associateWith{profile?.bin(it,wall)?:SpeedBin()}
        return EnergyPrediction(display.usableWh(prefs),overall,recent,display.range(overall.consumption,prefs),
            display.range(recent.consumption,prefs),bands,bands.map{(n,b)->n to display.range(b.referenceConsumption,prefs)},
            bands.filterValues{it.referenceConsumption!=null&&it.consumption==null}.keys)
    }
    fun historical(rows:List<SessionRecord>,active:SessionRecord?,pack:String?):Double?=
        if(AssetCaptureRuntime.ENABLED)AssetProjectionCache.current()?.takeIf{it.rangeKeyFor(pack)!=null}?.historical(rows,active)else SessionStats.recentConsumption(SessionStats.combined(rows,active),pack)
    fun overall(profile:RangeProfile?,rows:List<SessionRecord>,active:SessionRecord?,pack:String?)=
        DynamicRange.overall(profile,historical(rows,active,pack))
    fun pack(d:Dashboard)=AssetProjectionCache.currentPack(d)
    fun live(d:Dashboard,pack:String?,now:Long)=d.battery?.takeIf{
        d.active&&d.pack==pack&&d.batteryAt>0&&now-d.batteryAt in 0L..2999L&&
            (d.bmsLink==BmsLinkState.UNSPECIFIED||pack!=null)&&d.bmsLink.acceptsLive(it.family==d.bmsFamily,d.bmsFamilyVerified)
    }
}
