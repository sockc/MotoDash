package com.sockc.motodash;

/** Per-AA-session, transport-only recovery independent from official app budget.
 * Valid zero counts as fresh. Never churn a known parked/quiet GATT. */
final class VehicleAaRecoveryPolicy {
    enum Action { NONE, RESUBSCRIBE, RECONNECT }
    private long lostAt=-1,lastAction=-1;
    private boolean resubscribed;
    void idle(){lostAt=lastAction=-1;resubscribed=false;}
    void validSpeed(long now){lostAt=-1;resubscribed=false;}
    Action review(long now,boolean moving,boolean fresh){
        if(fresh){validSpeed(now);return Action.NONE;}
        if(!moving){lostAt=-1;return Action.NONE;}
        if(lostAt<0){lostAt=now;return Action.NONE;}
        if(now-lostAt<30000L||lastAction>=0&&now-lastAction<90000L)return Action.NONE;
        lastAction=now;
        if(!resubscribed){resubscribed=true;return Action.RESUBSCRIBE;}
        return Action.RECONNECT;
    }
}
