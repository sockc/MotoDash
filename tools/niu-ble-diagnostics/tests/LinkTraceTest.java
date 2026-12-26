package com.sockc.motodash.niudiag;
public class LinkTraceTest {
    static void has(String v,String part){if(!v.contains(part))throw new AssertionError(v+" missing "+part);}
    public static void main(String[] args){
        LinkTrace t=new LinkTrace();
        t.connected("a",100);
        t.cccdRequested("a","cccd_mode=1");
        has(t.cccdResult("a",120,0),"cccd_mode=1");
        t.tx("a",150);
        String n=t.notify("a",180,false);
        has(n,"rx=1 speed_rx=0");has(n,"cccd_age_ms=60");has(n,"tx_age_ms=30");
        n=t.notify("a",200,true);has(n,"rx_gap_ms=20");has(n,"first_speed_delay_ms=100");
        t.cccdRequested("a","cccd_mode=0");t.cccdResult("a",210,1);
        has(t.notify("a",220,true),"cccd_age_ms=100");
        t.cccdRequested("a","cccd_mode=0");t.cccdResult("a",230,0);
        has(t.notify("a",250,false),"cccd_age_ms=-");
        has(t.end("a",260),"trace_rx=4 trace_speed=2 trace_tx=1");
        t.connected("b",270);t.cccdRequested("b","private");has(t.cccdResult("b",280,0),"unknown");
        has(t.adapter(10),"epoch=1");has(t.notify("b",300,true),"connect_age_ms=-");
        has(t.notify("b",310,false),"rx=2 speed_rx=1");
        t.cccdRequested("b","cccd_mode=1");t.cccdFailed("b");has(t.cccdResult("b",320,0),"unknown");
        for(int i=0;i<40;i++)t.connected("test"+i,400);
        has(t.end("b",450),"trace=none");
        System.out.println("PASS connection, CCCD success/failure, notification timing, adapter epoch, bounded state");
    }
}
