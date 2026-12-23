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
    @Test fun dpiAndUnexpectedBounds(){
        assertFalse(SurfaceProbeLayout.calculate(1000,480,320,ProbeRect(0,0,1000,480),null)!!.wide)
        assertEquals(ProbeRect(0,0,800,480),SurfaceProbeLayout.calculate(800,480,160,ProbeRect(-20,-20,900,520),null)!!.bounds)
    }
}
