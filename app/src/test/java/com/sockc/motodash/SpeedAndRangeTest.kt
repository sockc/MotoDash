package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class SpeedAndRangeTest{
    @Test fun sourcesAreFreshAndVerified(){
        val gps=SpeedReading(40.0,1000,SpeedSource.GPS);val fused=SpeedReading(39.0,1000,SpeedSource.FUSED)
        val v=SpeedReading(42.0,1000,SpeedSource.VEHICLE)
        assertEquals(gps,SpeedSelector.choose(SpeedMode.AUTO,2000,gps,null))
        assertEquals(v,SpeedSelector.choose(SpeedMode.AUTO,2000,gps,v))
        assertEquals(fused,SpeedSelector.choose(SpeedMode.AUTO,2000,null,null,fused))
        assertNull(SpeedSelector.choose(SpeedMode.VEHICLE,2000,gps,null))
        assertNull(SpeedSelector.choose(SpeedMode.AUTO,4000,gps,v))
    }
    @Test fun smartGateAndMode(){
        val g=RideGate()
        assertFalse(g.step(1000,RecordMode.SMART,false,false,40.0,null))
        for(t in 2000L..4000L step 1000)assertFalse(g.step(t,RecordMode.SMART,false,false,40.0,500.0))
        assertTrue(g.step(5000,RecordMode.SMART,false,false,40.0,500.0))
        assertFalse(g.step(6000,RecordMode.AA_ONLY,false,false,40.0,500.0))
        assertFalse(g.step(7000,RecordMode.MANUAL,false,false,40.0,500.0))
        assertFalse(g.step(8000,RecordMode.SMART,false,false,40.0,10.0))
    }
    @Test fun speedBinsAndGaps(){
        val a=EnergySample("A",SpeedSource.GPS,1000,40.0,1200.0)
        val b=a.copy(at=2000)
        val pair=RangeSegments.between(a,b)!!
        assertEquals(40,pair.second)
        assertEquals(30.0,pair.first.wh/pair.first.km,0.001)
        assertNull(RangeSegments.between(a,b.copy(source=SpeedSource.FUSED)))
        assertNull(RangeSegments.between(a,b.copy(pack="B")))
        assertNull(RangeSegments.between(a,b.copy(at=4000)))
        assertNull(RangeSegments.between(a,b.copy(speed=60.0))!!.second)
        assertNull(RangeSegments.between(a.copy(speed=0.0),b.copy(speed=0.0)))
    }
    @Test fun minimumSamplesAndTenKmWindow(){
        val wall=1000000000L
        var model=RangeProfile()
        repeat(49){model=model.add(EnergySlice(0.1,3.0),40,wall)}
        assertNull(model.bin(40,wall).consumption);assertNull(model.recentConsumption)
        repeat(51){model=model.add(EnergySlice(0.1,3.0),40,wall)}
        assertEquals(30.0,model.bin(40,wall).consumption!!,0.0001)
        assertEquals(30.0,model.recentConsumption!!,0.0001)
        repeat(100){model=model.add(EnergySlice(0.1,5.0),50,wall)}
        assertEquals(10.0,model.recentKm,0.0001);assertEquals(50.0,model.recentConsumption!!,0.0001)
        assertNull(model.bin(40,wall+60L*86400000).consumption)
    }
}
