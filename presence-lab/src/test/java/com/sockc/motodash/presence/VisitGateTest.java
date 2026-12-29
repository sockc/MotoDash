package com.sockc.motodash.presence;
import org.junit.Test;
import static org.junit.Assert.*;
public class VisitGateTest {
    @Test public void briefDisappearanceNeverRearms() {
        VisitGate g=new VisitGate(VisitGate.State.COMPLETED);
        g.absent(1000);assertFalse(g.present(2326));assertEquals(VisitGate.State.COMPLETED,g.state);
        g.absent(3000);assertFalse(g.present(32999));assertTrue(g.latched());
    }
    @Test public void confirmedAbsenceRearmsOnce(){
        VisitGate g=new VisitGate(VisitGate.State.COMPLETED);g.requests=1;
        g.absent(1000);g.absent(2000);assertTrue(g.present(31000));assertEquals(0,g.requests);assertFalse(g.present(32000));assertFalse(g.latched());
    }
    @Test public void activeDeliveryCannotRearm(){
        VisitGate g=new VisitGate(VisitGate.State.STARTED);g.absent(1000);assertFalse(g.present(32000));assertTrue(g.latched());
    }
    @Test public void retryOnlyDefiniteFailureAndBounded(){
        VisitGate g=new VisitGate(VisitGate.State.ARMED);g.near();assertTrue(g.canRequest(0,true));g.request(0,"a");
        assertFalse(g.canRequest(100000,true));assertFalse(g.denied("wrong"));assertTrue(g.denied("a"));
        assertFalse(g.canRequest(14999,true));assertFalse(g.canRequest(15000,false));assertTrue(g.canRequest(15000,true));g.request(15000,"b");assertTrue(g.denied("b"));
        assertFalse(g.canRequest(44999,true));assertTrue(g.canRequest(45000,true));g.request(45000,"c");g.denied("c");assertFalse(g.canRequest(100000,true));
    }
    @Test public void successfulVisitNoDuplicate(){
        VisitGate g=new VisitGate(VisitGate.State.NEAR);g.request(0,"a");assertFalse(g.started("wrong"));assertTrue(g.started("a"));assertFalse(g.started("a"));
        assertTrue(g.completed("a"));assertFalse(g.canRequest(100000,true));
    }
    @Test public void interruptedServiceCanRearmAfterRealDeparture(){
        VisitGate g=new VisitGate(VisitGate.State.NEAR);g.request(0,"a");g.started("a");g.absent(1000);
        assertFalse(g.expire(29999));assertTrue(g.expire(30000));assertFalse(g.canRequest(30000,true));assertTrue(g.present(31000));
    }
    @Test public void ambiguousTimeoutNeverRetries(){
        VisitGate g=new VisitGate(VisitGate.State.NEAR);g.request(0,"a");assertFalse(g.expire(19999));assertTrue(g.expire(20000));assertFalse(g.canRequest(100000,true));assertFalse(g.started("a"));
    }
}
