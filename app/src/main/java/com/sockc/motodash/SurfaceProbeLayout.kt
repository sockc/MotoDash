package com.sockc.motodash

data class ProbeRect(val left:Int,val top:Int,val right:Int,val bottom:Int){
    val width get()=(right-left).coerceAtLeast(0)
    val height get()=(bottom-top).coerceAtLeast(0)
    val usable get()=width>0&&height>0
    fun intersect(other:ProbeRect)=ProbeRect(maxOf(left,other.left),maxOf(top,other.top),minOf(right,other.right),minOf(bottom,other.bottom))
    override fun toString()="$left,$top,$right,$bottom"
}
data class ProbeLayout(val bounds:ProbeRect,val wide:Boolean,val topBand:ProbeRect?=null)
object SurfaceProbeLayout{
    fun showCompactTrip(width:Int,height:Int,dpi:Int):Boolean{
        val d=(dpi.takeIf{it>0}?:160)/160f
        return width/d>=230&&height/d>=230
    }
    fun statusHeight(height:Int,dpi:Int):Int{
        val d=(dpi.takeIf{it>0}?:160)/160f
        return minOf((26*d).toInt(),(height*.105f).toInt()).coerceAtLeast(1)
    }
    fun calculate(width:Int,height:Int,dpi:Int,visible:ProbeRect?,stable:ProbeRect?):ProbeLayout?{
        if(width<=0||height<=0)return null
        val full=ProbeRect(0,0,width,height)
        var area=full
        // Empty/null rectangles mean that no usable area was communicated yet.
        // Never paint text outside a non-empty host-provided rectangle.
        if(visible!=null&&visible.usable)area=area.intersect(visible)
        if(stable!=null&&stable.usable)area=area.intersect(stable)
        if(visible?.usable!=true&&stable?.usable!=true)area=ProbeRect(width/10,height/10,width-width/10,height-height/10)
        if(!area.usable)return null
        val density=(dpi.takeIf{it>0}?:160)/160f
        // Only reclaim a band that the host explicitly guarantees visible, and
        // only above the stable core. No speculative text behind the action strip.
        val upper=visible?.takeIf{it.usable}?.intersect(full)?.let{
            ProbeRect(area.left,it.top,area.right,area.top).intersect(it)
        }?.takeIf{it.usable&&it.height/density>=30&&it.width/density>=220}
        // Split cards are identified by their share of the actual surface, not by
        // absolute pixels (a large split card must never become a full-screen page).
        val wide=area.width>=width*.72f&&area.width/density>=600&&area.height/density>=220&&area.width>=area.height*1.10f
        return ProbeLayout(area,wide,upper)
    }
}

// This is a parked/bench-calibrated visual-only expansion, not a host guarantee.
// It is intentionally limited to the exact reported native-tabs geometry.
data class SurfaceExpansionPlan(val body:ProbeRect,val statusBand:ProbeRect?,val mode:String)
object SurfaceExpansion{
    fun plan(layout:ProbeLayout,width:Int,height:Int,dpi:Int,visible:ProbeRect?,stable:ProbeRect?,
             hostApi:Int,nativeTabs:Boolean,enabled:Boolean):SurfaceExpansionPlan{
        val safe=layout.bounds
        val confirmed=layout.topBand?.takeIf{it.left==safe.left&&it.right==safe.right&&it.bottom==safe.top}
        if(layout.wide&&confirmed!=null)
            return SurfaceExpansionPlan(ProbeRect(safe.left,maxOf(confirmed.top,safe.top-(64*(if(dpi>0)dpi/160f else 1f)).toInt()),safe.right,safe.bottom),null,"host-visible")
        fun statusRight(band:ProbeRect):ProbeRect?{
            // The host may expand its menu to "See Update"; reserve 58% of the card.
            val left=band.left+(band.width*.58f).toInt()
            val inset=(band.height*.12f).toInt().coerceAtLeast(2)
            return ProbeRect(left,band.top+inset,band.right-inset,band.bottom-inset)
                .takeIf{it.usable&&it.width>=70&&it.height>=20}
        }
        if(!layout.wide&&confirmed!=null)
            return SurfaceExpansionPlan(safe,statusRight(confirmed),"host-visible")
        val exact=enabled&&nativeTabs&&hostApi==7&&width==640&&height==410&&dpi==140&&visible==safe&&stable==safe
        if(exact&&layout.wide&&safe==ProbeRect(11,162,629,399))
            return SurfaceExpansionPlan(ProbeRect(11,106,629,399),null,"calibrated-wide")
        if(exact&&!layout.wide&&safe.width in 300..365&&safe.top in 80..100&&safe.bottom in 375..399)
            // Calibrated vertical geometry, relative horizontal placement on either side.
            // Only a redundant status hint is drawn here, never a critical metric.
            return SurfaceExpansionPlan(safe,statusRight(ProbeRect(safe.left,safe.top-66,safe.right,safe.top-10)),"calibrated-compact-status")
        return SurfaceExpansionPlan(safe,null,"safe")
    }
}

// Equal rows across the expanded body. Keep first-row value baselines in
// the reliable core even if the host temporarily overlays the upper band.
data class SurfaceMetricRows(val top:Float,val height:Float,val gap:Float){
    fun rowTop(index:Int)=top+index*(height+gap)
}
object SurfaceMetricGrid{
    fun rows(top:Float,bottom:Float,gap:Float,count:Int,safeTop:Int):SurfaceMetricRows{
        require(count>0)
        val available=(bottom-top-gap*(count-1)).coerceAtLeast(1f)
        // t + .78*(bottom-t-gaps)/count >= safeTop
        val ratio=.78f/count
        val first=maxOf(top,(safeTop-ratio*(bottom-gap*(count-1)))/(1-ratio))
            .coerceAtMost((bottom-gap*(count-1)-count).coerceAtLeast(top))
        return SurfaceMetricRows(first,((bottom-first-gap*(count-1))/count).coerceAtLeast(available/count*0.01f),gap)
    }
}


/** Equal lower rows, reserve the rest for the two gauges. */
data class CompactDashboardRows(val gaugeBottom:Float,val statTop:Float,val rowHeight:Float,val tripTop:Float?,val capacityTop:Float,val bottom:Float)
object CompactDashboardLayout{
    fun rows(top:Float,bottom:Float,gap:Float,trip:Boolean):CompactDashboardRows{
        val h=(bottom-top).coerceAtLeast(1f)
        val g=gap.coerceIn(0f,h*.025f)
        val rowH=h*(if(trip).13f else .17f)
        val capacityH=h*.13f
        val capacityTop=bottom-capacityH
        val second=if(trip)capacityTop-g-rowH else null
        val statTop=(second?:capacityTop)-g-rowH
        return CompactDashboardRows(statTop-g,statTop,rowH,second,capacityTop,bottom)
    }
}

