package com.sockc.motodash.niudiag;
public final class ConfigTraceTest {
    private static void has(String s,String expected){if(!s.contains(expected))throw new AssertionError(s+" expected "+expected);}
    private static void eq(String s,String expected){if(!s.equals(expected))throw new AssertionError(s+" expected "+expected);}
    public static void main(String[] args){
        eq(ConfigTrace.caller(null),"caller=unknown");
        eq(ConfigTrace.caller(new StackTraceElement[]{new StackTraceElement("com.other.Secret","token","Secret.java",42)}),"caller=unknown");
        eq(ConfigTrace.caller(new StackTraceElement[]{new StackTraceElement("com.niu.cloud.Ble","configure","Private.java",99)}),"caller=com.niu.cloud.Ble#configure");
        eq(ConfigTrace.caller(new StackTraceElement[]{new StackTraceElement("com.niu.cloud.Bad\n","configure","Private.java",99)}),"caller=unknown");
        eq(ConfigTrace.bondLabel(10),"none");eq(ConfigTrace.bondLabel(11),"bonding");eq(ConfigTrace.bondLabel(12),"bonded");eq(ConfigTrace.bondLabel(99),"unknown");
        ConfigTrace t=new ConfigTrace();t.discovered("a",100);t.subscription("a",130,"epoch=0 cccd_status=0 cccd_mode=1");
        eq(t.milestone("a",150,false,false),"");
        has(t.milestone("a",200,true,false),"first_telemetry=true first_speed=false since_discovery_ms=100 since_subscription_ms=70");
        has(t.milestone("a",250,true,true),"first_telemetry=false first_speed=true");
        eq(t.milestone("a",300,true,true),"");
        t.end("a");has(t.milestone("a",350,true,true),"since_discovery_ms=-");
        t.clear();t.discovered("b",400);t.subscription("b",450,"epoch=1 cccd_status=1 cccd_mode=1");
        has(t.milestone("b",500,true,true),"since_subscription_ms=-");
        t.clear();t.discovered("c",600);t.subscription("c",620,"epoch=2 cccd_status=0 cccd_mode=1");
        t.subscription("c",640,"epoch=2 cccd_status=0 cccd_mode=0");has(t.milestone("c",700,true,true),"since_subscription_ms=-");
        System.out.println("PASS config caller allowlist, bond labels, milestones, reset and failed/disabled subscriptions");
    }
}
