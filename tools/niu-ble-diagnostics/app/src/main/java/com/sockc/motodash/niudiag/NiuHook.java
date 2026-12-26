package com.sockc.motodash.niudiag;

import android.app.Application;
import android.bluetooth.*;
import android.content.Context;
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
    private static String bytes(Object[] args, byte[] legacy) {
        byte[] v=legacy;
        for(Object a:args) if(a instanceof byte[]) {v=(byte[])a;break;}
        if(v==null) return "len=? hex=-";
        int n=Math.min(v.length,256);
        char[] hex="0123456789abcdef".toCharArray();
        StringBuilder b=new StringBuilder(n*2+30);
        b.append("len=").append(v.length).append(" hex=");
        for(int i=0;i<n;i++) {int x=v[i]&255;b.append(hex[x>>>4]).append(hex[x&15]);}
        if(n<v.length) b.append(" TRUNCATED");
        return b.toString();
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
        folder=c.getNoBackupFilesDir();
        emit("START version=0.1.0 wall_ms="+WALL+" pid="+Process.myPid());
    }
    private static void emit(String line) {
        File dir=folder;
        if(dir==null)return;
        long ms=SystemClock.elapsedRealtime()-START;
        String row="+"+ms+"ms "+line+"\n";
        IO.execute(()->{
            try {
                if(exhausted) return;
                if(out==null) {
                    dir.mkdirs();
                    out=new FileOutputStream(new File(dir,"motodash_niu_diag_"+WALL+"_"+Process.myPid()+".log"),false);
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
            @Override protected void after(MethodHookParam p){init((Context)p.args[0]);}
        });
        hook(BluetoothDevice.class,"connectGatt",new SafeHook(){
            @Override protected void before(MethodHookParam p) {
                for(Object a:p.args) {
                    if(a instanceof Context)init((Context)a);
                    if(a instanceof BluetoothGattCallback) installCallbacks(a.getClass());
                }
                emit("CONNECT_CALL "+method(p));
            }
            @Override protected void after(MethodHookParam p) {
                Object r=p.getResult();
                emit("CONNECT_RESULT "+method(p)+" link="+id(r instanceof BluetoothGatt?(BluetoothGatt)r:null)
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
                String name=p.method.getName();
                String payload=name.equals("writeCharacteristic") ? bytes(p.args,c.getValue())
                    : name.equals("writeDescriptor") ? bytes(p.args,d.getValue()) : "";
                emit("CALL "+method(p)+" link="+id((BluetoothGatt)p.thisObject)+" "+where(c)
                    +(d==null?"":" desc="+d.getUuid())+ints(p.args)+" "+payload);
            }
            @Override protected void after(MethodHookParam p) {
                BluetoothGattCharacteristic c=characteristic(p.args);
                BluetoothGattDescriptor d=descriptor(p.args);
                if(d!=null)c=d.getCharacteristic();
                if(!known(c)||(d!=null&&!CCCD.equals(d.getUuid().toString())))return;
                emit("RETURN "+method(p)+" link="+id((BluetoothGatt)p.thisObject)+" "+where(c)
                    +(d==null?"":" desc="+d.getUuid())+" result="+p.getResult()+" threw="+p.hasThrowable());
            }
        };
        for(String name:new String[]{"writeCharacteristic","readCharacteristic","writeDescriptor","readDescriptor","setCharacteristicNotification"})
            hook(BluetoothGatt.class,name,call);
        for(String name:new String[]{"discoverServices","disconnect","close","requestMtu"})
            hook(BluetoothGatt.class,name,new SafeHook(){
                @Override protected void before(MethodHookParam p){emit("GATT "+method(p)+" link="+id((BluetoothGatt)p.thisObject)+ints(p.args));}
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
                    if(name.equals("onConnectionStateChange")) {
                        emit("CB "+name+" link="+id(g)+ints(p.args));return;
                    }
                    if(name.equals("onServicesDiscovered")){
                        emit("CB "+name+" link="+id(g)+ints(p.args));
                        if(g!=null)for(BluetoothGattService s:g.getServices()){
                            String u=s.getUuid().toString();
                            if(S1.equals(u)||S2.equals(u))for(BluetoothGattCharacteristic x:s.getCharacteristics())
                                emit("SERVICE link="+id(g)+" "+where(x)+" properties="+x.getProperties());
                        }
                        return;
                    }
                    BluetoothGattCharacteristic x=characteristic(p.args);
                    BluetoothGattDescriptor d=descriptor(p.args);
                    if(d!=null)x=d.getCharacteristic();
                    if(!known(x)||(d!=null&&!CCCD.equals(d.getUuid().toString())))return;
                    boolean rx=name.equals("onCharacteristicChanged")||name.equals("onCharacteristicRead");
                    emit("CB "+method(p)+" link="+id(g)+" "+where(x)+(d==null?"":" desc="+d.getUuid())
                        +ints(p.args)+(rx?" "+bytes(p.args,x.getValue()):""));
                }
            };
            for(String name:new String[]{"onConnectionStateChange","onServicesDiscovered","onCharacteristicChanged",
                "onCharacteristicRead","onCharacteristicWrite","onDescriptorWrite","onDescriptorRead"})
                n+=hook(c,name,cb);
            emit("CALLBACK_HOOK count="+n);
        }
    }
}
