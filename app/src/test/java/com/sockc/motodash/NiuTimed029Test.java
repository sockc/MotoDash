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
    }
    @Test public void manualAndSingleConnectionMode(){
        TimedInitPolicy p=new TimedInitPolicy();p.attach(0);p.demand(true,0);
        p.launch(10000);assertFalse(p.shouldLaunch(90000,true,false));
        p.abandon();assertFalse(p.shouldLaunch(90000,true,true));
        p.demand(false,100000);p.demand(true,101000);
        assertTrue(p.shouldLaunch(111000,true,true));
    }
    @Test public void taskAndRestorationGuards(){
        RootOps.Task t=RootOps.parseTask(new RootOps.Result("su",0,"front=com.tencent.mm/.Main:123\n",""));
        RootOps.Task owned=new RootOps.Task("com.niu.cloud/.Main",42);
        assertTrue(t!=null);assertEquals(123,t.id);assertFalse(t.niu());
        assertNull(RootOps.parseTask(new RootOps.Result("su",0,"front=com.tencent.mm/.Main:123\nfront=com.niu.cloud/.Main:2\n","")));
        assertNull(RootOps.restoreCommand(owned,owned,"123:456"));
        assertNull(RootOps.restoreCommand(new RootOps.Task("bad;id",1),owned,"123:456"));
        String restore=RootOps.restoreCommand(t,owned,"123:456");
        assertTrue(restore.contains("--display 0 --activity-reorder-to-front --activity-no-animation"));
        assertTrue(restore.endsWith("-n 'com.tencent.mm/.Main'"));
        assertFalse(restore.contains("am task focus"));
    }
    @Test public void foregroundRestorationRequiresExactOwnedTask(){
        RootOps.Task owned=new RootOps.Task("com.niu.cloud/.Main",42);
        RootOps.Task other=new RootOps.Task("com.termux/.app.TermuxActivity",123);
        assertNull(RootOps.restoreTimedCommand(other,other));
        assertNull(RootOps.restoreTimedCommand(null,owned));
        String restore=RootOps.restoreTimedCommand(other,owned);
        assertTrue(restore.contains("[ \"$front\" = 'com.niu.cloud/.Main:42' ] || exit 64"));
        assertNull(RootOps.timedLauncherCommand("com.niu.cloud/com.niu.cloud.Main","android.intent.category.LAUNCHER",owned));
        assertTrue(RootOps.timedLauncherCommand("com.niu.cloud/com.niu.cloud.Main","android.intent.category.LAUNCHER",other).contains("--display 0 --activity-no-animation"));
    }
}
