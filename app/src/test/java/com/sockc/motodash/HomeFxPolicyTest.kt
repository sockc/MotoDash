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
}
