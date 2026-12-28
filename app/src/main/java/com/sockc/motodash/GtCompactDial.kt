package com.sockc.motodash

import kotlin.math.abs

/** Visual-only GT split dial. Raw readings gate availability; animation never changes numbers or statistics. */
internal object GtCompactDial {
    const val START = 150f
    const val SWEEP = 240f
    const val ZERO_POWER = 198f
    const val REGEN_SWEEP = 48f

    data class Indicator(val start:Float,val sweep:Float,val color:Int,val available:Boolean)
    private fun purple(day:Boolean)=if(day)0xff7432be.toInt() else 0xffba70ff.toInt()
    private fun muted(day:Boolean)=if(day)0xff627384.toInt() else 0xff8795a6.toInt()
    fun speed(raw:Double?,arc:Double?,limit:Int,dynamic:Boolean,estimated:Boolean,day:Boolean,profile:GaugeColors=GaugeColors()):Indicator {
        val valid=raw?.isFinite()==true && limit>0
        if(!valid)return Indicator(START,0f,muted(day),false)
        val n=(arc?.takeIf{it.isFinite()}?:raw!!).coerceAtLeast(0.0)
        val color=profile.speedColor(raw,estimated,dynamic,day,purple(day),muted(day))
        return Indicator(START,(SWEEP*(n/limit).coerceIn(0.0,1.0)).toFloat(),color,true)
    }
    fun power(raw:Double?,arc:Double?,limit:Int,dynamic:Boolean,day:Boolean,profile:GaugeColors=GaugeColors(),regenLimit:Int=2):Indicator {
        if(raw==null||!raw.isFinite()||limit<=0)return Indicator(ZERO_POWER,0f,muted(day),false)
        // Do not animate across zero in the wrong direction after a sign change.
        val n=arc?.takeIf{it.isFinite()&&it*raw>=0}?:raw
        val ratio=(abs(n)/(if(n<0)regenLimit.coerceAtLeast(1)else limit)).coerceIn(0.0,1.0)
        val regen=n<0
        val color=profile.powerColor(raw,dynamic,day,purple(day),muted(day))
        val value=if(regen)-REGEN_SWEEP else SWEEP-REGEN_SWEEP
        return Indicator(ZERO_POWER,(ratio*value).toFloat(),color,true)
    }
}

