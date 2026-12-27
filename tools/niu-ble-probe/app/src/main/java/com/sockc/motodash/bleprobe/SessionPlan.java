package com.sockc.motodash.bleprobe;
final class SessionPlan {
    static long pauseAfter(int cycle) {
        if(cycle==1)return 10000;
        if(cycle==2)return 60000;
        throw new IllegalArgumentException("no additional cycle");
    }
}
