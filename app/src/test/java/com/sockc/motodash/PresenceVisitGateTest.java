package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class PresenceVisitGateTest {
    @Test public void briefDisappearanceNeverRearms() {
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.COMPLETED);
        g.absent(1000);assertFalse(g.present(2326));assertEquals(PresenceVisitGate.State.COMPLETED,g.state);
        g.absent(3000);assertFalse(g.present(32999));assertTrue(g.latched());
    }
    @Test public void confirmedAbsenceRearmsOnce(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.COMPLETED);g.requests=1;
        g.absent(1000);g.absent(2000);assertTrue(g.present(31000));assertEquals(0,g.requests);assertFalse(g.present(32000));assertFalse(g.latched());
    }
    @Test public void activeDeliveryCannotRearm(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.STARTED);g.absent(1000);assertFalse(g.present(32000));assertTrue(g.latched());
    }
    @Test public void retryOnlyDefiniteFailureAndBounded(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.ARMED);g.near();assertTrue(g.canRequest(0,true));g.request(0,"a");
        assertFalse(g.canRequest(100000,true));assertFalse(g.denied("wrong"));assertTrue(g.denied("a"));
        assertFalse(g.canRequest(14999,true));assertFalse(g.canRequest(15000,false));assertTrue(g.canRequest(15000,true));g.request(15000,"b");assertTrue(g.denied("b"));
        assertFalse(g.canRequest(44999,true));assertTrue(g.canRequest(45000,true));g.request(45000,"c");g.denied("c");assertFalse(g.canRequest(100000,true));
    }
    @Test public void successfulVisitNoDuplicate(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.NEAR);g.request(0,"a");assertFalse(g.started("wrong"));assertTrue(g.started("a"));assertFalse(g.started("a"));
        assertTrue(g.completed("a"));assertFalse(g.canRequest(100000,true));
    }
    @Test public void interruptedServiceCanRearmAfterRealDeparture(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.NEAR);g.request(0,"a");g.started("a");g.absent(1000);
        assertFalse(g.expire(29999));assertTrue(g.expire(30000));assertFalse(g.canRequest(30000,true));assertTrue(g.present(31000));
    }
    @Test public void ambiguousTimeoutNeverRetries(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.NEAR);g.request(0,"a");assertFalse(g.expire(19999));assertTrue(g.expire(20000));assertFalse(g.canRequest(100000,true));assertFalse(g.started("a"));
    }
    private PresenceVisitGate completed(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.ARMED);
        g.near();g.request(100,"old");g.started("old");g.completed("old");return g;
    }
    @Test public void actualSleepWithDeparturePersistsNewArmedVisit(){
        PresenceVisitGate g=completed();g.absent(1000);
        assertFalse(g.rearmAfterAwaySleep(30999));
        assertTrue(g.rearmAfterAwaySleep(31000));
        assertEquals(PresenceVisitGate.State.ARMED,g.state);
        assertEquals(0,g.requests);assertFalse(g.matches("old"));
        assertFalse(g.rearmAfterAwaySleep(32000));assertFalse(g.canRequest(32000,true));
        assertFalse(g.keepAbsenceAcrossRegistration(33000,true));
        assertFalse(g.canRequest(33000,true));
        PresenceProximity proximity=new PresenceProximity(g.latched());
        assertFalse(proximity.sample(34000,-53,-70,3000));
        assertFalse(proximity.sample(35500,-53,-70,3000));
        assertTrue(proximity.sample(37000,-53,-70,3000));
        g.near();assertTrue(g.canRequest(37000,true));
    }
    @Test public void sleepWithoutProofOrManualStopNeverGrantsNewVisit(){
        PresenceVisitGate g=completed();assertFalse(g.rearmAfterAwaySleep(100000));
        g.absent(1000);g.appeared(2000);assertFalse(g.rearmAfterAwaySleep(100000));
        g.absent(3000);g.appeared(34000);assertFalse(g.rearmAfterAwaySleep(35000));
        g.manualStop();g.absent(40000);assertFalse(g.rearmAfterAwaySleep(80000));
        g=completed();g.absent(1000);g.radioInterrupted();assertFalse(g.rearmAfterAwaySleep(100000));
    }
    @Test public void registrationPreservesMatureSameBootEvidenceOnly(){
        PresenceVisitGate g=completed();g.absent(1000);
        assertTrue(g.keepAbsenceAcrossRegistration(31000,true));assertTrue(g.latched());
        assertFalse(g.canRequest(32000,true));assertTrue(g.present(33000));
        g=completed();g.absent(1000);
        assertFalse(g.keepAbsenceAcrossRegistration(30999,true));assertFalse(g.present(50000));
        g=completed();g.absent(1000);
        assertFalse(g.keepAbsenceAcrossRegistration(50000,false));assertFalse(g.present(51000));
        g=completed();g.absent(1000);g.appeared(31000);
        assertTrue(g.keepAbsenceAcrossRegistration(40000,true));assertTrue(g.present(41000));
    }
}

