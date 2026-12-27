package com.sockc.motodash

/** Presentation only. Thresholds for load are proportions of the display scale, not BMS limits. */
enum class MetricTone { NORMAL, GREEN, BLUE, YELLOW, ORANGE, RED, MUTED }
object MetricColorEngine {
    fun bits(value:Long,vararg indexes:Int)=indexes.any{value and (1L shl it)!=0L}
    fun voltage(n:Double?,warning:Long,protection:Long,cell:Boolean=false):MetricTone=when{
        n==null||!n.isFinite()->MetricTone.MUTED
        if(cell)bits(protection,1,2,4,5) else bits(protection,3,6)->MetricTone.RED
        if(cell)bits(warning,0,2,14) else bits(warning,1,3,15)->MetricTone.ORANGE
        else->MetricTone.NORMAL
    }
    fun batteryAlert(n:Double?,warning:Long,protection:Long,metric:SurfaceMetric,delta:Double,temp:Double,reminder:Boolean,enabled:Boolean):MetricTone{
        if(n==null||!n.isFinite())return MetricTone.MUTED
        val protected=when(metric){SurfaceMetric.DELTA->bits(protection,7);SurfaceMetric.MOS->bits(protection,10);else->bits(protection,8,9,11,12)}
        val warned=when(metric){SurfaceMetric.DELTA->bits(warning,4,28);SurfaceMetric.MOS->bits(warning,9);else->bits(warning,5,6,7,8)}
        if(protected)return MetricTone.RED
        if(warned||reminder)return MetricTone.ORANGE
        if(enabled&&metric!=SurfaceMetric.DELTA&&n<0)return MetricTone.BLUE
        return threshold(n,if(metric==SurfaceMetric.DELTA)delta else temp,false,enabled)
    }
    /** Keep actual safety transitions immediate; release SOC color only after 1% recovery. */
    fun stabilizeSoc(previous:MetricTone?,next:MetricTone,n:Double?):MetricTone{
        if(n==null||next==MetricTone.MUTED||next==MetricTone.NORMAL||next==MetricTone.RED)return next
        val boundary=when(previous){MetricTone.RED->10;MetricTone.ORANGE->20;MetricTone.YELLOW->30;else->return next}
        return if(n>boundary&&n<boundary+1.0)previous!! else next
    }
    fun argb(t:MetricTone,day:Boolean=false):Int=when(t){
        MetricTone.NORMAL->if(day)0xff182027.toInt()else 0xfff3f8fc.toInt()
        MetricTone.GREEN->if(day)0xff00694e.toInt()else 0xff39d5a0.toInt()
        MetricTone.BLUE->if(day)0xff1b5e9c.toInt()else 0xff64a8ff.toInt()
        MetricTone.YELLOW->if(day)0xff7d5e00.toInt()else 0xffedda57.toInt()
        MetricTone.ORANGE->if(day)0xff985000.toInt()else 0xffffb95c.toInt()
        MetricTone.RED->if(day)0xffae1820.toInt()else 0xffff767c.toInt()
        MetricTone.MUTED->if(day)0xff4f5e68.toInt()else 0xffa2b0bc.toInt()
    }
    private fun mix(a:Int,b:Int,t:Double):Int {
        val f=t.coerceIn(0.0,1.0)
        fun ch(shift:Int)=(((a ushr shift and 255)*(1-f)+(b ushr shift and 255)*f).toInt() shl shift)
        return 0xff000000.toInt() or ch(16) or ch(8) or ch(0)
    }
    fun speedArgb(n:Double?,estimated:Boolean,enabled:Boolean,day:Boolean):Int{
        val basic=speed(n,estimated,enabled)
        if(n==null||!n.isFinite()||estimated||!enabled)return argb(basic,day)
        return when{
            n<25->argb(MetricTone.GREEN,day)
            n<35->mix(argb(MetricTone.GREEN,day),argb(MetricTone.BLUE,day),(n-25)/10)
            n<55->argb(MetricTone.BLUE,day)
            n<65->mix(argb(MetricTone.BLUE,day),argb(MetricTone.ORANGE,day),(n-55)/10)
            else->argb(MetricTone.ORANGE,day)
        }
    }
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
                soc(v.soc?.toDouble(),v.rawSoc?.toDouble(),!live,protection,enabled).let{if(live&&it!=MetricTone.RED&&bits(v.warningBits,12,13))MetricTone.ORANGE else it}
            SurfaceMetric.CURRENT->power(v.current?.let{a->v.voltage?.let{a*it/1000}},o.powerLimit.toDouble(),enabled)
            SurfaceMetric.DELTA->batteryAlert(v.delta?.toDouble(),v.warningBits,v.protectionBits,metric,v.deltaAlert.toDouble(),v.tempAlert.toDouble(),v.deltaReminder,enabled)
            SurfaceMetric.TEMP,SurfaceMetric.MOS->batteryAlert((if(metric==SurfaceMetric.TEMP)v.temp else v.mos)?.toDouble(),v.warningBits,v.protectionBits,metric,v.deltaAlert.toDouble(),v.tempAlert.toDouble(),v.tempReminder,enabled)
            SurfaceMetric.VOLTAGE,SurfaceMetric.MIN,SurfaceMetric.MAX->if(!live)MetricTone.MUTED else voltage(if(metric==SurfaceMetric.VOLTAGE)v.voltage else 1.0,v.warningBits,v.protectionBits,metric!=SurfaceMetric.VOLTAGE)
            SurfaceMetric.AVERAGE,SurfaceMetric.RECENT->consumption(if(metric==SurfaceMetric.AVERAGE)v.averageConsumption else v.recentConsumption,v.consumption,enabled)
            SurfaceMetric.TRIP_REGEN->if(enabled&&(v.tripReturnedAh?:0.0)>0)MetricTone.GREEN else MetricTone.NORMAL
            else->MetricTone.NORMAL
        }
    }
}
