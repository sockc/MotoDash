package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceAnimationPreviewBudgetTest{
    @Test fun thumbnailsRespectPixelAndGeometryBudgets(){
        assertEquals(320 to 123,SurfaceAnimationPreviewBudget.thumbSize(618,237))
        val tall=SurfaceAnimationPreviewBudget.thumbSize(329,301)
        assertEquals(190,tall.second)
        assertTrue(tall.first in 1..320)
        val original=SurfaceGeometry.sample(true,4096,2160,160)
        val small=checkNotNull(SurfaceAnimationPreviewBudget.sourceGeometry(original))
        assertTrue(small.width*small.height<=640*410)
        assertTrue(small.viewport()!!.wide)
        assertEquals(original.nativeTabs,small.nativeTabs)
        assertNull(SurfaceAnimationPreviewBudget.spriteBytes(1025,300))
        assertNull(SurfaceAnimationPreviewBudget.spriteBytes(0,300))
        assertEquals(4L*512*490,SurfaceAnimationPreviewBudget.spriteBytes(512,490))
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
