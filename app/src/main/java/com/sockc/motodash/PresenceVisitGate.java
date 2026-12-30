package com.sockc.motodash;

/** Durable visit/delivery policy. Times are elapsedRealtime within one boot only. */
final class PresenceVisitGate {
    static final long AWAY_MS=30_000, REQUEST_TIMEOUT=20_000, STARTED_TIMEOUT=30_000;
    static final int MAX_REQUESTS=3;
    enum State { ARMED, NEAR, REQUESTED, STARTED, COMPLETED, DENIED, UNCERTAIN }
    State state;
    long absent=-1, returned=-1, lastRequest=-1;
    int requests;
    String token="";
    PresenceVisitGate(State s){state=s;}
    boolean latched(){return state!=State.ARMED;}
    void near(){if(state==State.ARMED)state=State.NEAR;}
    void absent(long now){if(absent<0||returned>=0){absent=now;returned=-1;}}
    void clearAbsence(){absent=returned=-1;}
    void radioInterrupted(){
        clearAbsence();
        if(state==State.REQUESTED||state==State.STARTED)state=State.UNCERTAIN;
        else if(state==State.NEAR&&requests==0)rearm();
    }
    /** Companion arrival is not a fresh RSSI packet. Short outages cancel immediately;
     * a long outage is held only until the next real scan sample. */
    boolean appeared(long now){
        if(absent<0||returned>=0)return false;
        if(now<absent||now-absent<AWAY_MS){clearAbsence();return true;}
        returned=now;return true;
    }
    /** A repeated/brief disappearance never rearms. Fresh radio cancels absence.
     * Evaluate on the next appearance/packet; never need a running timer. */
    boolean present(long now){
        long end=returned>=0?Math.min(returned,now):now;
        boolean rearm=absent>=0&&end>=absent&&end-absent>=AWAY_MS&&state!=State.REQUESTED&&state!=State.STARTED;
        clearAbsence();
        if(rearm&&latched()){rearm();return true;}
        return false;
    }
    void rearm(){state=State.ARMED;clearAbsence();lastRequest=-1;requests=0;token="";}
    boolean canRequest(long now,boolean freshNear){
        if(!freshNear||requests>=MAX_REQUESTS)return false;
        return state==State.NEAR||state==State.DENIED&&lastRequest>=0&&now>=lastRequest&&now-lastRequest>=(requests==1?15_000:30_000);
    }
    void request(long now,String id){state=State.REQUESTED;lastRequest=now;requests++;token=id;}
    static boolean sameBms(String bound,String current){return bound!=null&&!bound.isEmpty()&&current!=null&&bound.equalsIgnoreCase(current);}
    boolean ticketFresh(long now,String id){return state==State.REQUESTED&&matches(id)&&lastRequest>=0&&now>=lastRequest&&now-lastRequest<REQUEST_TIMEOUT;}
    boolean matches(String id){return id!=null&&!id.isEmpty()&&id.equals(token);}
    boolean started(String id){if(state!=State.REQUESTED||!matches(id))return false;state=State.STARTED;return true;}
    boolean denied(String id){if(state!=State.REQUESTED||!matches(id))return false;state=State.DENIED;return true;}
    boolean completed(String id){if(state!=State.STARTED||!matches(id))return false;state=State.COMPLETED;return true;}
    boolean expire(long now){if(lastRequest>=0&&now>=lastRequest&&((state==State.REQUESTED&&now-lastRequest>=REQUEST_TIMEOUT)||(state==State.STARTED&&now-lastRequest>=STARTED_TIMEOUT))){state=State.UNCERTAIN;return true;}return false;}
}

