package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class AutoWakePolicyTest{
    @Test fun startOnlyForAuthorizedSavedDevice(){
        assertEquals(WakeDecision.START,AutoWakePolicy.decide(true,true,true,true,false,false))
        assertEquals(WakeDecision.DISABLED,AutoWakePolicy.decide(false,true,true,true,false,false))
        assertEquals(WakeDecision.NO_DEVICE,AutoWakePolicy.decide(true,false,true,true,false,false))
        assertEquals(WakeDecision.NO_PERMISSION,AutoWakePolicy.decide(true,true,false,true,false,false))
        assertEquals(WakeDecision.BLUETOOTH_OFF,AutoWakePolicy.decide(true,true,true,false,false,false))
        assertEquals(WakeDecision.BACKUP,AutoWakePolicy.decide(true,true,true,true,true,false))
        assertEquals(WakeDecision.ALREADY_ACTIVE,AutoWakePolicy.decide(true,true,true,true,false,true))
    }
    @Test fun neverReplaceExistingConnectionOrManualScan(){
        assertTrue(AutoWakePolicy.shouldConnect("saved",null,false))
        assertFalse(AutoWakePolicy.shouldConnect("saved","saved",false))
        assertFalse(AutoWakePolicy.shouldConnect("saved","other",false))
        assertFalse(AutoWakePolicy.shouldConnect("saved",null,true))
        assertFalse(AutoWakePolicy.shouldConnect(null,null,false))
    }
    @Test fun locationPermissionIsIndependentOfBluetooth(){
        assertFalse(AutoWakePolicy.locationEligible(35,true,false,false,false))
        assertTrue(AutoWakePolicy.locationEligible(35,true,false,true,false))
        assertTrue(AutoWakePolicy.locationEligible(35,true,true,false,false))
        assertTrue(AutoWakePolicy.locationEligible(35,true,false,false,true))
        assertFalse(AutoWakePolicy.locationEligible(35,false,true,true,true))
        assertTrue(AutoWakePolicy.locationEligible(28,true,false,false,false))
    }
    @Test fun phoneAndCarFallbackAreIndependentOfPresence(){
        for(presence in listOf(false,true)){
            assertTrue(AutoWakePolicy.automaticEnabled(WakeSource.PHONE,false,true,false,presence))
            assertTrue(AutoWakePolicy.automaticEnabled(WakeSource.CAR,false,false,true,presence))
            assertFalse(AutoWakePolicy.automaticEnabled(WakeSource.PHONE,false,false,true,presence))
            assertFalse(AutoWakePolicy.automaticEnabled(WakeSource.CAR,false,true,false,presence))
            assertTrue(AutoWakePolicy.automaticEnabled(WakeSource.PHONE,true,false,false,presence))
            assertEquals(presence,AutoWakePolicy.automaticEnabled(WakeSource.PRESENCE,false,true,true,presence))
        }
        assertFalse(AutoWakePolicy.phoneDefersToPresence(WakeSource.PHONE,false,false))
        assertTrue(AutoWakePolicy.phoneDefersToPresence(WakeSource.PHONE,false,true))
        assertFalse(AutoWakePolicy.phoneDefersToPresence(WakeSource.CAR,false,true))
    }
    @Test fun phoneSignalMustMatchSavedVehicleAndBeFreshWithoutNearThreshold(){
        assertTrue(AutoWakePolicy.phoneSignalReady("AA:BB","aa:bb",1000,1000))
        assertTrue(AutoWakePolicy.phoneSignalReady("AA:BB","AA:BB",1000,9000))
        assertFalse(AutoWakePolicy.phoneSignalReady("AA:BB","AA:BB",1000,9001))
        assertFalse(AutoWakePolicy.phoneSignalReady("AA:BB","CC:DD",1000,1001))
        assertFalse(AutoWakePolicy.phoneSignalReady("AA:BB",null,-1,1001))
        assertFalse(AutoWakePolicy.phoneSignalReady("AA:BB","AA:BB",2000,1001))
        assertFalse(AutoWakePolicy.phoneSignalReady(null,"AA:BB",1000,1001))
    }
    @Test fun queuedTriggersCannotReplaceExistingTarget(){
        // All deliveries use shouldConnect at the serial service admission boundary.
        var target:String?=null
        var starts=0
        for(source in listOf(WakeSource.PHONE,WakeSource.PRESENCE,WakeSource.CAR)){
            if(AutoWakePolicy.shouldConnect("saved",target,false)){starts++;target="saved"}
        }
        assertEquals(1,starts)
        assertFalse(AutoWakePolicy.shouldConnect("saved",null,true))
        assertFalse(AutoWakePolicy.shouldConnect("saved","different",false))
    }
}

