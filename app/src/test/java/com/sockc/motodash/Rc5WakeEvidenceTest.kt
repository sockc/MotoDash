package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class Rc5WakeEvidenceTest {
    @Test fun foregroundEvidenceCannotCrossVehicleBmsScopeModeOrPhoneEntry(){
        val identity=PhoneWakeIdentity("00:11:22:33:44:55","AA:BB:CC:DD:EE:FF","vehicle:binding",BmsPhoneMode.SIGNAL,7,2)
        assertTrue(identity.matches("00:11:22:33:44:55","aa:bb:cc:dd:ee:ff","vehicle:binding",BmsPhoneMode.SIGNAL,7,2))
        assertFalse(identity.matches("00:11:22:33:44:56","AA:BB:CC:DD:EE:FF","vehicle:binding",BmsPhoneMode.SIGNAL,7,2))
        assertFalse(identity.matches("00:11:22:33:44:55","AA:BB:CC:DD:EE:01","vehicle:binding",BmsPhoneMode.SIGNAL,7,2))
        assertFalse(identity.matches("00:11:22:33:44:55","AA:BB:CC:DD:EE:FF","vehicle:new-binding",BmsPhoneMode.SIGNAL,7,2))
        assertFalse(identity.matches("00:11:22:33:44:55","AA:BB:CC:DD:EE:FF","vehicle:binding",BmsPhoneMode.SMART,7,2))
        assertFalse(identity.matches("00:11:22:33:44:55","AA:BB:CC:DD:EE:FF","vehicle:binding",BmsPhoneMode.SIGNAL,8,2))
        assertFalse(identity.matches("00:11:22:33:44:55","AA:BB:CC:DD:EE:FF","vehicle:binding",BmsPhoneMode.SIGNAL,7,3))
    }
    @Test fun actualPhoneBeaconRequiresExactTargetFreshPacketAndExistingNearPolicy(){
        val target="AA:BB:CC:DD:EE:FF"
        assertTrue(PhoneWakeEvidencePolicy.validPacket(target,target,15_000,15_000,-70))
        assertFalse(PhoneWakeEvidencePolicy.validPacket(target,"AA:BB:CC:DD:EE:01",15_000,15_000,-20))
        assertFalse(PhoneWakeEvidencePolicy.validPacket(target,target,15_000,2_999,-20))
        assertFalse(PhoneWakeEvidencePolicy.validPacket(target,target,15_000,16_001,-20))
        assertFalse(PhoneWakeEvidencePolicy.validPacket(target,target,15_000,15_000,1))
        val p=PresenceProximity(false)
        p.sample(1000,-69,-70,3000)
        assertTrue(p.freshSignal(1000))
        assertFalse(p.freshNear(1000,3000))
        p.sample(2000,-69,-70,3000);p.sample(4000,-69,-70,3000)
        assertTrue(p.freshNear(4000,3000))
        assertFalse(p.freshSignal(16_001))
        assertEquals(20_000L,PhoneWakeEvidencePolicy.observationDuration(3))
        assertEquals(25_000L,PhoneWakeEvidencePolicy.observationDuration(15))
    }
    @Test fun staleCdmFlagIsNotActualAssociationOrDepartureEvidence(){
        val p=CompanionObservationPolicy
        assertEquals(CompanionObservationAction.CLEAR_REVOKED,p.reconcile(false,true,true))
        assertEquals(CompanionObservationAction.UNKNOWN,p.reconcile(null,true,true))
        assertEquals(CompanionObservationAction.REQUEST,p.reconcile(true,true,false))
        assertEquals(CompanionObservationAction.KEEP,p.reconcile(true,true,true))
        assertEquals(CompanionObservationAction.REQUEST,p.reconcile(true,false,false))
        assertEquals(CompanionObservationAction.NONE,p.reconcile(false,false,false))
        assertFalse(p.absenceUsable(false,true))
        assertFalse(p.absenceUsable(null,true))
        assertFalse(p.absenceUsable(true,false))
        assertTrue(p.absenceUsable(true,true))
    }
    @Test fun duplicateAdmissionIsPerEffectiveOpportunityAndManualCancellation(){
        val fence=WakeDispatchFence()
        val phone=WakeDispatchKey(WakeSource.PHONE,1,"pack",7)
        val car=WakeDispatchKey(WakeSource.CAR,1,"pack",10)
        val visit=WakeDispatchKey(WakeSource.PRESENCE,1,"pack",0,"visit")
        fence.dispatched(phone,1000)
        assertFalse(fence.duplicate(car,1100));fence.dispatched(car,1100)
        assertFalse(fence.duplicate(visit,1200));fence.dispatched(visit,1200)
        assertTrue(fence.duplicate(phone,1250)) // interleaving cannot erase it
        assertTrue(fence.duplicate(car,1250))
        assertFalse(fence.duplicate(car.copy(opportunity=11),1250)) // genuine disconnect/reconnect
        assertFalse(fence.duplicate(car.copy(requestEpoch=2),1250))
        fence.rejected(car)
        assertFalse(fence.duplicate(car,1250))
        assertFalse(fence.duplicate(phone,2800)) // old boundary unchanged
        fence.reset()
        assertFalse(fence.duplicate(visit,1250))
    }
    @Test fun screenAndForegroundFailureCanArriveInEitherOrder(){
        assertFalse(AaWakeState.screenRetryEligible(true,false,true,true,"SERVICE_REQUESTED"))
        assertFalse(AaWakeState.screenRetryEligible(false,false,true,true,"SERVICE_FOREGROUND_FAILED"))
        assertTrue(AaWakeState.screenRetryEligible(true,false,true,true,"SERVICE_FOREGROUND_FAILED"))
        assertTrue(AaWakeState.screenRetryEligible(true,false,true,true,"SERVICE_START_REJECTED:Exception"))
        assertFalse(AaWakeState.screenRetryEligible(true,true,true,true,"SERVICE_FOREGROUND_FAILED"))
        assertFalse(AaWakeState.screenRetryEligible(true,false,false,true,"SERVICE_FOREGROUND_FAILED"))
        assertFalse(AaWakeState.screenRetryEligible(true,false,true,false,"SERVICE_FOREGROUND_FAILED"))
        assertFalse(AaWakeState.screenRetryEligible(true,false,true,true,"DISABLED"))
    }
}
