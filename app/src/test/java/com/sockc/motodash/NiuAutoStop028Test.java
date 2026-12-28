package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class NiuAutoStop028Test {
    @Test public void parkingEvidenceRequiresValidatedShapeAndTime(){
        SmartPolicy smart=new SmartPolicy(true);smart.arm(0);
        assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(5000,false,0x38));
        assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(6000,false,0x42));
        assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(6500,false,0x3a));
        assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(6500,false,0x68));
        assertEquals(SmartPolicy.StopReason.EARLY_TELEMETRY,smart.onEvidence(7000,false,0x38));
        smart.arm(10000);
        for(int i=0;i<4;i++)assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(15000+i*1000,false,0x3a));
        assertEquals(SmartPolicy.StopReason.EARLY_TELEMETRY,smart.onEvidence(19000,false,0x3a));
        SmartPolicy stable=new SmartPolicy(false);stable.arm(0);
        for(int i=0;i<10;i++)assertEquals(SmartPolicy.StopReason.NONE,stable.onEvidence(5000+i*1000,false,i%2==0?0x38:0x68));
        smart.arm(0);
        assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(5000,false,0x38));
        assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(21000,false,0x3a));
        assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(23000,false,0x68));
        smart.clearEvidence();
        assertEquals(SmartPolicy.StopReason.NONE,smart.onEvidence(24000,false,0x38));
    }
    @Test public void speedEvidenceRejectsDuplicatesAndStaleBursts(){
        SmartPolicy p=new SmartPolicy(false);p.arm(0);
        assertEquals(SmartPolicy.StopReason.NONE,p.onEvidence(5000,true,false));
        assertEquals(SmartPolicy.StopReason.NONE,p.onEvidence(5000,true,false));
        assertEquals(SmartPolicy.StopReason.NONE,p.onEvidence(21000,true,false));
        assertEquals(SmartPolicy.StopReason.NONE,p.onEvidence(22000,true,false));
        assertEquals(SmartPolicy.StopReason.SPEED,p.onEvidence(23000,true,false));
    }
    @Test public void timeoutIsBoundedAndExperimentalOnly(){
        SmartPolicy stable=new SmartPolicy(false), smart=new SmartPolicy(true);
        assertTrue(SmartPolicy.mayRetainOwnership(false,true));
        assertTrue(SmartPolicy.mayRetainOwnership(true,false));
        assertFalse(SmartPolicy.mayRetainOwnership(false,false));
        assertEquals(SmartPolicy.ScreenStop.PAUSE,SmartPolicy.screenStop(true,true,true));
        assertFalse(stable.cleanupDue(300000));
        assertFalse(smart.cleanupDue(299999));
        assertTrue(smart.cleanupDue(300000));
        assertTrue(smart.cleanupDue(329999));
        assertFalse(smart.cleanupDue(330000));
        assertFalse(smart.mayStop(300000,SmartPolicy.StopReason.SPEED));
        assertFalse(stable.mayStop(300000,SmartPolicy.StopReason.TIMEOUT_CLEANUP));
        assertTrue(smart.mayStop(300000,SmartPolicy.StopReason.TIMEOUT_CLEANUP));
        assertFalse(smart.mayStop(330000,SmartPolicy.StopReason.TIMEOUT_CLEANUP));
    }
    @Test public void ownershipProofFailsClosed(){
        assertFalse(new RootOps.Result("su",0,"Status: ok\nLaunchState: HOT\n","").coldLaunched());
        assertTrue(new RootOps.Result("su",0,"Status: ok\nLaunchState: COLD\n","").coldLaunched());
        assertFalse(new RootOps.Result("su",0,"Status: ok\n","").coldLaunched());
        assertEquals("123:456",RootOps.parseIdentity(new RootOps.Result("su",0,"identity=123:456\n","")));
        assertNull(RootOps.parseIdentity(new RootOps.Result("su",1,"identity=123:456\n","")));
        assertNull(RootOps.parseIdentity(new RootOps.Result("su",0,"identity=123:456\nidentity=789:10\n","")));
        assertNull(RootOps.stopOwnedCommand(null));
        assertNull(RootOps.stopOwnedCommand("123:456;id"));
        String guarded=RootOps.stopOwnedCommand("123:456");
        assertTrue(guarded.contains("[ \"$identity\" = '123:456' ] || exit 57"));
        assertTrue(guarded.contains("mWakefulness=(Asleep|Dozing)"));
        assertTrue(guarded.endsWith("am force-stop --user 0 com.niu.cloud"));
        assertFalse(RootOps.parseState(new RootOps.Result("su",0,"stopped=true\nprocesses=0\nstopped=false\n","")).verified);
    }
}
