package com.sockc.motodash.capture;
public class PolicyTest {
    public static void main(String[] args){
        String m="AA:BB:CC:DD:EE:FF"; long start=1000, end=start+Policy.WINDOW_MS;
        check(Policy.allowed(m,start,end,start,m));check(!Policy.allowed(m,start,end,end,m));
        check(!Policy.allowed(m,start,end,start,"AA:BB:CC:DD:EE:00"));check(!Policy.allowed("",start,end,start,m));
        check(!Policy.allowed(m,start,end+1,start,m));check(!Policy.allowed(m,start,end,999,m));
        check(!Policy.allowed(m,start,0,start,m));check(Policy.channel(Policy.SERVICE,Policy.TX,true));
        check(!Policy.channel(Policy.SERVICE,Policy.RX,true));check(!Policy.channel(Policy.uuid("ae00"),Policy.TX,true));
        check(Policy.channel(Policy.SERVICE,Policy.RX,false));check(!Policy.channel(Policy.SERVICE,Policy.uuid("ae10"),true));
        check("00 7F 80 FF".equals(Policy.hex(new byte[]{0,127,-128,-1})));check(Policy.hex(new byte[513]).length()==1535);
        System.out.println("PASS: fail-closed scope, expiry, UUID allowlist, exact hex");
    }
    static void check(boolean b){if(!b)throw new AssertionError();}
}
