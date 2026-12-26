package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class AdvancedMeasureTest{
    private fun sample(t:Long,current:Double=10.0,warning:Long=0)=MeasureSample(t,100000+t,
        Battery(72.0,current,50,135.0,67.5,(current*72).toInt(),listOf(3600,3601),listOf(20),20,20,0,warning,0,1,1),
        SpeedReading(35.0,t,SpeedSource.VEHICLE),true)
    @Test fun noIntegrationAcrossGaps(){
        val a=sample(1000);val b=sample(2000)
        val v=AdvancedMeasure.between(a,b)!!
        assertEquals(10.0/3600,v.outAh,1e-8)
        assertEquals(0.2,v.outWh,1e-8)
        assertEquals(3,AdvancedMeasure.bin(a,b)!!)
        assertNull(AdvancedMeasure.between(a,sample(4000)))
        assertNull(AdvancedMeasure.between(a,sample(1000)))
        assertNull(AdvancedMeasure.between(null,b))
        assertNull(AdvancedMeasure.delta(10.0,9.0))
        assertNull(AdvancedMeasure.bin(a,b.copy(speed=null)))
    }
    @Test fun firstAlarmAndRecoveryAreDistinct(){
        val s=BatteryLogSampler()
        val a=sample(1000,warning=1L shl 12)
        assertTrue(s.step("pack",a.at,a.wall,a.battery,a.speed,true).any{it.event=="BMS 首次观察 告警·SOC 一级"})
        val b=sample(2000)
        assertTrue(s.step("pack",b.at,b.wall,b.battery,b.speed,true).any{it.event=="BMS 恢复 告警·SOC 一级"})
        val g=sample(10000,warning=1L shl 13)
        assertTrue(s.step("pack",g.at,g.wall,g.battery,g.speed,true).any{it.event.startsWith("BMS 首次观察")})
    }
}
