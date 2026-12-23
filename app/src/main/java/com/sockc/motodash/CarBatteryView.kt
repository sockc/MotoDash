package com.sockc.motodash

import java.util.Locale

/** Read-only presentation derived exclusively from the real monitor state. */
data class CarBatteryView(val connection:String,val capacity:String,val power:String,val details:String){
    companion object {
        private fun fmt(v:Double?,digits:Int=1)=v?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%.${digits}f",it)}?:"—"
        fun sample(d:Dashboard,now:Long,history:List<SessionRecord>,prefs:RidePreferences):CarBatteryView {
            val b=d.battery?.takeIf{d.active&&LiveHistory.fresh(now,d.batteryAt)}
            if(b==null)return CarBatteryView(
                if(!d.active)"停车后在手机启动监控" else "等待有效 BMS 数据",
                "— % · — Ah","— kW · — V","— mV · — km")
            val consumption=SessionStats.recentConsumption(SessionStats.combined(history,d.session),d.pack)
            val range=SessionStats.range(b.remaining,consumption,prefs.nominalV,prefs.reserve)
            val state=when{b.protection!=0L->"BMS 报告保护";b.warning!=0L||d.reminders.isNotEmpty()->"请停车后核对电池";else->"BMS 已连接"}
            return CarBatteryView(state,"${b.soc}% · ${fmt(b.remaining)} / ${fmt(b.capacity)} Ah",
                "${fmt(b.power/1000.0,2)} kW · ${fmt(b.voltage,2)} V",
                "${b.delta} mV · ${fmt(range,0)} km")
        }
    }
}
