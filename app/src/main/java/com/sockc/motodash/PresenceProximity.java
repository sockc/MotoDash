package com.sockc.motodash;

/** Pure policy. Only consecutive fresh, distinct radio observations constitute evidence. */
final class PresenceProximity {
    static final long MAX_GAP=12_000, MIN_SPACING=250, REARM_MS=30_000;
    long last=-1, nearSince=-1, farSince=-1;
    int nearCount=0, farCount=0;
    boolean latched;
    double filtered=Double.NaN;
    PresenceProximity(boolean latch){latched=latch;}
    boolean sample(long t,int rssi,int threshold,long duration) {
        if(t<0 || rssi>0 || rssi< -127 || t<=last || (last>=0 && t-last<MIN_SPACING))return false;
        if(last<0 || t-last>MAX_GAP) {
            nearSince=farSince=-1;nearCount=farCount=0;filtered=Double.NaN;
        }
        last=t;
        filtered=Double.isNaN(filtered)?rssi:0.5*filtered+0.5*rssi;
        if(latched){
            if(filtered<=threshold-15 && rssi<=threshold-15){
                if(farSince<0)farSince=t;farCount++;
                if(farCount>=3 && t-farSince>=REARM_MS){latched=false;farSince=-1;farCount=0;}
            }else{farSince=-1;farCount=0;}
            return false;
        }
        if(filtered>=threshold && rssi>=threshold){
            if(nearSince<0)nearSince=t;nearCount++;
            if(nearCount>=3 && t-nearSince>=duration){latched=true;nearSince=-1;nearCount=0;return true;}
        }else{nearSince=-1;nearCount=0;}
        return false;
    }
}
