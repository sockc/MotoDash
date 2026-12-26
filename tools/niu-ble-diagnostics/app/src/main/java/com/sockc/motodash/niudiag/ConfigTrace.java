package com.sockc.motodash.niudiag;

import java.util.LinkedHashMap;
import java.util.Map;

/** Observes public BLE configuration milestones only. No payloads, keys or application internals. */
final class ConfigTrace {
    private static final int LIMIT=32;
    private static final class State {
        long discovered=-1, subscribed=-1;
        boolean telemetrySeen=false, speedSeen=false;
    }
    private final Map<String,State> links=new LinkedHashMap<>();
    private State state(String link){
        State s=links.get(link);
        if(s==null){
            if(links.size()>=LIMIT)links.remove(links.keySet().iterator().next());
            s=new State();links.put(link,s);
        }
        return s;
    }
    static String caller(StackTraceElement[] frames){
        if(frames==null)return "caller=unknown";
        // Only one named app frame for standard framework configuration calls.
        // Never collect filenames, source lines, full stacks, arguments or other packages.
        for(int i=0;i<Math.min(frames.length,48);i++){
            StackTraceElement f=frames[i];if(f==null)continue;
            String c=f.getClassName(), m=f.getMethodName();
            if(c==null||m==null||!c.startsWith("com.niu.")||c.length()>160||m.length()>80)continue;
            if(!c.matches("[A-Za-z0-9_$.]+")||!m.matches("[A-Za-z0-9_$]+"))continue;
            return "caller="+c+"#"+m;
        }
        return "caller=unknown";
    }
    static String bondLabel(int state){
        switch(state){case 10:return "none";case 11:return "bonding";case 12:return "bonded";default:return "unknown";}
    }
    synchronized void discovered(String link,long now){state(link).discovered=now;}
    synchronized void subscription(String link,long now,String result){
        State s=state(link);
        if(result.contains("cccd_status=0 ")){
            s.subscribed=(result.endsWith("cccd_mode=1")||result.endsWith("cccd_mode=2"))?now:-1;
        }
    }
    private static String age(long now,long before){return before<0||now<before?"-":Long.toString(now-before);}
    synchronized String milestone(String link,long now,boolean telemetry,boolean speed){
        State s=state(link);
        boolean first=telemetry&&!s.telemetrySeen, firstSpeed=speed&&!s.speedSeen;
        if(!first&&!firstSpeed)return "";
        s.telemetrySeen|=telemetry;s.speedSeen|=speed;
        return "first_telemetry="+first+" first_speed="+firstSpeed+
            " since_discovery_ms="+age(now,s.discovered)+" since_subscription_ms="+age(now,s.subscribed);
    }
    synchronized void end(String link){links.remove(link);}
    synchronized void clear(){links.clear();}
}
