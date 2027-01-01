package com.sockc.motodash

/** Same snapshot and evidence semantics for both recovery consumers. */
internal object VehicleMotion {
    fun assess(now:Long):VehicleMotionPolicy.Decision{
        val raw=MonitorService.verifiedVehicleSpeed.value
        val d=MonitorService.data.value
        // A speed-accuracy-qualified fused fix is also measured motion.
        // No display estimate or battery power alone can establish motion.
        val gps=MonitorService.gpsReference.value?.takeIf{it.fresh(now)}?:d.speed?.let{kmh->
            d.speedSource?.takeIf{it==SpeedSource.FUSED}?.let{SpeedReading(kmh,d.gpsAt,it)}
        }?.takeIf{d.active&&it.fresh(now)}
        val battery=d.battery?.takeIf{d.active&&LiveHistory.fresh(now,d.batteryAt)}
        val result=VehicleMotionPolicy.assess(now,raw?.kmh?:Double.NaN,raw?.at?:-1L,
            gps?.kmh?:Double.NaN,gps?.at?:-1L,battery?.power?.toDouble()?:Double.NaN,d.batteryAt)
        return if(gps?.source==SpeedSource.FUSED&&result.reason.contains("GPS"))
            VehicleMotionPolicy.Decision(result.state,result.reason.replace("GPS","FUSED")) else result
    }
}
