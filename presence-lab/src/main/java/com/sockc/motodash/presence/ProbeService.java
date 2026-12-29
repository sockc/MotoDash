package com.sockc.motodash.presence;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
public final class ProbeService extends Service {
    private final Handler handler=new Handler(Looper.getMainLooper());
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int id){
        try{
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("test","靠近启动测试",NotificationManager.IMPORTANCE_LOW));
            Notification n=new Notification.Builder(this,"test").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Smart Presence 靠近测试").setContentText("仅验证后台服务启动，8秒后结束").build();
            startForeground(41,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            if(i==null||!Lab.p(this).getBoolean("enabled",false)||!Lab.gen(this).equals(i.getStringExtra("gen"))){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY;}
            Lab.log(this,"FGS_STARTED (no GATT / no official app)");
            handler.removeCallbacksAndMessages(null);
            handler.postDelayed(()->{Lab.log(this,"FGS_COMPLETED");stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();},8000);
        }catch(Exception e){Lab.log(this,"FGS_FAILED "+e.getClass().getSimpleName());stopSelf();}
        return START_NOT_STICKY;
    }
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);super.onDestroy();}
}
