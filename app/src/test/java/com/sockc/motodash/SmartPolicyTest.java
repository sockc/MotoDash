package com.sockc.motodash;
import org.junit.Test;
public class SmartPolicyTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    @Test public void regression(){
        SmartPolicy p=new SmartPolicy();
        check(p.nextRetry()==5000);check(p.nextRetry()==15000);check(p.nextRetry()==30000);check(p.nextRetry()==-1);
        p.goodFrame();check(p.nextRetry()==5000);
        p.arm(100);check(!p.onFrame(200));check(!p.onFrame(5100));check(!p.onFrame(5200));check(p.onFrame(5300));check(!p.onFrame(5400));
        p.arm(100);check(p.expire(300100));check(!p.onFrame(310000));
        p.arm(0);check(!p.onFrame(1000));check(!p.onFrame(125130));check(!p.onFrame(126000));check(p.onFrame(127000));
        p.arm(0);for(int i=0;i<20;i++)check(p.onEvidence(6000+i*1000,false,true)==SmartPolicy.StopReason.NONE);p.cancel();
        SmartPolicy smart=new SmartPolicy(true);smart.arm(0);
        for(int i=0;i<10;i++)check(smart.onEvidence(5000+i*1000,false,false)==SmartPolicy.StopReason.NONE);
        for(int i=0;i<4;i++)check(smart.onEvidence(16000+i*500,false,true)==SmartPolicy.StopReason.NONE);
        check(smart.onEvidence(18000,false,true)==SmartPolicy.StopReason.EARLY_TELEMETRY);
        check(smart.onEvidence(19000,false,true)==SmartPolicy.StopReason.NONE);
        smart.arm(0);check(smart.onEvidence(300000,true,false)==SmartPolicy.StopReason.NONE);check(!smart.armed);
        smart.arm(0);for(int i=0;i<5;i++)check(smart.onEvidence(8000,false,true)==SmartPolicy.StopReason.NONE);
        check(smart.onEvidence(25000,false,true)==SmartPolicy.StopReason.NONE);smart.cancel();
        p.arm(0);p.cancel();check(!p.onFrame(8000));
        check(SmartPolicy.fresh(4600,100));check(!SmartPolicy.fresh(4601,100));check(!SmartPolicy.fresh(0,-1));
        p.resetRetry();check(p.nextRetry()==5000);
        check(p.reserveLaunch(100));check(!p.reserveLaunch(100));check(p.launchRemaining(100)==150000);
        check(!p.reserveLaunch(150099));check(p.reserveLaunch(150100));
        p.arm(150100);check(!p.reserveLaunch(300200));p.cancel();check(p.reserveLaunch(300200));
        SmartPolicy a=new SmartPolicy();
        check(a.reserveAutoLaunch(0));check(!a.reserveAutoLaunch(1));
        check(a.reserveAutoLaunch(150000));check(a.reserveAutoLaunch(300000));
        check(!a.reserveAutoLaunch(450000));check(a.automaticLaunches()==3);
        check(a.nextSlowRetry()==120000);check(a.nextSlowRetry()==300000);check(a.nextSlowRetry()==600000);check(a.nextSlowRetry()==-1);
        check(SmartPolicy.sessionEligible(0));check(!SmartPolicy.sessionEligible(SmartPolicy.SESSION_MS));
        check(SmartPolicy.screenStop(true,false,true)==SmartPolicy.ScreenStop.PAUSE);
        check(SmartPolicy.screenStop(false,false,true)==SmartPolicy.ScreenStop.ALLOW);
        check(SmartPolicy.screenStop(true,false,false)==SmartPolicy.ScreenStop.CANCEL);
        check(SmartPolicy.screenStop(false,false,false)==SmartPolicy.ScreenStop.PAUSE);
        SmartPolicy wake=new SmartPolicy();wake.arm(21121);
        wake.clearEvidence(); // SCREEN_ON at 66441 still locked; do not cancel.
        check(wake.armed);
        // speed during bright lockscreen not fed to policy; OFF at 76401.
        check(!wake.onFrame(77000));check(!wake.onFrame(78000));check(wake.onFrame(79000));
        wake.arm(21121);wake.clearEvidence();check(wake.expire(321121));
        check(SmartPolicy.lockEligible(false,true,false));
        check(SmartPolicy.lockEligible(false,false,true));
        check(!SmartPolicy.lockEligible(true,true,true));
        check(!SmartPolicy.lockEligible(false,false,false));
        check(SmartPolicy.reviewDelay(1)==5000);
        check(SmartPolicy.reviewDelay(3)==10000);
        check(SmartPolicy.reviewDelay(7)==10000);
        check(SmartPolicy.reviewDelay(8)==-1);
        System.out.println("PASS smart policy and initialization cooldown");
    }
}


