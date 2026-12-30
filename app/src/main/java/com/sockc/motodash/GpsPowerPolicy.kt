package com.sockc.motodash

enum class GpsMode(val label:String){
    SMART("智能省电"), AA_ONLY("仅车机"), CONTINUOUS("持续定位"), BATTERY_ONLY("仅电池");
    companion object{fun parse(value:String?)=entries.firstOrNull{it.name==value}?:SMART}
}
data class GpsDemand(val enabled:Boolean,val reason:String)

/** Monotonic time, no location requests or ride-data writes. Battery load is only a wake hint, not speed. */
class GpsPowerPolicy {
    companion object {
        const val IDLE_MS=180000L
        const val AWAY_MS=60000L
        const val CHARGE_MS=30000L
        const val RECONNECT_SLEEP_MS=60000L
    }
    private var lastBms:Long?=null
    private var lastDemand:Long?=null
    private var chargeSince:Long?=null
    private var lastAt:Long?=null
    fun reset(){lastBms=null;lastDemand=null;chargeSince=null;lastAt=null}
    fun step(at:Long,mode:GpsMode,phone:Boolean,aa:Boolean,manual:Boolean,batteryPower:Double?,batteryCurrent:Double?,speed:Double?):GpsDemand{
        if(lastAt?.let{at<it}==true)reset()
        lastAt=at
        val power=batteryPower?.takeIf{it.isFinite()}
        val bms=power!=null
        if(bms){
            if(lastBms?.let{at-it>=AWAY_MS}!=false)lastDemand=at
            lastBms=at
            if(power!!>=100.0)lastDemand=at
        }
        // Keep a moving, previously powered ride awake during coast/regeneration, not arbitrary GPS motion.
        val moving=speed?.let{it.isFinite()&&it>=2.0}==true
        if(power!=null&&moving&&(power>=20.0||power< -100.0)&&lastDemand?.let{at-it<IDLE_MS}==true)lastDemand=at
        val charging=power!=null&&power< -100.0&&batteryCurrent?.let{it.isFinite()&&it< -1.0}==true&&!moving
        if(charging){if(chargeSince==null)chargeSince=at}else chargeSince=null
        val confirmedCharge=chargeSince?.let{at-it>=CHARGE_MS}==true
        if(mode==GpsMode.BATTERY_ONLY)return GpsDemand(false,"仅电池 · 定位关闭")
        if(mode==GpsMode.CONTINUOUS)return GpsDemand(true,"持续定位")
        if(mode==GpsMode.AA_ONLY)return if(aa)GpsDemand(true,"车机定位")else GpsDemand(false,"等待 Android Auto · 定位休眠")
        if(manual)return GpsDemand(true,"手动行程定位")
        if(confirmedCharge)return GpsDemand(false,"充电中 · 定位休眠")
        if(aa||phone&&bms)return GpsDemand(true,if(aa)"车机定位" else "手机前台 · BMS 已连接")
        if(lastBms?.let{at-it<AWAY_MS}!=true)return GpsDemand(false,"离车/未连接 · 定位休眠")
        return if(lastDemand?.let{at-it<IDLE_MS}==true)GpsDemand(true,"骑行/短暂停车定位")else GpsDemand(false,"停车待机 · 定位休眠")
    }
    fun shouldSlowReconnect(at:Long,mode:GpsMode,phone:Boolean,aa:Boolean,manual:Boolean,missingSince:Long?):Boolean=
        mode!=GpsMode.CONTINUOUS&&!phone&&!aa&&!manual&&missingSince?.let{at-it>=AWAY_MS}==true
}


/** Separate speed-source preference from the existing ride/away/charge demand.
 * Never infer motion or zero from battery power alone. Expired speed is not reused. */
object SpeedGpsPolicy {
    const val VEHICLE_WAIT_MS=8000L
    fun demand(base:GpsDemand,mode:SpeedMode,vehicle:SpeedReading?,now:Long,waitingSince:Long?):GpsDemand {
        if(mode==SpeedMode.VEHICLE)return GpsDemand(false,"仅原车 · GPS 关闭")
        if(!base.enabled)return base
        if(mode==SpeedMode.AUTO){
            if(vehicle?.source==SpeedSource.VEHICLE&&vehicle.fresh(now))return GpsDemand(false,"原车蓝牙 · GPS 休眠")
            if(waitingSince!=null&&now-waitingSince in 0L until VEHICLE_WAIT_MS)return GpsDemand(false,"等待原车蓝牙 · GPS 暂停")
        }
        return base
    }
}

/** AUTO fallback is debounced independently from the 3s display/integration freshness. */
class SpeedGpsHandoff{
    companion object{
        const val LOSS_MS=5000L
        const val RECOVERY_MS=8000L
    }
    private var lastVehicle:SpeedReading?=null
    private var healthySince:Long?=null
    private var fallback=false
    private var lastMode:SpeedMode?=null
    fun reset(){lastVehicle=null;healthySince=null;fallback=false;lastMode=null}
    fun step(base:GpsDemand,mode:SpeedMode,vehicle:SpeedReading?,now:Long,waitingSince:Long?,poweredOrManual:Boolean,rideActive:Boolean=false):GpsDemand{
        if(lastMode!=mode){reset();lastMode=mode}
        if(mode!=SpeedMode.AUTO)return SpeedGpsPolicy.demand(base,mode,vehicle,now,waitingSince)
        if(!base.enabled){reset();return base}
        if(rideActive){
            // AUTO alone: keep real GPS warm for admitted rides, including coasting.
            // Never override the base demand or explicit vehicle-only preference.
            fallback=true;healthySince=null
            lastVehicle=vehicle?.takeIf{it.source==SpeedSource.VEHICLE&&it.fresh(now)}?:lastVehicle
            return GpsDemand(true,"骑行中 · GPS 热备用")
        }
        val fresh=vehicle?.takeIf{it.source==SpeedSource.VEHICLE&&it.fresh(now)}
        if(fresh!=null){
            lastVehicle=fresh
            if(healthySince==null)healthySince=now
            if(fallback&&now-(healthySince?:now)<RECOVERY_MS)return GpsDemand(true,"原车恢复 · GPS 短时校验")
            fallback=false
            return GpsDemand(false,"原车蓝牙 · GPS 休眠")
        }
        healthySince=null
        val old=lastVehicle
        if(!fallback&&old!=null){
            if(now-old.at in 0 until LOSS_MS)return GpsDemand(false,"原车短时缺失 · GPS 暂停")
            if(old.kmh<2.0&&!poweredOrManual)return GpsDemand(false,"停车待机 · GPS 休眠")
        }
        if(!fallback&&old==null&&waitingSince?.let{now-it in 0 until SpeedGpsPolicy.VEHICLE_WAIT_MS}==true)
            return GpsDemand(false,"等待原车蓝牙 · GPS 暂停")
        fallback=true
        return GpsDemand(true,"原车速度缺失 · GPS 备用")
    }
}

