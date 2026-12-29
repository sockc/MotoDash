package com.sockc.motodash

import java.util.Locale

/** Read-only presentation derived exclusively from fresh monitor state.
 * Speed is selected by the monitor; never a replacement for the original instrument.
 */
data class CarBatteryView(val connection:String,val capacity:String,val power:String,val details:String,
    val speed:String,val socCapacity:String,val powerOnly:String,val delta:String,val range:String,val voltageStatus:String){
    companion object {
        private fun fmt(v:Double?,digits:Int=1)=v?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%.${digits}f",it)}?:"—"
        // Explicit normal operation bits in official ANT warningFlagBit table.
        // Unknown/other bits are not suppressed; protection and configured alerts still take precedence.
        private val operationMask=listOf(17,18,19,20,21,22,23,24,25,26,29,36,41,42,50,51).fold(0L){v,bit->v or (1L shl bit)}
        fun hasWarning(raw:Long)=raw and operationMask.inv()!=0L
        fun sample(d:Dashboard,now:Long,history:List<SessionRecord>,prefs:RidePreferences,selected:BatteryDisplay?=null,profile:RangeProfile?=null):CarBatteryView {
            val speed=d.speed?.takeIf{d.active&&LiveHistory.fresh(now,d.gpsAt)&&it.isFinite()&&it>=0}
            val speedText=fmt(speed,0)+" km/h"
            val pack=AssetProjectionCache.carPack(d)
            val b=UnifiedEnergy.live(d,pack,now)
            if(b==null)return CarBatteryView(
                if(!d.active)"停车后在手机启动监控" else "等待有效 BMS 数据",
                "— % · — Ah","— kW · — V","— mV · — km",
                speedText,"— % · — Ah","— kW","— mV","— km",if(d.active)"— V · 等待数据" else "— V · 未连接")
            val display=selected?:BatteryEngine.display(null,b,null,BatterySource.BMS,true)
            val consumption=UnifiedEnergy.overall(profile,history,d.session,pack).consumption
            val range=display.range(consumption,prefs)
            val status=UnifiedBatteryStatus.state(d,b)
            val state=when(status){"protection"->"BMS 报告保护";"warning"->"请停车后核对电池";else->"BMS 已连接"}
            val shortState=when(status){"protection"->"保护";"warning"->"核对电池";else->"在线"}
            return CarBatteryView(state,"${display.roundedSoc?.toString()?:"—"}% · ${fmt(display.remaining)} / ${fmt(display.capacity)} Ah",
                "${fmt(b.power/1000.0,2)} kW · ${fmt(b.voltage,2)} V",
                "${b.delta} mV · ${fmt(range,0)} km",speedText,
                "${display.roundedSoc?.toString()?:"—"}% · ${fmt(display.remaining)} Ah","${fmt(b.power/1000.0,2)} kW",
                "${b.delta} mV","${fmt(range,0)} km","${fmt(b.voltage,2)} V · $shortState")
        }
    }
}


