package com.sockc.motodash

/** Reserve is a fixed fraction of the configured or independently learned usable pack capacity.
 * Nominal-voltage conversion is an estimate, never a measured energy integral. */
object RangeReserve {
    fun capacity(rated:Double,learned:Double?=null)=learned?.takeIf{it.isFinite()&&it in 1.0..1000.0}?:rated.takeIf{it.isFinite()&&it in 1.0..1000.0}
    fun usableAh(remaining:Double?,capacity:Double?,percent:Int):Double?{
        if(remaining==null||!remaining.isFinite()||remaining<0||capacity==null||!capacity.isFinite()||capacity !in 1.0..1000.0||percent !in 0..40)return null
        return (remaining-capacity*percent/100.0).coerceAtLeast(0.0)
    }
    fun usableWh(remaining:Double?,capacity:Double?,nominalV:Double,percent:Int)=
        usableAh(remaining,capacity,percent)?.takeIf{nominalV.isFinite()&&nominalV in 12.0..150.0}?.times(nominalV)
    fun range(remaining:Double?,consumption:Double?,nominalV:Double,percent:Int,capacity:Double?)=
        usableWh(remaining,capacity,nominalV,percent)?.let{w->consumption?.takeIf{it.isFinite()&&it>0}?.let{w/it}}
}
