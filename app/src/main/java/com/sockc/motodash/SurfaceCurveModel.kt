package com.sockc.motodash

enum class CurveArrangement{WIDE,COMPACT_SIDE,COMPACT_STACK,TINY}
data class CurveSlots(val core:ProbeRect,val chart:ProbeRect,val footer:ProbeRect,val arrangement:CurveArrangement)
object SurfaceCurveModel{
    fun layout(r:ProbeRect):CurveSlots{
        val w=r.width;val h=r.height
        val ratio=w.toDouble()/h.coerceAtLeast(1)
        val a=when{w<135||h<110||ratio<0.8->CurveArrangement.TINY;ratio>=1.8->CurveArrangement.WIDE;ratio>=1.3->CurveArrangement.COMPACT_SIDE;else->CurveArrangement.COMPACT_STACK}
        val bottom=r.bottom-(h*if(a==CurveArrangement.TINY).23 else .19).toInt()
        val footer=ProbeRect(r.left,bottom,r.right,r.bottom)
        return if(a==CurveArrangement.WIDE||a==CurveArrangement.COMPACT_SIDE){
            val right=r.left+(w*if(a==CurveArrangement.WIDE).29 else .36).toInt()
            CurveSlots(ProbeRect(r.left,r.top,right,bottom),ProbeRect(right,r.top,r.right,bottom),footer,a)
        }else{
            val top=r.top+(h*if(a==CurveArrangement.TINY).39 else .35).toInt()
            CurveSlots(ProbeRect(r.left,r.top,r.right,top),ProbeRect(r.left,top,r.right,bottom),footer,a)
        }
    }
    fun runs(points:List<LiveDetailPoint>,metric:LiveMetric,now:Long,seconds:Int):List<List<Pair<Long,Double>>>{
        val start=now-seconds*1000L
        val result=mutableListOf<List<Pair<Long,Double>>>()
        var run=mutableListOf<Pair<Long,Double>>()
        fun end(){if(run.isNotEmpty())result+=run;run=mutableListOf()}
        for(p in points){
            if(p.at<start||p.at>now)continue
            val v=metric.value(p)?.takeIf{it.isFinite()}
            if(v==null){end();continue}
            if(run.lastOrNull()?.let{p.at-it.first !in 1..2500}==true)end()
            run+=p.at to v
        }
        end();return result
    }
    fun scale(metric:LiveMetric,values:List<Double>,fixed:Boolean,speedLimit:Int,powerLimit:Int):Pair<Double,Double>{
        val lo=values.minOrNull()?:0.0;val hi=values.maxOrNull()?:0.0
        return when(metric){
            LiveMetric.SPEED->0.0 to maxOf(20.0,if(fixed)speedLimit.toDouble() else kotlin.math.ceil(hi/20)*20,hi)
            LiveMetric.POWER,LiveMetric.CURRENT->{
                val step=if(metric==LiveMetric.POWER)1.0 else 10.0
                val upper=maxOf(step,if(fixed&&metric==LiveMetric.POWER)powerLimit.toDouble()else kotlin.math.ceil(hi/step)*step,hi)
                val lower=minOf(-step,kotlin.math.floor(lo/step)*step,lo)
                lower to upper
            }
            LiveMetric.SOC->0.0 to 100.0
            else->{val margin=maxOf((hi-lo)*.1,if(metric==LiveMetric.VOLTAGE||metric==LiveMetric.REMAINING).1 else 1.0);lo-margin to hi+margin}
        }
    }
}

/** Shared field identity for native drawing and the phone preview. */
enum class SurfaceFieldGroup { PRIMARY, SIDE, TOP, BOTTOM, CURVE_WIDE, CURVE_COMPACT, CURVE_TOP, STYLED_WIDE, STYLED_COMPACT }
data class SurfaceFieldSlot(val group:SurfaceFieldGroup,val index:Int)
data class SurfaceFieldHit(val slot:SurfaceFieldSlot,val rect:ProbeRect)
object SurfaceThemeTap {
    // Surface clicks only in the core's large-number region, not charts or metrics.
    fun core(area:ProbeRect,wide:Boolean,curve:Boolean,dpi:Int,nativeTabs:Boolean):ProbeRect {
        val body=SurfacePageLayout.content(area,dpi,wide,nativeTabs)
        if(curve)return SurfaceCurveModel.layout(body).core
        val top=body.top+if(wide)0 else SurfaceProbeLayout.statusHeight(body.height,dpi)
        val right=if(wide)body.left+(body.width*.57f).toInt() else body.right
        return ProbeRect(body.left,top,right,top+((body.bottom-top)*if(wide).62f else .42f).toInt())
    }
    fun contains(r:ProbeRect,x:Float,y:Float)=x.isFinite()&&y.isFinite()&&x>=r.left&&x<r.right&&y>=r.top&&y<r.bottom
}
