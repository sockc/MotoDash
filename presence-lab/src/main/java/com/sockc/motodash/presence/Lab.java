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
    static long lastRx=-1, received=0, registerAt=-1;
    static SharedPreferences p(Context c){return c.getSharedPreferences(PREF,Context.MODE_PRIVATE);}
    static boolean permitted(Context c){return c.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED && c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    static BluetoothAdapter adapter(Context c){return c.getSystemService(BluetoothManager.class).getAdapter();}
    static BluetoothLeScanner scanner(Context c){return adapter(c)==null?null:adapter(c).getBluetoothLeScanner();}
    static synchronized void log(Context c,String s){
        String time=new SimpleDateFormat("MM-dd HH:mm:ss.SSS",Locale.ROOT).format(new Date());
        String rows=p(c).getString("log","");
        rows=time+" interactive="+c.getSystemService(PowerManager.class).isInteractive()+" locked="+c.getSystemService(android.app.KeyguardManager.class).isDeviceLocked()+" pid="+android.os.Process.myPid()+" proc="+PROCESS+" "+s+"\n"+rows;
        if(rows.length()>22000)rows=rows.substring(0,22000);
        p(c).edit().putString("log",rows).commit();
    }
    static VisitGate gate(Context c){
        SharedPreferences p=p(c); VisitGate g;
        try{g=new VisitGate(VisitGate.State.valueOf(p.getString("visitState",p.getBoolean("latched",false)?"UNCERTAIN":"ARMED")));}
        catch(Exception e){g=new VisitGate(VisitGate.State.UNCERTAIN);}
        g.absent=p.getLong("absent",-1);g.lastRequest=p.getLong("requestAt",-1);g.requests=p.getInt("requests",0);g.token=p.getString("requestToken","");
        return g;
    }
    static boolean save(Context c,VisitGate g){
        return p(c).edit().putString("visitState",g.state.name()).putBoolean("latched",g.latched()).putLong("absent",g.absent).putLong("requestAt",g.lastRequest).putInt("requests",g.requests).putString("requestToken",g.token).commit();
    }
    static void appeared(Context c,String address){
        if(!target(c,address)||!p(c).getBoolean("observe",false))return;
        VisitGate g=gate(c);long t=SystemClock.elapsedRealtime();long absent=g.absent;boolean expired=g.expire(t);boolean rearmed=g.present(t);
        if(absent>=0||expired||rearmed)save(c,g);
        if(rearmed)policy=null;
        log(c,"CDM_APPEARED absenceMs="+(absent<0?-1:t-absent)+" rearmed="+rearmed);
    }
    static void disappeared(Context c,String address){
        if(!target(c,address)||!p(c).getBoolean("observe",false))return;
        VisitGate g=gate(c);long now=SystemClock.elapsedRealtime();
        if(g.absent<0){g.absent(now);save(c,g);}
        log(c,"CDM_DISAPPEARED pending (no immediate rearm)");
    }
    static boolean associated(Context c,String address){
        try{return c.getSystemService(CompanionDeviceManager.class).getAssociations().stream().anyMatch(a->a.equalsIgnoreCase(address));}catch(Exception e){return false;}
    }
    static void observe(Context c,String reason){
        String address=p(c).getString("address","");
        if(!target(c,address)||!associated(c,address)){log(c,"CDM_OBSERVE_WAIT "+reason+" no association");return;}
        try{
            p(c).edit().putBoolean("observe",true).commit();
            c.getSystemService(CompanionDeviceManager.class).startObservingDevicePresence(address);
            log(c,"CDM_OBSERVE_REQUESTED "+reason);
        }catch(Exception e){log(c,"CDM_OBSERVE_ERROR "+reason+" "+e.getClass().getSimpleName());}
    }
    static void boot(Context c){
        p(c).edit().remove("lastLog").commit();VisitGate old=gate(c);save(c,new VisitGate(old.latched()?VisitGate.State.UNCERTAIN:VisitGate.State.ARMED));policy=null;
        register(c,"BOOT");if(p(c).getBoolean("observe",false))observe(c,"BOOT");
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
        p(c).edit().putBoolean("enabled",false).putString("gen","").putBoolean("latched",false).putBoolean("observe",false).commit();
        save(c,new VisitGate(VisitGate.State.ARMED));
        stopScan(c,g);
        try{if(!address.isEmpty())c.getSystemService(CompanionDeviceManager.class).stopObservingDevicePresence(address);}catch(Exception ignored){}
        c.stopService(new Intent(c,ProbeService.class));policy=null;
        log(c,"DISARMED");
    }
    static void arm(Context c,String address,int threshold,int seconds,boolean balanced){
        boolean restore=associated(c,address);
        disable(c);
        String g=UUID.randomUUID().toString();
        p(c).edit().putString("address",address).putInt("threshold",threshold).putInt("seconds",seconds).putBoolean("balanced",balanced).putString("gen",g).putBoolean("enabled",true).putBoolean("latched",false).remove("lastLog").commit();
        save(c,new VisitGate(VisitGate.State.ARMED));
        register(c,"USER_ARM");
        if(restore)observe(c,"USER_ARM");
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
                new ScanSettings.Builder().setScanMode(p(c).getBoolean("balanced",false)?ScanSettings.SCAN_MODE_BALANCED:ScanSettings.SCAN_MODE_LOW_POWER).setReportDelay(0).setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES).build(),pi);
            registerAt=SystemClock.elapsedRealtime();lastRx=-1;received=0;policy=null;
            log(c,"REGISTER "+reason+" result="+result+" balanced="+p(c).getBoolean("balanced",false));
        }catch(Exception e){log(c,"REGISTER_ERROR "+reason+" "+e.getClass().getSimpleName());}
    }
    static boolean target(Context c,String address){return p(c).getBoolean("enabled",false)&&p(c).getString("address","").equalsIgnoreCase(address);}
    static void sample(Context c,ScanResult r){
        if(!target(c,r.getDevice().getAddress()))return;
        long now=SystemClock.elapsedRealtime(), at=r.getTimestampNanos()/1000000L;
        int rssi=r.getRssi();
        if(at<0||now-at>12000||at>now+1000||rssi>0||rssi< -127)return;
        if(policy!=null&&generation.equals(gen(c))&&policy.last>=at)return;
        VisitGate g=gate(c);
        if(g.expire(now)){save(c,g);log(c,"FGS_DELIVERY_UNCERTAIN timeout; no repeat in this visit");}
        if(g.absent>=0){
            // Delayed scan results predating the disappearance are not fresh presence.
            if(at<g.absent)return;
            boolean rearmed=g.present(at);save(c,g);
            if(rearmed){policy=null;log(c,"FAR_CONFIRMED CDM absence >=30s then fresh packet");}
        }
        if(policy==null||!generation.equals(gen(c))||policy.latched!=g.latched()){
            policy=new Proximity(g.latched());generation=gen(c);lastRx=-1;received=0;
            log(c,"NEW_RADIO_PROCESS visit="+g.state);
        }
        long previous=policy.last;
        int threshold=p(c).getInt("threshold",-70);
        boolean trigger=policy.sample(at,rssi,threshold,p(c).getInt("seconds",3)*1000L);
        if(policy.last==previous)return;
        long interval=lastRx<0?-1:at-lastRx;lastRx=at;received++;
        if(trigger){g.near();save(c,g);log(c,"NEAR_CONFIRMED");}
        if(g.latched()&&!policy.latched){
            if(g.state==VisitGate.State.REQUESTED||g.state==VisitGate.State.STARTED)policy=new Proximity(true);
            else{g.rearm();save(c,g);log(c,"FAR_CONFIRMED continuous weak RSSI");}
        }
        if(now-p(c).getLong("lastLog",-10000)>=(policy.nearCount>0?3000:10000)||trigger){
            p(c).edit().putLong("lastLog",now).commit();
            log(c,"RSSI="+rssi+" filtered="+Math.round(policy.filtered)+" near="+policy.nearCount+" far="+policy.farCount+" visit="+g.state+" rx="+received+" gapMs="+interval+" ageMs="+(now-at)+" registerMs="+(registerAt<0?-1:now-registerAt));
        }
        boolean freshNear=rssi>=threshold&&policy.filtered>=threshold;
        if(g.canRequest(now,freshNear)){
            String id=UUID.randomUUID().toString();g.request(now,id);
            if(!save(c,g)){log(c,"FGS_REQUEST_ABORTED persistence failed");return;}
            try{
                c.startForegroundService(new Intent(c,ProbeService.class).putExtra("gen",gen(c)).putExtra("request",id));
                log(c,"FGS_REQUEST_ACCEPTED attempt="+g.requests);
            }catch(android.app.ForegroundServiceStartNotAllowedException|SecurityException e){
                g.denied(id);save(c,g);log(c,"FGS_REQUEST_DENIED attempt="+g.requests+" "+e.getClass().getSimpleName());
            }catch(Exception e){g.state=VisitGate.State.UNCERTAIN;save(c,g);log(c,"FGS_REQUEST_UNCERTAIN "+e.getClass().getSimpleName());}
        }
    }
}
