package com.sockc.motodash.bleprobe;
final class SmartPolicy {
    static final long[] RETRY_MS={5000,15000,30000};
    static final long INIT_WAIT_MS=90000;
    static final long STALE_MS=4500;
    private int retries;
    private long initStart=-1;
    private int freshFrames;
    boolean armed;
    long nextRetry(){return retries<RETRY_MS.length?RETRY_MS[retries++]:-1;}
    // A CCCD success alone does not reset the retry budget.
    void goodFrame(){retries=0;}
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
