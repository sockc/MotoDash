package com.sockc.motodash

import kotlin.math.*
import kotlin.random.Random

/** Presentation only. No transport, session or control changes. */
internal enum class GtInputMode { UNKNOWN, REGEN, CHARGING }
internal enum class GtLamp { VEHICLE, GPS, BMS, SPEED, REGEN, CHARGE, TEMP, WARNING }
internal fun gtInputMode(power:Double?,speed:Double?,chargeSession:Boolean,chargerReported:Boolean=false):GtInputMode=when{
    power==null||!power.isFinite()||power>=-.02->GtInputMode.UNKNOWN
    chargeSession&&chargerReported&&(speed==null||speed<2.0)->GtInputMode.CHARGING
    speed!=null&&speed.isFinite()&&speed>=2.0&&!chargeSession->GtInputMode.REGEN
    else->GtInputMode.UNKNOWN
}
internal object GtIndicators{
    fun tones(v:WebDashboardSnapshot,o:SurfaceOptions):Map<GtLamp,MetricTone>{
        val live=v.power!=null&&v.power.isFinite()
        val mode=gtInputMode(v.power,v.speed.takeUnless{v.speedEstimated},v.gtChargeSession,v.gtExternalCharge)
        val t=MetricColorEngine.surface(SurfaceMetric.TEMP,v,o)
        val d=MetricColorEngine.surface(SurfaceMetric.DELTA,v,o)
        val mos=MetricColorEngine.surface(SurfaceMetric.MOS,v,o)
        val warning=if(!live)MetricTone.MUTED else if(v.protectionBits!=0L||v.state=="protection")MetricTone.RED
            else if(v.state=="warning"||d in listOf(MetricTone.ORANGE,MetricTone.RED)||t in listOf(MetricTone.ORANGE,MetricTone.RED)||mos in listOf(MetricTone.ORANGE,MetricTone.RED))MetricTone.ORANGE else MetricTone.MUTED
        return mapOf(
            GtLamp.VEHICLE to if(v.gtVehicleConnected)MetricTone.BLUE else MetricTone.MUTED,
            GtLamp.GPS to if(v.speed!=null&&!v.speedEstimated&&v.speedSource in listOf(SpeedSource.GPS,SpeedSource.FUSED))MetricTone.BLUE else MetricTone.MUTED,
            GtLamp.BMS to if(live)MetricTone.BLUE else MetricTone.MUTED,
            GtLamp.SPEED to if(o.gtSpeedAlert>0&&v.speed?.let{it.isFinite()&&it>o.gtSpeedAlert}==true)MetricTone.ORANGE else MetricTone.MUTED,
            GtLamp.REGEN to if(mode==GtInputMode.REGEN)MetricTone.GREEN else MetricTone.MUTED,
            GtLamp.CHARGE to if(mode==GtInputMode.CHARGING)MetricTone.GREEN else MetricTone.MUTED,
            GtLamp.TEMP to if(t==MetricTone.RED||mos==MetricTone.RED)MetricTone.RED else if(t==MetricTone.ORANGE||mos==MetricTone.ORANGE)MetricTone.ORANGE else MetricTone.MUTED,
            GtLamp.WARNING to warning)
    }
}

/** Independent per-side random choices from eight colors; no consecutive repeats.
 * Time is monotonic. A stable handoff starts from the previous color. */
