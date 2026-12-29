package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class VehicleAaRecoveryPolicyTest {
    private VehicleAaRecoveryPolicy.Action attempt(VehicleAaRecoveryPolicy p,long now,boolean moving,boolean fresh){
        VehicleAaRecoveryPolicy.Action a=p.review(now,moving,fresh);p.completed(now,a,true);return a;
    }
    @Test public void silenceAndFreshZeroNeverReconnect(){
        VehicleAaRecoveryPolicy p=new VehicleAaRecoveryPolicy();
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,100000,false,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,200000,false,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,200001,true,true));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,200100,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,220100,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,attempt(p,230100,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,320099,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RECONNECT,attempt(p,320100,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,320200,true,true));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,320300,false,false));
        p.idle();
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,attempt(p,420000,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,attempt(p,450000,true,false));
    }
    @Test public void onlyRealDispatchIncrementsAndFailureRemainsBounded(){
        VehicleAaRecoveryPolicy p=new VehicleAaRecoveryPolicy();
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(1000,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,p.review(31000,true,false));
        // Proposal alone does not cause a cooldown or count as issued.
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,p.review(31001,true,false));
        assertEquals(0,p.dispatchedInCycle());
        p.completed(31001,VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,false);
        assertEquals(0,p.dispatchedInCycle());
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(121000,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RECONNECT,p.review(121001,true,false));
        p.completed(121001,VehicleAaRecoveryPolicy.Action.RECONNECT,true);
        assertEquals(1,p.dispatchedInCycle());
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(300000,true,false));
        assertEquals(331000,p.nextAt(300000));
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,p.review(331000,true,false));
        assertEquals(0,p.dispatchedInCycle());
        p.completed(331000,VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,true);
        assertEquals(1,p.dispatchedInCycle());
    }
}
