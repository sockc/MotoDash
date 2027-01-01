package com.sockc.motodash

/** Authoritative presentation/advisory state for both phone and car. No changes to BMS protections. */
internal object UnifiedBatteryStatus{
    const val LOW_SOC=10
    fun low(b:Battery?)=b!=null&&b.soc<=LOW_SOC
    fun reported(b:Battery):Set<String>{
        val labels=BmsFlags.alarms(b)
        return if(!b.protectionKnown)labels+"告警·保护状态未知" else if(CarBatteryView.hasWarning(b.antWarning)&&labels.none{it.startsWith("告警·")})labels+"告警·BMS 状态待核对" else labels
    }
    fun state(d:Dashboard,b:Battery?)=when{
        !d.active->"stopped"
        b==null->"waiting"
        b.protection!=0L->"protection"
        reported(b).isNotEmpty()||d.reminders.isNotEmpty()||low(b)->"warning"
        else->"online"
    }
}
