package com.sockc.motodash;

import org.junit.Test;
import static org.junit.Assert.*;

public class NiuRc86MotionTest {
    private static final double NONE=Double.NaN;
    private VehicleMotionPolicy.Decision d(long now,double raw,long rawAt,double gps,long gpsAt,double p,long pAt){
        return VehicleMotionPolicy.assess(now,raw,rawAt,gps,gpsAt,p,pAt);
    }
    @Test public void staleOriginalDoesNotShadowFreshGpsOrPower(){
        assertEquals(VehicleMotionPolicy.State.MOVING,d(10000,0,1000,14,9990,0,9990).state);
        assertEquals("GPS_SPEED",d(10000,0,1000,14,9990,0,9990).reason);
        assertEquals(VehicleMotionPolicy.State.POSSIBLE_MOVING,d(10000,0,1000,NONE,-1,450,9990).state);
        assertFalse(d(10000,0,1000,NONE,-1,450,9990).moving());
        assertTrue(d(10000,0,1000,NONE,-1,450,9990).possibleMotion());
    }
    @Test public void zeroAndChargingAreNotMovement(){
        assertEquals(VehicleMotionPolicy.State.STATIONARY,d(10000,0,9990,NONE,-1,1000,9990).state);
        assertEquals(VehicleMotionPolicy.State.UNKNOWN,d(10000,NONE,-1,NONE,-1,-2500,9990).state);
        assertEquals(VehicleMotionPolicy.State.STATIONARY,d(10000,NONE,-1,0,9990,-2500,9990).state);
        assertEquals(VehicleMotionPolicy.State.POSSIBLE_MOVING,d(10000,0,9990,10,9990,NONE,-1).state);
    }
    @Test public void recentTravelHintExpiresAndNeedsCorroboration(){
        assertEquals(VehicleMotionPolicy.State.POSSIBLE_MOVING,d(20000,20,1000,NONE,-1,0,19990).state);
        assertEquals(VehicleMotionPolicy.State.MOVING,d(20000,20,1000,NONE,-1,450,19990).state);
        assertEquals(VehicleMotionPolicy.State.STATIONARY,d(20000,20,1000,0,19990,0,19990).state);
        assertEquals(VehicleMotionPolicy.State.POSSIBLE_MOVING,d(32000,20,1000,NONE,-1,450,31990).state);
        assertEquals(VehicleMotionPolicy.State.UNKNOWN,d(32000,20,1000,NONE,-1,450,1000).state);
        assertFalse(TimedInitPolicy.admit(true,true,false,d(10000,NONE,-1,NONE,-1,450,9990).possibleMotion()));
    }
    private VehicleAaRecoveryPolicy.Action attempt(VehicleAaRecoveryPolicy p,long now,boolean moving,boolean fresh){
        VehicleAaRecoveryPolicy.Action a=p.review(now,moving,fresh);p.completed(now,a,true);return a;
    }
    @Test public void recoveryCycleBoundAndQuietDataSuppressRootReview(){
        VehicleAaRecoveryPolicy p=new VehicleAaRecoveryPolicy();
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,10000,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,attempt(p,40000,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RECONNECT,attempt(p,130000,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,220000,true,false));
        assertEquals(340000,p.nextAt(220000));
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,attempt(p,340000,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,430000,false,false));
        TimedInitPolicy t=new TimedInitPolicy();t.attach(1000);t.demand(true,1000);
        assertTrue(t.needsObservation(20000,false));
        t.frame(20000,true,false);
        assertFalse(t.needsObservation(22000,true));
        assertFalse(t.needsObservation(50000,false));
        assertTrue(t.needsObservation(50000,true));
    }
    @Test public void manualObservationIsIndependentAndBounded(){
        TimedInitPolicy.ManualObservation m=new TimedInitPolicy.ManualObservation();
        m.enter(10000);
        assertFalse(m.due(15000,true,true));
        assertFalse(m.due(15000,false,false));
        for(int i=0;i<6;i++){
            long at=m.nextAt();
            assertTrue(m.due(at,true,false));
            m.checked(at);
        }
        assertTrue(m.sleeping());
        assertFalse(m.due(300000,true,false));
        m.newDemand(300000);
        assertFalse(m.due(299999,true,false));
        assertTrue(m.due(300000,true,false));
        m.checked(300000);
        assertEquals(1,m.checks());
        m.clear();
        assertFalse(m.due(500000,true,false));
    }
    @Test public void stopStatesDistinguishResidualAndUnverifiedFlag(){
        RootOps.State s=RootOps.parseVerifiedStopped(new RootOps.Result("fixture",43,"stopped=false\nprocesses=1\nmain=0 pushcore=1 child=0\n",""));
        assertFalse(s.verified);assertFalse(s.processesGone);assertEquals("PUSHCORE_ONLY",s.classification);
        s=RootOps.parseVerifiedStopped(new RootOps.Result("fixture",43,"stopped=false\nprocesses=0\nmain=0 pushcore=0 child=0\n",""));
        assertFalse(s.verified);assertTrue(s.processesGone);assertEquals("PACKAGE_NOT_STOPPED",s.classification);
        s=RootOps.parseVerifiedStopped(new RootOps.Result("fixture",0,"stopped=true\nsuspended=true\nprocesses=0\n",""));
        assertTrue(s.verified);assertTrue(s.processesGone);
        assertTrue(s.diagnostic.contains("suspended=true"));
        assertEquals("IDENTITY_CONFLICT",RootOps.parseVerifiedStopped(new RootOps.Result("fixture",45,"","")).classification);
        assertEquals("ROOT_OR_QUERY_-3",RootOps.parseVerifiedStopped(new RootOps.Result("fixture",-3,"","timeout")).classification);
    }
}
