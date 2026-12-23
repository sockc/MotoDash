package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class SurfacePagesTest{
    val r=ProbeRect(11,78,629,399)
    @Test fun nativeTabsUseFullSafeArea(){
        assertFalse(SurfacePageLayout.nativeTabsSupported(6,true))
        assertTrue(SurfacePageLayout.nativeTabsSupported(7,true))
        assertFalse(SurfacePageLayout.nativeTabsSupported(8,false))
        assertEquals(r,SurfacePageLayout.content(r,140,true,true))
        assertEquals(SurfacePageLayout.body(r,140),SurfacePageLayout.content(r,140,true,false))
        assertEquals(r,SurfacePageLayout.content(r,140,false,true))
        assertEquals(r,SurfacePageLayout.content(r,140,false,false))
    }
    @Test fun tabsRespectSafeArea(){
        assertEquals(SurfacePage.DASH,SurfacePageLayout.tab(r,140,12f,80f))
        assertEquals(SurfacePage.RANGE,SurfacePageLayout.tab(r,140,180f,80f))
        assertEquals(SurfacePage.TRIP,SurfacePageLayout.tab(r,140,350f,80f))
        assertEquals(SurfacePage.BATTERY,SurfacePageLayout.tab(r,140,550f,80f))
        assertNull(SurfacePageLayout.tab(r,140,630f,80f))
        assertNull(SurfacePageLayout.tab(r,140,50f,140f))
        assertEquals(399,SurfacePageLayout.body(r,140).bottom)
    }
    @Test fun swipeOnePageAndSuppressFling(){
        val p=SurfacePageController()
        assertFalse(p.scroll(20f,2f,100,50f,true))
        assertTrue(p.scroll(35f,1f,150,50f,true))
        assertEquals(SurfacePage.RANGE,p.page)
        assertFalse(p.scroll(100f,0f,200,50f,true))
        assertFalse(p.fling(-700f,0f,250,300f,true))
        assertTrue(p.scroll(-60f,0f,1000,50f,true))
        assertEquals(SurfacePage.DASH,p.page)
        assertTrue(p.fling(700f,0f,1800,300f,true))
        assertEquals(SurfacePage.BATTERY,p.page)
    }
    @Test fun fullScreenIndependentOfSpeedAndCompactReset(){
        val p=SurfacePageController()
        assertFalse(p.available(false))
        assertTrue(p.available(true))
        assertFalse(p.scroll(0f,100f,100,50f,true))
        assertFalse(p.click(SurfacePage.TRIP,120,false))
        assertTrue(p.click(SurfacePage.TRIP,130,true))
        // Multiple frames without speed input never change selected page.
        repeat(5){p.enforce(p.available(true));assertEquals(SurfacePage.TRIP,p.page)}
        p.enforce(p.available(false));assertEquals(SurfacePage.DASH,p.page)
        assertFalse(p.step(1,1000,false))
        assertTrue(p.step(1,1100,true))
        assertEquals(SurfacePage.RANGE,p.page)
    }
}
