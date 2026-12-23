package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class WebDashboardSnapshotTest{
    private val battery=Battery(79.22,41.2,83,135.0,110.8,3264,listOf(3959,3963),listOf(13,15),16,15,0,0,0,1,1)
    private val d=Dashboard(active=true,battery=battery,batteryAt=10000,speed=58.0,gpsAt=10000,km=18.6)
    private fun sample(d:Dashboard,t:Long=10100)=WebDashboardSnapshot.sample(d,t,emptyList(),RidePreferences())
    @Test fun liveValuesAndTtl(){
        val v=sample(d)
        assertEquals(58.0,v.speed!!,0.01)
        assertEquals(3.264,v.power!!,0.001)
        assertEquals(2900L,v.gpsTtl);assertEquals(2900L,v.batteryTtl)
        assertEquals(83,v.soc!!);assertEquals(4,v.delta!!)
        assertEquals(110.8,v.remaining!!,0.01)
        assertTrue(v.cells.isEmpty())
        assertNull(v.range)
        assertTrue(v.json().contains("\"speed\":58.0"))
    }
    @Test fun freshnessIndependentAndNoFalseZero(){
        val gpsOnly=sample(d.copy(batteryAt=5000))
        assertEquals(58.0,gpsOnly.speed!!,0.01);assertNull(gpsOnly.power);assertNull(gpsOnly.soc)
        val batteryOnly=sample(d.copy(gpsAt=5000))
        assertNull(batteryOnly.speed);assertNotNull(batteryOnly.power);assertTrue(batteryOnly.cells.isEmpty())
        val expired=sample(d,13000)
        assertNull(expired.speed);assertNull(expired.power);assertEquals(0L,expired.batteryTtl)
        assertTrue(expired.json().contains("\"power\":null"))
        assertNull(sample(d.copy(speed=Double.NaN)).speed)
        val stopped=sample(d.copy(active=false))
        assertNull(stopped.speed);assertNull(stopped.power);assertNull(stopped.distance);assertEquals("stopped",stopped.state)
    }
    @Test fun signedPowerProtectionAndParkedDetails(){
        val v=sample(d.copy(speed=0.0,battery=battery.copy(power=-620,protection=1)))
        assertEquals(-0.62,v.power!!,0.001);assertEquals("protection",v.state)
        assertEquals(listOf(3959,3963),v.cells)
        assertTrue(sample(d.copy(speed=2.0)).cells.isEmpty())
    }
}
