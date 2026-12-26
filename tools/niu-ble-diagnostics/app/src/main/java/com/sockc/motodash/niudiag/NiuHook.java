package com.sockc.motodash.niudiag;

import android.app.Application;
import android.app.Activity;
import android.os.Bundle;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.bluetooth.*;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Observational hooks only. No BLE calls that initiate I/O, no result or argument changes. */
public final class NiuHook implements IXposedHookLoadPackage {
    private static final String PKG="com.niu.cloud";
    private static final String S1="8ec94e30-f315-4f60-9fb8-838830daea52";
    private static final String S2="61751276-fdd6-11ed-be56-0242ac120002";
    private static final String CCCD="00002902-0000-1000-8000-00805f9b34fb";
    private static final AtomicBoolean INSTALLED=new AtomicBoolean();
    private static final Set<Class<?>> CB_CLASSES=Collections.synchronizedSet(new HashSet<>());
    private static final long START=SystemClock.elapsedRealtime();
    private static final long WALL=System.currentTimeMillis();
    private static final int CAP=2*1024*1024;
    private static final AtomicLong DROPPED=new AtomicLong();
    private static volatile File folder;
    private static volatile Context appContext;
    private static volatile int foregroundCount;
    private static final AtomicBoolean LIFECYCLE=new AtomicBoolean();
    private static final LinkTrace TRACE=new LinkTrace();
    private static final ConfigTrace CONFIG=new ConfigTrace();
    private static final AtomicLong CALL_SEQ=new AtomicLong();
    private static final AtomicBoolean ADAPTER_REGISTERED=new AtomicBoolean();
    private static final ThreadLocal<Integer> CONNECT_DEPTH=ThreadLocal.withInitial(()->0);
    private static final ThreadLocal<Integer> OP_DEPTH=ThreadLocal.withInitial(()->0);
    private static final ThreadLocal<Set<String>> CALLBACK_ACTIVE=ThreadLocal.withInitial(HashSet::new);
    private static final Map<String,Long> LAST_TELEMETRY=new HashMap<>();
    private static final Map<String,Long> FIRST_TELEMETRY=new HashMap<>();
    private static final Map<String,Integer> TELEMETRY_COUNT=new HashMap<>();
    private static FileOutputStream out;
    private static int written;
    private static boolean exhausted;
    private static final ThreadPoolExecutor IO=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(512),r->{Thread t=new Thread(r,"MotoDash-NiuDiag");t.setDaemon(true);return t;},
        (r,e)->DROPPED.incrementAndGet());
    private static String id(BluetoothGatt g) { return g==null?"-":Integer.toHexString(System.identityHashCode(g)); }
    private static boolean known(BluetoothGattCharacteristic c) {
        if(c==null || c.getService()==null) return false;
        String s=c.getService().getUuid().toString();
        return S1.equals(s)||S2.equals(s);
    }
    private static boolean target(BluetoothGattCharacteristic c) {
        return known(c)&&S1.equals(c.getService().getUuid().toString())&&"8ec94e31-f315-4f60-9fb8-838830daea52".equals(c.getUuid().toString());
    }
    private static String where(BluetoothGattCharacteristic c) {
        return c.getService().getUuid()+"/"+c.getUuid()+"/"+c.getInstanceId();
    }
    private static BluetoothGattCharacteristic characteristic(Object[] a) {
        for(Object x:a) if(x instanceof BluetoothGattCharacteristic) return (BluetoothGattCharacteristic)x;
        return null;
    }
    private static BluetoothGattDescriptor descriptor(Object[] a) {
        for(Object x:a) if(x instanceof BluetoothGattDescriptor) return (BluetoothGattDescriptor)x;
        return null;
    }
    private static BluetoothGatt gatt(Object[] a) {
        for(Object x:a) if(x instanceof BluetoothGatt) return (BluetoothGatt)x;
        return null;
    }
    private static byte[] value(Object[] args, byte[] legacy) {
        for(Object a:args) if(a instanceof byte[]) return (byte[])a;
        return legacy;
    }
    private static long networkSampleAt=-1000;
    private static String networkSample="unknown";
    private static synchronized String network() {
        long now=SystemClock.elapsedRealtime();
        if(now-networkSampleAt<1000)return networkSample;
        networkSampleAt=now;networkSample=readNetwork();
        return networkSample;
    }
    @android.annotation.SuppressLint("MissingPermission")
    private static String readNetwork() {
        try {
            Context c=appContext;
            if(c==null)return "unknown";
            if(c.checkSelfPermission(android.Manifest.permission.ACCESS_NETWORK_STATE)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return "unknown_permission";
            ConnectivityManager m=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if(m==null)return "unknown";
            Network n=m.getActiveNetwork();
            if(n==null)return "none";
            NetworkCapabilities k=m.getNetworkCapabilities(n);
            if(k==null)return "unknown";
            return "wifi="+k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                +" cellular="+k.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                +" ethernet="+k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                +" validated="+k.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch(Throwable e){return "unknown";}
    }
    private static String configCaller(){
        return ConfigTrace.caller(Thread.currentThread().getStackTrace());
    }
    @android.annotation.SuppressLint("MissingPermission")
    private static String bondSnapshot(BluetoothGatt g){
        // Only sample the already-connected target device, using existing host permissions.
        // No pairing, scan, connection change, address, name or device identifier.
        try {
            Context c=appContext;
            if(c==null||g==null)return "unknown";
            String permission=Build.VERSION.SDK_INT>=31?"android.permission.BLUETOOTH_CONNECT":"android.permission.BLUETOOTH";
            if(c.checkSelfPermission(permission)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return "unknown_permission";
            BluetoothDevice d=g.getDevice();
            return d==null?"unknown":ConfigTrace.bondLabel(d.getBondState());
        }catch(Throwable ignored){return "unknown";}
    }
    private static String contextState(){return " activity_visible="+(foregroundCount>0)+" network="+network();}
    private static void adapterObserver(Context c) {
        if(!ADAPTER_REGISTERED.compareAndSet(false,true))return;
        try {
            BroadcastReceiver receiver=new BroadcastReceiver(){
                @Override public void onReceive(Context context,Intent intent) {
                    if(!BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction()))return;
                    int state=intent.getIntExtra(BluetoothAdapter.EXTRA_STATE,-1);
                    int prev=intent.getIntExtra(BluetoothAdapter.EXTRA_PREVIOUS_STATE,-1);
                    if(state<10||state>13||prev<10||prev>13)return;
                    if(state==10)CONFIG.clear();
                    emit("ADAPTER_STATE previous="+prev+" state="+state+" "+TRACE.adapter(state)+contextState());
                }
            };
            IntentFilter f=new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            if(Build.VERSION.SDK_INT>=33)c.registerReceiver(receiver,f,Context.RECEIVER_EXPORTED);
            else c.registerReceiver(receiver,f);
            emit("ADAPTER_OBSERVER registered=true");
        } catch(Throwable e){emit("ADAPTER_OBSERVER registered=false");}
    }
    private static void lifecycle(Application a) {
        if(!LIFECYCLE.compareAndSet(false,true))return;
        a.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks(){
            public void onActivityCreated(Activity a, Bundle b){}
            public void onActivityStarted(Activity a){ if(++foregroundCount==1)emit("APP_VISIBLE"+contextState()); }
            public void onActivityResumed(Activity a){}
            public void onActivityPaused(Activity a){}
            public void onActivityStopped(Activity a){ foregroundCount=Math.max(0,foregroundCount-1);if(foregroundCount==0)emit("APP_HIDDEN"+contextState()); }
            public void onActivitySaveInstanceState(Activity a,Bundle b){}
            public void onActivityDestroyed(Activity a){}
        });
    }
    private static synchronized String telemetry(BluetoothGatt g,byte[] v) {
        String result=TelemetryFilter.describe(v);
        if(!result.startsWith("telemetry "))return result;
        String link=id(g);long now=SystemClock.elapsedRealtime();
        if(!LAST_TELEMETRY.containsKey(link)&&LAST_TELEMETRY.size()>=32){LAST_TELEMETRY.clear();FIRST_TELEMETRY.clear();TELEMETRY_COUNT.clear();}
        Long prev=LAST_TELEMETRY.put(link,now);
        Long first=FIRST_TELEMETRY.get(link);
        if(first==null){first=now;FIRST_TELEMETRY.put(link,first);}
        int count=TELEMETRY_COUNT.getOrDefault(link,0)+1;TELEMETRY_COUNT.put(link,count);
        return result+" count="+count+" gap_ms="+(prev==null?"-":now-prev)+" span_ms="+(now-first);
    }
    private static synchronized String finish(BluetoothGatt g) {
        String link=id(g);Long first=FIRST_TELEMETRY.remove(link),last=LAST_TELEMETRY.remove(link);
        Integer n=TELEMETRY_COUNT.remove(link);
        return " telemetry_count="+(n==null?0:n)+" telemetry_span_ms="+(first==null||last==null?0:last-first);
    }
    private static String ints(Object[] a) {
        StringBuilder s=new StringBuilder();
        for(Object x:a) if(x instanceof Integer || x instanceof Boolean) s.append(' ').append(x);
        return s.toString();
    }
    private static String method(XC_MethodHook.MethodHookParam p) {
        return p.method.getName()+"/"+p.args.length;
    }
    private static void init(Context c) {
        if(folder!=null || c==null || !PKG.equals(c.getPackageName()))return;
        appContext=c;
        folder=c.getNoBackupFilesDir();
        emit("START version=0.4.0 wall_ms="+WALL+" elapsed_base_ms="+START+" pid="+Process.myPid()+contextState());
    }
    private static void emit(String line) {
        File dir=folder;
        if(dir==null)return;
        long ms=SystemClock.elapsedRealtime()-START;
        String row="+"+ms+"ms wall_ms="+System.currentTimeMillis()+" "+line+"\n";
        IO.execute(()->{
            try {
                if(exhausted) return;
                if(out==null) {
                    dir.mkdirs();
                    out=new FileOutputStream(new File(dir,"motodash_niu_diag_v04_"+WALL+"_"+Process.myPid()+".log"),false);
                }
                long d=DROPPED.getAndSet(0);
                if(d!=0) rowWrite("DROPPED_QUEUE="+d+"\n");
                rowWrite(row);
            } catch(Throwable t) {exhausted=true;try{if(out!=null)out.close();}catch(IOException ignored){}}
        });
    }
    private static void rowWrite(String row) throws IOException {
        if(exhausted)return;
        byte[] b=row.getBytes(StandardCharsets.UTF_8);
        if(written+b.length>CAP-64) {
            out.write("LIMIT_REACHED capture stopped\n".getBytes(StandardCharsets.UTF_8));
            out.close();out=null;exhausted=true;return;
        }
        out.write(b);written+=b.length;
    }
    private abstract static class SafeHook extends XC_MethodHook {
        @Override protected final void beforeHookedMethod(MethodHookParam p) {
            try { before(p); }catch(Throwable ignored){}
        }
        @Override protected final void afterHookedMethod(MethodHookParam p) {
            try { after(p); }catch(Throwable ignored){}
        }
        protected void before(MethodHookParam p) {}
        protected void after(MethodHookParam p) {}
    }
    private static int hook(Class<?> type,String name,XC_MethodHook h) {
        try {return XposedBridge.hookAllMethods(type,name,h).size();}
        catch(Throwable ignored){return 0;}
    }
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if(!PKG.equals(lp.packageName)||!INSTALLED.compareAndSet(false,true))return;
        hook(Application.class,"attach",new SafeHook(){
            @Override protected void after(MethodHookParam p){init((Context)p.args[0]);lifecycle((Application)p.thisObject);adapterObserver((Context)p.thisObject);}
        });
        hook(BluetoothDevice.class,"connectGatt",new SafeHook(){
            @Override protected void before(MethodHookParam p) {
                for(Object a:p.args) {
                    if(a instanceof Context)init((Context)a);
                    if(a instanceof BluetoothGattCallback) installCallbacks(a.getClass());
                }
                int depth=CONNECT_DEPTH.get();CONNECT_DEPTH.set(depth+1);
                p.setObjectExtra("connect_depth",true);
                if(depth!=0)return;
                long seq=CALL_SEQ.incrementAndGet();p.setObjectExtra("connect_seq",seq);
                emit("CONNECT_CALL "+method(p)+" op="+seq+ints(p.args)+" "+configCaller()+contextState());
            }
            @Override protected void after(MethodHookParam p) {
                if(!Boolean.TRUE.equals(p.getObjectExtra("connect_depth")))return;
                int depth=CONNECT_DEPTH.get()-1;
                if(depth<=0)CONNECT_DEPTH.remove();else CONNECT_DEPTH.set(depth);
                Object seq=p.getObjectExtra("connect_seq");if(seq==null)return;
                Object r=p.getResult();
                emit("CONNECT_RESULT "+method(p)+" op="+seq+" link="+id(r instanceof BluetoothGatt?(BluetoothGatt)r:null)
                    +" threw="+p.hasThrowable());
            }
        });
        installCallbacks(BluetoothGattCallback.class);
        SafeHook call=new SafeHook(){
            @Override protected void before(MethodHookParam p) {
                BluetoothGattCharacteristic c=characteristic(p.args);
                BluetoothGattDescriptor d=descriptor(p.args);
                if(d!=null) c=d.getCharacteristic();
                if(!known(c) || (d!=null&&!CCCD.equals(d.getUuid().toString())))return;
                int depth=OP_DEPTH.get();OP_DEPTH.set(depth+1);p.setObjectExtra("op_depth",true);
                if(depth!=0)return;
                long seq=CALL_SEQ.incrementAndGet();p.setObjectExtra("op_seq",seq);
                String name=p.method.getName();
                String payload=name.equals("writeCharacteristic") ? TelemetryFilter.lengthOnly(value(p.args,c.getValue()))
                    : name.equals("writeDescriptor") ? TelemetryFilter.descriptor(value(p.args,d.getValue())) : "";
                if(name.equals("writeDescriptor")&&target(c))TRACE.cccdRequested(id((BluetoothGatt)p.thisObject),payload);
                String caller=(name.equals("setCharacteristicNotification")||name.equals("writeDescriptor"))?" "+configCaller():"";
                emit("CALL "+method(p)+" op="+seq+" link="+id((BluetoothGatt)p.thisObject)+" "+where(c)
                    +(d==null?"":" desc="+d.getUuid())+ints(p.args)+" "+payload+caller);
            }
            @Override protected void after(MethodHookParam p) {
                if(!Boolean.TRUE.equals(p.getObjectExtra("op_depth")))return;
                int depth=OP_DEPTH.get()-1;
                if(depth<=0)OP_DEPTH.remove();else OP_DEPTH.set(depth);
                Object seq=p.getObjectExtra("op_seq");if(seq==null)return;
                BluetoothGattCharacteristic c=characteristic(p.args);
                BluetoothGattDescriptor d=descriptor(p.args);
                if(d!=null)c=d.getCharacteristic();
                if(!known(c)||(d!=null&&!CCCD.equals(d.getUuid().toString())))return;
                emit("RETURN "+method(p)+" op="+seq+" link="+id((BluetoothGatt)p.thisObject)+" "+where(c)
                    +(d==null?"":" desc="+d.getUuid())+" result="+p.getResult()+" threw="+p.hasThrowable());
                boolean initiated=!p.hasThrowable() && (Boolean.TRUE.equals(p.getResult()) || Integer.valueOf(0).equals(p.getResult()));
                if(!initiated&&p.method.getName().equals("writeDescriptor")&&target(c))TRACE.cccdFailed(id((BluetoothGatt)p.thisObject));
                if(initiated){
                    String name=p.method.getName();String link=id((BluetoothGatt)p.thisObject);
                    long now=SystemClock.elapsedRealtime();
                    if(name.equals("writeCharacteristic"))TRACE.tx(link,now);
                    // CCCD success is measured by the descriptor callback, not this initiation result.
                }
            }
        };
        for(String name:new String[]{"writeCharacteristic","readCharacteristic","writeDescriptor","readDescriptor","setCharacteristicNotification"})
            hook(BluetoothGatt.class,name,call);
        for(String name:new String[]{"connect","discoverServices","disconnect","close","requestMtu","requestConnectionPriority","readRemoteRssi","setPreferredPhy","readPhy"})
            hook(BluetoothGatt.class,name,new SafeHook(){
                @Override protected void before(MethodHookParam p){BluetoothGatt g=(BluetoothGatt)p.thisObject;
                    String name=p.method.getName();boolean closure=name.equals("close");
                    if(closure)CONFIG.end(id(g));
                    String caller=(name.equals("discoverServices")||name.equals("requestMtu")||name.equals("requestConnectionPriority")||name.equals("setPreferredPhy"))?" "+configCaller():"";
                    emit("GATT "+method(p)+" link="+id(g)+ints(p.args)+caller+contextState()+(closure?finish(g)+" "+TRACE.end(id(g),SystemClock.elapsedRealtime()):""));}
                @Override protected void after(MethodHookParam p){
                    Object r=p.getResult();
                    emit("GATT_RESULT "+method(p)+" link="+id((BluetoothGatt)p.thisObject)+" result="+(r instanceof Boolean||r instanceof Integer?r:"-")+" threw="+p.hasThrowable());
                }
            });
        XposedBridge.log("MotoDash NiuDiag loaded (no payloads in LSPosed log), pid="+Process.myPid());
    }
    private static void installCallbacks(Class<?> start) {
        for(Class<?> c=start;c!=null&&BluetoothGattCallback.class.isAssignableFrom(c);c=c.getSuperclass()){
            if(!CB_CLASSES.add(c))continue;
            int n=0;
            SafeHook cb=new SafeHook(){
                @Override protected void before(MethodHookParam p) {
                    BluetoothGatt g=gatt(p.args);
                    String name=p.method.getName();
                    Set<String> active=CALLBACK_ACTIVE.get();
                    if(!active.add(name))return;
                    p.setObjectExtra("cb_active",name);
                    if(name.equals("onConnectionStateChange")) {
                        int state=p.args.length>=3&&p.args[2] instanceof Integer?(Integer)p.args[2]:-1;
                        String link=id(g);long now=SystemClock.elapsedRealtime();
                        if(state==2)TRACE.connected(link,now);
                        if(state==0)CONFIG.end(link);
                        emit("CB "+name+" link="+link+ints(p.args)+contextState()+(state==0?finish(g)+" "+TRACE.end(link,now):""));return;
                    }
                    if(name.equals("onServicesDiscovered")){
                        emit("CB "+name+" link="+id(g)+ints(p.args)+contextState());
                        boolean recognized=false;
                        if(g!=null&&p.args.length>=2&&Integer.valueOf(0).equals(p.args[1]))for(BluetoothGattService s:g.getServices()){
                            String u=s.getUuid().toString();
                            if(S1.equals(u)||S2.equals(u)){
                                if(S1.equals(u))recognized=true;
                                for(BluetoothGattCharacteristic x:s.getCharacteristics())
                                    emit("SERVICE link="+id(g)+" "+where(x)+" properties="+x.getProperties());
                            }
                        }
                        if(recognized){
                            CONFIG.discovered(id(g),SystemClock.elapsedRealtime());
                            emit("CONFIG_DISCOVERED link="+id(g)+" bond="+bondSnapshot(g)+contextState());
                        }
                        return;
                    }
                    if(name.equals("onMtuChanged")||name.equals("onReadRemoteRssi")||name.equals("onPhyUpdate")||name.equals("onPhyRead")){
                        // No RSSI values (proximity information); MTU/PHY metadata only.
                        emit("CB "+name+" link="+id(g)+(name.equals("onReadRemoteRssi")?" status_only":ints(p.args)));return;
                    }
                    BluetoothGattCharacteristic x=characteristic(p.args);
                    BluetoothGattDescriptor d=descriptor(p.args);
                    if(d!=null)x=d.getCharacteristic();
                    if(!known(x)||(d!=null&&!CCCD.equals(d.getUuid().toString())))return;
                    boolean rx=name.equals("onCharacteristicChanged")||name.equals("onCharacteristicRead");
                    String extra="";
                    if(rx){
                        byte[] v=value(p.args,x.getValue());
                        extra=" "+("8ec94e31-f315-4f60-9fb8-838830daea52".equals(x.getUuid().toString())
                            && S1.equals(x.getService().getUuid().toString())
                            && name.equals("onCharacteristicChanged") ? telemetry(g,v):TelemetryFilter.lengthOnly(v));
                    }
                    long now=SystemClock.elapsedRealtime();
                    String link=id(g);String timing="";
                    boolean target=target(x);
                    if(target&&name.equals("onDescriptorWrite")&&d!=null&&p.args.length>=3&&p.args[2] instanceof Integer){
                        String result=TRACE.cccdResult(link,now,(Integer)p.args[2]);
                        CONFIG.subscription(link,now,result);
                        timing=" "+result;
                    }
                    if(target&&name.equals("onCharacteristicChanged")){
                        boolean speed=extra.contains("speed_candidate_kmh=");
                        timing=" "+TRACE.notify(link,now,speed);
                        String milestone=CONFIG.milestone(link,now,extra.startsWith(" telemetry "),speed);
                        if(!milestone.isEmpty())emit("CONFIG_MILESTONE link="+link+" "+milestone+" bond="+bondSnapshot(g)+contextState());
                    }
                    emit("CB "+method(p)+" link="+id(g)+" "+where(x)+(d==null?"":" desc="+d.getUuid())
                        +ints(p.args)+extra+timing+(rx?contextState():""));
                }
                @Override protected void after(MethodHookParam p){
                    Object key=p.getObjectExtra("cb_active");
                    if(key instanceof String){
                        Set<String> active=CALLBACK_ACTIVE.get();active.remove(key);
                        if(active.isEmpty())CALLBACK_ACTIVE.remove();
                    }
                }
            };
            for(String name:new String[]{"onConnectionStateChange","onServicesDiscovered","onCharacteristicChanged",
                "onCharacteristicRead","onCharacteristicWrite","onDescriptorWrite","onDescriptorRead","onMtuChanged","onPhyUpdate","onPhyRead","onReadRemoteRssi"})
                n+=hook(c,name,cb);
            emit("CALLBACK_HOOK count="+n);
        }
    }
}
