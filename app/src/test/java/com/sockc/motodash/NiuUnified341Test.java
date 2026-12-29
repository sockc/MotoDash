package com.sockc.motodash;

import org.junit.Test;
import static org.junit.Assert.*;

public class NiuUnified341Test {
    @Test public void admissionDoesNotDependOnUnlockWithAa() {
        assertTrue(TimedInitPolicy.admit(true,true,false,false));
        assertTrue(TimedInitPolicy.admit(true,false,true,false));
        assertFalse(TimedInitPolicy.admit(true,false,false,false));
        assertTrue(TimedInitPolicy.admit(false,false,false,false));
        assertFalse(TimedInitPolicy.admit(true,true,false,true));
        assertTrue(TimedInitPolicy.admit(true,true,true,true));
    }
    @Test public void parkedTelemetryAndZeroAreNotLoss() {
        TimedInitPolicy p=new TimedInitPolicy();
        p.attach(0);p.demand(true,0);p.frame(1000,true,false);
        assertFalse(p.shouldLaunch(20000,false,true));
        assertTrue(p.shouldLaunch(20000,true,true));
        p.verifiedOther();
        assertFalse(p.shouldLaunch(40000,false,true));
    }
    @Test public void boundedRecoveryAndUserStop() {
        TimedInitPolicy p=new TimedInitPolicy();
        p.attach(0);p.demand(true,0);
        assertTrue(p.shouldLaunch(10000,false,true));p.launch(10000);
        assertTrue(p.shouldLaunch(70000,true,true));p.launch(70000);
        assertTrue(p.shouldLaunch(190000,true,true));p.launch(190000);
        assertFalse(p.shouldLaunch(310000,true,true));
        assertFalse(p.canRenew(490000,false));assertTrue(p.canRenew(490000,true));
        p.resume(490000);assertFalse(p.shouldLaunch(490001,true,true));
        assertTrue(p.shouldLaunch(500000,true,true));
        p.abandon();assertFalse(p.shouldLaunch(600000,true,true));
        p.resume(600000);assertTrue(p.shouldLaunch(610000,true,true));
    }
    @Test public void oneAttemptWithoutAaRecovery() {
        TimedInitPolicy p=new TimedInitPolicy();
        p.attach(0);p.demand(true,0);p.launch(10000);
        assertFalse(p.shouldLaunch(90000,true,false));
        p.frame(100000,true,false);
        assertFalse(p.shouldLaunch(200000,false,false));
    }
    @Test public void handoffLaunchUsesOnlyPublicActivityAndReadOnlyGuards() {
        RootOps.Task original=new RootOps.Task("com.termux/.Main",123);
        String cmd=RootOps.launchWithGuard(RootOps.timedLauncherCommand("com.niu.cloud/com.niu.cloud.Main","android.intent.category.LAUNCHER",original,false),"true");
        assertTrue(cmd.contains("md_launch_request=1"));
        assertTrue(cmd.contains("FINAL_OFFICIAL_STATE"));
        assertFalse(cmd.contains("am force-stop"));
        assertFalse(cmd.contains("am kill"));
        assertFalse(cmd.contains("md_boot_start"));
    }
}
