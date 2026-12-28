package com.sockc.motodash;
final class SmartPolicy {
    static final long[] RETRY_MS={5000,15000,30000};
    static final long INIT_WAIT_MS=300000;
    // Experimental only: one bounded cleanup window, never a new launch.
    static final long CLEANUP_GRACE_MS=30000;
    static final long MIN_INIT_MS=5000;
    static final long SPEED_MAX_GAP_MS=15000;
    static final long POST_VERIFY_MS=90000;
    static final long EARLY_MIN_SPAN_MS=2000, EARLY_MAX_GAP_MS=15000;
    enum StopReason { NONE, SPEED, EARLY_TELEMETRY, TIMEOUT_CLEANUP }
    enum ScreenStop { ALLOW, PAUSE, CANCEL }
    static ScreenStop screenStop(boolean interactive,boolean deviceLocked,boolean keyguardLocked){
        if(interactive&&!deviceLocked&&!keyguardLocked)return ScreenStop.CANCEL;
        return lockEligible(interactive,deviceLocked,keyguardLocked)?ScreenStop.ALLOW:ScreenStop.PAUSE;
    }
    private final boolean smart;
    SmartPolicy(){this(false);}
    SmartPolicy(boolean smart){this.smart=smart;}
    boolean experimental(){return smart;}
    long stopWindowMs(){return INIT_WAIT_MS+(smart?CLEANUP_GRACE_MS:0);}
    boolean cleanupDue(long elapsed){return smart&&elapsed>=INIT_WAIT_MS&&elapsed<stopWindowMs();}
    boolean mayStop(long elapsed,StopReason reason){return reason==StopReason.TIMEOUT_CLEANUP?cleanupDue(elapsed):elapsed>=MIN_INIT_MS&&elapsed<INIT_WAIT_MS;}
    String mode(){return smart?"SMART_EXPERIMENTAL":"STABLE";}
    static final long STALE_MS=4500;
    static final long LAUNCH_COOLDOWN_MS=150000;
    private long lastLaunch=-1;
    private int retries, slowRetries, automaticLaunches;
    static final long SESSION_MS=4*60*60*1000L;
    static final int MAX_AUTO_LAUNCHES=3;
    static final int MAX_REVIEWS=8, MAX_WAKE_WINDOWS=3;
    static final long COLD_WAKE_MS=95000;
    // A real locked-but-lit screen can retain ownership while all stop commands remain paused.
    static boolean mayRetainOwnership(boolean deviceLocked,boolean keyguardLocked){return deviceLocked||keyguardLocked;}
    static boolean lockEligible(boolean interactive,boolean deviceLocked,boolean keyguardLocked){
        return !interactive&&(deviceLocked||keyguardLocked);
    }
    static long reviewDelay(int checks){
        if(checks>=MAX_REVIEWS)return -1;
        return checks<=1?5000:10000;
    }
    private static final long[] SLOW_MS={120000,300000,600000};
    long nextSlowRetry(){return slowRetries<SLOW_MS.length?SLOW_MS[slowRetries++]:-1;}
    int automaticLaunches(){return automaticLaunches;}
    boolean autoAvailable(){return automaticLaunches<MAX_AUTO_LAUNCHES;}
    boolean reserveAutoLaunch(long now){if(!autoAvailable()||!reserveLaunch(now))return false;automaticLaunches++;return true;}
    static boolean legacyRoute(boolean persistent,boolean aaLinked,boolean aaActive){return persistent&&aaLinked&&!aaActive;}
    static boolean sessionEligible(long elapsed){return elapsed>=0&&elapsed<SESSION_MS;}
    private long initStart=-1;
    private int freshFrames, earlyFrames, earlyMask;
    private long firstEarly=-1,lastEarly=-1,lastSpeed=-1;
    boolean armed;
    long nextRetry(){return retries<RETRY_MS.length?RETRY_MS[retries++]:-1;}
    // A CCCD success alone does not reset the retry budget.
    void goodFrame(){retries=0;}
    void resetRetry(){retries=0;}
    void resetConnection(){cancel();retries=slowRetries=automaticLaunches=0;lastLaunch=-1;}
    long launchRemaining(long now){return lastLaunch<0?0:Math.max(0,LAUNCH_COOLDOWN_MS-(now-lastLaunch));}
    boolean reserveLaunch(long now){if(armed||launchRemaining(now)>0)return false;lastLaunch=now;return true;}
    void clearEvidence(){freshFrames=earlyFrames=earlyMask=0;firstEarly=lastEarly=lastSpeed=-1;}
    void arm(long now){armed=true;initStart=now;clearEvidence();}
    void cancel(){armed=false;freshFrames=earlyFrames=earlyMask=0;firstEarly=lastEarly=lastSpeed=initStart=-1;}
    boolean onFrame(long now){return onEvidence(now,true,false)!=StopReason.NONE;}
    // Non-speed evidence is opt-in and limited to the exact known checksum/shape matches.
    StopReason onEvidence(long now,boolean speed,boolean qualifiedOther){
        return onEvidence(now,speed,qualifiedOther?0x3a:-1);
    }
    StopReason onEvidence(long now,boolean speed,int qualifiedField){
        if(speed)goodFrame();
        if(!armed)return StopReason.NONE;
        if(now-initStart>=INIT_WAIT_MS){cancel();return StopReason.NONE;}
        if(now-initStart<MIN_INIT_MS)return StopReason.NONE;
        if(speed && now>lastSpeed){
            if(lastSpeed<0||now-lastSpeed>SPEED_MAX_GAP_MS)freshFrames=0;
            lastSpeed=now;
            if(++freshFrames>=3){cancel();return StopReason.SPEED;}
        }
        int bit=qualifiedField==0x38?1:qualifiedField==0x3a?2:qualifiedField==0x68?4:0;
        if(!smart||bit==0)return StopReason.NONE;
        if(lastEarly>=0&&now<=lastEarly)return StopReason.NONE;
        if(lastEarly<0||now-lastEarly>EARLY_MAX_GAP_MS){
            firstEarly=now;earlyFrames=earlyMask=0;
        }
        lastEarly=now;earlyFrames++;earlyMask|=bit;
        // Stationary vehicles may emit sparse different telemetry fields, but a single
        // repeated field still needs the original five-frame threshold.
        if((earlyFrames>=5||(earlyFrames>=3&&Integer.bitCount(earlyMask)>=2))&&now-firstEarly>=EARLY_MIN_SPAN_MS){
            cancel();return StopReason.EARLY_TELEMETRY;
        }
        return StopReason.NONE;
    }
    boolean expire(long now){if(armed&&now-initStart>=INIT_WAIT_MS){cancel();return true;}return false;}
    static boolean fresh(long now,long last){return last>=0&&now>=last&&now-last<=STALE_MS;}
}



