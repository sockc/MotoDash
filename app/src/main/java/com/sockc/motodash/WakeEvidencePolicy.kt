package com.sockc.motodash

/** A phone-entry observation is scoped to both exact saved assets and config. */
internal data class PhoneWakeIdentity(
    val vehicle:String,val bms:String,val scope:String,val mode:BmsPhoneMode,val entry:Long,val epoch:Long
){
    fun matches(vehicle:String?,bms:String?,scope:String?,mode:BmsPhoneMode,entry:Long,epoch:Long)=
        vehicle!=null&&this.vehicle.equals(vehicle,true)&&PresenceVisitGate.sameBms(this.bms,bms)&&
            this.scope==scope&&this.mode==mode&&this.entry==entry&&this.epoch==epoch
}
internal object PhoneWakeEvidencePolicy{
    // Match the existing Smart Presence RSSI/sample freshness window; no new
    // distance threshold and no inference from a name or another device.
    fun validPacket(expected:String,actual:String?,now:Long,at:Long,rssi:Int)=
        actual!=null&&expected.equals(actual,true)&&now>=0&&at>=0&&now-at in -1000L..12_000L&&rssi in -127..0
    fun observationDuration(confirmSeconds:Int)=maxOf(20_000L,confirmSeconds.coerceIn(1,15)*1000L+10_000L)
}
/** Per-source duplicate protection; independent positive CAR/PRESENCE evidence
 * can reach the serial MonitorService arbiter without being mistaken for PHONE. */
internal data class WakeDispatchKey(val source:WakeSource,val requestEpoch:Long,val target:String,val opportunity:Long,val visit:String?=null)
internal class WakeDispatchFence{
    private val recent=mutableMapOf<WakeSource,Pair<WakeDispatchKey,Long>>()
    fun duplicate(key:WakeDispatchKey,now:Long)=recent[key.source]?.let{it.first==key&&now-it.second in 0 until 1800L}==true
    fun dispatched(key:WakeDispatchKey,now:Long){recent[key.source]=key to now}
    fun rejected(key:WakeDispatchKey){if(recent[key.source]?.first==key)recent.remove(key.source)}
    fun reset(){recent.clear()}
}
/** Saved CDM start-observation success is not proof that the system still grants
 * the association. Unknown queries never mint an absence/departure opportunity. */
internal enum class CompanionObservationAction{ KEEP, CLEAR_REVOKED, REQUEST, UNKNOWN, NONE }
internal object CompanionObservationPolicy{
    fun reconcile(actual:Boolean?,savedRequested:Boolean,requestedThisGeneration:Boolean)=when(actual){
        null->CompanionObservationAction.UNKNOWN
        false->if(savedRequested)CompanionObservationAction.CLEAR_REVOKED else CompanionObservationAction.NONE
        true->if(savedRequested&&requestedThisGeneration)CompanionObservationAction.KEEP else CompanionObservationAction.REQUEST
    }
    fun absenceUsable(actual:Boolean?,savedRequested:Boolean)=actual==true&&savedRequested
}
