package com.sockc.motodash

import kotlin.math.roundToInt

/** Visual scale only: speed colors are not legal/safe speed limits or warnings. */
object SurfaceGaugeColors {
    private fun mix(a:Int,b:Int,t:Double):Int {
        fun channel(shift:Int)=(((a ushr shift) and 255)+(((b ushr shift) and 255)-((a ushr shift) and 255))*t).roundToInt()
        return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
    private fun scale(value:Double?,stops:List<Pair<Double,Int>>):Int {
        if(value==null||!value.isFinite())return stops.first().second
        if(value<=stops.first().first)return stops.first().second
        for(i in 1 until stops.size){
            val (lo,a)=stops[i-1];val (hi,b)=stops[i]
            if(value<=hi)return mix(a,b,(value-lo)/(hi-lo))
        }
        return stops.last().second
    }
    private fun gray(day:Boolean)=if(day)0xff526575.toInt() else 0xffa4b4c3.toInt()
    private fun green(day:Boolean)=if(day)0xff007858.toInt() else 0xff42e3b0.toInt()
    private fun cyan(day:Boolean)=if(day)0xff007e91.toInt() else 0xff43d9ec.toInt()
    private fun blue(day:Boolean)=if(day)0xff075da8.toInt() else 0xff69b5ff.toInt()
    private fun amber(day:Boolean)=if(day)0xff995500.toInt() else 0xffffd071.toInt()
    fun speed(value:Double?,day:Boolean)=scale(value,listOf(
        0.0 to gray(day), 5.0 to green(day),25.0 to green(day),45.0 to cyan(day),
        65.0 to blue(day),75.0 to amber(day)))
    fun power(value:Double?,day:Boolean):Int {
        if(value==null||!value.isFinite())return gray(day)
        return if(value<0)scale(-value,listOf(0.0 to gray(day),0.05 to gray(day),0.3 to green(day)))
        else scale(value,listOf(0.0 to gray(day),0.05 to gray(day),0.3 to blue(day),
            4.0 to blue(day),8.0 to amber(day)))
    }
}
