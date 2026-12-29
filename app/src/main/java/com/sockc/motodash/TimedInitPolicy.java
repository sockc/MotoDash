package com.sockc.motodash;

/** UI-independent recovery episode. A parked zero is a valid speed; unknown is not a zero. */
final class TimedInitPolicy {
    static final long LOSS_MS=10000, WINDOW_MS=300000, COOLDOWN_MS=60000;
    static final int MAX_ATTEMPTS=3;
    static final int PRESENTATION_TRANSIENT=0,PRESENTATION_DARK=1,PRESENTATION_AWAKE=2;
    static int presentationMode(boolean locked,boolean interactive){
        return locked&&!interactive?PRESENTATION_DARK:!locked&&interactive?PRESENTATION_AWAKE:PRESENTATION_TRANSIENT;
    }
    private long episode=-1,lastAttempt=-1,lastSpeed=-1,lastOther=-1,connectedAt=-1;
    private boolean aa, verified, abandoned;
    private int attempts;
    static int seconds(int n){return Math.max(1,Math.min(300,n));}
    void attach(long now){connectedAt=now;lastSpeed=lastOther=-1;aa=false;episode=lastAttempt=-1;attempts=0;verified=abandoned=false;}
    void demand(boolean wanted,long now){
        if(wanted==aa)return;
        aa=wanted;episode=-1;attempts=0;verified=abandoned=false;
        if(wanted)connectedAt=now;
    }
    void frame(long now,boolean speed,boolean other){
        if(speed&&now>lastSpeed){lastSpeed=now;verified=true;episode=-1;attempts=0;}
        if(other&&now>lastOther)lastOther=now;
    }
    void verifiedOther(){verified=true;episode=-1;attempts=0;}
    void abandon(){abandoned=true;}
    // A verified user stop or genuinely renewed demand may reopen an episode;
    // leave the last-attempt cooldown intact and never discard valid telemetry.
    void resume(long now){abandoned=false;episode=-1;attempts=0;connectedAt=now;}
    // 1, 2, 4, 8, then 15-minute read-only checks; only a live AA session
    // may continue beyond the initial six checks. New demand can reset the backoff.
    static long manualDelay(int checks){return Math.min(900000L,60000L*(1L<<Math.min(4,Math.max(0,checks-1))));}
    static boolean manualReviewAllowed(int checks,boolean aa,boolean wanted){return wanted&&(checks<6||aa);}
    /** Separate process ownership from telemetry. Bound read-only observation even on AA.
     * Genuine new demand may rearm after a minimum interval; repeated lock toggles
     * must not create an unlimited Root poll loop. */
    static final class ManualObservation {
        static final int LIMIT=6;
        static final long REARM_MS=60000L;
        private int checks;
        private long next=-1,lastEpisode=-1,pendingRearm=-1;
        void enter(long now){checks=0;next=now+5000;lastEpisode=now;pendingRearm=-1;}
        void clear(){checks=0;next=lastEpisode=pendingRearm=-1;}
        void newDemand(long now){
            if(checks<LIMIT||pendingRearm>=0)return;
            pendingRearm=Math.max(now,lastEpisode+REARM_MS);
        }
        boolean due(long now,boolean wanted,boolean telemetryFresh){
            if(!wanted)return false;
            if(checks>=LIMIT&&pendingRearm>=0&&now>=pendingRearm){
                enter(now);
                next=now;
            }
            return checks<LIMIT&&next>=0&&now>=next&&!telemetryFresh;
        }
        void checked(long now){
            checks++;
            next=checks>=LIMIT?-1:now+(checks<=3?5000L:checks==4?15000L:30000L);
        }
        long nextAt(){return checks>=LIMIT?pendingRearm:next;}
        int checks(){return checks;}
        boolean sleeping(){return checks>=LIMIT&&pendingRearm<0;}
    }
    static long runDeadline(long bornMs,int seconds){return bornMs+seconds(seconds)*1000L;}
    boolean exhausted(long now){return episode>=0&&(now-episode>=WINDOW_MS||attempts>=MAX_ATTEMPTS);}
    /** Continue a live AA session after a quiet budget window, even when no initial frame ever arrived. */
    boolean canRenewAa(long now,boolean moving){return (moving||!verified)&&exhausted(now)&&lastAttempt>=0&&now-lastAttempt>=WINDOW_MS;}
    static long reviewDelay(int checks,boolean userActive){
        if(userActive)return checks<=6?5000L:Math.min(60000L,5000L*(1L<<Math.min(4,checks-6)));
        return checks<=3?1000L:Math.min(60000L,15000L*(1L<<Math.min(2,checks-4)));
    }
    /** Preflight failures do not consume a launch token. Guard disagreements
     * still consume review budget: avoid a rapid retry storm or indefinite
     * one-minute Root polling. New safe presentation demand may rearm later. */
    static long preflightDelay(int checks,String reason){
        if(reason!=null&&(reason.startsWith("GUARD_")||reason.startsWith("POWER_")||
            reason.contains("PRESENTATION")||reason.contains("PHYSICAL_TASK")||reason.startsWith("ROOT_OR_PARSE_"))){
            switch(Math.max(1,checks)){
                case 1:return 5000L;
                case 2:return 15000L;
                case 3:return 30000L;
                case 4:return 60000L;
                case 5:return 120000L;
                default:return 300000L;
            }
        }
        return checks>=6?300000L:reviewDelay(checks,false);
    }
    boolean canRenew(long now,boolean moving){return moving&&exhausted(now)&&lastAttempt>=0&&now-lastAttempt>=WINDOW_MS;}
    static boolean admit(boolean linked,boolean aa,boolean lockedDark,boolean moving){
        return (aa||!linked||lockedDark)&&(!moving||lockedDark);
    }
    /** Read-only reviews do not spend Root calls when live data or known
     * stationary silence already explains the link. */
    boolean needsObservation(long now,boolean moving){
        if(lastSpeed>=0&&now-lastSpeed<LOSS_MS)return false;
        if(!moving&&lastOther>=0&&now-lastOther<LOSS_MS)return false;
        return !verified||moving;
    }
    boolean shouldLaunch(long now,boolean moving,boolean allowRecovery){
        if(!aa||abandoned||connectedAt<0||now-connectedAt<LOSS_MS)return false;
        if(lastSpeed>=0&&now-lastSpeed<LOSS_MS)return false;
        if(!moving&&lastOther>=0&&now-lastOther<LOSS_MS)return false;
        // After proof of communication, a stationary silent vehicle is not evidence of failure.
        if(verified&&!moving)return false;
        if(!allowRecovery&&lastAttempt>=0)return false;
        if(episode>=0&&(now-episode>=WINDOW_MS||attempts>=MAX_ATTEMPTS))return false;
        return lastAttempt<0||now-lastAttempt>=COOLDOWN_MS*Math.max(1,attempts);
    }
    void launch(long now){if(episode<0)episode=now;lastAttempt=now;attempts++;}
    int attempts(){return attempts;}
    boolean active(){return aa;}
}


