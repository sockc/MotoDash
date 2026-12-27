package com.sockc.motodash

/** Presentation only. Thresholds for load are proportions of the display scale, not BMS limits. */
enum class MetricTone { NORMAL, GREEN, BLUE, YELLOW, ORANGE, RED, MUTED }
object MetricColorEngine {
    fun soc(value:Double?,raw:Double?=null,offline:Boolean=false,protected:Boolean=false,enabled:Boolean=true):MetricTone {
        if(value==null||!value.isFinite()||offline)return MetricTone.MUTED
        if(protected)return MetricTone.RED
        val n=minOf(value,raw?.takeIf{it.isFinite()}?:value)
        if(n<=10)return MetricTone.RED
        if(!enabled)return MetricTone.NORMAL
        return when{n<=20->MetricTone.ORANGE;n<=30->MetricTone.YELLOW;else->MetricTone.GREEN}
    }
    fun speed(n:Double?,estimated:Boolean,enabled:Boolean=true):MetricTone=when{
        n==null||!n.isFinite()->MetricTone.MUTED
        estimated->MetricTone.ORANGE
        !enabled->MetricTone.NORMAL
        n<30->MetricTone.GREEN;n<60->MetricTone.BLUE;else->MetricTone.ORANGE
    }
    fun power(n:Double?,limit:Double,enabled:Boolean=true):MetricTone=when{
        n==null||!n.isFinite()->MetricTone.MUTED
        !enabled->MetricTone.NORMAL
        n<-.02->MetricTone.GREEN
        n>=limit*.75->MetricTone.ORANGE
        else->MetricTone.NORMAL
    }
    fun threshold(n:Double?,limit:Double,alert:Boolean=false,enabled:Boolean=true):MetricTone=when{
        n==null||!n.isFinite()->MetricTone.MUTED
        alert->MetricTone.ORANGE
        enabled&&n>=limit->MetricTone.ORANGE
        else->MetricTone.NORMAL
    }
    fun consumption(n:Double?,reference:Double?,enabled:Boolean=true):MetricTone=when{
        n==null||!n.isFinite()->MetricTone.MUTED
        !enabled||reference==null||!reference.isFinite()||reference<=0||n<=0->MetricTone.NORMAL
        n>reference*1.2->MetricTone.ORANGE
        n<reference*.8->MetricTone.GREEN
        else->MetricTone.NORMAL
    }
    fun surface(metric:SurfaceMetric,v:WebDashboardSnapshot,o:SurfaceOptions):MetricTone {
        if(metric.value(v)=="—")return MetricTone.MUTED
        val live=v.power!=null
        val enabled=o.dynamicColors
        val protection=live&&v.state=="protection"
        return when(metric){
            SurfaceMetric.SOC,SurfaceMetric.REMAIN,SurfaceMetric.ENERGY,SurfaceMetric.RANGE,SurfaceMetric.DYNAMIC,
            SurfaceMetric.R30,SurfaceMetric.R40,SurfaceMetric.R50,SurfaceMetric.R60,SurfaceMetric.R70,SurfaceMetric.R80->
                soc(v.soc?.toDouble(),v.rawSoc?.toDouble(),!live,protection,enabled)
            SurfaceMetric.CURRENT->power(v.current?.let{a->v.voltage?.let{a*it/1000}},o.powerLimit.toDouble(),enabled)
            SurfaceMetric.DELTA->threshold(v.delta?.toDouble(),v.deltaAlert.toDouble(),v.deltaReminder,enabled)
            SurfaceMetric.TEMP,SurfaceMetric.MOS->threshold((if(metric==SurfaceMetric.TEMP)v.temp else v.mos)?.toDouble(),v.tempAlert.toDouble(),v.tempReminder,enabled)
            SurfaceMetric.VOLTAGE,SurfaceMetric.MIN,SurfaceMetric.MAX->if(!live)MetricTone.MUTED else if(protection)MetricTone.RED else MetricTone.NORMAL
            SurfaceMetric.AVERAGE,SurfaceMetric.RECENT->consumption(if(metric==SurfaceMetric.AVERAGE)v.averageConsumption else v.recentConsumption,v.consumption,enabled)
            SurfaceMetric.TRIP_REGEN->if(enabled&&(v.tripReturnedAh?:0.0)>0)MetricTone.GREEN else MetricTone.NORMAL
            else->MetricTone.NORMAL
        }
    }
}
