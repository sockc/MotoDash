package com.sockc.motodash.capture;
import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
public final class Bootstrap implements IXposedHookLoadPackage {
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp){
        if(!"com.tencent.mm".equals(lp.packageName))return;
        if(lp.processName==null || !(lp.processName.equals(lp.packageName)||lp.processName.startsWith(lp.packageName+":")))return;
        mark("BOOT v0.1.2 process="+lp.processName+" pid="+android.os.Process.myPid());
        try{new CaptureHook().handleLoadPackage(lp);}
        catch(Throwable e){mark("ERROR install=bootstrap:"+e.getClass().getName());}
    }
    private void mark(String msg){
        Log.i("MotoDashBleCapture",msg);
        try{XposedBridge.log("MotoDashBleCapture ts="+System.currentTimeMillis()+" "+msg);}catch(Throwable ignored){}
    }
}
