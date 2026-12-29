package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.sockc.motodash.VehicleRxPolicy.Result.*;

public class VehicleRxRc811Test {
    @Test public void ingressAdmissionDistinguishesAllGates(){
        assertEquals(ACCEPT,VehicleRxPolicy.classify(true,true,true,true,true,false,false,false,false));
        assertEquals(EARLY,VehicleRxPolicy.classify(true,true,true,true,false,true,false,false,false));
        assertEquals(ACCEPT,VehicleRxPolicy.classify(true,true,true,true,true,true,false,false,false));
        assertEquals(STALE_LINK,VehicleRxPolicy.classify(false,true,true,true,true,false,false,false,false));
        assertEquals(ASSET_REJECTED,VehicleRxPolicy.classify(true,false,true,true,true,false,false,false,false));
        assertEquals(LEGACY_NO_VALUE,VehicleRxPolicy.classify(true,true,false,false,true,false,false,false,false));
        assertEquals(NO_VALUE,VehicleRxPolicy.classify(true,true,false,true,true,false,false,false,false));
        assertEquals(UNSUBSCRIBE,VehicleRxPolicy.classify(true,true,true,true,true,false,true,false,false));
        assertEquals(UNSUBSCRIBE,VehicleRxPolicy.classify(true,true,true,true,false,true,false,true,false));
        assertEquals(PAUSED,VehicleRxPolicy.classify(true,true,true,true,true,false,false,false,true));
        assertEquals(NOT_SUBSCRIBED,VehicleRxPolicy.classify(true,true,true,true,false,false,false,false,false));
        // Pre-33 payload-bearing callback remains usable.
        assertEquals(ACCEPT,VehicleRxPolicy.classify(true,true,true,false,true,false,false,false,false));
    }
    @Test public void earlyFrameOnlyAfterExactSuccessfulEnable(){
        assertTrue(VehicleRxPolicy.replay(true,true,true,false,1999,1000));
        assertFalse(VehicleRxPolicy.replay(false,true,true,false,1999,1000));
        assertFalse(VehicleRxPolicy.replay(true,false,true,false,1999,1000));
        assertFalse(VehicleRxPolicy.replay(true,true,false,false,1999,1000));
        assertFalse(VehicleRxPolicy.replay(true,true,true,true,1999,1000));
        assertFalse(VehicleRxPolicy.replay(true,true,true,false,4000,1000));
        assertFalse(VehicleRxPolicy.replay(true,true,true,false,999,1000));
    }
    @Test public void noFrameProbeIsBoundedByLiveLinkAndGates(){
        VehicleRxPolicy.SilentProbe p=new VehicleRxPolicy.SilentProbe();
        assertFalse(p.due(100000,true));
        p.subscribed(1000);
        assertFalse(p.due(45999,true));
        assertFalse(p.due(46000,false)); // Root / pending / manual pause / identity gate
        assertTrue(p.due(46000,true));
        p.attempt();
        assertFalse(p.due(1000000,true));
        p.subscribed(2000000);
        assertFalse(p.due(3000000,true)); // no reset on same link
        p.reset();p.subscribed(1000);p.observed();
        assertFalse(p.due(46000,true)); // zero/other payload is data too
        p.reset();p.subscribed(1000);p.issuedByMovingRecovery();
        assertFalse(p.due(46000,true)); // no double automatic probe
        p.reset();p.subscribed(5000);
        assertTrue(p.due(50000,true));
    }
}
