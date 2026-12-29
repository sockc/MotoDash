package com.sockc.motodash.presence;

import android.Manifest;
import android.app.PendingIntent;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.companion.CompanionDeviceManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import java.util.*;
import java.text.SimpleDateFormat;

final class Lab {
    static final String ACTION="com.sockc.motodash.presence.SCAN", PREF="presence_lab";
    static final String PROCESS=UUID.randomUUID().toString().substring(0,8);
    static Proximity policy; static String generation="";
    static SharedPreferences p(Context c){return c.getSharedPreferences(PREF,Context.MODE_PRIVATE);}
    static boolean permitted(Context c){return c.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED && c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    static BluetoothAdapter adapter(Context c){return c.getSystemService(BluetoothManager.class).getAdapter();}
    static BluetoothLeScanner scanner(Context c){return adapter(c)==null?null:adapter(c).getBluetoothLeScanner();}
    static synchronized void log(Context c,String s){
        String time=new SimpleDateFormat("MM-dd HH:mm:ss.SSS",Locale.ROOT).format(new Date());
        String rows=p(c).getString("log","");
        rows=time+" pid="+android.os.Process.myPid()+" proc="+PROCESS+" "+s+"\n"+rows;
        if(rows.length()>22000)rows=rows.substring(0,22000);
        p(c).edit().putString("log",rows).commit();
    }
    static String gen(Context c){return p(c).getString("gen","");}
    static PendingIntent pending(Context c,String g,int flags){
        Intent i=new Intent(c,ScanReceiver.class).setAction(ACTION).setData(Uri.parse("presence://scan/"+g));
        return PendingIntent.getBroadcast(c,31,i,PendingIntent.FLAG_MUTABLE|flags);
    }
    static void stopScan(Context c,String g){
        if(g.isEmpty())return;
        try{PendingIntent pi=pending(c,g,PendingIntent.FLAG_NO_CREATE);if(pi!=null){BluetoothLeScanner s=scanner(c);if(s!=null)s.stopScan(pi);pi.cancel();}}catch(Exception e){log(c,"STOP_SCAN "+e.getClass().getSimpleName());}
    }
    static void disable(Context c){
        String g=gen(c), address=p(c).getString("address","");
        p(c).edit().putBoolean("enabled",false).putString("gen","").putBoolean("latched",false).commit();
        stopScan(c,g);
        try{if(!address.isEmpty())c.getSystemService(CompanionDeviceManager.class).stopObservingDevicePresence(address);}catch(Exception ignored){}
        c.stopService(new Intent(c,ProbeService.class));policy=null;
        log(c,"DISARMED");
    }
    static void arm(Context c,String address,int threshold,int seconds){
        disable(c);
        String g=UUID.randomUUID().toString();
        p(c).edit().putString("address",address).putInt("threshold",threshold).putInt("seconds",seconds).putString("gen",g).putBoolean("enabled",true).putBoolean("latched",false).commit();
        register(c,"USER_ARM");
    }
    static void register(Context c,String reason){
        if(!p(c).getBoolean("enabled",false))return;
        String address=p(c).getString("address",""), g=gen(c);
        if(!permitted(c)||!BluetoothAdapter.checkBluetoothAddress(address)||g.isEmpty()){log(c,"REGISTER_WAIT "+reason+" permission/target");return;}
        try{
            BluetoothLeScanner s=scanner(c);if(s==null){log(c,"REGISTER_WAIT "+reason+" bluetooth off");return;}
            // Same explicit PendingIntent identity; stop existing registration before restoring.
            stopScan(c,g);
            PendingIntent pi=pending(c,g,PendingIntent.FLAG_UPDATE_CURRENT);
            int result=s.startScan(Collections.singletonList(new ScanFilter.Builder().setDeviceAddress(address).build()),
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).setReportDelay(0).setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES).build(),pi);
            log(c,"REGISTER "+reason+" result="+result);
        }catch(Exception e){log(c,"REGISTER_ERROR "+reason+" "+e.getClass().getSimpleName());}
    }
    static boolean target(Context c,String address){return p(c).getBoolean("enabled",false)&&p(c).getString("address","").equalsIgnoreCase(address);}
    static void sample(Context c,ScanResult r){
        if(!target(c,r.getDevice().getAddress()))return;
        long now=SystemClock.elapsedRealtime(), at=r.getTimestampNanos()/1000000L;
        if(at<0||now-at>12000||at>now+1000){log(c,"STALE_SCAN ageMs="+(now-at));return;}
        if(policy==null||!generation.equals(gen(c))){policy=new Proximity(p(c).getBoolean("latched",false));generation=gen(c);log(c,"NEW_RADIO_PROCESS");}
        boolean prior=policy.latched;
        boolean trigger=policy.sample(at,r.getRssi(),p(c).getInt("threshold",-60),p(c).getInt("seconds",3)*1000L);
        if(policy.latched!=prior)p(c).edit().putBoolean("latched",policy.latched).commit();
        // Keep bounded logging; no persistent service or application timer while waiting.
        if(now-p(c).getLong("lastLog",-10000)>=(policy.nearCount>0?3000:10000)||trigger||prior!=policy.latched){
            p(c).edit().putLong("lastLog",now).commit();
            log(c,"RSSI="+r.getRssi()+" filtered="+Math.round(policy.filtered)+" near="+policy.nearCount+" latch="+policy.latched+" ageMs="+(now-at));
        }
        if(trigger){
            log(c,"NEAR_CONFIRMED request foreground test");
            try{c.startForegroundService(new Intent(c,ProbeService.class).putExtra("gen",gen(c)));log(c,"FGS_REQUEST_ACCEPTED");}
            catch(Exception e){log(c,"FGS_REQUEST_DENIED "+e.getClass().getSimpleName());}
        }else if(prior&&!policy.latched)log(c,"FAR_CONFIRMED rearmed");
    }
}
