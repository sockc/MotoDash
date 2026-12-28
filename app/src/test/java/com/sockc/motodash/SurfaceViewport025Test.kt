package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceViewport025Test{
    @Test fun exactCalibrationIsSharedByAllDetailLayouts(){
        val g=SurfaceGeometry.sample(true)
        val v=checkNotNull(g.viewport())
        assertEquals(ProbeRect(11,162,629,399),v.safe)
        assertEquals(ProbeRect(11,106,629,399),v.body)
        assertEquals(v.body,v.content)
        assertEquals(293,v.crop.height)
        for(heading in listOf(false,true))for(note in listOf(false,true)){
            val d=SurfaceDetailLayout.calculate(v.content,heading,note)
            assertTrue(d.top<v.safe.top)
            assertTrue(d.bottom<=v.safe.bottom)
            assertTrue(d.rows(d.top,d.bottom,4)>50f)
        }
        val safe=checkNotNull(g.copy(calibrated=false).viewport())
        assertEquals(safe.safe,safe.body)
        assertEquals(237,safe.crop.height)
    }
    @Test fun otherResolutionsUseHostBoundsAndSplitStaysSplit(){
        for((w,h) in listOf(800 to 480,1024 to 600,1280 to 720,1920 to 1080)){
            for(wide in listOf(false,true)){
                val v=checkNotNull(SurfaceGeometry.sample(wide,w,h,160).viewport())
                assertEquals(wide,v.wide)
                assertEquals(v.safe,v.body)
                assertEquals("safe",v.mode)
                assertTrue(v.crop.right<=w&&v.crop.bottom<=h)
            }
        }
        val g=SurfaceGeometry(1024,600,160,ProbeRect(12,75,1000,588),ProbeRect(12,120,1000,588))
        val v=checkNotNull(g.viewport())
        assertEquals("host-visible",v.mode)
        assertEquals(75,v.body.top)
        assertEquals(120,v.safe.top)
    }
    @Test fun recordedGeometryAndUnverifiedFallback(){
        val report="MotoDash Android Auto Surface V0.24\nstage=绘制中 surface=640x410 dpi=140\nvisible=11,162,629,399 stable=11,162,629,399\nhostApi=7 navigation=native-tabs"
        assertEquals(SurfaceGeometry.sample(true),SurfaceGeometry.recorded(report,true,true))
        assertNull(SurfaceGeometry.recorded(report,false,true))
        assertNull(SurfaceGeometry.recorded("invalid",true,true))
        val clipped=checkNotNull(SurfaceGeometry.sample(true).viewport(620,380))
        assertEquals(620,clipped.body.right);assertEquals(380,clipped.body.bottom)
        assertEquals(620,clipped.safe.right)
    }
}
