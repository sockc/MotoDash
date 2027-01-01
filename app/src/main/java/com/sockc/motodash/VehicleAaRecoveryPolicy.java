package com.sockc.motodash;

/** Per-AA-session, transport-only recovery independent from official app budget.
 * Valid zero counts as fresh. Never churn a known parked/quiet GATT. A proposed
 * action is not a successful transport dispatch. Failed attempts are explicitly
 * backoff-limited, without inflating dispatched-action counts. */
final class VehicleAaRecoveryPolicy {
    enum Action { NONE, RESUBSCRIBE, RECONNECT }
    private long lostAt=-1,lastAttempt=-1,quietAt=-1,lastReview=-1;
    private static final long QUIET_RESET_MS=120000L;
    private boolean refreshAttempted;
    private long cycleStart=-1;
    private int attempts,dispatched;
    long nextAt(long now){if(lostAt<0||quietAt>=0)return -1;return Math.max(lostAt+30000L,Math.max(lastAttempt<0?0:lastAttempt+90000L,attempts>=2?cycleStart+300000L:0));}
    void idle(){lostAt=lastAttempt=cycleStart=quietAt=lastReview=-1;attempts=dispatched=0;refreshAttempted=false;}
    void validSpeed(long now){lostAt=quietAt=-1;refreshAttempted=false;}
    Action review(long now,boolean moving,boolean fresh){
        if(now<0)return Action.NONE;
        if(lastReview>=0&&now<lastReview){
            // Monotonic regression cannot create an immediate recovery allowance.
            // Keep attempt budgets; start evidence again.
            lostAt=quietAt=-1;lastReview=now;return Action.NONE;
        }
        lastReview=now;
        if(fresh){validSpeed(now);return Action.NONE;}
        if(!moving){
            // Stop/unknown speed is never a reason to reconnect. Short traffic
            // lights pause the outage timer instead of throwing away all prior
            // lost-speed motion evidence. A long park starts a fresh episode.
            if(lostAt>=0){
                if(quietAt<0)quietAt=now;
                if(now-quietAt>=QUIET_RESET_MS){lostAt=quietAt=-1;}
            }
            return Action.NONE;
        }
        if(quietAt>=0){
            long quiet=now-quietAt;
            if(quiet>=QUIET_RESET_MS)lostAt=-1;
            else if(lostAt>=0)lostAt+=quiet;
            quietAt=-1;
        }
        if(lostAt<0){lostAt=now;return Action.NONE;}
        if(now<nextAt(now))return Action.NONE;
        if(cycleStart<0||now-cycleStart>=300000L){cycleStart=now;attempts=dispatched=0;refreshAttempted=false;}
        if(attempts>=2)return Action.NONE;
        return refreshAttempted?Action.RECONNECT:Action.RESUBSCRIBE;
    }
    /** Single main-handler result, after the real request was attempted. A
     * rejected request is time-limited separately, and never counted as issued. */
    void completed(long now,Action action,boolean issued){
        if(action==Action.NONE||cycleStart<0||lostAt<0||quietAt>=0||now<nextAt(now)||attempts>=2)return;
        if(action!=(refreshAttempted?Action.RECONNECT:Action.RESUBSCRIBE))return;
        attempts++;lastAttempt=now;
        if(issued)dispatched++;
        if(action==Action.RESUBSCRIBE)refreshAttempted=true;
    }
    int dispatchedInCycle(){return dispatched;}
}
