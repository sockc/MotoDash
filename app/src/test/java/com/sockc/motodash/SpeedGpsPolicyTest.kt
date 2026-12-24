package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class SpeedGpsPolicyTest{
    private val on=GpsDemand(true,"ride")
    private val off=GpsDemand(false,"away")
    private val vehicle=SpeedReading(25.0,10000,SpeedSource.VEHICLE)
    @Test fun autoStopsGpsAndFallsBackOnStale(){
        assertFalse(SpeedGpsPolicy.demand(on,SpeedMode.AUTO,vehicle,12000,null).enabled)
        assertTrue(SpeedGpsPolicy.demand(on,SpeedMode.AUTO,vehicle,13000,null).enabled)
        assertFalse(SpeedGpsPolicy.demand(on,SpeedMode.AUTO,vehicle.copy(at=13001),13001,null).enabled)
    }
    @Test fun waitBoundedAndModePrecedence(){
        assertFalse(SpeedGpsPolicy.demand(on,SpeedMode.AUTO,null,17999,10000).enabled)
        assertTrue(SpeedGpsPolicy.demand(on,SpeedMode.AUTO,null,18000,10000).enabled)
        assertFalse(SpeedGpsPolicy.demand(on,SpeedMode.VEHICLE,null,18000,null).enabled)
        assertTrue(SpeedGpsPolicy.demand(on,SpeedMode.GPS,vehicle,10000,null).enabled)
        assertTrue(SpeedGpsPolicy.demand(on,SpeedMode.DUAL,vehicle,10000,null).enabled)
        assertFalse(SpeedGpsPolicy.demand(off,SpeedMode.DUAL,vehicle,10000,null).enabled)
        assertFalse(SpeedGpsPolicy.demand(off,SpeedMode.AUTO,null,10000,null).enabled)
    }
    @Test fun onlyVehicleNeverSelectsGpsAndDualChoosesVehicle(){
        val gps=SpeedReading(24.0,10000,SpeedSource.GPS)
        assertNull(SpeedSelector.choose(SpeedMode.VEHICLE,10000,gps,null))
        assertEquals(vehicle,SpeedSelector.choose(SpeedMode.DUAL,10000,gps,vehicle))
    }
    @Test fun autoHandoffDebouncesLossAndRecovery(){
        val h=SpeedGpsHandoff()
        assertFalse(h.step(on,SpeedMode.AUTO,vehicle,10000,null,true).enabled)
        assertFalse(h.step(on,SpeedMode.AUTO,vehicle,13000,null,true).enabled)
        assertFalse(h.step(on,SpeedMode.AUTO,null,17999,null,true).enabled)
        assertTrue(h.step(on,SpeedMode.AUTO,null,18000,null,true).enabled)
        for(t in 19000L..26000L step 1000)
            assertTrue(h.step(on,SpeedMode.AUTO,vehicle.copy(at=t),t,null,true).enabled)
        assertFalse(h.step(on,SpeedMode.AUTO,vehicle.copy(at=27000),27000,null,true).enabled)
        assertFalse(h.step(on,SpeedMode.VEHICLE,null,50000,null,true).enabled)
    }
    @Test fun stoppedVehicleDoesNotWakeGpsUntilLoad(){
        val h=SpeedGpsHandoff()
        assertFalse(h.step(on,SpeedMode.AUTO,vehicle.copy(kmh=0.0),10000,null,false).enabled)
        assertFalse(h.step(on,SpeedMode.AUTO,null,30000,null,false).enabled)
        assertTrue(h.step(on,SpeedMode.AUTO,null,31000,null,true).enabled)
    }
    @Test fun switchingSourcesDoesNotBridgeDistanceOrSplitRide(){
        val tracker=SessionTracker{"one"}
        val s=SessionSample("pack",10000,100000,36.0,1000.0,13.0,75,4,22,SpeedSource.VEHICLE)
        tracker.step(s)
        tracker.step(s.copy(elapsed=11000,wall=101000))
        tracker.step(s.copy(elapsed=12000,wall=102000,speedSource=SpeedSource.GPS))
        tracker.step(s.copy(elapsed=13000,wall=103000,speedSource=SpeedSource.GPS))
        val ride=tracker.liveRide!!
        assertEquals("one",ride.id)
        assertEquals(0.02,ride.km,0.000001)
        assertEquals(3.0,ride.seconds,0.000001)
        assertEquals(3000.0/3600.0,ride.dischargeWh,0.000001)
    }
}
