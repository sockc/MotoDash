package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;

public class PresenceRc822Test {
    private PresenceVisitGate completed(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.ARMED);
        g.near();g.request(10,"initial");g.started("initial");g.completed("initial");return g;
    }
    @Test public void recoveryDoesNotResetVisitAndRequiresNewNearAndInactive(){
        PresenceVisitGate g=completed();g.radioInterrupted();
        assertEquals(PresenceVisitGate.WAIT_RADIO,g.recoveryAt);
        assertFalse(g.canRecover(1000,true,false));g.openRecovery(1000);
        assertFalse(g.canRecover(2000,false,false));assertFalse(g.canRecover(2000,true,true));
        assertTrue(g.canRecover(2000,true,false));assertTrue(g.requestRecovery(2000,"restart"));
        assertEquals(1,g.requests);assertEquals(1,g.recoveryRequests);
        assertTrue(g.ticketFresh(2001,"restart"));assertFalse(g.ticketFresh(2001,"initial"));
        assertTrue(g.started("restart"));assertTrue(g.completed("restart"));
        assertFalse(g.canRecover(3000,true,false));assertFalse(g.canRequest(3000,true));
    }
    @Test public void denialAndAmbiguousDeliveryCannotRepeat(){
        PresenceVisitGate g=completed();g.radioInterrupted();g.openRecovery(1000);
        assertTrue(g.requestRecovery(2000,"restart"));assertTrue(g.denied("restart"));
        assertEquals(PresenceVisitGate.State.COMPLETED,g.state);
        assertFalse(g.canRequest(99999,true));assertFalse(g.canRecover(99999,true,false));
        g=completed();g.radioInterrupted();g.openRecovery(1000);g.requestRecovery(2000,"restart");
        assertTrue(g.expire(22000));assertEquals(PresenceVisitGate.State.UNCERTAIN,g.state);
        g.radioInterrupted();g.openRecovery(23000);assertFalse(g.canRecover(24000,true,false));
    }
    @Test public void radioWindowExpiresAndCannotExtendOnReregister(){
        PresenceVisitGate g=completed();g.radioInterrupted();g.openRecovery(1000);g.openRecovery(200000);
        assertEquals(1000,g.recoveryAt);
        assertTrue(g.recoveryOpen(300999));assertTrue(g.expireRecovery(301000));
        g.openRecovery(302000);assertFalse(g.recoveryOpen(302000));
        g.radioInterrupted();g.openRecovery(400000);assertTrue(g.recoveryOpen(401000));
    }
    @Test public void manualStopAndLegacyEmptyTokenAreNeverRecovered(){
        PresenceVisitGate g=completed();g.manualStop();g.radioInterrupted();g.openRecovery(1000);
        assertFalse(g.canRecover(2000,true,false));
        g.reboot(true);g.openRecovery(0);assertFalse(g.canRecover(3000,true,false));
        g.absent(5000);assertTrue(g.present(35000));assertEquals(PresenceVisitGate.State.ARMED,g.state);
        assertEquals(0,g.recoveryRequests);
        g=new PresenceVisitGate(PresenceVisitGate.State.COMPLETED);g.requests=1;g.radioInterrupted();
        assertFalse(g.recoveryOpen(2000));
    }
    @Test public void bootOnlyRecoversCompletedAndHonorsPreference(){
        PresenceVisitGate g=completed();g.reboot(true);g.openRecovery(10);
        assertTrue(g.recoveryOpen(20));assertEquals("BOOT",g.recoverySource);assertEquals(1,g.requests);
        g=completed();g.reboot(false);g.openRecovery(10);
        assertEquals(PresenceVisitGate.State.UNCERTAIN,g.state);assertFalse(g.recoveryOpen(20));
        g=completed();g.radioInterrupted();g.openRecovery(900000);g.requestRecovery(900001,"r");
        g.reboot(true);g.openRecovery(10);assertFalse(g.recoveryOpen(20));
    }
    @Test public void newRadioProofNeedsDistinctSustainedPackets(){
        PresenceProximity p=new PresenceProximity(false);
        assertFalse(p.sample(1000,-60,-70,3000));assertFalse(p.sample(1000,-60,-70,3000));
        assertFalse(p.sample(2500,-60,-70,3000));assertTrue(p.sample(4000,-60,-70,3000));
        p=new PresenceProximity(false);assertFalse(p.sample(4001,-60,-70,3000));
        assertFalse(p.sample(21000,-60,-70,3000)); // gap discards earlier proof
    }
}
