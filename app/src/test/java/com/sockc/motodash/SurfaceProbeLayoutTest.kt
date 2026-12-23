package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceProbeLayoutTest{
    @Test fun missingSurfaceAndFallback(){
        assertNull(SurfaceProbeLayout.calculate(0,480,160,null,null))
        val r=SurfaceProbeLayout.calculate(800,480,160,null,null)!!
        assertEquals(ProbeRect(80,48,720,432),r.bounds)
        assertTrue(r.wide)
    }
    @Test fun hostAreasRespected(){
        val r=SurfaceProbeLayout.calculate(800,480,160,ProbeRect(390,20,800,440),ProbeRect(410,0,780,480))!!
        assertEquals(ProbeRect(410,20,780,440),r.bounds)
        assertFalse(r.wide)
        assertNull(SurfaceProbeLayout.calculate(800,480,160,ProbeRect(0,0,300,480),ProbeRect(400,0,800,480)))
    }
    @Test fun actualRc2HostAreas(){
        val split=ProbeRect(291,31,620,388)
        val full=ProbeRect(11,78,629,399)
        val compact=SurfaceProbeLayout.calculate(640,410,140,split,split)!!
        val wide=SurfaceProbeLayout.calculate(640,410,140,full,full)!!
        assertFalse(compact.wide);assertEquals(329,compact.bounds.width);assertEquals(357,compact.bounds.height)
        assertTrue(wide.wide);assertEquals(618,wide.bounds.width);assertEquals(321,wide.bounds.height)
        assertEquals(split,compact.bounds);assertEquals(full,wide.bounds)
    }
    @Test fun reclaimOnlyExplicitVisibleTopBand(){
        val stable=ProbeRect(11,78,629,399)
        val visible=ProbeRect(11,26,629,399)
        val expanded=SurfaceProbeLayout.calculate(640,410,140,visible,stable)!!
        assertEquals(stable,expanded.bounds)
        assertEquals(ProbeRect(11,26,629,78),expanded.topBand)
        assertNull(SurfaceProbeLayout.calculate(640,410,140,stable,stable)!!.topBand)
        assertNull(SurfaceProbeLayout.calculate(640,410,140,null,stable)!!.topBand)
        assertNull(SurfaceProbeLayout.calculate(640,410,140,ProbeRect(11,65,629,399),stable)!!.topBand)
    }
    @Test fun compactMetricsFitMeasuredDevice(){
        assertTrue(SurfaceProbeLayout.showCompactTrip(329,334,140,false))
        assertFalse(SurfaceProbeLayout.showCompactTrip(329,334,140,true))
        assertFalse(SurfaceProbeLayout.showCompactTrip(200,190,160,false))
        assertEquals(22,SurfaceProbeLayout.statusHeight(357,140))
        assertTrue(SurfaceProbeLayout.statusHeight(80,140)<=8)
    }
    @Test fun dpiAndUnexpectedBounds(){
        assertFalse(SurfaceProbeLayout.calculate(1000,480,320,ProbeRect(0,0,1000,480),null)!!.wide)
        assertEquals(ProbeRect(0,0,800,480),SurfaceProbeLayout.calculate(800,480,160,ProbeRect(-20,-20,900,520),null)!!.bounds)
    }
}
