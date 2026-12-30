package com.sockc.motodash

/** Presence-owned collector only. A missing frame or weak signal alone is never a stop order.
 * Preserve ride/charge, AA, manual and live BMS demand; require a quiet interval at the boundary. */
internal class PresenceExitPolicy {
    private var quietSince=-1L
    fun reset(){quietSince=-1L}
    fun evaluate(t:Long,departure:String?,aa:Boolean,explicit:Boolean,ride:Boolean,charge:Boolean,
                 batteryFresh:Boolean,vehicleConnected:Boolean,warmup:Boolean):String {
        val blocker=when {
            aa->"AA"
            explicit->"USER_DEMAND"
            ride->"RIDE"
            charge->"CHARGE_OPEN"
            batteryFresh->"BMS_LIVE"
            vehicleConnected->"VEHICLE_LINK"
            warmup->"WARMUP"
            departure==null->"NO_DEPARTURE_PROOF"
            else->null
        }
        if(blocker!=null){reset();return blocker}
        if(quietSince<0||t<quietSince)quietSince=t
        return if(t-quietSince>=30000L)"SLEEP" else "DEPARTURE_QUIET"
    }
}