internal class GtDecorColors {
    companion object{
        val names=listOf("电光紫","冰晶蓝","科技青","翡翠绿","玫瑰粉","熔岩橙","香槟金","冰川白")
        val palette=listOf(0xB568FF,0x68A9FF,0x38D9EA,0x34D399,0xF472B6,0xFB923C,0xF5C96B,0xE2E8F0)
        fun mix(a:Int,b:Int,t:Float):Int{
            fun ch(shift:Int)=(((a ushr shift and 255)*(1-t)+(b ushr shift and 255)*t).roundToInt() shl shift)
            return 0xff000000.toInt() or ch(16) or ch(8) or ch(0)
        }
    }
    private val last=longArrayOf(Long.MIN_VALUE,Long.MIN_VALUE)
    private val previous=intArrayOf(0,4)
    private val current=intArrayOf(0,4)
    fun color(mode:Int,side:Int,now:Long,day:Boolean):Int{
        val lane=side.coerceIn(0,1)
        val n=when{
            mode==0->0xff000000.toInt() or palette[if(lane==0)0 else 4]
            mode in 2..9->0xff000000.toInt() or palette[mode-2]
            else->{
                val slot=now.coerceAtLeast(0L)/5000L
                if(last[lane]!=slot){
                    val seed=slot xor if(lane==0)0x13579L else 0x24680L
                    previous[lane]=current[lane]
                    current[lane]=(current[lane]+Random(seed).nextInt(1,palette.size))%palette.size
                    if(last[lane]==Long.MIN_VALUE||slot<last[lane])previous[lane]=current[lane]
                    last[lane]=slot
                }
                mix(palette[previous[lane]],palette[current[lane]],((now.coerceAtLeast(0L)%5000L)/1000f).coerceIn(0f,1f))
            }
        }
        // Keep this decorative ring below the visual prominence of semantic alerts.
        return if(day)mix(n,0,.32f)else mix(n,0,.10f)
    }
}

/** Fast expansion, delayed contraction; each physical axis updates independently. */
internal class GtAutoScale(private val power:Boolean){
    var current:Pair<Double,Double>?=null;private set
    private var lowSince:Long?=null
    private var highSince:Long?=null
    private var lastAt:Long?=null
    fun update(values:List<Double>,now:Long):Pair<Double,Double>?{
        val clean=values.filter{it.isFinite()&& (power||it>=0)}
        if(clean.isEmpty()){current=null;lowSince=null;highSince=null;lastAt=now;return null}
        if(lastAt?.let{now<it}==true){current=null;lowSince=null;highSince=null};lastAt=now
        val lo=if(power)minOf(-1.0,floor(clean.minOrNull()!!))else 0.0
        val hi=if(power)maxOf(1.0,ceil(clean.maxOrNull()!!))else maxOf(10.0,ceil(clean.maxOrNull()!!/10)*10)
        val old=current?:return (lo to hi).also{current=it}
        var a=old.first;var b=old.second
        if(lo<a){a=lo;lowSince=null}else if(lo>a){
            if(lowSince==null)lowSince=now
            if(now-lowSince!!>=5000){a=lo;lowSince=null}
        }else lowSince=null
        if(hi>b){b=hi;highSince=null}else if(hi<b){
            if(highSince==null)highSince=now
            if(now-highSince!!>=5000){b=hi;highSince=null}
        }else highSince=null
        return (a to b).also{current=it}
    }
}
internal data class GtRc2Dials(val left:Float,val right:Float,val cy:Float,val r:Float,val pr:Float){
    companion object{
        // Full screen: reclaim the central SOC/range area, constrain the decorated envelope.
        fun wide(x:Float,w:Float,art:Float,safe:Float,bottom:Float,g:Float):GtRc2Dials{
            val left=x+w*.266f;val right=x+w*.756f
            val rad=minOf(w*.223f,(left-x-g)/1.14f,(x+w-right-g)*1.18f/1.14f,
                (right-left-g)*1.18f/(2.18f*1.14f),(bottom-art)/1.71f,(bottom-safe)/1.40f).coerceAtLeast(1f)
            val cy=minOf(bottom-rad*.57f,maxOf(art+rad*1.14f,safe+rad*.61f))
            return GtRc2Dials(left,right,cy,rad,rad/1.18f)
        }
        // Use the previous compact diameter. Reclaim only the spare vertical gap.
        fun compact(x:Float,w:Float,art:Float,oldMain:Float):GtRc2Dials{
            val mh=(oldMain-art).coerceAtLeast(1f)
            val r=min(w*.222f,mh*.51f);val pr=min(w*.187f,mh*.43f)
            return GtRc2Dials(x+w*.263f,x+w*.758f,art+r*1.13f,r,pr)
        }
    }
}
