package com.sockc.motodash;

/** Per-AA-session, transport-only recovery independent from official app budget.
 * Valid zero counts as fresh. Never churn a known parked/quiet GATT. A proposed
 * action is not a successful transport dispatch. Failed attempts are explicitly
 * backoff-limited, without inflating dispatched-action counts. */
final class VehicleAaRecoveryPolicy {
    enum Action { NONE, RESUBSCRIBE, RECONNECT }
    private long lostAt=-1,lastAttempt=-1;
    private boolean refreshAttempted;
    private long cycleStart=-1;
    private int attempts,dispatched;
    long nextAt(long now){if(lostAt<0)return -1;return Math.max(lostAt+30000L,Math.max(lastAttempt<0?0:lastAttempt+90000L,attempts>=2?cycleStart+300000L:0));}
    void idle(){lostAt=lastAttempt=cycleStart=-1;attempts=dispatched=0;refreshAttempted=false;}
    void validSpeed(long now){lostAt=-1;refreshAttempted=false;}
    Action review(long now,boolean moving,boolean fresh){
        if(fresh){validSpeed(now);return Action.NONE;}
        if(!moving){lostAt=-1;return Action.NONE;}
        if(lostAt<0){lostAt=now;return Action.NONE;}
        if(now<nextAt(now))return Action.NONE;
        if(cycleStart<0||now-cycleStart>=300000L){cycleStart=now;attempts=dispatched=0;refreshAttempted=false;}
        if(attempts>=2)return Action.NONE;
        return refreshAttempted?Action.RECONNECT:Action.RESUBSCRIBE;
    }
    /** Single main-handler result, after the real request was attempted. A
     * rejected request is time-limited separately, and never counted as issued. */
    void completed(long now,Action action,boolean issued){
        if(action==Action.NONE||cycleStart<0||lostAt<0||now<nextAt(now)||attempts>=2)return;
        if(action!=(refreshAttempted?Action.RECONNECT:Action.RESUBSCRIBE))return;
        attempts++;lastAttempt=now;
        if(issued)dispatched++;
        if(action==Action.RESUBSCRIBE)refreshAttempted=true;
    }
    int dispatchedInCycle(){return dispatched;}
}
