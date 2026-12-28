package com.sockc.motodash

import kotlin.math.abs

enum class SurfacePage(val label:String){ DASH("仪表"), RANGE("续航"), TRIP("行程"), BATTERY("电池") }

/** Same tab geometry for native drawing and hit testing, relative to safe host pixels. */
object SurfacePageLayout {
    // NavigationTemplate as TabContents needs Car API 7; API 6 only allows non-surface templates.
    fun nativeTabsSupported(hostApi:Int,enabled:Boolean)=enabled&&hostApi>=7
    fun content(area:ProbeRect,dpi:Int,wide:Boolean,nativeTabs:Boolean)=if(wide&&!nativeTabs)body(area,dpi) else area
    fun headerHeight(area:ProbeRect,dpi:Int):Int =
        maxOf((area.height*.147f).toInt(),(44f*(dpi.takeIf{it>0}?:160)/160f).toInt()).coerceIn(1,(area.height*.23f).toInt().coerceAtLeast(1))
    fun body(area:ProbeRect,dpi:Int)=ProbeRect(area.left,area.top+headerHeight(area,dpi),area.right,area.bottom)
    fun tab(area:ProbeRect,dpi:Int,x:Float,y:Float):SurfacePage?{
        if(!x.isFinite()||!y.isFinite()||x<area.left||x>=area.right||y<area.top||y>=area.top+headerHeight(area,dpi))return null
        return SurfacePage.entries.getOrNull(((x-area.left)*4/area.width).toInt())
    }
}
data class SurfaceTripSummary(val live:Boolean,val km:Double,val seconds:Double,val outAh:Double?,val netAh:Double?,val kmPerAh:Double?,val kwh:Double,val returnedAh:Double,val whPerKm:Double?,val averageKmh:Double?,val maxSpeed:Double,val estimated:Boolean=false,val samplingLabel:String?=null,val elapsedSeconds:Double?=null,val movingSeconds:Double?=null,val regenWh:Double?=null,val regenRate:Double?=null){
    companion object{
        fun from(r:SessionRecord,live:Boolean):SurfaceTripSummary {
            val bins=r.evidence?.bins?.filterKeys{it>=10}?.values?.filter{it.count>0&&it.inWh.isFinite()&&it.inWh>=0&&it.outWh.isFinite()&&it.outWh>=0}.orEmpty()
            val recovered=SharedEvidence.movingReturnWh(r)
            val discharged=bins.sumOf{it.outWh}
            return SurfaceTripSummary(live,r.km,r.seconds,r.dischargeAh,r.netAh,r.kmPerAh,r.netWh/1000,r.chargeAh,r.consumption,r.averageKmh,r.maxSpeed,r.estimatedMetrics,r.samplingLabel,
                (r.end-r.start).takeIf{it>=0}?.div(1000.0),r.movingSeconds,recovered,recovered?.takeIf{discharged>0}?.times(100)?.div(discharged))
        }
    }
}
/** Scroll distances are opposite finger motion; fling velocities follow finger motion.
 * Only one transition per continuous scroll, suppress its following fling. */
class SurfacePageController{
    var page=SurfacePage.DASH;private set
    var switches=0;private set
    private var dx=0f;private var dy=0f
    private var lastScroll:Long?=null
    private var consumed=false
    private var lastSwitch:Long?=null
    // Read-only page navigation follows the host area, never vehicle speed or GPS availability.
    fun available(wide:Boolean)=wide
    fun reset(){page=SurfacePage.DASH;clearGesture();lastSwitch=null}
    private fun clearGesture(){dx=0f;dy=0f;lastScroll=null;consumed=false}
    fun enforce(allowed:Boolean){if(!allowed)reset()}
    private fun select(next:SurfacePage,now:Long):Boolean{
        if(page==next)return false
        page=next;switches++;lastSwitch=now;return true
    }
    fun click(next:SurfacePage?,now:Long,allowed:Boolean):Boolean{
        if(!allowed||next==null)return false
        clearGesture();return select(next,now)
    }
    fun step(direction:Int,now:Long,allowed:Boolean):Boolean{
        if(!allowed||direction==0)return false
        return select(SurfacePage.entries[(page.ordinal+if(direction>0)1 else 3)%4],now)
    }
    private fun recent(now:Long)=lastSwitch?.let{now-it in 0..650}==true
    fun scroll(x:Float,y:Float,now:Long,threshold:Float,allowed:Boolean):Boolean{
        if(!allowed||!x.isFinite()||!y.isFinite())return false
        if(lastScroll?.let{now-it !in 0..350}!=false)clearGesture()
        lastScroll=now
        if(consumed)return false
        dx+=x;dy+=y
        if(abs(dx)<threshold||abs(dx)<abs(dy)*1.5f)return false
        consumed=true
        return !recent(now)&&step(if(dx>0)1 else -1,now,true)
    }
    fun fling(x:Float,y:Float,now:Long,threshold:Float,allowed:Boolean):Boolean{
        if(!allowed||!x.isFinite()||!y.isFinite()||recent(now))return false
        if(consumed&&lastScroll?.let{now-it in 0..650}==true)return false
        if(abs(x)<threshold||abs(x)<abs(y)*1.5f)return false
        clearGesture();return step(if(x<0)1 else -1,now,true)
    }
}


