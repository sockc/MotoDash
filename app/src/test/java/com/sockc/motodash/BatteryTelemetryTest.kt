package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class BatteryTelemetryTest{
    private fun b(soc:Int,ah:Double)=Battery(77.0,0.5,soc,135.0,ah,38,listOf(3850,3851),listOf(20),22,20,0L,0L,0,1,1)
    @Test fun socJumpRetainsPreviousValuesAndPostSamples(){
        val s=BatteryLogSampler()
        val a=s.step("A",1000,100000,b(20,27.0),null,false).single()
        assertTrue(s.step("A",2000,101000,b(20,27.0),null,false).isEmpty())
        val jump=s.step("A",3000,102000,b(15,20.25),null,false)
        assertEquals(20,a.soc);assertEquals(27.0,a.remaining,0.0)
        assertEquals(listOf(20,20,15),jump.map{it.soc})
        assertTrue(jump.last().event.startsWith("SOC"))
        assertEquals("跳变后",s.step("A",4000,103000,b(15,20.25),null,false).single().event)
        assertEquals("连接/恢复",s.step("B",5000,104000,b(2,2.7),null,false).single().event)
    }
    @Test fun noHistoryAcrossMissingBms(){
        val s=BatteryLogSampler()
        s.step("A",1000,100000,b(20,27.0),null,false)
        val r=s.step("A",10000,109000,b(15,20.0),null,false)
        assertEquals(1,r.size);assertEquals("连接/恢复",r.single().event)
    }
    @Test fun estimatesAreBoundedAndNotActualSpeed(){
        val d=Dashboard(active=true,recording=true,batteryAt=10000,estimate=SpeedReading(25.0,10000,SpeedSource.VEHICLE))
        assertEquals(25.0,DisplaySpeed.estimated(d,13000)!!.kmh,0.0)
        assertNull(DisplaySpeed.estimated(d.copy(batteryAt=15000),15001))
        assertNull(DisplaySpeed.estimated(d.copy(speed=21.0,gpsAt=12900,speedSource=SpeedSource.GPS),13000))
        assertNull(DisplaySpeed.estimated(d.copy(recording=false),13000))
    }
    @Test fun ahJumpWithoutSocChangeRetainsEvidence(){
        val s=BatteryLogSampler()
        s.step("A",1000,100000,b(20,27.0),null,false)
        val jump=s.step("A",2000,101000,b(20,26.0),null,false)
        assertEquals("Ah 异常",jump.last().event)
        assertEquals("跳变前",jump.first().event)
        assertEquals(27.0,jump.first().remaining,0.0)
        assertEquals(26.0,jump.last().remaining,0.0)
        assertEquals(-1.0,jump.last().ahChange!!,0.0001)
        assertEquals("跳变后",s.step("A",3000,102000,b(20,26.0),null,false).single().event)
    }
}

