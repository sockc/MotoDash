package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class SurfaceAnimationPreviewBudgetTest{
    @Test fun thumbnailsRespectPixelAndGeometryBudgets(){
        assertEquals(320 to 123,SurfaceAnimationPreviewBudget.thumbSize(618,237))
        val tall=SurfaceAnimationPreviewBudget.thumbSize(329,301)
        assertEquals(190,tall.second)
        assertTrue(tall.first in 1..320)
        val original=SurfaceGeometry.sample(true,4096,2160,160)
        val small=checkNotNull(SurfaceAnimationPreviewBudget.sourceRaster(original))
        assertTrue(small.width*small.height<=640*410)
        assertTrue(small.viewport.wide)
        assertEquals(original.nativeTabs,small.viewport.nativeTabs)
        assertNull(SurfaceAnimationPreviewBudget.spriteBytes(1025,300))
        assertNull(SurfaceAnimationPreviewBudget.spriteBytes(0,300))
        assertEquals(4L*512*490,SurfaceAnimationPreviewBudget.spriteBytes(512,490))
    }
    @Test fun noncanonicalHostRasterPreservesApprovedBoundsAndMode(){
        val original=SurfaceGeometry(1600,1000,320,ProbeRect(20,90,1580,960),ProbeRect(50,160,1550,940),
            hostApi=7,nativeTabs=true,calibrated=false)
        val approved=checkNotNull(original.viewport())
        val raster=checkNotNull(SurfaceAnimationPreviewBudget.sourceRaster(original))
        fun x(p:Int)=(p.toDouble()*raster.width/original.width).roundToInt()
        fun y(p:Int)=(p.toDouble()*raster.height/original.height).roundToInt()
        fun scaled(r:ProbeRect)=ProbeRect(x(r.left),y(r.top),x(r.right),y(r.bottom))
        assertEquals(scaled(approved.safe),raster.viewport.safe)
        assertEquals(scaled(approved.body),raster.viewport.body)
        assertEquals(approved.statusBand?.let(::scaled),raster.viewport.statusBand)
        assertEquals(approved.wide,raster.viewport.wide)
        assertEquals(approved.mode,raster.viewport.mode)
        assertTrue(raster.viewport.dpi<approved.dpi)
        assertTrue(kotlin.math.abs(raster.width.toDouble()/raster.height-original.width.toDouble()/original.height)<.01)
        assertNotEquals(SurfaceGeometry.sample(approved.wide).viewport()!!.safe,raster.viewport.safe)
    }
    @Test fun scaledSplitRetainsOriginalHostStatusBandWithoutRecalibration(){
        val g=SurfaceGeometry(1500,900,240,ProbeRect(80,75,890,860),ProbeRect(80,150,890,850),
            hostApi=7,nativeTabs=true,calibrated=false)
        val raw=checkNotNull(g.viewport())
        assertFalse(raw.wide)
        val r=checkNotNull(SurfaceAnimationPreviewBudget.sourceRaster(g))
        assertFalse(r.viewport.wide)
        assertEquals(raw.mode,r.viewport.mode)
        assertEquals(raw.nativeTabs,r.viewport.nativeTabs)
        // Status band (if approved by host policy) retains the same relative top.
        raw.statusBand?.let{
            val scaled=checkNotNull(r.viewport.statusBand)
            assertTrue(kotlin.math.abs(scaled.top.toDouble()/r.height-it.top.toDouble()/g.height)<.003)
            assertTrue(scaled.bottom<=r.viewport.body.top)
            assertTrue(kotlin.math.abs(scaled.bottom.toDouble()/r.height-it.bottom.toDouble()/g.height)<.003)
        }
    }
    @Test fun staticKeyIgnoresInactiveThemeAndAnimationToggles(){
        val first=SurfaceAnimationOptions(standbyTheme=StandbyAnimationTheme.FX,chargeTheme=ChargeAnimationTheme.RING)
        val changed=first.copy(random=true,boot=false,standby=false,rate=SurfaceAnimationRate.LOW,chargeTheme=ChargeAnimationTheme.BAR)
        val a=SurfaceAnimationPreviewBudget.staticOptions(SurfaceAnimationScene.STANDBY,first)
        assertEquals(a,SurfaceAnimationPreviewBudget.staticOptions(SurfaceAnimationScene.STANDBY,changed))
        assertEquals(StandbyAnimationTheme.FX,a.standbyTheme)
        assertEquals(SurfaceAnimationRate.STATIC,a.rate)
        assertFalse(a.random)
        assertNotEquals(a,SurfaceAnimationPreviewBudget.staticOptions(SurfaceAnimationScene.STANDBY,changed.copy(standbyTheme=StandbyAnimationTheme.HALO)))
        assertNotEquals(a,SurfaceAnimationPreviewBudget.staticOptions(SurfaceAnimationScene.STANDBY,changed.copy(wallpaper=false)))
        val charge=SurfaceAnimationPreviewBudget.staticOptions(SurfaceAnimationScene.CHARGING,first)
        assertEquals(charge,SurfaceAnimationPreviewBudget.staticOptions(SurfaceAnimationScene.CHARGING,first.copy(standbyTheme=StandbyAnimationTheme.HALO,charge=false)))
        assertEquals(ChargeAnimationTheme.RING,charge.chargeTheme)
    }
}
