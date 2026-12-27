package com.sockc.motodash.bleprobe;

import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.os.*;
import java.util.UUID;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;

@SuppressLint("MissingPermission")
public final class SmartService extends Service {
    static final String START="START", STOP="STOP", ARM="ARM", CANCEL="CANCEL", NIU="com.niu.cloud";
    private static final UUID S=UUID.fromString("8ec94e30-f315-4f60-9fb8-838830daea52"), C=UUID.fromString("8ec94e31-f315-4f60-9fb8-838830daea52"), D=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static SmartService instance;
    static String snapshot(){if(instance!=null&&active)instance.publish();return report;}
    static volatile String report="尚未开始", status="已停止";
    static volatile boolean active=false, ready=false;
    static volatile long lastSpeed=-1;
    static volatile int latest=-1;
    private final Handler h=new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> events=new ArrayDeque<>();
    private BluetoothAdapter adapter;
    private BluetoothDevice device;
    private BluetoothGatt link;
    private BluetoothGattCharacteristic target;
    private SmartPolicy policy=new SmartPolicy();
    private ProbeStats stats=new ProbeStats();
    private long start, end, linkStart=-1, longest, initAt=-1, officialActiveMs;
    private int phase, connects, losses, officialLaunches, stops, token;
    private boolean rootBusy, destroyed, ending;
    private final Runnable reconnect=()->connect();
    private final Runnable expire=()->{if(policy.expire(SystemClock.elapsedRealtime()))event("官方初始化超时；未停止官方 App");};
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){
        super.onCreate();instance=this;
        BluetoothManager bm=getSystemService(BluetoothManager.class);adapter=bm==null?null:bm.getAdapter();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("smart_ble","原车蓝牙监听",NotificationManager.IMPORTANCE_LOW));
        IntentFilter filter=new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(btState,filter,Context.RECEIVER_EXPORTED);else registerReceiver(btState,filter);
    }
    private final BroadcastReceiver btState=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(BluetoothAdapter.ACTION_STATE_CHANGED.equals(i.getAction())&&active&&!bluetoothOn())finish("蓝牙关闭；已休眠，需重新开始");
        }
    };
    private boolean bluetoothOn(){try{return adapter!=null&&adapter.isEnabled();}catch(RuntimeException e){return false;}}
    @Override public int onStartCommand(Intent i,int flags,int id){
        if(i==null)return START_NOT_STICKY;
        String action=i.getAction();
        if(START.equals(action)){
            if(active)return START_NOT_STICKY;
            startForeground(61,notification("连接原车中"));
            start=SystemClock.elapsedRealtime();end=0;longest=0;linkStart=-1;initAt=-1;officialActiveMs=0;phase=0;connects=losses=officialLaunches=stops=0;ending=false;
            active=true;ready=false;latest=-1;lastSpeed=-1;stats=new ProbeStats();policy=new SmartPolicy();events.clear();
            try{
                if(!bluetoothOn())throw new IllegalStateException();
                device=adapter.getRemoteDevice(i.getStringExtra("address"));
                if(device.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IllegalStateException();
                event("用户启动 · 已配对 · 无GPS");connect();
            }catch(RuntimeException e){finish("蓝牙不可用或设备未配对");}
        }else if(STOP.equals(action)){finish("用户停止");}
        else if(ARM.equals(action)&&active&&ready&&!rootBusy){
            officialLaunches++;initAt=SystemClock.elapsedRealtime();
            if(i.getBooleanExtra("autoStop",false)){
                policy.arm(initAt);h.removeCallbacks(expire);h.postDelayed(expire,SmartPolicy.INIT_WAIT_MS);
                event("用户授权启动官方；收到3帧有效速度后请求Root停止");
            }else event("用户启动官方；手动停止模式");
        }else if(CANCEL.equals(action)){policy.cancel();h.removeCallbacks(expire);event("取消官方自动停止");}
        return START_NOT_STICKY;
    }
    private Notification notification(String title){
        int f=PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,ProbeActivity.class),f);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,SmartService.class).setAction(STOP),f);
        return new Notification.Builder(this,"smart_ble").setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("MotoDash Smart BLE").setContentText(title).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).addAction(new Notification.Action.Builder(null,"停止",stop).build()).build();
    }
    private void updateStatus(String s){status=s;if(active)getSystemService(NotificationManager.class).notify(61,notification(s));event(s);}
    private void event(String s){
        if(events.size()>=100)events.removeFirst();
        events.add("+"+(SystemClock.elapsedRealtime()-start)+"ms "+s);publish();
    }
    private void publish(){
        long now=active?SystemClock.elapsedRealtime():end;
        long continuous=linkStart<0?0:Math.max(0,now-linkStart);
        StringBuilder b=new StringBuilder("MotoDash Smart BLE V0.1 | ").append(active?"running":"stopped").append("\n").append(status)
            .append("\nelapsedMs=").append(Math.max(0,now-start)).append(" connects=").append(connects).append(" losses=").append(losses)
            .append(" longestConnectedMs=").append(Math.max(longest,continuous)).append(" officialLaunchRequests=").append(officialLaunches).append(" rootStopCommandOk=").append(stops).append(" officialLaunchToStopMs=").append(officialActiveMs)
            .append("\n").append(stats.report()).append("\n");
        for(String e:events)b.append(e).append('\n');report=b.toString();
    }
    private void connect(){
        if(!active)return;
        if(!bluetoothOn()){finish("蓝牙关闭；已休眠");return;}
        phase=1;connects++;updateStatus("连接原车中");
        try{link=device.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);if(link==null){lost("连接未启动");return;}deadline(link,1);}
        catch(RuntimeException e){lost("连接异常");}
    }
    private boolean live(BluetoothGatt g){return active&&g==link;}
    private void deadline(BluetoothGatt g,int p){h.postDelayed(()->{if(live(g)&&phase==p)lost("GATT 超时 phase="+p);},10000);}
    private void close(){
        ready=false;latest=-1;lastSpeed=-1;phase=0;
        if(linkStart>=0){longest=Math.max(longest,SystemClock.elapsedRealtime()-linkStart);linkStart=-1;}
        BluetoothGatt old=link;link=null;target=null;
        if(old!=null){try{old.disconnect();}catch(RuntimeException ignored){}try{old.close();}catch(RuntimeException ignored){}}
    }
    private void lost(String reason){
        if(!active)return;
        losses++;close();policy.cancel();h.removeCallbacks(expire);
        long delay=policy.nextRetry();
        if(!bluetoothOn()||delay<0){finish("重连预算用尽或蓝牙关闭："+reason);return;}
        updateStatus(reason+"；"+delay/1000+"秒后标准重连");h.removeCallbacks(reconnect);h.postDelayed(reconnect,delay);
    }
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int code,int state){h.post(()->{
            if(!live(g))return;
            if(code!=0||state==BluetoothProfile.STATE_DISCONNECTED){lost("链路断开 status="+code);return;}
            if(state==BluetoothProfile.STATE_CONNECTED&&phase==1){
                linkStart=SystemClock.elapsedRealtime();phase=2;
                try{if(g.discoverServices())deadline(g,2);else lost("服务发现未启动");}catch(RuntimeException e){lost("服务发现异常");}
            }
        });}
        @Override public void onServicesDiscovered(BluetoothGatt g,int code){h.post(()->{
            if(!live(g)||phase!=2)return;
            try{
                BluetoothGattService svc=g.getService(S);target=svc==null?null:svc.getCharacteristic(C);
                if(code!=0||target==null||(target.getProperties()&BluetoothGattCharacteristic.PROPERTY_NOTIFY)==0){lost("通知特征不可用");return;}
                BluetoothGattDescriptor d=target.getDescriptor(D);
                if(d==null||!g.setCharacteristicNotification(target,true)){lost("本地通知失败");return;}
                phase=3;boolean ok;
                if(Build.VERSION.SDK_INT>=33)ok=g.writeDescriptor(d,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)==BluetoothStatusCodes.SUCCESS;
                else{d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);ok=g.writeDescriptor(d);}
                if(ok)deadline(g,3);else lost("CCCD 未启动");
            }catch(RuntimeException e){lost("订阅异常");}
        });}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int code){h.post(()->{
            if(!live(g)||phase!=3||d.getCharacteristic()!=target||!D.equals(d.getUuid()))return;
            if(code!=0){lost("CCCD status="+code);return;}
            phase=4;ready=true;long at=stats.valid;updateStatus("已订阅 · 等待原车数据");
            h.postDelayed(()->{if(live(g)&&stats.valid==at)updateStatus("已订阅 · 暂无速度帧；静默不重连，可停车初始化官方");},20000);
        });}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] v){capture(g,c,v);}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){if(Build.VERSION.SDK_INT<33)capture(g,c,c.getValue());}
    };
    private void capture(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] v){
        if(!C.equals(c.getUuid())||!S.equals(c.getService().getUuid()))return;
        byte[] copy=v==null?null:v.clone();long when=SystemClock.elapsedRealtime();
        h.post(()->{
            if(!live(g)||phase!=4)return;
            long old=stats.valid;stats.receive(copy,when-start);
            if(stats.valid>old){
                boolean wasFresh=SmartPolicy.fresh(when,lastSpeed);lastSpeed=when;latest=(copy[8]&255)-0x33;
                if(!wasFresh)updateStatus("收到原车速度帧 · 静默不会重连");
                if(policy.onFrame(when)){h.removeCallbacks(expire);stopOfficial();}
            }
            publish();
        });
    }
    private void stopOfficial(){
        if(rootBusy||!active)return;
        rootBusy=true;final int run=token;final long launched=initAt;event("请求Root停止官方 App（用户本次授权）");
        new Thread(()->{
            boolean ok=false;java.lang.Process process=null;
            try{process=new ProcessBuilder("su","-c","am force-stop --user 0 "+NIU).redirectErrorStream(true).start();
                ok=process.waitFor(10,TimeUnit.SECONDS)&&process.exitValue()==0;}
            catch(Exception ignored){}finally{if(process!=null)process.destroy();}
            final boolean result=ok;
            h.post(()->{rootBusy=false;if(!active||token!=run||destroyed)return;
                if(result){stops++;officialActiveMs+=Math.max(0,SystemClock.elapsedRealtime()-launched);event("Root 停止命令成功；不主动断开原车");}
                else event("Root 停止失败或超时；请手动停止官方");
            });
        },"official-stop").start();
    }
    private void finish(String reason){
        if(ending)return;ending=true;
        policy.cancel();h.removeCallbacksAndMessages(null);close();end=SystemClock.elapsedRealtime();active=false;token++;
        status=reason;event(reason);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        destroyed=true;if(instance==this)instance=null;if(active)finish("服务结束");h.removeCallbacksAndMessages(null);try{unregisterReceiver(btState);}catch(RuntimeException ignored){}super.onDestroy();
    }
}
