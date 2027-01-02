package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class HomeFxPolicyTest{
    private val e=SmartHomeEvidence(now=1000,assetKey="vehicle",monitorActive=true,bmsLive=true,
        vehicleConnected=true,vehicleRx=true,motion=SmartHomeMotion.STATIONARY)
    @Test fun standbyRequiresConnectedFreshStationaryVehicleAndNeverRunsWithAa(){
        assertEquals(HomeFxMode.STANDBY,HomeFxPolicy.mode(SmartHomeScene.UNKNOWN,e,0.0,false))
        assertEquals(HomeFxMode.STANDBY,HomeFxPolicy.mode(SmartHomeScene.PARKED,e,0.0,false))
        for(x in listOf(e.copy(bmsLive=false),e.copy(vehicleConnected=false),e.copy(motion=SmartHomeMotion.UNKNOWN),e.copy(aaConnected=true),e.copy(chargeAwaitingObservation=true),e.copy(vehicleRx=false)))
            assertNull(HomeFxPolicy.mode(SmartHomeScene.UNKNOWN,x,0.0,false))
        assertNull(HomeFxPolicy.mode(SmartHomeScene.UNKNOWN,e,0.0,true))
        assertNull(HomeFxPolicy.mode(SmartHomeScene.OFFLINE,e,0.0,false))
    }
    @Test fun confirmedChargeAndRideStopOnPauseOrUncertainEvidence(){
        val charge=e.copy(chargeActive=true)
        assertEquals(HomeFxMode.CHARGE,HomeFxPolicy.mode(SmartHomeScene.CHARGING,charge,-12.5,false))
        for(x in listOf(charge.copy(chargePaused=true),charge.copy(bmsLive=false),charge.copy(rideActive=true),charge.copy(motion=SmartHomeMotion.MOVING)))
            assertNull(HomeFxPolicy.mode(SmartHomeScene.CHARGING,x,-12.5,false))
        assertNull(HomeFxPolicy.mode(SmartHomeScene.CHARGE_PAUSED,charge,-12.5,false))
        assertNull(HomeFxPolicy.mode(SmartHomeScene.CHARGING,charge,0.0,false))
        assertNull(HomeFxPolicy.mode(SmartHomeScene.CHARGING,charge,Double.NaN,false))
        val ride=e.copy(rideActive=true,motion=SmartHomeMotion.MOVING)
        assertEquals(HomeFxMode.RIDE,HomeFxPolicy.mode(SmartHomeScene.RIDING,ride,5.0,false))
        assertNull(HomeFxPolicy.mode(SmartHomeScene.RIDING,ride,5.0,true))
        assertNull(HomeFxPolicy.mode(SmartHomeScene.TEMPORARY_STOP,ride.copy(motion=SmartHomeMotion.STATIONARY),0.0,false))
    }
    @Test fun remainingTimeUsesRawBmsCapacityAndCurrentAndRejectsInvalids(){
        assertEquals(120L,HomeFxPolicy.remainingMinutes(135.0,110.0,-12.5))
        assertNull(HomeFxPolicy.remainingMinutes(135.0,110.0,12.5))
        assertNull(HomeFxPolicy.remainingMinutes(135.0,135.0,-12.5))
        assertNull(HomeFxPolicy.remainingMinutes(135.0,140.0,-12.5))
        assertNull(HomeFxPolicy.remainingMinutes(135.0,Double.NaN,-12.5))
        assertNull(HomeFxPolicy.remainingMinutes(135.0,110.0,-.1))
    }
    @Test fun phoneChargeVisualDoesNotWaitForQualifiedRecordOrMeasuredZeroWithFreshDetector(){
        val unknown=e.copy(motion=SmartHomeMotion.UNKNOWN)
        assertEquals(PhoneChargeVisual.DETECTING,HomeFxPolicy.localCharge(unknown,-31.3,-2510.0,true))
        assertEquals(PhoneChargeVisual.NONE,HomeFxPolicy.localCharge(unknown,-31.3,-2510.0,false))
        assertEquals(PhoneChargeVisual.SESSION,HomeFxPolicy.localCharge(unknown.copy(chargeActive=true),-31.3,-2510.0,false))
        assertEquals(HomeFxMode.CHARGE,HomeFxPolicy.mode(SmartHomeScene.PREPARING,unknown,-31.3,false,PhoneChargeVisual.DETECTING))
        assertEquals(HomeFxMode.CHARGE,HomeFxPolicy.mode(SmartHomeScene.CHARGING,unknown.copy(chargeActive=true),-31.3,false))
        assertNull(HomeFxPolicy.mode(SmartHomeScene.CHARGING,unknown.copy(chargeActive=true),-31.3,true))
        for(x in listOf(unknown.copy(bmsLive=false),unknown.copy(monitorActive=false),unknown.copy(rideActive=true),
            unknown.copy(chargePaused=true),unknown.copy(chargeAwaitingObservation=true),unknown.copy(motion=SmartHomeMotion.MOVING),
            unknown.copy(motion=SmartHomeMotion.POSSIBLE_MOVING)))
            assertEquals(PhoneChargeVisual.NONE,HomeFxPolicy.localCharge(x,-31.3,-2510.0,true))
        assertEquals(PhoneChargeVisual.NONE,HomeFxPolicy.localCharge(unknown,-31.3,2510.0,true))
        assertEquals(PhoneChargeVisual.NONE,HomeFxPolicy.localCharge(unknown,0.0,0.0,true))
        val detector=CapacityRun(1_000,5_000,true,135.0,74,82,99.0,109.3,null,null,null,null,Measure(inAh=.606,seconds=70.0))
        assertTrue(HomeFxPolicy.detectorFresh(detector,5_100))
        assertFalse(HomeFxPolicy.detectorFresh(detector,10_001))
        assertFalse(HomeFxPolicy.detectorFresh(detector,4_999))
        assertFalse(HomeFxPolicy.detectorFresh(detector.copy(finished=true),5_100))
        assertFalse(HomeFxPolicy.detectorFresh(detector.copy(charge=false),5_100))
        assertFalse(HomeFxPolicy.detectorFresh(detector.copy(totals=Measure()),5_100))
    }

    @Test fun runStateActuallyEnablesStandbyAndRejectsConflicts(){
        assertEquals(HomeFxMode.STANDBY,HomeFxPolicy.selectForRun(HomeFxMode.STANDBY,VehicleRunState.ON,PhoneChargeVisual.NONE,false,false,false))
        assertNull(HomeFxPolicy.selectForRun(HomeFxMode.STANDBY,VehicleRunState.HISTORICAL_ON,PhoneChargeVisual.NONE,false,false,false))
        assertNull(HomeFxPolicy.selectForRun(HomeFxMode.STANDBY,VehicleRunState.ON,PhoneChargeVisual.NONE,false,false,true))
        assertNull(HomeFxPolicy.selectForRun(HomeFxMode.RIDE,VehicleRunState.RIDING,PhoneChargeVisual.NONE,false,false,false))
        assertEquals(HomeFxMode.RIDE,HomeFxPolicy.selectForRun(HomeFxMode.RIDE,VehicleRunState.RIDING,PhoneChargeVisual.NONE,false,true,false))
        assertEquals(HomeFxMode.CHARGE,HomeFxPolicy.selectForRun(null,VehicleRunState.CHARGING,PhoneChargeVisual.NONE,true,false,false))
        assertNull(HomeFxPolicy.selectForRun(null,VehicleRunState.CHARGING,PhoneChargeVisual.NONE,true,false,true))
        assertTrue(SurfaceAnimationPolicy.chargeFlow(-31.3,-2510.0))
        assertFalse(SurfaceAnimationPolicy.chargeFlow(-31.3,2510.0))
        assertFalse(SurfaceAnimationPolicy.chargeFlow(-31.3,Double.NaN))
        assertNull(SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,true,true,SmartHomeMotion.MOVING,false,true))
    }
    @Test fun chargeTotalsAreScopedMeasuredAndNeverDerivedFromSoc(){
        val r=SessionRecord("charge","fixture",SessionKind.CHARGE,1000L,181000L,seconds=170.0,chargeAh=1.2,chargeWh=90.0,startSoc=70,endSoc=72,
            maxDelta=5,maxTemp=16,evidence=SessionEvidence(firstAh=95.9,lastAh=97.1,chargeProof=ChargeProof(ChargePhase.CHARGING)))
        val good=ChargeDisplayTotals.from(r,"fixture",181000L)
        assertEquals(1000L,good.start)
        assertEquals(170L,good.effectiveSeconds)
        assertEquals(1.2,good.ah!!,0.001)
        assertEquals(90.0,good.wh!!,0.001)
        assertEquals(ChargeDisplayTotals(),ChargeDisplayTotals.from(r,"other",181000L))
        assertEquals(ChargeDisplayTotals(),ChargeDisplayTotals.from(r,"fixture",180000L))
        assertEquals(ChargeDisplayTotals(),ChargeDisplayTotals.from(null,"fixture",181000L))
    }

    @Test fun conflictingMovementAndPendingChargeCannotAnimateAsCharging(){
        assertFalse(HomeFxPolicy.cloudChargeConflict(e))
        for(x in listOf(e.copy(rideActive=true),e.copy(chargeActive=true),e.copy(chargePaused=true),
            e.copy(chargeAwaitingObservation=true),e.copy(motion=SmartHomeMotion.POSSIBLE_MOVING)))
            assertTrue(HomeFxPolicy.cloudChargeConflict(x))
        assertTrue(HomeFxPolicy.conflictingCharge(e.copy(chargeActive=true,rideActive=true)))
        assertTrue(HomeFxPolicy.conflictingCharge(e.copy(chargePaused=true,motion=SmartHomeMotion.MOVING)))
        assertFalse(HomeFxPolicy.conflictingCharge(e.copy(chargeActive=true)))
        assertFalse(HomeFxPolicy.conflictingCharge(e.copy(rideActive=true)))
    }
}
