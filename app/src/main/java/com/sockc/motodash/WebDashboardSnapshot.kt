package com.sockc.motodash

/** No device IDs, location, histories, raw packets or settings secrets are exported. */
data class WebDashboardSnapshot(
    val speed:Double?,val gpsTtl:Long,val power:Double?,val batteryTtl:Long,
    val soc:Int?,val range:Double?,val delta:Int?,val voltage:Double?,val current:Double?,
    val remaining:Double?,val capacity:Double?,val temp:Int?,val mos:Int?,val distance:Double?,
    val consumption:Double?,val cells:List<Int>,val state:String,val day:Boolean
){
    fun json():String {
        fun n(v:Number?)=v?.takeIf{it.toDouble().isFinite()}?.toString()?:"null"
        return listOf(
            "\"speed\":"+n(speed),"\"gpsTtl\":"+gpsTtl,"\"power\":"+n(power),"\"batteryTtl\":"+batteryTtl,
            "\"soc\":"+n(soc),"\"range\":"+n(range),"\"delta\":"+n(delta),"\"voltage\":"+n(voltage),
            "\"current\":"+n(current),"\"remaining\":"+n(remaining),"\"capacity\":"+n(capacity),
            "\"temp\":"+n(temp),"\"mos\":"+n(mos),"\"distance\":"+n(distance),"\"consumption\":"+n(consumption),
            "\"cells\":["+cells.joinToString(",")+"]","\"state\":\""+state+"\"","\"day\":"+day
        ).joinToString(",","{","}")
    }
    companion object{
        fun sample(d:Dashboard,now:Long,history:List<SessionRecord>,prefs:RidePreferences):WebDashboardSnapshot{
            fun ttl(at:Long)=if(d.active&&LiveHistory.fresh(now,at)) (3000L-(now-at)).coerceAtLeast(0L) else 0L
            val speed=d.speed?.takeIf{ttl(d.gpsAt)>0&&it.isFinite()&&it>=0}
            val b=d.battery?.takeIf{ttl(d.batteryAt)>0}
            val consumption=if(b!=null)SessionStats.recentConsumption(SessionStats.combined(history,d.session),d.pack) else null
            val range=SessionStats.range(b?.remaining,consumption,prefs.nominalV,prefs.reserve)
            val state=when{!d.active->"stopped";b==null->"waiting";b.protection!=0L->"protection";CarBatteryView.hasWarning(b.warning)||d.reminders.isNotEmpty()->"warning";else->"online"}
            return WebDashboardSnapshot(speed,if(speed!=null)ttl(d.gpsAt) else 0,b?.power?.div(1000.0),if(b!=null)ttl(d.batteryAt) else 0,
                b?.soc,range,b?.delta,b?.voltage,b?.current,b?.remaining,b?.capacity,b?.temperatures?.maxOrNull(),b?.mos,
                d.km.takeIf{d.active},consumption,if(speed!=null&&speed<=1.0)b?.cells.orEmpty() else emptyList(),state,prefs.day)
        }
    }
}
