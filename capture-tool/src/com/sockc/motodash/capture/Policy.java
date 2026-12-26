package com.sockc.motodash.capture;
import java.util.Locale;
final class Policy {
    static final String PACKAGE = "com.sockc.motodash.capture";
    static final String TAG = "MotoDashBleCapture";
    static final String PREF = "capture";
    static final String WECHAT = "com.tencent.mm";
    static final long WINDOW_MS = 10*60*1000L;
    static final String SERVICE = uuid("ae30"), TX = uuid("ae01"), RX = uuid("ae02");
    static String uuid(String shortId) { return "0000"+shortId+"-0000-1000-8000-00805f9b34fb"; }
    static String normalize(String s) { return s == null ? "" : s.trim().toUpperCase(Locale.ROOT); }
    static boolean validMac(String s) { return s != null && s.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}"); }
    static boolean allowed(String configured, long start, long stop, long now, String actual) {
        return validMac(configured) && configured.equals(normalize(actual)) && start>0 &&
            stop>start && stop-start<=WINDOW_MS && now>=start && now<stop;
    }
    static boolean channel(String service,String characteristic,boolean tx) {
        return SERVICE.equals(service) && (tx?TX:RX).equals(characteristic);
    }
    static String hex(byte[] b) {
        if(b==null)return "";
        StringBuilder s=new StringBuilder(Math.min(b.length,512)*3);
        final char[] table="0123456789ABCDEF".toCharArray();
        for(int i=0;i<Math.min(512,b.length);i++){
            if(i!=0)s.append(' ');
            s.append(table[(b[i]&255)>>>4]).append(table[b[i]&15]);
        }
        return s.toString();
    }
}
