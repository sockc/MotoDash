package com.sockc.motodash

import kotlin.math.abs

/** Visual-only GT split dial. Raw readings gate availability; animation never changes numbers or statistics. */
internal object GtCompactDial {
    const val START = 150f
    const val SWEEP = 240f
    const val ZERO_POWER = 225f
    const val REGEN_SWEEP = 75f

    data class Indicator(val start:Float,val sweep:Float,val color:Int,val available:Boolean)
    private fun mix(a:Int,b:Int,t:Double):Int {
        val f=t.coerceIn(0.0,1.0)
        fun ch(s:Int)=(((a ushr s and 255)*(1-f)+(b ushr s and 255)*f).toInt() shl s)
        return 0xff000000.toInt() or ch(16) or ch(8) or ch(0)
    }
    private fun purple(day:Boolean)=if(day)0xff7432be.toInt() else 0xffba70ff.toInt()
    private fun muted(day:Boolean)=if(day)0xff627384.toInt() else 0xff8795a6.toInt()
    fun speed(raw:Double?,arc:Double?,limit:Int,dynamic:Boolean,estimated:Boolean,day:Boolean):Indicator {
        val valid=raw?.isFinite()==true && limit>0
        if(!valid)return Indicator(START,0f,muted(day),false)
        val n=(arc?.takeIf{it.isFinite()}?:raw!!).coerceAtLeast(0.0)
        val violet=purple(day)
        val blue=if(day)0xff4745bd.toInt() else 0xff827bff.toInt()
        val orange=if(day)0xffa75800.toInt() else 0xffffb255.toInt()
        val red=if(day)0xffb62035.toInt() else 0xffff646a.toInt()
        val color=when{
            estimated->orange
            !dynamic->violet
            n<30->violet
            n<55->mix(violet,blue,(n-30)/25)
            n<75->mix(blue,orange,(n-55)/20)
            else->mix(orange,red,(n-75)/20)
        }
        return Indicator(START,(SWEEP*(n/limit).coerceIn(0.0,1.0)).toFloat(),color,true)
    }
    fun power(raw:Double?,arc:Double?,limit:Int,dynamic:Boolean,day:Boolean):Indicator {
        if(raw==null||!raw.isFinite()||limit<=0)return Indicator(ZERO_POWER,0f,muted(day),false)
        // Do not animate across zero in the wrong direction after a sign change.
        val n=arc?.takeIf{it.isFinite()&&it*raw>=0}?:raw
        val ratio=(abs(n)/limit).coerceIn(0.0,1.0)
        val regen=n<0
        val violet=purple(day)
        val green=if(day)0xff00804c.toInt() else 0xff36e8a1.toInt()
        val orange=if(day)0xffa75800.toInt() else 0xffffb255.toInt()
        val red=if(day)0xffb62035.toInt() else 0xffff646a.toInt()
        val color=when{
            !dynamic->violet
            regen->green
            ratio<.65->violet
            ratio<.85->mix(violet,orange,(ratio-.65)/.20)
            else->mix(orange,red,(ratio-.85)/.15)
        }
        val value=if(regen)-REGEN_SWEEP else SWEEP-REGEN_SWEEP
        return Indicator(ZERO_POWER,(ratio*value).toFloat(),color,true)
    }
}
