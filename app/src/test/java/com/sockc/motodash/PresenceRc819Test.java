package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class PresenceRc819Test {
    @Test public void warmupCannotExtendOrUseClockRollback(){
        assertTrue(PresenceWindowPolicy.within(1000,1000,181000));
        assertTrue(PresenceWindowPolicy.within(180999,1000,181000));
        assertFalse(PresenceWindowPolicy.within(181000,1000,181000));
        assertFalse(PresenceWindowPolicy.within(999,1000,181000));
        assertFalse(PresenceWindowPolicy.within(1000,0,0));
        assertEquals(15000,PresenceWindowPolicy.retryDelay(1200));
        assertEquals(30000,PresenceWindowPolicy.retryDelay(30000));
    }
    @Test public void automaticScanRepairBounded(){
        assertEquals(15000,PresenceWindowPolicy.scanRetryDelay(0));
        assertEquals(60000,PresenceWindowPolicy.scanRetryDelay(1));
        assertEquals(120000,PresenceWindowPolicy.scanRetryDelay(2));
        assertEquals(-1,PresenceWindowPolicy.scanRetryDelay(3));
    }
    @Test public void serviceAndGattAreNotSpeedOrBatteryEvidence(){
        PresenceWindowPolicy.Milestones m=new PresenceWindowPolicy.Milestones();
        m.reset(1000,2000);
        assertFalse(m.observe(2000,false,false,false,false,false,false));
        assertTrue(m.observe(3000,true,false,false,false,false,false));
        assertTrue(m.report().contains("vehicle=2000 rx=-1 speed=-1 bms=-1"));
        assertTrue(m.observe(5000,true,true,false,true,false,false));
        assertTrue(m.observe(6000,true,true,true,true,false,true));
        assertTrue(m.observe(125000,true,true,true,true,true,true));
        assertTrue(m.report().contains("bmsLeadMs=120000 speedLeadMs=119000"));
        assertFalse(m.observe(126000,true,true,true,true,true,true));
        m.reset(200000,201000);
        assertFalse(m.observe(125000,true,true,true,true,true,true));
        assertTrue(m.report().contains("speed=-1 bms=-1 aa=-1 recording=-1"));
    }
    @Test public void presenceDoesNotRemoveMotionOrBudgetGuards(){
        assertFalse(TimedInitPolicy.admit(true,false,false,false));
        assertTrue(TimedInitPolicy.admit(true,true,false,false));
        assertFalse(TimedInitPolicy.admit(true,true,false,true));
        TimedInitPolicy p=new TimedInitPolicy();
        p.attach(1000);p.demand(true,1000);
        assertTrue(p.shouldLaunch(11000,false,false));
        p.launch(11000);
        assertFalse(p.shouldLaunch(80000,false,false)); // no repeat allowance before actual AA
        assertTrue(p.shouldLaunch(80000,false,true));
    }
}
