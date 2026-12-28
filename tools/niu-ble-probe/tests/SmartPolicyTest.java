package com.sockc.motodash.bleprobe;
public class SmartPolicyTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        SmartPolicy p=new SmartPolicy();
        check(p.nextRetry()==5000);check(p.nextRetry()==15000);check(p.nextRetry()==30000);check(p.nextRetry()==-1);
        p.goodFrame();check(p.nextRetry()==5000);
        p.arm(100);check(!p.onFrame(200));check(!p.onFrame(5100));check(!p.onFrame(5200));check(p.onFrame(5300));check(!p.onFrame(5400));
        p.arm(100);check(p.expire(90100));check(!p.onFrame(91000));
        p.arm(0);p.cancel();check(!p.onFrame(8000));
        check(SmartPolicy.fresh(4600,100));check(!SmartPolicy.fresh(4601,100));check(!SmartPolicy.fresh(0,-1));
        p.resetRetry();check(p.nextRetry()==5000);
        check(p.reserveLaunch(100));check(!p.reserveLaunch(100));check(p.launchRemaining(100)==150000);
        check(!p.reserveLaunch(150099));check(p.reserveLaunch(150100));
        p.arm(150100);check(!p.reserveLaunch(300200));p.cancel();check(p.reserveLaunch(300200));
        System.out.println("PASS smart policy and initialization cooldown");
    }
}

