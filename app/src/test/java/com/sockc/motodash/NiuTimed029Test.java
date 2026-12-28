package com.sockc.motodash;
import org.junit.Test;
import static org.junit.Assert.*;
public class NiuTimed029Test {
    @Test public void zeroAndParkingNeverCountAsLoss(){
        TimedInitPolicy p=new TimedInitPolicy();p.attach(0);p.demand(true,0);
        p.frame(3000,true,false);
        assertFalse(p.shouldLaunch(20000,false,true));
        assertTrue(p.shouldLaunch(20000,true,true));
        p.frame(21000,true,false);
        assertFalse(p.shouldLaunch(25000,true,true));
        p.frame(31000,false,true);
        assertFalse(p.shouldLaunch(32000,false,true));
    }
    @Test public void recoveryBoundedAndAaGated(){
        TimedInitPolicy p=new TimedInitPolicy();p.attach(0);
        assertFalse(p.shouldLaunch(10000,true,true));
        p.demand(true,0);
        assertFalse(p.shouldLaunch(9999,false,true));
        assertTrue(p.shouldLaunch(10000,false,true));p.launch(10000);
        assertFalse(p.shouldLaunch(69999,true,true));
        assertTrue(p.shouldLaunch(70000,true,true));p.launch(70000);
        assertFalse(p.shouldLaunch(189999,true,true));
        assertTrue(p.shouldLaunch(190000,true,true));p.launch(190000);
        assertFalse(p.shouldLaunch(400000,true,true));
        p.frame(401000,true,false);
        assertTrue(p.shouldLaunch(411000,true,true));
        p.demand(false,412000);
        assertFalse(p.shouldLaunch(500000,true,true));
        assertEquals(1,TimedInitPolicy.seconds(-1));assertEquals(300,TimedInitPolicy.seconds(999));
    }
    @Test public void manualAndSingleConnectionMode(){
        TimedInitPolicy p=new TimedInitPolicy();p.attach(0);p.demand(true,0);
        p.launch(10000);assertFalse(p.shouldLaunch(90000,true,false));
        p.abandon();assertFalse(p.shouldLaunch(90000,true,true));
        p.demand(false,100000);p.demand(true,101000);
        assertTrue(p.shouldLaunch(111000,true,true));
    }
    @Test public void taskAndStopGuards(){
        RootOps.Task t=RootOps.parseTask(new RootOps.Result("su",0,"front=com.tencent.mm:123\n",""));
        assertTrue(t!=null);assertEquals(123,t.id);assertFalse(t.niu());
        assertNull(RootOps.parseTask(new RootOps.Result("su",0,"front=com.tencent.mm:123\nfront=com.niu.cloud:2\n","")));
        assertNull(RootOps.restoreCommand(new RootOps.Task("com.niu.cloud",1)));
        assertNull(RootOps.restoreCommand(new RootOps.Task("bad;id",1)));
        assertTrue(RootOps.restoreCommand(t).contains("am task focus 123"));
        assertNull(RootOps.stopTimedCommand("bad;id",false));
        assertTrue(RootOps.stopTimedCommand("123:456",false).contains("exit 63"));
        assertTrue(RootOps.stopTimedCommand("123:456",true).contains("mWakefulness"));
    }
}
