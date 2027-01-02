package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class VehicleRunPolicyTest{
    private val r=NiuCloudRead("a".repeat(64),"FX",100_000,101_000,true,true,false,false,null,null,null,null,null,null)
    private val e=VehicleRunEvidence(10_000,101_000,cloud=r,cached=false,scoped=true)
    @Test fun nativeSpeedAndRideArePrimary(){
        assertEquals(VehicleRunState.RIDING,VehicleRunPolicy.decide(e.copy(raw=12.0,rawAt=9_000,gps=0.0,gpsAt=9_000)).state)
        assertEquals(VehicleRunState.RIDING,VehicleRunPolicy.decide(e.copy(ride=true,raw=0.0,rawAt=9_000)).state)
        assertEquals(VehicleRunState.ON,VehicleRunPolicy.decide(e.copy(raw=0.0,rawAt=9_000)).state)
        val conflict=VehicleRunPolicy.decide(e.copy(raw=0.0,rawAt=9_000,gps=14.0,gpsAt=9_000))
        assertEquals(VehicleRunState.UNKNOWN,conflict.state);assertTrue(conflict.blocksControl)
        assertEquals(VehicleRunState.UNKNOWN,VehicleRunPolicy.decide(e.copy(gps=15.0,gpsAt=9_000)).state)
    }
    @Test fun cloudExpiryNeverChangesHistoricalIntoConfirmed(){
        assertEquals(true,VehicleRunPolicy.decide(e).actualPower)
        val old=VehicleRunPolicy.decide(e.copy(wall=130_001))
        assertEquals(VehicleRunState.HISTORICAL_ON,old.state);assertNull(old.actualPower)
        assertEquals(VehicleRunState.HISTORICAL_ON,VehicleRunPolicy.decide(e.copy(cached=true)).state)
        assertEquals(VehicleRunState.UNKNOWN,VehicleRunPolicy.decide(e.copy(scoped=false)).state)
        assertEquals(VehicleRunState.UNKNOWN,VehicleRunPolicy.decide(e.copy(cloud=r.copy(reportAt=null))).state)
        val off=VehicleRunPolicy.decide(e.copy(cloud=r.copy(acc=false)))
        assertEquals(false,off.actualPower)
        assertEquals(VehicleRunState.HISTORICAL_OFF,VehicleRunPolicy.decide(e.copy(cloud=r.copy(acc=false),cached=true)).state)
    }
    @Test fun futureOrInvertedCloudClockNeverConfirmsPower(){
        assertEquals(VehicleRunState.UNKNOWN,VehicleRunPolicy.decide(e.copy(wall=100_500)).state)
        assertEquals(VehicleRunState.UNKNOWN,VehicleRunPolicy.decide(e.copy(cloud=r.copy(reportAt=101_001))).state)
        val unsafe=VehicleRunPolicy.decide(e.copy(wall=100_500,cloud=r.copy(charging=true)))
        assertEquals(VehicleRunState.UNKNOWN,unsafe.state);assertTrue(unsafe.blocksControl)
        assertEquals(VehicleRunState.RIDING,VehicleRunPolicy.decide(e.copy(wall=100_500,raw=15.0,rawAt=9_000)).state)
    }
    @Test fun chargeMotionAndReceiptsBlockWithoutActuation(){
        assertEquals(VehicleRunState.CHARGING,VehicleRunPolicy.decide(e.copy(charge=true)).state)
        assertTrue(VehicleRunPolicy.decide(e.copy(cloud=r.copy(charging=true))).blocksControl)
        assertEquals(VehicleRunState.UNKNOWN,VehicleRunPolicy.decide(e.copy(charge=true,ride=true)).state)
        assertEquals(VehicleRunState.UNKNOWN,VehicleRunPolicy.decide(e.copy(raw=10.0,rawAt=9000,cloud=r.copy(acc=false))).state)
        assertEquals(VehicleRunState.UNKNOWN,VehicleRunPolicy.decide(e.copy(current=-1.0,currentAt=9000)).state)
        val pending=VehicleRunPolicy.decide(e.copy(pending=true))
        assertEquals(VehicleRunState.CONTROL_PENDING,pending.state);assertNull(pending.actualPower);assertTrue(pending.blocksControl);assertFalse(pending.pendingHazard)
        assertTrue(VehicleRunPolicy.decide(e.copy(pending=true,charge=true)).pendingHazard)
        assertTrue(VehicleRunPolicy.decide(e.copy(raw=10.0,rawAt=5000)).blocksControl)
    }
    @Test fun upstreamUncertainNeverConfirmsPowerAndRecentChargeStillBlocks(){
        for(read in listOf(r.copy(serverRefreshing=true),r.copy(serverRefreshError="upstream_retry"))){
            val state=VehicleRunPolicy.decide(e.copy(cloud=read))
            assertEquals(VehicleRunState.HISTORICAL_ON,state.state)
            assertNull(state.actualPower)
            val charging=VehicleRunPolicy.decide(e.copy(cloud=read.copy(charging=true)))
            assertEquals(VehicleRunState.UNKNOWN,charging.state);assertTrue(charging.blocksControl)
            assertTrue(VehicleRunPolicy.decide(e.copy(cloud=read.copy(charging=true),pending=true)).pendingHazard)
        }
        assertEquals(VehicleRunState.HISTORICAL_ON,VehicleRunPolicy.decide(e.copy(cached=true)).state)
    }
    @Test fun visualChargeHasSeparateAgeAndMotionRequiresActualEvidence(){
        val old=e.copy(wall=581_000,cloudChargeVisual=true,cloudChargeAt=100_000,cloudChargeQueriedAt=101_000)
        assertEquals(VehicleRunState.CHARGING,VehicleRunPolicy.decide(old).state)
        assertEquals(VehicleRunState.HISTORICAL_ON,VehicleRunPolicy.decide(old.copy(cloudChargeQueriedAt=600_000)).state)
        assertEquals(VehicleRunState.HISTORICAL_ON,VehicleRunPolicy.decide(old.copy(cloudChargeQueriedAt=null)).state)
        assertEquals(VehicleRunState.HISTORICAL_ON,VehicleRunPolicy.decide(old.copy(cloudChargeQueriedAt=99_999)).state)
        assertEquals(VehicleRunState.HISTORICAL_ON,VehicleRunPolicy.decide(old.copy(wall=700_000)).state)
        assertEquals(VehicleRunState.CONTROL_PENDING,VehicleRunPolicy.decide(old.copy(pending=true)).state)
        assertFalse(VehicleRunPolicy.decide(e.copy(ride=true)).motionConfirmed)
        assertTrue(VehicleRunPolicy.decide(e.copy(ride=true,rideMotion=true)).motionConfirmed)
    }
}
