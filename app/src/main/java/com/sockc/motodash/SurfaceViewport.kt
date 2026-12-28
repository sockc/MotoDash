package com.sockc.motodash

import kotlin.math.min

/** All consumers receive one approved viewport. The stable area is retained for hit
 * testing and critical warnings; no page recalculates its own top inset. */
data class SurfaceGeometry(
    val width:Int,val height:Int,val dpi:Int,val visible:ProbeRect?,val stable:ProbeRect?,
    val hostApi:Int=7,val nativeTabs:Boolean=true,val calibrated:Boolean=true
){
    fun viewport(canvasWidth:Int=width,canvasHeight:Int=height):SurfaceViewport?{
        val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)?:return null
        val plan=SurfaceExpansion.plan(layout,width,height,dpi,visible,stable,hostApi,nativeTabs,calibrated)
        val canvas=ProbeRect(0,0,canvasWidth,canvasHeight)
        val safe=layout.bounds.intersect(canvas).takeIf{it.usable}?:return null
        val body=plan.body.intersect(canvas).takeIf{it.usable}?:return null
        val band=plan.statusBand?.intersect(canvas)?.takeIf{it.usable}
        return SurfaceViewport(safe,body,band,layout.wide,dpi,nativeTabs,plan.mode)
    }

    companion object{
        fun sample(wide:Boolean,width:Int=640,height:Int=410,dpi:Int=140):SurfaceGeometry{
            val base=if(wide)ProbeRect(11,162,629,399)else ProbeRect(20,87,349,388)
            val area=ProbeRect(base.left*width/640,base.top*height/410,base.right*width/640,base.bottom*height/410)
            return SurfaceGeometry(width,height,dpi,area,area)
        }
        /** Parse the last real host geometry. Never infer expanded bounds from a
         * screenshot or scale a calibrated extension to another host. */
        fun recorded(report:String?,wide:Boolean,calibrated:Boolean):SurfaceGeometry?{
            if(report==null)return null
            val dimensions=Regex("""surface=(\d+)x(\d+) dpi=(\d+)""").find(report)?:return null
            val (w,h,d)=dimensions.destructured
            val width=w.toIntOrNull()?.takeIf{it in 100..4096}?:return null
            val height=h.toIntOrNull()?.takeIf{it in 100..2160}?:return null
            val density=d.toIntOrNull()?.takeIf{it in 72..640}?:return null
            fun rect(name:String):ProbeRect?{
                val match=Regex("""\b$name=(-?\d+),(-?\d+),(-?\d+),(-?\d+)""").find(report)?:return null
                val nums=match.groupValues.drop(1).map{it.toIntOrNull()?:return null}
                return ProbeRect(nums[0],nums[1],nums[2],nums[3]).takeIf{it.usable}
            }
            val visible=rect("visible")?:return null
            val stable=rect("stable")?:return null
            val api=Regex("""hostApi=(\d+)""").find(report)?.groupValues?.get(1)?.toIntOrNull()?:0
            return SurfaceGeometry(width,height,density,visible,stable,api,report.contains("navigation=native-tabs"),calibrated)
                .takeIf{it.viewport()?.wide==wide}
        }
    }
}
data class SurfaceViewport(val safe:ProbeRect,val body:ProbeRect,val statusBand:ProbeRect?,val wide:Boolean,val dpi:Int,val nativeTabs:Boolean,val mode:String){
    val content get()=SurfacePageLayout.content(body,dpi,wide,nativeTabs)
    val crop get()=if(wide)body else ProbeRect(body.left,statusBand?.top?:body.top,body.right,body.bottom)
}

/** A single sizing policy for every non-dashboard page and every resolution. */
data class SurfaceDetailLayout(val bounds:ProbeRect,val gap:Float,val headerHeight:Float,val footerHeight:Float){
    val top get()=bounds.top+headerHeight+gap
    val bottom get()=bounds.bottom-footerHeight-gap
    val headerBaseline get()=bounds.top+headerHeight*.80f
    val footerBaseline get()=bounds.bottom-gap
    val headerText get()=headerHeight*.78f
    val footerText get()=min(footerHeight*.85f,bounds.width*.031f)
    fun rows(start:Float,end:Float,count:Int):Float=(end-start).coerceAtLeast(0f)/count.coerceAtLeast(1)
    fun columns(preferred:Int,minimum:Int=2):Int{
        // Very narrow or nearly square full screens get fewer columns to avoid
        // text squeezing. Wide screens preserve the existing 4x4/5-column grids.
        val ratio=bounds.width.toFloat()/bounds.height.coerceAtLeast(1)
        return if(ratio<1.45f) (preferred-1).coerceAtLeast(minimum) else preferred
    }
    companion object{
        fun calculate(bounds:ProbeRect,heading:Boolean,note:Boolean):SurfaceDetailLayout{
            val h=bounds.height.toFloat()
            val gap=min(bounds.width*.012f,h*.016f)
            return SurfaceDetailLayout(bounds,gap,if(heading)h*.075f else 0f,if(note)h*.075f else 0f)
        }
    }
}
