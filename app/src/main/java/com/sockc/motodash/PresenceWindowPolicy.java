package com.sockc.motodash;

/** Pure monotonic policy; a presence visit never extends its own retry deadline. */
final class PresenceWindowPolicy {
    static boolean within(long now,long start,long until) {
        return start>0 && until>start && now>=start && now<until;
    }
    static long retryDelay(long normal) { return Math.max(15_000L,normal); }
    static long scanRetryDelay(int used) {
        switch(used){case 0:return 15_000L;case 1:return 60_000L;case 2:return 120_000L;default:return -1;}
    }
    // Diagnostic only. Neither a missing speed nor an idle BMS is evidence of departure.
    static String speedState(boolean vehicle, Double nativeSpeed, Double gpsSpeed) {
        if(!vehicle)return "DISCONNECTED";
        if(nativeSpeed!=null)return nativeSpeed>=2?"NATIVE_MOVING":nativeSpeed==0?"NATIVE_ZERO":"NATIVE_LOW";
        if(gpsSpeed!=null&&gpsSpeed>=2)return "MOVING_NO_NATIVE_SPEED";
        if(gpsSpeed!=null)return gpsSpeed==0?"GPS_ZERO_NO_NATIVE_SPEED":"GPS_LOW_NO_NATIVE_SPEED";
        return "MOTION_UNKNOWN_NO_NATIVE_SPEED";
    }
    static boolean freshRx(long now,long at){return at>=0&&now>=at&&now-at<=10_000;}
    static final class Milestones {
        private long near=-1,service=-1,vehicle=-1,rx=-1,speed=-1,bms=-1,aa=-1,record=-1;
        private String visit="—", baseline="—";
        void baseline(String id,boolean reusedService,boolean vehicle,boolean rx,boolean speed,boolean bms,boolean aa,boolean recording){
            visit=id;
            baseline="service:"+reusedService+",vehicle:"+vehicle+",rx:"+rx+",speed:"+speed+",bms:"+bms+",aa:"+aa+",recording:"+recording;
        }
        void reset(long n,long s){near=n;service=s;vehicle=rx=speed=bms=aa=record=-1;visit=baseline="—";}
        boolean observe(long now,boolean connected,boolean received,boolean validSpeed,boolean battery,boolean car,boolean recording) {
            if(service<0||now<service)return false;
            boolean changed=false;
            if(connected&&vehicle<0){vehicle=now;changed=true;}
            if(connected&&received&&rx<0){rx=now;changed=true;}
            if(connected&&validSpeed&&speed<0){speed=now;changed=true;}
            if(battery&&bms<0){bms=now;changed=true;}
            if(car&&aa<0){aa=now;changed=true;}
            if(recording&&record<0){record=now;changed=true;}
            return changed;
        }
        private long elapsed(long v){return v<0||near<0?-1:v-near;}
        private String lead(long v){return aa<0||v<0?"—":Long.toString(aa-v);}
        String report(){
            return "TIMELINE visit="+visit+" reusedAtStart="+baseline+" relativeToNearMs service="+elapsed(service)+" vehicle="+elapsed(vehicle)+
                " rx="+elapsed(rx)+" speed="+elapsed(speed)+" bms="+elapsed(bms)+" aa="+elapsed(aa)+
                " recording="+elapsed(record)+" bmsLeadMs="+lead(bms)+" speedLeadMs="+lead(speed);
        }
    }
}

