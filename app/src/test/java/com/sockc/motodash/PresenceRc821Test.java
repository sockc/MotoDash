package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;

public class PresenceRc821Test {
    @Test public void companionMustWaitForFreshScanAndNeverRearmOnDuplicates(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.COMPLETED);
        g.requests=1;g.absent(1000);
        assertTrue(g.appeared(31000));assertFalse(g.appeared(33000));
        assertTrue(g.latched());assertFalse(g.canRequest(33000,true));
        assertTrue(g.present(34000));assertFalse(g.latched());assertEquals(0,g.requests);
        assertFalse(g.present(35000));
    }
    @Test public void shortOutageAndNewDisappearanceDoNotAccumulate(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.COMPLETED);
        g.absent(1000);assertTrue(g.appeared(2000));assertFalse(g.present(40000));
        g.absent(41000);g.appeared(73000);g.absent(74000);
        assertFalse(g.present(75000));assertTrue(g.latched());
    }
    @Test public void radioOffCannotGrantDuplicateVisitOrKeepStaleNear(){
        PresenceVisitGate g=new PresenceVisitGate(PresenceVisitGate.State.COMPLETED);
        g.requests=1;g.absent(1000);g.appeared(32000);g.radioInterrupted();
        assertEquals(-1,g.absent);assertEquals(-1,g.returned);assertFalse(g.present(40000));
        assertFalse(g.canRequest(40000,true));assertEquals(1,g.requests);
        g=new PresenceVisitGate(PresenceVisitGate.State.NEAR);g.radioInterrupted();
        assertEquals(PresenceVisitGate.State.ARMED,g.state);assertFalse(g.canRequest(50000,true));
        g.near();g.request(50000,"x");g.radioInterrupted();
        assertEquals(PresenceVisitGate.State.UNCERTAIN,g.state);assertFalse(g.canRequest(100000,true));
    }
    @Test public void vehicleRawSpeedFreshnessAndMotionAreSeparate(){
        assertTrue(PresenceWindowPolicy.freshRx(11000,1000));assertFalse(PresenceWindowPolicy.freshRx(11001,1000));
        assertFalse(PresenceWindowPolicy.freshRx(1000,1001));assertFalse(PresenceWindowPolicy.freshRx(1000,-1));
        assertEquals("NATIVE_ZERO",PresenceWindowPolicy.speedState(true,0.0,null));
        assertEquals("GPS_ZERO_NO_NATIVE_SPEED",PresenceWindowPolicy.speedState(true,null,0.0));
        assertEquals("MOVING_NO_NATIVE_SPEED",PresenceWindowPolicy.speedState(true,null,15.0));
        assertEquals("MOTION_UNKNOWN_NO_NATIVE_SPEED",PresenceWindowPolicy.speedState(true,null,null));
        assertEquals("DISCONNECTED",PresenceWindowPolicy.speedState(false,null,15.0));
    }
    @Test public void reusedConnectionsAreExplicitAndVisitMilestonesReset(){
        PresenceWindowPolicy.Milestones m=new PresenceWindowPolicy.Milestones();
        m.reset(1000,2000);m.baseline("first",true,true,false,false,true,false,false);
        m.observe(2000,true,false,false,true,false,false);
        assertTrue(m.report().contains("visit=first reusedAtStart=service:true,vehicle:true,rx:false"));
        assertTrue(m.report().contains("vehicle=1000 rx=-1 speed=-1 bms=1000"));
        m.reset(100000,101000);m.baseline("next",false,false,false,false,false,false,false);
        assertTrue(m.report().contains("visit=next reusedAtStart=service:false"));
        assertTrue(m.report().contains("vehicle=-1 rx=-1 speed=-1 bms=-1"));
    }
}
