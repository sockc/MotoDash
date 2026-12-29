package com.sockc.motodash.presence;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
public final class ProbeService extends Service {
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String running="";
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int id){
        String request=i==null?null:i.getStringExtra("request");
        VisitGate g=Lab.gate(this);
        boolean valid=i!=null&&Lab.p(this).getBoolean("enabled",false)&&Lab.gen(this).equals(i.getStringExtra("gen"))&&g.state==VisitGate.State.REQUESTED&&g.matches(request);
        if(!running.isEmpty()){Lab.log(this,"FGS_DUPLICATE_COMMAND ignored");return START_NOT_STICKY;}
        try{
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("test","靠近启动测试",NotificationManager.IMPORTANCE_LOW));
            Notification n=new Notification.Builder(this,"test").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Smart Presence 靠近测试").setContentText("仅验证后台服务启动，8秒后结束").build();
            startForeground(41,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            if(!valid||!g.started(request)||!Lab.save(this,g)){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return START_NOT_STICKY;}
            running=request;
            Lab.log(this,"FGS_STARTED attempt="+g.requests+" (no GATT / no official app)");
            handler.postDelayed(()->{
                VisitGate end=Lab.gate(this);
                if(end.completed(request)){Lab.save(this,end);Lab.log(this,"FGS_COMPLETED");}
                stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
            },8000);
        }catch(Exception e){
            if(valid&&g.state==VisitGate.State.REQUESTED){g.state=VisitGate.State.UNCERTAIN;Lab.save(this,g);}
            Lab.log(this,"FGS_FAILED "+e.getClass().getSimpleName());stopSelf();
        }
        return START_NOT_STICKY;
    }
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);super.onDestroy();}
}
