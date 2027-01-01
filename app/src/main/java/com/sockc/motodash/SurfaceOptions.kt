package com.sockc.motodash

import android.content.Context
import java.util.Locale

enum class SurfaceMetric(val label:String){
    SOC("电量"),RANGE("综合续航"),DYNAMIC("动态续航"),DELTA("压差"),VOLTAGE("总电压"),CURRENT("电流"),
    REMAIN("剩余容量"),CAPACITY("额定容量"),TEMP("电池温度"),MOS("MOS 温度"),DISTANCE("监控累计里程"),
    HISTORY("历史电耗"),RECENT("近10km电耗"),ENERGY("剩余估算能量"),PEAK("峰值功率"),AVERAGE("本次平均电耗"),MIN("最低电芯"),MAX("最高电芯"),
    TRIP_DISTANCE("本次里程"),TRIP_AH("本次净耗"),TRIP_EFF("本次电效"),TRIP_KWH("本次净电量"),TRIP_REGEN("本次充入"),
    R30("30km/h续航"),R40("40km/h续航"),R50("50km/h续航"),R60("60km/h续航"),R70("70km/h续航"),R80("80km/h续航");
    fun displayLabel(v:WebDashboardSnapshot):String=if(this==CAPACITY&&v.bmsFamily==BmsFamily.JK)if(v.capacityEstimated)"估算容量" else "BMS 满充容量" else label
    fun value(v:WebDashboardSnapshot):String{
        fun fmt(n:Double?,digits:Int,unit:String)=n?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%."+digits+"f",it)+unit}?:"—"
        return when(this){
            SOC->v.soc?.let{(if(v.capacityEstimated)"≈"else "")+"$it%"}?:"—";RANGE->(if(v.rangeReference&&v.range!=null)"≈" else "")+fmt(v.range,0," km");DYNAMIC->(if(v.recentRangeReference&&v.dynamicRange!=null)"≈" else "")+fmt(v.dynamicRange,0," km")
            DELTA->v.delta?.let{"$it mV"}?:"—";VOLTAGE->fmt(v.voltage,2," V");CURRENT->fmt(v.current,1," A")
            REMAIN->(if(v.capacityEstimated&&v.remaining!=null)"≈"else "")+fmt(v.remaining,1," Ah");CAPACITY->(if(v.capacityEstimated&&v.capacity!=null)"≈"else "")+fmt(v.capacity,1," Ah");TEMP->fmt(v.temp?.toDouble(),0," °C");MOS->fmt(v.mos?.toDouble(),0," °C")
            DISTANCE->fmt(v.distance,2," km");HISTORY->fmt(v.consumption,0," Wh/km");RECENT->fmt(v.recentConsumption,0," Wh/km")
            ENERGY->fmt(v.energyKwh,2," kWh");PEAK->fmt(v.peakPower,2," kW");AVERAGE->fmt(v.averageConsumption,0," Wh/km")
            MIN->v.minCell?:"—";MAX->v.maxCell?:"—"
            TRIP_DISTANCE->fmt(v.tripDistance,2," km");TRIP_AH->fmt(v.tripNetAh,2," Ah");TRIP_EFF->fmt(v.tripKmPerAh,2," km/Ah");TRIP_KWH->fmt(v.tripNetKwh,3," kWh");TRIP_REGEN->fmt(v.tripReturnedAh,2," Ah")
            else->fmt(v.speedRanges.firstOrNull{it.first==name.drop(1).toIntOrNull()}?.second,0," km")
        }
    }
}
data class SurfaceOptions(val compact:List<SurfaceMetric> = compactDefault,val wide:List<SurfaceMetric> = wideDefault,
    val brightness:Int=20,val opacity:Int=90,val speedLimit:Int=80,val powerLimit:Int=10,val topMetrics:List<SurfaceMetric> = topDefault,val bottomMetric:SurfaceMetric=SurfaceMetric.REMAIN,
    val curveWide:Boolean=false,val curveCompact:Boolean=false,val curveSeconds:Int=60,
    val curvePrimary:LiveMetric=LiveMetric.SPEED,val curveSecondary:LiveMetric?=LiveMetric.POWER,
    val curveArea:Boolean=false,val curveFixed:Boolean=false,val curveSwapColors:Boolean=false,
    val curveWideFields:List<SurfaceMetric> = curveWideDefault,val curveCompactFields:List<SurfaceMetric> = curveCompactDefault,
    val curveTopFields:List<SurfaceMetric> = curveTopDefault,val widePrimary:List<SurfaceMetric> = compact,val dynamicColors:Boolean=true,val theme:SurfaceView=if(curveWide)SurfaceView.CURVE else SurfaceView.POINTER,
    val styledWideFields:List<SurfaceMetric> = styledDefault,val styledCompactFields:List<SurfaceMetric> = styledCompactDefault,val gaugeColors:GaugeColors=GaugeColors(),
    val gtRegenLimit:Int=2,val gtAccentMode:Int=1,val gtSpeedAlert:Int=0){
    companion object{
        private val oldCurveWideDefault=listOf(SurfaceMetric.SOC,SurfaceMetric.RANGE,SurfaceMetric.TRIP_DISTANCE,SurfaceMetric.AVERAGE,SurfaceMetric.DELTA,SurfaceMetric.TEMP)
        val curveWideDefault=listOf(SurfaceMetric.VOLTAGE,SurfaceMetric.CURRENT,SurfaceMetric.TRIP_DISTANCE,SurfaceMetric.AVERAGE,SurfaceMetric.DELTA,SurfaceMetric.TEMP)
        val styledDefault=listOf(SurfaceMetric.VOLTAGE,SurfaceMetric.CURRENT,SurfaceMetric.DELTA,SurfaceMetric.TEMP)
        val gtWideDefault=gtWideFields(styledDefault)
        fun gtWideFields(saved:List<SurfaceMetric>):List<SurfaceMetric> =
            (saved.distinct().take(6)+listOf(SurfaceMetric.CURRENT,SurfaceMetric.AVERAGE,SurfaceMetric.TRIP_DISTANCE)+styledDefault+SurfaceMetric.entries).distinct().take(6)
        val curveTopDefault=listOf(SurfaceMetric.VOLTAGE,SurfaceMetric.TEMP,SurfaceMetric.DELTA)
        val styledCompactDefault=listOf(SurfaceMetric.TRIP_DISTANCE,SurfaceMetric.AVERAGE,SurfaceMetric.CURRENT,SurfaceMetric.TRIP_EFF)
        val curveCompactDefault=styledCompactDefault
        val topDefault=curveTopDefault
        val compactDefault=listOf(SurfaceMetric.SOC,SurfaceMetric.RANGE,SurfaceMetric.TRIP_DISTANCE)
        val wideDefault=listOf(SurfaceMetric.VOLTAGE,SurfaceMetric.CURRENT,SurfaceMetric.REMAIN,SurfaceMetric.TRIP_AH,SurfaceMetric.TEMP,SurfaceMetric.TRIP_EFF,SurfaceMetric.TRIP_DISTANCE,SurfaceMetric.DYNAMIC)
        private fun fieldPrefix(theme:SurfaceView)=if(theme==SurfaceView.POINTER||theme==SurfaceView.CURVE)"aa_" else "aa_theme_"+theme.name+"_"
        fun read(c:Context):SurfaceOptions{
            val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
            fun list(key:String,defaults:List<SurfaceMetric>):List<SurfaceMetric>{
                val parsed=p.getString(key,null)?.split(",")?.mapNotNull{n->SurfaceMetric.entries.firstOrNull{it.name==n}}
                return parsed?.takeIf{it.size==defaults.size&&it.distinct().size==it.size}?:defaults
            }
            fun top(key:String):List<SurfaceMetric>{
                val parsed=p.getString(key,null)?.split(",")?.mapNotNull{n->SurfaceMetric.entries.firstOrNull{it.name==n}}
                return if(parsed!=null&&parsed.size in 2..3&&parsed.distinct().size==parsed.size)(parsed+listOf(SurfaceMetric.DELTA)+topDefault+SurfaceMetric.entries).distinct().take(3) else topDefault
            }
            val theme=SurfaceView.entries.firstOrNull{it.name==p.getString("aa_dashboard_theme",null)&&it.page==SurfacePage.DASH}
                ?:if(p.getBoolean("aa_curve_wide",false))SurfaceView.CURVE else SurfaceView.POINTER
            val prefix=fieldPrefix(theme)
            // Preserve legacy stored lists; migrate customized non-primary fields into four footer slots.
            fun styled(key:String,old:List<SurfaceMetric>,defaults:List<SurfaceMetric>,fresh:List<SurfaceMetric> = styledDefault):List<SurfaceMetric>{
                val fallback=if(old==defaults)fresh else (old.filter{it!=SurfaceMetric.SOC&&it!=SurfaceMetric.RANGE}+styledDefault).distinct().take(4)
                if(theme==SurfaceView.GT&&key=="styled_wide"){
                    val parsed=p.getString(prefix+key,null)?.split(",")?.mapNotNull{n->SurfaceMetric.entries.firstOrNull{it.name==n}}
                    return gtWideFields(parsed?.takeIf{it.size in listOf(4,6)&&it.distinct().size==it.size}?:fallback)
                }
                return list(prefix+key,fallback)
            }
            return SurfaceOptions(list(prefix+"compact_metrics",compactDefault),list(prefix+"wide_metrics",wideDefault),
                p.getInt("aa_wall_brightness",20).coerceIn(0,40),p.getInt("aa_wall_opacity",90).coerceIn(75,100),
                p.getInt("aa_speed_scale",80).coerceIn(20,200),p.getInt("aa_power_scale",10).coerceIn(1,40),top(prefix+"top_metrics"),SurfaceMetric.entries.firstOrNull{it.name==p.getString(prefix+"bottom_metric",null)}?:SurfaceMetric.REMAIN,
                theme==SurfaceView.CURVE,theme==SurfaceView.CURVE,
                p.getInt("aa_curve_seconds",60).takeIf{it in listOf(30,60,180,300)}?:60,
                LiveMetric.entries.firstOrNull{it.name==p.getString("aa_curve_primary",null)}?:LiveMetric.SPEED,
                p.getString("aa_curve_secondary","POWER")?.let{n->LiveMetric.entries.firstOrNull{it.name==n}},
                p.getBoolean("aa_curve_area",false),p.getBoolean("aa_curve_fixed",false),p.getBoolean("aa_curve_swap_colors",false),
                list("aa_curve_wide_fields",curveWideDefault).let{if(it==oldCurveWideDefault)curveWideDefault else it},list("aa_curve_compact_fields",curveCompactDefault),top("aa_curve_top_fields"),list(prefix+"wide_primary_metrics",list(prefix+"compact_metrics",compactDefault)),p.getBoolean("aa_dynamic_colors",true),theme,
                styled("styled_wide",list(prefix+"wide_metrics",wideDefault),wideDefault),styled("styled_compact",list(prefix+"compact_metrics",compactDefault),compactDefault,styledCompactDefault),GaugeColors.decode(p.getString("aa_gauge_palette",null))?:GaugeColors(),p.getInt("aa_gt_regen_limit",2).coerceIn(1,10),p.getInt("aa_gt_accent_mode",1).coerceIn(0,9),p.getInt("aa_gt_speed_alert",0).takeIf{it==0||it in 20..200}?:0)
        }
    }
    fun withTheme(wide:Boolean,curve:Boolean)=withTheme(if(curve)SurfaceView.CURVE else SurfaceView.POINTER)
    fun withTheme(view:SurfaceView)=copy(curveWide=view==SurfaceView.CURVE,curveCompact=view==SurfaceView.CURVE,theme=view,styledWideFields=if(view==SurfaceView.GT)gtWideFields(styledWideFields)else styledWideFields.take(4))
    fun isCurve(wide:Boolean)=theme==SurfaceView.CURVE
    fun saveTheme(c:Context,wide:Boolean){c.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit().putString("aa_dashboard_theme",theme.name).putBoolean("aa_curve_wide",isCurve(true)).putBoolean("aa_curve_compact",isCurve(true)).apply()}
    fun save(c:Context){
        val prefix=fieldPrefix(theme)
        c.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit().putString(prefix+"compact_metrics",compact.joinToString(","){it.name})
            .putString(prefix+"wide_primary_metrics",widePrimary.joinToString(","){it.name}).putString(prefix+"wide_metrics",wide.joinToString(","){it.name}).putInt("aa_wall_brightness",brightness).putInt("aa_wall_opacity",opacity)
            .putInt("aa_speed_scale",speedLimit).putInt("aa_power_scale",powerLimit).putString(prefix+"top_metrics",topMetrics.joinToString(","){it.name}).putString(prefix+"bottom_metric",bottomMetric.name)
            .putString("aa_dashboard_theme",theme.name).putBoolean("aa_curve_wide",isCurve(true)).putBoolean("aa_curve_compact",isCurve(true)).putString("aa_gauge_palette",gaugeColors.encode()).putBoolean("aa_dynamic_colors",dynamicColors).putInt("aa_curve_seconds",curveSeconds)
            .putString("aa_curve_primary",curvePrimary.name).putString("aa_curve_secondary",curveSecondary?.name?:"OFF")
            .putBoolean("aa_curve_area",curveArea).putBoolean("aa_curve_fixed",curveFixed).putBoolean("aa_curve_swap_colors",curveSwapColors)
            .putString(prefix+"styled_wide",(if(theme==SurfaceView.GT)gtWideFields(styledWideFields)else styledWideFields.take(4)).joinToString(","){it.name}).putString(prefix+"styled_compact",styledCompactFields.joinToString(","){it.name})
            .putInt("aa_gt_regen_limit",gtRegenLimit.coerceIn(1,10)).putInt("aa_gt_accent_mode",gtAccentMode.coerceIn(0,9)).putInt("aa_gt_speed_alert",gtSpeedAlert.takeIf{it==0||it in 20..200}?:0)
            .putString("aa_curve_wide_fields",curveWideFields.joinToString(","){it.name}).putString("aa_curve_compact_fields",curveCompactFields.joinToString(","){it.name}).putString("aa_curve_top_fields",curveTopFields.joinToString(","){it.name}).apply()
    }
}


