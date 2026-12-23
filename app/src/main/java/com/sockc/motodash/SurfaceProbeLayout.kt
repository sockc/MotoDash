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
    fun showCompactTrip(width:Int,height:Int,dpi:Int,hasTopBand:Boolean):Boolean{
        val d=(dpi.takeIf{it>0}?:160)/160f
        return !hasTopBand&&width/d>=230&&height/d>=230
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
        return ProbeLayout(area,area.width/density>=600&&area.height/density>=220,upper)
    }
}
