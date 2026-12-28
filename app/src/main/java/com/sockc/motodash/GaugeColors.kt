package com.sockc.motodash

import java.util.Locale
import kotlin.math.roundToInt

/** Display-only values, independent of gauge scale, telemetry and learning. */
data class GaugeStop(val at:Double,val rgb:Int)
data class GaugeColors(
    val speed:List<GaugeStop> = defaults(listOf(0.0,20.0,40.0,60.0,75.0)),
    val power:List<GaugeStop> = defaults(listOf(0.0,2.0,4.0,6.0,8.0)),
    val regen:Int=0x34D399,
    val gradient:Boolean=true
){
    companion object{
        val presets=listOf(0xA78BFA,0x60A5FA,0x2DD4BF,0xFACC15,0xFB7185,0x34D399,0xF97316,0xFFFFFF)
        private fun defaults(points:List<Double>)=points.mapIndexed{i,n->GaugeStop(n,presets[i])}
        fun valid(stops:List<GaugeStop>,max:Double)=stops.size in 2..8 && stops.first().at==0.0 &&
            stops.all{it.at.isFinite()&&it.at in 0.0..max&&it.rgb in 0..0xFFFFFF} &&
            stops.zipWithNext().all{(a,b)->a.at<b.at}
        fun hex(rgb:Int)=String.format(Locale.ROOT,"%06X",rgb and 0xFFFFFF)
        fun parseHex(value:String)=value.removePrefix("#").takeIf{it.matches(Regex("[0-9a-fA-F]{6}"))}?.toIntOrNull(16)
        fun decode(value:String?):GaugeColors?=runCatching{
            require(value!=null)
            val a=value.split("|");require(a.size==4 && a[0] in listOf("0","1"))
            fun read(s:String)=s.split(",").map{val pair=it.split(":");require(pair.size==2);GaugeStop(pair[0].toDouble(),requireNotNull(parseHex(pair[1])))}
            val s=read(a[1]);val p=read(a[2]);require(valid(s,200.0)&&valid(p,40.0))
            GaugeColors(s,p,requireNotNull(parseHex(a[3])),a[0]=="1")
        }.getOrNull()
        fun speedText(n:Double?,estimated:Boolean):String=if(n==null||!n.isFinite())"—" else (if(estimated)"≈" else "")+String.format(Locale.ROOT,"%.0f",n)
    }
    fun encode():String{
        fun write(s:List<GaugeStop>)=s.joinToString(","){it.at.toString()+":"+hex(it.rgb)}
        return listOf(if(gradient)"1" else "0",write(speed),write(power),hex(regen)).joinToString("|")
    }
    private fun mix(a:Int,b:Int,t:Double):Int{
        fun ch(shift:Int)=(((a shr shift and 255)*(1-t)+(b shr shift and 255)*t).roundToInt() shl shift)
        return ch(16) or ch(8) or ch(0)
    }
    private fun ramp(stops:List<GaugeStop>,v:Double):Int{
        val i=stops.indexOfLast{it.at<=v}.coerceAtLeast(0)
        val a=stops[i];val b=stops.getOrNull(i+1)?:return a.rgb
        return if(gradient)mix(a.rgb,b.rgb,((v-a.at)/(b.at-a.at)).coerceIn(0.0,1.0)) else a.rgb
    }
    // Preserve hue while ensuring light-background readability.
    private fun visible(rgb:Int,day:Boolean):Int{
        val n=rgb and 0xFFFFFF
        val lum=(n shr 16 and 255)*.2126+(n shr 8 and 255)*.7152+(n and 255)*.0722
        val adjusted=if(day&&lum>115)mix(n,0,(1-115/lum)) else if(!day&&lum<80)mix(n,0xFFFFFF,(80-lum)/(255-lum)) else n
        return 0xFF000000.toInt() or adjusted
    }
    fun speedColor(n:Double?,estimated:Boolean,enabled:Boolean,day:Boolean,fallback:Int,muted:Int):Int=when{
        n==null||!n.isFinite()->muted
        estimated->if(day)0xFF536170.toInt() else 0xFFDCE3EA.toInt()
        !enabled->fallback
        else->visible(ramp(speed,n),day)
    }
    fun powerColor(n:Double?,enabled:Boolean,day:Boolean,fallback:Int,muted:Int):Int=when{
        n==null||!n.isFinite()->muted
        !enabled->fallback
        n<0->visible(regen,day)
        else->visible(ramp(power,n),day)
    }
}
