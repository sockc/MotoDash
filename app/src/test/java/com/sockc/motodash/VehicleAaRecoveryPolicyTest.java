package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class VehicleAaRecoveryPolicyTest {
    @Test public void silenceAndFreshZeroNeverReconnect(){
        VehicleAaRecoveryPolicy p=new VehicleAaRecoveryPolicy();
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(100000,false,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(200000,false,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(200001,true,true));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(200100,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(220100,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,p.review(230100,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(320099,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RECONNECT,p.review(320100,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(320200,true,true));
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(320300,false,false));
        p.idle();
        assertEquals(VehicleAaRecoveryPolicy.Action.NONE,p.review(420000,true,false));
        assertEquals(VehicleAaRecoveryPolicy.Action.RESUBSCRIBE,p.review(450000,true,false));
    }
}
