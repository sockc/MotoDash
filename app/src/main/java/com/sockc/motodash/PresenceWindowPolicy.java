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
    static final class Milestones {
        private long near=-1,service=-1,vehicle=-1,rx=-1,speed=-1,bms=-1,aa=-1,record=-1;
        void reset(long n,long s){near=n;service=s;vehicle=rx=speed=bms=aa=record=-1;}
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
            return "TIMELINE relativeToNearMs service="+elapsed(service)+" vehicle="+elapsed(vehicle)+
                " rx="+elapsed(rx)+" speed="+elapsed(speed)+" bms="+elapsed(bms)+" aa="+elapsed(aa)+
                " recording="+elapsed(record)+" bmsLeadMs="+lead(bms)+" speedLeadMs="+lead(speed);
        }
    }
}
