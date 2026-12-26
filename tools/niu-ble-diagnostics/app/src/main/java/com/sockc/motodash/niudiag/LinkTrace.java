package com.sockc.motodash.niudiag;
import java.util.LinkedHashMap;
import java.util.Map;

/** Bounded, process-local timing only. No payloads, identifiers, credentials or BLE operations. */
final class LinkTrace {
    private static final int MAX_LINKS=32;
    private static final class State {
        long connected=-1, subscribed=-1, lastTx=-1, first=-1,last=-1,firstSpeed=-1;
        int rx=0,speed=0,tx=0;
        String pendingMode="unknown";
    }
    private final Map<String,State> links=new LinkedHashMap<>();
    private int epoch=0;
    private State state(String link){
        State s=links.get(link);
        if(s==null){
            if(links.size()>=MAX_LINKS)links.remove(links.keySet().iterator().next());
            s=new State();links.put(link,s);
        }
        return s;
    }
    private static String age(long now,long then){return then<0||now<then?"-":Long.toString(now-then);}
    synchronized void connected(String link,long now){
        State s=state(link);if(s.connected<0)s.connected=now;
    }
    synchronized void tx(String link,long now){State s=state(link);s.lastTx=now;s.tx++;}
    synchronized void cccdRequested(String link,String mode){
        state(link).pendingMode=mode.matches("cccd_mode=[012]")?mode:"unknown";
    }
    synchronized void cccdFailed(String link){state(link).pendingMode="unknown";}
    synchronized String cccdResult(String link,long now,int status){
        State s=state(link);String mode=s.pendingMode;s.pendingMode="unknown";
        if(status==0){
            if("cccd_mode=1".equals(mode)||"cccd_mode=2".equals(mode))s.subscribed=now;
            else s.subscribed=-1;
        }
        return "epoch="+epoch+" cccd_status="+status+" "+mode;
    }
    synchronized String notify(String link,long now,boolean speed){
        State s=state(link);long prior=s.last;
        if(s.first<0)s.first=now;
        s.last=now;s.rx++;
        if(speed){if(s.firstSpeed<0)s.firstSpeed=now;s.speed++;}
        return "epoch="+epoch+" rx="+s.rx+" speed_rx="+s.speed+" connect_age_ms="+age(now,s.connected)
            +" cccd_age_ms="+age(now,s.subscribed)+" tx_age_ms="+age(now,s.lastTx)+" rx_gap_ms="+age(now,prior)
            +" first_speed_delay_ms="+age(s.firstSpeed,s.connected);
    }
    synchronized String end(String link,long now){
        State s=links.remove(link);
        if(s==null)return "epoch="+epoch+" trace=none";
        return "epoch="+epoch+" trace_rx="+s.rx+" trace_speed="+s.speed+" trace_tx="+s.tx+" last_rx_age_ms="+age(now,s.last);
    }
    synchronized String adapter(int state){
        int n=links.size();
        if(state==10){links.clear();epoch++;}
        return "epoch="+epoch+" tracked_links_before="+n;
    }
}
