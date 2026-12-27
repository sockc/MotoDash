package com.sockc.motodash.bleprobe;
/** Matched nominal observation age, not physical BLE connection lifetime. */
final class SessionPlan {
    static final int[] GAPS={20,30,45,60};
    final int gapSeconds;
    final boolean paired, continuous;
    private SessionPlan(int gap,boolean pair,boolean cont){gapSeconds=gap;paired=pair;continuous=cont;}
    static SessionPlan at(int index){
        if(index==0)return new SessionPlan(0,false,false);
        if(index>=1&&index<=4)return new SessionPlan(GAPS[index-1],true,false);
        if(index>=5&&index<=8)return new SessionPlan(GAPS[index-5],false,true);
        throw new IllegalArgumentException("Invalid plan");
    }
    int rounds(){return paired?2:1;}
    long observeMs(){return continuous?(120L+gapSeconds)*1000:60000;}
    long pauseMs(){return paired?gapSeconds*1000L:0;}
    String label(){return paired?"paired_"+gapSeconds+"s":continuous?"continuous_"+(120+gapSeconds)+"s":"single_60s";}
}
