package com.sockc.motodash.bleprobe;
final class SmartPolicy {
    static final long[] RETRY_MS={5000,15000,30000};
    static final long INIT_WAIT_MS=90000;
    static final long STALE_MS=4500;
    static final long LAUNCH_COOLDOWN_MS=150000;
    private long lastLaunch=-1;
    private int retries, slowRetries, automaticLaunches;
    static final long SESSION_MS=4*60*60*1000L;
    static final int MAX_AUTO_LAUNCHES=3;
    static final int MAX_REVIEWS=8, MAX_WAKE_WINDOWS=3;
    static final long COLD_WAKE_MS=95000;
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
    static boolean sessionEligible(long elapsed){return elapsed>=0&&elapsed<SESSION_MS;}
    private long initStart=-1;
    private int freshFrames;
    boolean armed;
    long nextRetry(){return retries<RETRY_MS.length?RETRY_MS[retries++]:-1;}
    // A CCCD success alone does not reset the retry budget.
    void goodFrame(){retries=0;}
    void resetRetry(){retries=0;}
    long launchRemaining(long now){return lastLaunch<0?0:Math.max(0,LAUNCH_COOLDOWN_MS-(now-lastLaunch));}
    boolean reserveLaunch(long now){if(armed||launchRemaining(now)>0)return false;lastLaunch=now;return true;}
    void arm(long now){armed=true;initStart=now;freshFrames=0;}
    void cancel(){armed=false;freshFrames=0;initStart=-1;}
    boolean onFrame(long now){
        goodFrame();
        if(!armed)return false;
        if(now-initStart>INIT_WAIT_MS){cancel();return false;}
        if(now-initStart>=5000&&++freshFrames>=3){cancel();return true;}
        return false;
    }
    boolean expire(long now){if(armed&&now-initStart>=INIT_WAIT_MS){cancel();return true;}return false;}
    static boolean fresh(long now,long last){return last>=0&&now>=last&&now-last<=STALE_MS;}
}


