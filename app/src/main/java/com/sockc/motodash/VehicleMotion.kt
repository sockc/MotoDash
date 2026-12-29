package com.sockc.motodash

/** Same snapshot and evidence semantics for both recovery consumers. */
internal object VehicleMotion {
    fun assess(now:Long):VehicleMotionPolicy.Decision{
        val raw=MonitorService.verifiedVehicleSpeed.value
        val gps=MonitorService.gpsReference.value
        val d=MonitorService.data.value
        val battery=d.battery?.takeIf{d.active&&LiveHistory.fresh(now,d.batteryAt)}
        return VehicleMotionPolicy.assess(now,raw?.kmh?:Double.NaN,raw?.at?:-1L,
            gps?.kmh?:Double.NaN,gps?.at?:-1L,battery?.power?.toDouble()?:Double.NaN,d.batteryAt)
    }
}
