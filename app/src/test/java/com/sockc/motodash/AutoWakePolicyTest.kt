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
}
