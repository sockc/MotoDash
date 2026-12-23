package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceTelemetryTest{
    private fun sample(speed:Double?=40.0,power:Double?=3.0,gpsTtl:Long=3000,batteryTtl:Long=3000)=WebDashboardSnapshot(
        speed,gpsTtl,power,batteryTtl,79,247.0,4,78.57,10.0,105.7,135.0,15,16,10.0,38.0,emptyList(),"online",false)
    @Test fun numericalDataNeverInterpolatedAndArcSmooths(){
        val t=SurfaceTelemetry();t.update(sample(0.0,0.0),1000);assertEquals(0.0,t.frame(1000)!!.speedArc!!,0.001)
        t.update(sample(60.0,3.0),1200)
        val f=t.frame(1233)!!
        assertEquals(60.0,f.snapshot.speed!!,0.001)
        assertTrue(f.speedArc!!>0&&f.speedArc!!<60)
        assertEquals(3.0,f.snapshot.power!!,0.001)
        assertTrue(f.powerArc!!>0&&f.powerArc!!<3)
    }
    @Test fun independentlyExpiresWithoutLeavingGhostArc(){
        val t=SurfaceTelemetry();t.update(sample(gpsTtl=100,batteryTtl=300),1000)
        t.frame(1001)
        val gpsGone=t.frame(1100)!!
        assertNull(gpsGone.snapshot.speed);assertNull(gpsGone.speedArc);assertNotNull(gpsGone.snapshot.power)
        val allGone=t.frame(1300)!!
        assertNull(allGone.snapshot.power);assertNull(allGone.powerArc);assertNull(allGone.snapshot.soc)
        assertNull(allGone.snapshot.voltage);assertEquals("waiting",allGone.snapshot.state)
    }
    @Test fun animationSettlesAndIdleDoesNotChangeValues(){
        val t=SurfaceTelemetry();t.update(sample(0.0,0.0),1000)
        assertFalse(t.frame(1000)!!.animating)
        t.update(sample(60.0,4.0),1200)
        assertTrue(t.frame(1233)!!.animating)
        for(now in 1300L..2200L step 100)t.frame(now)
        val f=t.frame(2300)!!
        assertFalse(f.animating)
        assertEquals(60.0,f.speedArc!!,0.05);assertEquals(4.0,f.powerArc!!,0.005)
        assertEquals(60.0,f.snapshot.speed!!,0.0)
    }
    @Test fun chargeSignAndReset(){
        val t=SurfaceTelemetry();t.update(sample(),1000);t.frame(1000)
        t.update(sample(power=-0.62),1200)
        assertEquals(-0.62,t.frame(1233)!!.powerArc!!,0.001)
        t.reset();assertNull(t.frame(1240))
    }
    @Test fun detailOnlyInMemoryAndExpiresWithBms(){
        val summary=SurfaceTripSummary(false,1.0,100.0,null,null,null,.05,.01,50.0,36.0,40.0)
        val s=sample(batteryTtl=100).copy(surfaceTrip=summary,speedRanges=listOf(40 to 200.0))
        assertFalse(s.json().contains("surfaceTrip"))
        val t=SurfaceTelemetry();t.update(s,1000)
        assertEquals(summary,t.frame(1001)!!.snapshot.surfaceTrip)
        assertNull(t.frame(1100)!!.snapshot.surfaceTrip)
        assertTrue(t.frame(1100)!!.snapshot.speedRanges.isEmpty())
    }
    @Test fun confirmedFullScreenArea(){
        val actual=ProbeRect(11,78,629,399)
        val result=SurfaceProbeLayout.calculate(640,410,140,actual,actual)!!
        assertTrue(result.wide);assertEquals(618,result.bounds.width);assertEquals(321,result.bounds.height)
        assertFalse(SurfaceProbeLayout.calculate(400,410,140,ProbeRect(11,0,389,399),null)!!.wide)
    }
}
