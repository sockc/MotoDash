package com.sockc.motodash

/** Away from Android Auto, bound retries even while viewing the phone. Protocol
 * fallback is separately bounded to preserve first-time ANT compatibility. */
object ReconnectPolicy {
    const val PHONE_COOLDOWN_MS=120000L
    fun shouldSleep(aa:Boolean,transportFailures:Int,protocolFailures:Int)=
        !aa&&(transportFailures>=2||protocolFailures>=8)
    fun phoneCooling(now:Long,lastSleep:Long?)=lastSleep?.let{now-it in 0 until PHONE_COOLDOWN_MS}==true
}
