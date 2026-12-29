package com.sockc.motodash;

/** One motion admission classifier for Smart BLE and AA transport recovery.
 * Only timestamped speed can prove motion by itself; battery power is auxiliary.
 * Stale motion expires and is never treated as a fresh speed or a parked zero. */
final class VehicleMotionPolicy {
    enum State { MOVING, STATIONARY, POSSIBLE_MOVING, UNKNOWN }
    static final class Decision {
        final State state;
        final String reason;
        Decision(State s,String r){state=s;reason=r;}
        boolean moving(){return state==State.MOVING;}
        boolean possibleMotion(){return state==State.MOVING||state==State.POSSIBLE_MOVING;}
    }
    private static boolean valid(double v){return Double.isFinite(v)&&v>=0&&v<=216;}
    private static boolean recent(long t,long at,long ttl){return at>0&&t>=at&&t-at<=ttl;}
    static Decision assess(long now,double original,long originalAt,double gps,long gpsAt,double power,long powerAt){
        boolean rawFresh=valid(original)&&recent(now,originalAt,2999);
        boolean gpsFresh=valid(gps)&&recent(now,gpsAt,2999);
        boolean rawWasMoving=valid(original)&&original>=2&&recent(now,originalAt,30000);
        boolean powerSupports=Double.isFinite(power)&&power>=300&&recent(now,powerAt,2999);
        if(rawFresh){
            if(original>=2)return new Decision(State.MOVING,"ORIGINAL_SPEED");
            if(gpsFresh&&gps>=3)return new Decision(State.POSSIBLE_MOVING,"ORIGINAL_GPS_CONFLICT");
            if(original==0)return new Decision(State.STATIONARY,"ORIGINAL_ZERO");
            return new Decision(State.POSSIBLE_MOVING,"ORIGINAL_CREEP");
        }
        // A stale raw speed must not shadow a fresh GPS or other evidence.
        if(gpsFresh){
            if(gps>=3)return new Decision(State.MOVING,"GPS_SPEED");
            if(gps<=1&&!powerSupports)return new Decision(State.STATIONARY,"GPS_STATIONARY");
            return new Decision(State.POSSIBLE_MOVING,"GPS_CREEP_OR_POWER");
        }
        if(rawWasMoving&&powerSupports)return new Decision(State.MOVING,"RECENT_ORIGINAL_AND_POWER");
        if(rawWasMoving)return new Decision(State.POSSIBLE_MOVING,"RECENT_ORIGINAL");
        if(powerSupports)return new Decision(State.POSSIBLE_MOVING,"POWER_ONLY");
        return new Decision(State.UNKNOWN,"NO_FRESH_SPEED");
    }
}
