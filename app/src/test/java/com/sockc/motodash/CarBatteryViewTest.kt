package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class CarBatteryViewTest{
    private val b=Battery(81.04,10.0,80,135.0,108.0,810,listOf(4050,4055),listOf(13),15,15,0,0,0,1,1)
    private val d=Dashboard(active=true,battery=b,batteryAt=10000)
    private fun view(d:Dashboard,t:Long=10001)=CarBatteryView.sample(d,t,emptyList(),RidePreferences())
    @Test fun missingAndStaleAreNotZero(){
        for(v in listOf(view(Dashboard()),view(d.copy(active=false)),view(d,13001),view(d,9999))){
            assertFalse(v.capacity.contains("80%"));assertTrue(v.capacity.contains("—"));assertTrue(v.power.contains("—"));assertTrue(v.details.contains("—"))
        }
    }
    @Test fun freshBatteryShowsRealStateAndUnknownRange(){
        val v=view(d)
        assertEquals("BMS 已连接",v.connection)
        assertEquals("80% · 108.0 / 135.0 Ah",v.capacity)
        assertEquals("0.81 kW · 81.04 V",v.power)
        assertEquals("5 mV · — km",v.details)
    }
    @Test fun protectionAndChargingArePreserved(){
        val v=view(d.copy(battery=b.copy(protection=1,power=-810)))
        assertEquals("BMS 报告保护",v.connection)
        assertTrue(v.power.startsWith("-0.81 kW"))
    }
    @Test fun gpsIsFreshAndIndependentOfBattery(){
        val v=view(d.copy(speed=42.6,gpsAt=10000))
        assertEquals("43 km/h",v.speed)
        assertEquals("— km/h",view(d.copy(speed=42.6,gpsAt=5000)).speed)
        assertEquals("— km/h",view(d.copy(active=false,speed=42.6,gpsAt=10000)).speed)
        assertEquals("43 km/h",view(d.copy(battery=null,speed=42.6,gpsAt=10000)).speed)
    }
    @Test fun normalStatusBitsDoNotTriggerWarning(){
        val normal=(1L shl 18) or (1L shl 23) or (1L shl 24)
        assertEquals("BMS 已连接",view(d.copy(battery=b.copy(warning=normal))).connection)
        assertEquals("请停车后核对电池",view(d.copy(battery=b.copy(warning=normal or (1L shl 4)))).connection)
        assertEquals("请停车后核对电池",view(d.copy(battery=b.copy(warning=1L shl 63))).connection)
        assertEquals("BMS 报告保护",view(d.copy(battery=b.copy(warning=normal,protection=2))).connection)
    }
}
