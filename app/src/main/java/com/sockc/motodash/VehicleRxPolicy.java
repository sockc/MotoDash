package com.sockc.motodash;

/** Pure admission + one-shot transport probe; no vehicle or Root commands. */
final class VehicleRxPolicy {
    enum Result { ACCEPT, EARLY, STALE_LINK, ASSET_REJECTED, LEGACY_NO_VALUE, NO_VALUE, UNSUBSCRIBE, PAUSED, NOT_SUBSCRIBED }
    static Result classify(boolean current,boolean asset,boolean hasValue,boolean modern,
                           boolean subscribed,boolean enablingSelected,boolean disablingSelected,
                           boolean unsubscribe,boolean paused){
        if(!current)return Result.STALE_LINK;
        if(!asset)return Result.ASSET_REJECTED;
        if(!hasValue)return modern?Result.NO_VALUE:Result.LEGACY_NO_VALUE;
        if(unsubscribe||disablingSelected)return Result.UNSUBSCRIBE;
        if(paused)return Result.PAUSED;
        if(subscribed)return Result.ACCEPT;
        if(enablingSelected)return Result.EARLY;
        return Result.NOT_SUBSCRIBED;
    }
    static final int EARLY_LIMIT=32;
    static final int EARLY_MAX_BYTES=512;
    static final long EARLY_MAX_AGE_MS=2999L;
    static boolean replay(boolean success,boolean current,boolean subscribed,boolean blocked,long now,long at){
        return success&&current&&subscribed&&!blocked&&now>=at&&now-at<=EARLY_MAX_AGE_MS;
    }
    /** One fresh session comparison per explicit connection lifecycle, not per
     * automatic reconnect. Only confirmed motion can justify losing a quiet link. */
    static final class FreshSession {
        private boolean used;
        private long movingSince=-1;
        void manualReset(){used=false;movingSince=-1;}
        void linkChanged(){movingSince=-1;}
        boolean due(long now,long subscribedAt,boolean eligible,boolean moving,boolean observed){
            if(used||!eligible||!moving||observed||subscribedAt<0||now<subscribedAt||now-subscribedAt<60000){
                movingSince=-1;return false;
            }
            if(movingSince<0||now<movingSince){movingSince=now;return false;}
            return now-movingSince>=3000;
        }
        void attempted(){used=true;movingSince=-1;}
    }
    /** One probe per actual connection, only when no payload-bearing selected
     * channel callback has ever arrived. Silence is not proof of link failure. */
    static final class SilentProbe {
        static final long WAIT_MS=45000L;
        private long subscribedAt=-1;
        private boolean observed,attempted;
        void reset(){subscribedAt=-1;observed=attempted=false;}
        void subscribed(long now){if(subscribedAt<0)subscribedAt=now;}
        void observed(){observed=true;}
        void issuedByMovingRecovery(){attempted=true;}
        boolean due(long now,boolean eligible){return eligible&&!observed&&!attempted&&subscribedAt>=0&&now>=subscribedAt&&now-subscribedAt>=WAIT_MS;}
        void attempt(){attempted=true;}
    }
}
