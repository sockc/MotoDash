package com.sockc.motodash;

/** Per-AA-session, transport-only recovery independent from official app budget.
 * Valid zero counts as fresh. Never churn a known parked/quiet GATT. */
final class VehicleAaRecoveryPolicy {
    enum Action { NONE, RESUBSCRIBE, RECONNECT }
    private long lostAt=-1,lastAction=-1;
    private boolean resubscribed;
    private long cycleStart=-1;
    private int actions;
    long nextAt(long now){if(lostAt<0)return -1;return Math.max(lostAt+30000L,Math.max(lastAction<0?0:lastAction+90000L,actions>=2?cycleStart+300000L:0));}
    void idle(){lostAt=lastAction=cycleStart=-1;actions=0;resubscribed=false;}
    void validSpeed(long now){lostAt=-1;resubscribed=false;}
    Action review(long now,boolean moving,boolean fresh){
        if(fresh){validSpeed(now);return Action.NONE;}
        if(!moving){lostAt=-1;return Action.NONE;}
        if(lostAt<0){lostAt=now;return Action.NONE;}
        if(now<nextAt(now))return Action.NONE;
        if(cycleStart<0||now-cycleStart>=300000L){cycleStart=now;actions=0;resubscribed=false;}
        if(actions>=2)return Action.NONE;
        actions++;lastAction=now;
        if(!resubscribed){resubscribed=true;return Action.RESUBSCRIBE;}
        return Action.RECONNECT;
    }
}
