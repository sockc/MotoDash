package com.sockc.motodash.capture;
import android.bluetooth.*;
import android.os.SystemClock;
import android.util.Log;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

public final class CaptureHook implements IXposedHookLoadPackage {
    private XSharedPreferences prefs;
    private final Set<Method> hooks=new HashSet<>();
    private final ThreadLocal<Integer> txDepth=ThreadLocal.withInitial(()->0);
    private final ThreadLocal<Integer> rxDepth=ThreadLocal.withInitial(()->0);
    private long refreshed=-1000L, start, stop;
    private String mac="";
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if(!Policy.WECHAT.equals(lp.packageName) ||
           !(Policy.WECHAT.equals(lp.processName)||lp.processName.startsWith(Policy.WECHAT+":")))return;
        try {
            prefs=new XSharedPreferences(Policy.PACKAGE,Policy.PREF);
            XposedBridge.hookAllMethods(BluetoothGatt.class,"writeCharacteristic",new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p){
                    int depth=txDepth.get();txDepth.set(depth+1);
                    if(depth!=0)return;
                    try{
                        if(p.args.length<1 || !(p.args[0] instanceof BluetoothGattCharacteristic))return;
                        BluetoothGattCharacteristic c=(BluetoothGattCharacteristic)p.args[0];
                        if(!match((BluetoothGatt)p.thisObject,c,true))return;
                        byte[] bytes=p.args.length>=3&&p.args[1] instanceof byte[]?(byte[])p.args[1]:c.getValue();
                        if(bytes==null)return;
                        int type=p.args.length>=3&&p.args[2] instanceof Integer?(Integer)p.args[2]:c.getWriteType();
                        p.setObjectExtra("capture.tx","TX type="+type+" len="+bytes.length+" data="+Policy.hex(bytes));
                    }catch(Throwable ignored){}
                }
                @Override protected void afterHookedMethod(MethodHookParam p){
                    try{
                        Object line=p.getObjectExtra("capture.tx");
                        if(line!=null && active(((BluetoothGatt)p.thisObject).getDevice().getAddress()))
                            emit(line+" result="+(p.hasThrowable()?"exception":String.valueOf(p.getResult())));
                    }catch(Throwable ignored){}
                    finally{txDepth.set(Math.max(0,txDepth.get()-1));}
                }
            });
            XposedBridge.hookAllMethods(BluetoothDevice.class,"connectGatt",new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam p){
                    try{
                        BluetoothDevice device=(BluetoothDevice)p.thisObject;
                        if(!active(device.getAddress()))return;
                        for(Object a:p.args)if(a instanceof BluetoothGattCallback)installCallbacks(a.getClass());
                    }catch(Throwable ignored){}
                }
            });
            Log.i(Policy.TAG,"Hook installed; capture only if target + time window configured");
        }catch(Throwable e){Log.w(Policy.TAG,"Install failed: "+e.getClass().getSimpleName());}
    }
    private synchronized boolean active(String addr){
        long elapsed=SystemClock.elapsedRealtime();
        if(elapsed-refreshed>=1000L){
            refreshed=elapsed;
            try {prefs.reload();mac=Policy.normalize(prefs.getString("mac",""));start=prefs.getLong("start",0L);stop=prefs.getLong("stop",0L);}
            catch(Throwable ignored){mac="";start=stop=0;}
        }
        return Policy.allowed(mac,start,stop,System.currentTimeMillis(),addr);
    }
    private boolean match(BluetoothGatt g,BluetoothGattCharacteristic c,boolean tx){
        if(g==null||c==null||c.getService()==null)return false;
        if(!Policy.channel(c.getService().getUuid().toString(),c.getUuid().toString(),tx))return false;
        return active(g.getDevice().getAddress());
    }
    private synchronized void installCallbacks(Class<?> cls){
        for(Class<?> k=cls;k!=null&&BluetoothGattCallback.class.isAssignableFrom(k);k=k.getSuperclass()){
            for(Method m:k.getDeclaredMethods()){
                Class<?>[] a=m.getParameterTypes();
                if(!m.getName().equals("onCharacteristicChanged")||(a.length!=2&&a.length!=3)
                   ||a[0]!=BluetoothGatt.class||a[1]!=BluetoothGattCharacteristic.class||(a.length==3&&a[2]!=byte[].class))continue;
                if(hooks.contains(m))continue;
                try{
                    XposedBridge.hookMethod(m,new XC_MethodHook(){
                        @Override protected void beforeHookedMethod(MethodHookParam p){
                            int depth=rxDepth.get();rxDepth.set(depth+1);
                            if(depth!=0)return;
                            try{
                                BluetoothGatt g=(BluetoothGatt)p.args[0]; BluetoothGattCharacteristic c=(BluetoothGattCharacteristic)p.args[1];
                                if(!match(g,c,false))return;
                                byte[] value=p.args.length==3?(byte[])p.args[2]:c.getValue();
                                if(value!=null)emit("RX len="+value.length+" data="+Policy.hex(value));
                            }catch(Throwable ignored){}
                        }
                        @Override protected void afterHookedMethod(MethodHookParam p){rxDepth.set(Math.max(0,rxDepth.get()-1));}
                    });
                    hooks.add(m);
                }catch(Throwable ignored){}
            }
        }
        if(!hooks.isEmpty())Log.i(Policy.TAG,"Target callback hooks ready");
    }
    private void emit(String line){Log.i(Policy.TAG,"elapsed="+SystemClock.elapsedRealtime()+" "+line);}
}
