package com.sockc.motodash.bleprobe;

import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.os.*;
import java.util.UUID;
import java.util.ArrayDeque;


@SuppressLint("MissingPermission")
public final class SmartService extends Service {
    static final String START="START", STOP="STOP", RETRY="RETRY", CANCEL="CANCEL", VERIFY="VERIFY", NIU="com.niu.cloud";
    private static final UUID S=UUID.fromString("8ec94e30-f315-4f60-9fb8-838830daea52"), C=UUID.fromString("8ec94e31-f315-4f60-9fb8-838830daea52"), D=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static SmartService instance;
    static String snapshot(){if(instance!=null&&active)instance.publish();return report;}
    static volatile String report="尚未开始", status="已停止", rootInfo="尚未检测";
    static volatile boolean rootGranted=false;
    static String saved(Context c){return c.getSharedPreferences("diag",MODE_PRIVATE).getString("latest","尚无历史报告");}
    static void restore(Context c){if(!active&&report.equals("尚未开始")){String old=saved(c);if(!old.equals("尚无历史报告"))report="上次保存快照（非当前运行）\n"+old;}}
    static boolean ownerUser(){return android.os.Process.myUid()/100000==0;}
    static volatile boolean active=false, ready=false, waiting=false, initSuggested=false, linkHasSpeed=false, sessionHadSpeed=false;
    static boolean canRetry(){return instance!=null&&waiting&&instance.bluetoothOn();}
    static long cooldown(){return instance==null?0:instance.policy.launchRemaining(SystemClock.elapsedRealtime());}
    static boolean beginOfficial(boolean autoStop){
        return instance!=null&&instance.armOfficial(autoStop);
    }
    static void launchFailed(){if(instance!=null&&active){instance.stopEpoch++;instance.policy.cancel();instance.h.removeCallbacks(instance.expire);instance.event("正常启动入口请求失败；保留退避");}}
    private boolean autoResume, waitingForBluetooth, autoAttemptedOnLink, autoArmed;
    private volatile boolean unattended;
    private volatile int autoEpoch, stopEpoch;
    private long autoArmedAt=-1;
    private int lockedWakePauses,unlockedCancels,stopGuardDeferrals;
    private BluetoothGatt verifiedLink;
    private long postRx,postSpeed,postOther;
    private String stopReason="—";
    private boolean postConfirmed;
    private void resetVerification(){verifiedAt=-1;lastVerifiedFrame=-1;verifiedLink=null;postRx=postSpeed=postOther=0;postConfirmed=false;}
    private int autoStarted, autoSkipped, autoStopVerified;
    private final Runnable autoInit=()->tryAutoInit();
    private final Runnable slowReconnect=this::slowRecover;
    private void slowRecover(){
        if(!autoSession()||!waiting||waitingForBluetooth||!bluetoothOn())return;
        policy.resetRetry();waiting=false;reconnecting=true;event("低频恢复 · 标准BLE");connect();
    }
    private final Runnable autoEnd=()->endAuto("无人值守授权到期，保留被动监听");
    private boolean autoSession(){return active&&unattended&&SmartPolicy.sessionEligible(SystemClock.elapsedRealtime()-start);}
    private static final class ScreenState {
        final boolean interactive, deviceLocked, keyguardLocked, secure;
        ScreenState(boolean i,boolean d,boolean k,boolean s){interactive=i;deviceLocked=d;keyguardLocked=k;secure=s;}
        boolean eligible(){return SmartPolicy.lockEligible(interactive,deviceLocked,keyguardLocked);}
        SmartPolicy.ScreenStop stopAction(){return SmartPolicy.screenStop(interactive,deviceLocked,keyguardLocked);}
        String detail(){return "interactive="+interactive+" deviceLocked="+deviceLocked+" keyguardLocked="+keyguardLocked+" secure="+secure;}
    }
    private ScreenState screenState(){
        KeyguardManager km=getSystemService(KeyguardManager.class);
        PowerManager pm=getSystemService(PowerManager.class);
        return new ScreenState(pm==null||pm.isInteractive(),km!=null&&km.isDeviceLocked(),km!=null&&km.isKeyguardLocked(),km!=null&&km.isDeviceSecure());
    }
    private boolean lockedScreen(){return screenState().eligible();}
    private int reviewCount, totalReviews, screenOffs, screenOns, wakeWindows;
    private long reviewDueElapsed=-1, reviewDueUptime=-1;
    private String reviewReason="—", lastReview="—";
    private PowerManager.WakeLock coldWake;
    private void acquireColdWake(){
        if(!autoSession()||wakeWindows>=SmartPolicy.MAX_WAKE_WINDOWS)return;
        PowerManager pm=getSystemService(PowerManager.class);
        if(pm==null)return;
        try{
            coldWake=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoDash:ColdInit");
            coldWake.setReferenceCounted(false);
            coldWake.acquire(SmartPolicy.COLD_WAKE_MS);wakeWindows++;
            event("冷启动CPU限时保活 "+SmartPolicy.COLD_WAKE_MS+"ms（不亮屏）");
        }catch(RuntimeException e){coldWake=null;event("限时CPU保活不可用 "+e.getClass().getSimpleName());}
    }
    private void releaseColdWake(){
        if(coldWake!=null){try{if(coldWake.isHeld())coldWake.release();}catch(RuntimeException ignored){}coldWake=null;}
    }
    private void cancelReview(){
        h.removeCallbacks(autoInit);reviewDueElapsed=reviewDueUptime=-1;releaseColdWake();
    }
    private void scheduleReview(String reason,long delay){
        if(!autoSession()||!ready||!initSuggested||linkHasSpeed||autoAttemptedOnLink||reviewCount>=SmartPolicy.MAX_REVIEWS)return;
        long now=SystemClock.elapsedRealtime();
        if(reviewDueElapsed>=0&&reviewDueElapsed<=now+delay)return;
        h.removeCallbacks(autoInit);reviewReason=reason;reviewDueElapsed=now+delay;reviewDueUptime=SystemClock.uptimeMillis()+delay;
        h.postDelayed(autoInit,delay);
    }
    private void endAuto(String reason){
        unattended=false;autoEpoch++;cancelReview();h.removeCallbacks(slowReconnect);h.removeCallbacks(autoEnd);
        if(autoArmed){autoArmed=false;policy.cancel();h.removeCallbacks(expire);}
        event(reason);
    }
    private void tryAutoInit(){
        if(!autoSession()||!ready||!initSuggested||linkHasSpeed||autoAttemptedOnLink||reviewCount>=SmartPolicy.MAX_REVIEWS){cancelReview();return;}
        long now=SystemClock.elapsedRealtime();
        long elapsedLate=reviewDueElapsed<0?0:Math.max(0,now-reviewDueElapsed);
        long uptimeLate=reviewDueUptime<0?0:Math.max(0,SystemClock.uptimeMillis()-reviewDueUptime);
        String trigger=reviewReason;reviewDueElapsed=reviewDueUptime=-1;
        reviewCount++;totalReviews++;
        ScreenState screen=screenState();
        String reason;
        long remaining=policy.launchRemaining(now);
        if(!policy.autoAvailable())reason="次数预算用尽";
        else if(!screen.eligible())reason=screen.interactive?"屏幕交互中":"熄屏但系统未报告锁定";
        else if(!rootGranted||!ownerUser())reason="Root或主用户条件不满足";
        else if(rootBusy||policy.armed)reason="已有官方操作";
        else if(remaining>0)reason="初始化退避 "+remaining+"ms";
        else reason="允许启动前核验";
        lastReview=reason;
        event("锁屏复核 "+reviewCount+"/"+SmartPolicy.MAX_REVIEWS+" trigger="+trigger+" elapsedLateMs="+elapsedLate+" uptimeLateMs="+uptimeLate+" "+screen.detail()+" result="+reason);
        if(!policy.autoAvailable()){autoAttemptedOnLink=true;cancelReview();return;}
        if(!screen.eligible()||!rootGranted||!ownerUser()||rootBusy||policy.armed||remaining>0){
            long next=SmartPolicy.reviewDelay(reviewCount);
            if(next>=0)scheduleReview("定时复核",Math.max(next,remaining));
            else{cancelReview();event("本链路锁屏复核已结束；等待手动操作或真实断链");}
            return;
        }
        if(!policy.reserveAutoLaunch(now)){cancelReview();return;}
        h.removeCallbacks(autoInit);
        autoAttemptedOnLink=true;rootBusy=true;final int epoch=autoEpoch;final int run=token;final BluetoothGatt g=link;
        event("锁屏初始化检查：先核验官方停止");
        new Thread(()->{
            RootOps ops=new RootOps(getCacheDir());
            OfficialLaunch entry=OfficialLaunch.resolve(this);
            RootOps.State before=entry.valid()?ops.verify():new RootOps.State(false,"入口未核验，跳过Root检查");
            RootOps.Result r=null;
            ScreenState preLaunch=screenState();
            long requested=SystemClock.elapsedRealtime();
            if(entry.valid()&&before.verified&&autoSession()&&token==run&&autoEpoch==epoch&&link==g&&lockedScreen()&&!linkHasSpeed){
                r=ops.startOfficial(entry.component,entry.category);
            }
            // A failed command does not prove the official process stayed stopped.
            final RootOps.State afterFailure=r!=null&&!r.launched()?ops.verify():null;
            final RootOps.Result result=r;final long requestTime=requested;
            new Handler(Looper.getMainLooper()).post(()->{
                rootBusy=false;
                if(!active||destroyed||token!=run)return;
                event("系统启动入口 "+entry.detail);
                event("初始化前核验 "+before.diagnostic+" "+preLaunch.detail());
                if(result==null){if(link==g)releaseColdWake();autoSkipped++;event("未启动官方：状态不满足或授权已取消");return;}
                officialLaunches++;event("锁屏显式启动结果 "+result.launchDiagnostic()+" locked="+lockedScreen());
                if(!result.launched()){if(link==g)releaseColdWake();event("启动未确认，保留官方状态；本链路不再尝试");if(afterFailure!=null)event("启动失败后状态 "+afterFailure.diagnostic);return;}
                autoStarted++;initAt=requestTime;resetVerification();
                if(!autoSession()||autoEpoch!=epoch||link!=g||!lockedScreen()){if(link==g)releaseColdWake();event("锁屏或链路条件已变化，不自动停止官方");return;}
                autoArmed=true;autoArmedAt=SystemClock.elapsedRealtime();policy.arm(autoArmedAt);h.removeCallbacks(expire);h.postDelayed(expire,SmartPolicy.INIT_WAIT_MS);
                event("锁屏启动已确认，等待停止证据 · "+policy.mode()+" · 最多5分钟");
            });
        },"official-locked-start").start();
    }
    static volatile long lastSpeed=-1;
    static volatile int latest=-1;
    private final Handler h=new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> events=new ArrayDeque<>();
    private BluetoothAdapter adapter;
    private BluetoothDevice device;
    private volatile BluetoothGatt link;
    private BluetoothGattCharacteristic target;
    private SmartPolicy policy=new SmartPolicy();
    private ProbeStats stats=new ProbeStats();
    private volatile long start;
    private long end, linkStart=-1, longest, initAt=-1, officialActiveMs;
    private volatile int token;
    private int phase, connects, losses, officialLaunches, stops, stopVerified, btResumes, retryExhausted, initTimeouts;
    private long verifiedAt=-1, lastSave, lastPublish, lastVerifiedFrame=-1;
    private boolean reconnecting;
    static volatile boolean rootBusy;
    private boolean destroyed, ending;
    private final Runnable reconnect=()->connect();
    private final Runnable expire=()->{if(policy.expire(SystemClock.elapsedRealtime())){autoArmed=false;releaseColdWake();initTimeouts++;event("官方初始化超时；未停止官方 App，保留退避");}};
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){
        super.onCreate();instance=this;
        BluetoothManager bm=getSystemService(BluetoothManager.class);adapter=bm==null?null:bm.getAdapter();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("smart_ble","原车蓝牙监听",NotificationManager.IMPORTANCE_LOW));
        IntentFilter filter=new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(Intent.ACTION_SCREEN_OFF);filter.addAction(Intent.ACTION_SCREEN_ON);filter.addAction(Intent.ACTION_USER_PRESENT);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(btState,filter,Context.RECEIVER_EXPORTED);else registerReceiver(btState,filter);
    }
    private final BroadcastReceiver btState=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(!active)return;
            if(Intent.ACTION_SCREEN_OFF.equals(i.getAction())){screenOffs++;if(unattended){event("SCREEN_OFF "+screenState().detail());scheduleReview("SCREEN_OFF",3000);}return;}
            if(Intent.ACTION_USER_PRESENT.equals(i.getAction())){
                // Only an actual unlock invalidates this automatic stop authorization.
                if(screenState().stopAction()==SmartPolicy.ScreenStop.CANCEL){autoEpoch++;stopEpoch++;cancelUnlockedStop();}
                return;
            }
            if(Intent.ACTION_SCREEN_ON.equals(i.getAction())){
                screenOns++;autoEpoch++;ScreenState screen=screenState();if(unattended)event("SCREEN_ON "+screen.detail());
                if(screen.stopAction()==SmartPolicy.ScreenStop.CANCEL){stopEpoch++;cancelUnlockedStop();}
                else if(autoArmed){lockedWakePauses++;policy.clearEvidence();event("仍锁屏，仅暂停自动停止；熄屏后重新累计有效帧");}
                return;
            }
            if(!BluetoothAdapter.ACTION_STATE_CHANGED.equals(i.getAction()))return;
            int state=i.getIntExtra(BluetoothAdapter.EXTRA_STATE,BluetoothAdapter.ERROR);
            if((state==BluetoothAdapter.STATE_TURNING_OFF||state==BluetoothAdapter.STATE_OFF)&&!bluetoothOn()){
                if(!autoResume){finish("蓝牙关闭；已休眠");return;}
                if(!waitingForBluetooth||!waiting||link!=null||phase!=0)standby("蓝牙关闭 · 等待系统重新开启");
            }else if(state==BluetoothAdapter.STATE_ON&&bluetoothOn()&&waiting&&waitingForBluetooth&&autoResume){
                btResumes++;policy.resetRetry();waiting=false;waitingForBluetooth=false;reconnecting=true;event("蓝牙重新开启 · 自动恢复");
                h.removeCallbacks(reconnect);h.postDelayed(reconnect,1500);
            }
        }
    };
    private void cancelUnlockedStop(){
        if(!autoArmed)return;
        autoArmed=false;autoArmedAt=-1;unlockedCancels++;releaseColdWake();policy.cancel();h.removeCallbacks(expire);event("确认已解锁，取消本次锁屏自动停止");
    }
    private boolean bluetoothOn(){try{return adapter!=null&&adapter.isEnabled();}catch(RuntimeException e){return false;}}
    @Override public int onStartCommand(Intent i,int flags,int id){
        if(i==null)return START_NOT_STICKY;
        String action=i.getAction();
        if(START.equals(action)){
            if(active)return START_NOT_STICKY;
            startForeground(61,notification("连接原车中"));
            start=SystemClock.elapsedRealtime();end=0;longest=0;linkStart=-1;initAt=-1;officialActiveMs=0;stopVerified=0;resetVerification();stopReason="—";stopEpoch++;lastSave=lastPublish=0;reconnecting=false;waiting=false;waitingForBluetooth=false;initSuggested=false;linkHasSpeed=false;sessionHadSpeed=false;btResumes=retryExhausted=initTimeouts=0;phase=0;connects=losses=officialLaunches=stops=0;ending=false;
            active=true;ready=false;latest=-1;lastSpeed=-1;stats=new ProbeStats();policy=new SmartPolicy(i.getBooleanExtra("smartStop",false));events.clear();
            try{
                unattended=i.getBooleanExtra("unattended",false)&&rootGranted&&ownerUser();
                autoStarted=autoSkipped=autoStopVerified=0;lockedWakePauses=unlockedCancels=stopGuardDeferrals=0;autoArmedAt=-1;reviewCount=totalReviews=screenOffs=screenOns=wakeWindows=0;lastReview="—";autoEpoch++;autoArmed=false;
                autoResume=unattended||i.getBooleanExtra("autoResume",true);
                if(unattended){h.postDelayed(autoEnd,SmartPolicy.SESSION_MS);event("锁屏无人值守已授权 · 最多4小时 · 最多3次初始化 "+screenState().detail());}
                if(adapter==null)throw new IllegalStateException();
                device=adapter.getRemoteDevice(i.getStringExtra("address"));
                if(device.getBondState()!=BluetoothDevice.BOND_BONDED)throw new IllegalStateException();
                event("用户启动 · 已配对 · 无GPS · 蓝牙恢复="+autoResume);if(bluetoothOn())connect();else if(autoResume)standby("蓝牙关闭 · 等待系统重新开启");else finish("蓝牙关闭");
            }catch(RuntimeException e){finish("蓝牙不可用或设备未配对");}
        }else if(STOP.equals(action)){finish("用户停止");}
        else if(RETRY.equals(action)&&active&&waiting&&bluetoothOn()){
            h.removeCallbacks(slowReconnect);policy.resetRetry();waiting=false;waitingForBluetooth=false;reconnecting=true;event("用户手动恢复连接");connect();
        }else if(VERIFY.equals(action)&&active){verifyOfficial();}
        else if(CANCEL.equals(action)){stopEpoch++;if(unattended)endAuto("用户取消无人值守");policy.cancel();h.removeCallbacks(expire);event(rootBusy?"已取消后续自动停止；已开始的Root操作无法撤回":"取消官方自动停止");}
        return START_NOT_STICKY;
    }
    private boolean armOfficial(boolean autoStop){
        // Only called synchronously from a visible, explicitly authorized parked UI.
        if(!active||!ready||rootBusy||SmartPolicy.fresh(SystemClock.elapsedRealtime(),lastSpeed))return false;
        long now=SystemClock.elapsedRealtime();
        if(!policy.reserveLaunch(now))return false;
        cancelReview();autoArmed=false;officialLaunches++;initAt=now;resetVerification();initSuggested=false;
        if(autoStop&&rootGranted&&ownerUser()){
            policy.arm(now);h.removeCallbacks(expire);h.postDelayed(expire,SmartPolicy.INIT_WAIT_MS);
            event("用户授权启动官方；等待停止证据 · "+policy.mode()+" · 最多5分钟");
        }else event("用户授权启动官方；手动停止模式");
        return true;
    }
    private void standby(String reason){
        h.removeCallbacks(reconnect);h.removeCallbacks(slowReconnect);h.removeCallbacks(expire);policy.cancel();close();waiting=true;waitingForBluetooth=!bluetoothOn();updateStatus(reason);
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
        events.add("+"+(SystemClock.elapsedRealtime()-start)+"ms "+s);publish();persist();
    }
    private void publish(){
        long now=active?SystemClock.elapsedRealtime():end;
        long continuous=linkStart<0?0:Math.max(0,now-linkStart);
        StringBuilder b=new StringBuilder("MotoDash Smart BLE V0.7.1 | ").append(active?"running":"stopped").append("\n").append(status)
            .append("\nelapsedMs=").append(Math.max(0,now-start)).append(" connects=").append(connects).append(" losses=").append(losses)
            .append(" longestConnectedMs=").append(Math.max(longest,continuous)).append(" officialLaunchRequests=").append(officialLaunches).append(" rootStopCommandOk=").append(stops).append(" officialLaunchToStopMs=").append(officialActiveMs)
            .append("\nbtResumes=").append(btResumes).append(" retryExhausted=").append(retryExhausted)
            .append(" initTimeouts=").append(initTimeouts).append(" launchCooldownMs=").append(policy.launchRemaining(now))
            .append(" linkHasSpeed=").append(linkHasSpeed).append(" waiting=").append(waiting).append(" autoResume=").append(autoResume)
            .append("\nunattended=").append(unattended).append(" lockedScreen=").append(lockedScreen()).append(" autoAttempts=").append(policy.automaticLaunches()).append(" autoStarted=").append(autoStarted).append(" autoSkipped=").append(autoSkipped).append(" autoStopVerified=").append(autoStopVerified)
            .append("\nlockReview=").append(totalReviews).append(" linkReviews=").append(reviewCount).append(" screenOffs=").append(screenOffs).append(" screenOns=").append(screenOns).append(" wakeWindows=").append(wakeWindows).append(" lastReview=").append(lastReview)
            .append(" lockedWakePauses=").append(lockedWakePauses).append(" unlockedCancels=").append(unlockedCancels).append(" stopGuardDeferrals=").append(stopGuardDeferrals)
             .append("\ncurrentScreen=").append(screenState().detail())
            .append("\nstopMode=").append(policy.mode()).append(" stopReason=").append(stopReason)
             .append(" postStopState=").append(verifiedAt<0?"NOT_VERIFIED":verifiedLink==null?"LINK_ENDED":postConfirmed?"TELEMETRY_CONFIRMED":"WAITING_SILENT")
             .append(" qualifiedOtherSinceStop=").append(postOther)
             .append("\nroot=").append(rootInfo).append(" stopVerified=").append(stopVerified)
            .append(" lastVerifiedStopMs=").append(verifiedAt<0?-1:verifiedAt-start)
            .append(" sinceVerifiedStopMs=").append(verifiedAt<0?-1:Math.max(0,now-verifiedAt))
            .append(" rxSinceVerifiedStop=").append(postRx)
            .append(" validSinceVerifiedStop=").append(postSpeed)
            .append(" lastSpeedSinceVerifiedStopMs=").append(lastVerifiedFrame<0?-1:lastVerifiedFrame-verifiedAt)
            .append("\n").append(stats.report()).append("\n");
        for(String e:events)b.append(e).append('\n');report=b.toString();lastPublish=SystemClock.elapsedRealtime();
    }
    private void persist(){
        lastSave=SystemClock.elapsedRealtime();
        getSharedPreferences("diag",MODE_PRIVATE).edit().putString("latest",report).apply();
    }
    private void connect(){
        if(!active||link!=null||phase!=0||waiting)return;
        if(!bluetoothOn()){if(autoResume)standby("蓝牙关闭 · 等待系统重新开启");else finish("蓝牙关闭；已休眠");return;}
        phase=1;connects++;updateStatus("连接原车中");
        try{link=device.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);if(link==null){lost("连接未启动");return;}deadline(link,1);}
        catch(RuntimeException e){lost("连接异常");}
    }
    private boolean live(BluetoothGatt g){return active&&g==link;}
    private void deadline(BluetoothGatt g,int p){h.postDelayed(()->{if(live(g)&&phase==p)lost("GATT 超时 phase="+p);},10000);}
    private void close(){
        autoEpoch++;stopEpoch++;verifiedLink=null;autoArmed=false;autoAttemptedOnLink=false;reviewCount=0;cancelReview();ready=false;initSuggested=false;linkHasSpeed=false;latest=-1;lastSpeed=-1;phase=0;
        if(linkStart>=0){longest=Math.max(longest,SystemClock.elapsedRealtime()-linkStart);linkStart=-1;}
        BluetoothGatt old=link;link=null;target=null;
        if(old!=null){try{old.disconnect();}catch(RuntimeException ignored){}try{old.close();}catch(RuntimeException ignored){}}
    }
    private void lost(String reason){
        if(!active)return;
        losses++;reconnecting=true;close();policy.cancel();h.removeCallbacks(expire);
        long delay=policy.nextRetry();
        if(!bluetoothOn()){if(autoResume)standby("蓝牙关闭 · 等待系统重新开启");else finish("蓝牙关闭");return;}
        if(delay<0){
            retryExhausted++;standby("重连预算用尽 · 等待手动恢复或蓝牙重启");
            long slow=autoSession()?policy.nextSlowRetry():-1;
            if(slow>=0){event("低频恢复计划 · "+slow/1000+"秒后");h.postDelayed(slowReconnect,slow);}
            return;
        }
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
            long expectElapsed=SystemClock.elapsedRealtime()+20000, expectUptime=SystemClock.uptimeMillis()+20000;
            if(autoSession())acquireColdWake();
            h.postDelayed(()->{if(live(g)&&stats.valid==at){
                initSuggested=true;updateStatus(reconnecting?"重连成功 · 暂无速度帧；停车后可按需初始化官方":"已订阅 · 暂无速度帧；静默不重连，可停车初始化官方");
                if(autoSession()){
                    event("20秒检查 elapsedLateMs="+Math.max(0,SystemClock.elapsedRealtime()-expectElapsed)+" uptimeLateMs="+Math.max(0,SystemClock.uptimeMillis()-expectUptime)+" "+screenState().detail());
                    scheduleReview("订阅20秒",0);
                }
            }},20000);
        });}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] v){capture(g,c,v);}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){if(Build.VERSION.SDK_INT<33)capture(g,c,c.getValue());}
    };
    private void capture(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] v){
        if(!C.equals(c.getUuid())||!S.equals(c.getService().getUuid()))return;
        byte[] copy=v==null?null:v.clone();long when=SystemClock.elapsedRealtime();
        h.post(()->{
            if(!live(g)||phase!=4)return;
            long old=stats.valid,oldOther=stats.qualifiedOther;stats.receive(copy,when-start);
            boolean speedFrame=stats.valid>old,otherFrame=stats.qualifiedOther>oldOther;
            if(verifiedLink==g&&verifiedAt>=0&&when>=verifiedAt){
                postRx++;if(speedFrame){postSpeed++;lastVerifiedFrame=when;}if(otherFrame)postOther++;
                if(!postConfirmed&&postSpeed+postOther>=3){postConfirmed=true;event("停止后同链路收到3帧已校验遥测；持续性待实测");}
            }
            // Explicit elapsed-time check avoids accepting expired evidence after deep sleep.
            if(policy.expire(SystemClock.elapsedRealtime())){autoArmed=false;releaseColdWake();h.removeCallbacks(expire);initTimeouts++;event("官方初始化超时；未停止官方 App");}
            if(stats.valid>old){
                if(!linkHasSpeed)cancelReview();linkHasSpeed=true;sessionHadSpeed=true;initSuggested=false;boolean wasFresh=SmartPolicy.fresh(when,lastSpeed);lastSpeed=when;latest=(copy[8]&255)-0x33;
                if(!wasFresh)updateStatus("收到原车速度帧 · 静默不会重连");
                reconnecting=false;
                
            }
            SmartPolicy.StopReason reason=SmartPolicy.StopReason.NONE;
            if(autoArmed){
                SmartPolicy.ScreenStop screen=screenState().stopAction();
                if(screen==SmartPolicy.ScreenStop.CANCEL){stopEpoch++;cancelUnlockedStop();}
                else if(screen==SmartPolicy.ScreenStop.ALLOW)reason=policy.onEvidence(when,speedFrame,otherFrame);
                else {policy.clearEvidence();if(speedFrame)policy.goodFrame();}
            }else reason=policy.onEvidence(when,speedFrame,otherFrame);
            if(reason!=SmartPolicy.StopReason.NONE){h.removeCallbacks(expire);releaseColdWake();boolean lockedAuto=autoArmed;autoArmed=false;stopReason=reason.name();stopOfficial(lockedAuto);}
            long now=SystemClock.elapsedRealtime();
            if(now-lastPublish>=1000)publish();
            if(now-lastSave>=30000){publish();persist();}
        });
    }
    private void stopOfficial(boolean lockedAuto){
        if(rootBusy||!active||!rootGranted||!ownerUser()||(lockedAuto&&(!autoSession()||!lockedScreen())))return;
        rootBusy=true;final int run=token;final int epoch=autoEpoch, consent=stopEpoch;final BluetoothGatt stopLink=link;final long launched=initAt, armedAt=autoArmedAt;event("请求Root停止官方 App（用户本次授权） · "+stopReason);
        new Thread(()->{
            RootOps ops=new RootOps(getCacheDir());
            RootOps.Result r=(active&&token==run&&stopEpoch==consent&&rootGranted&&link==stopLink&&stopLink!=null&&(!lockedAuto||(autoSession()&&autoEpoch==epoch&&lockedScreen())))?ops.stop():new RootOps.Result("none",-6,"","锁屏条件变化，取消");
            long commandDone=SystemClock.elapsedRealtime();
            RootOps.State state=r.ok()?ops.verify():new RootOps.State(false,"停止命令失败，未核验");
            new Handler(Looper.getMainLooper()).post(()->{rootBusy=false;if(!active||token!=run||destroyed)return;
                event("停止命令 "+r.diagnostic(true));
                // No force-stop was issued if the local pre-command screen guard returned -6.
                // Re-arm from the ORIGINAL (not extended) deadline on a still locked screen.
                long remaining=armedAt<0?0:SmartPolicy.INIT_WAIT_MS-(SystemClock.elapsedRealtime()-armedAt);
                if(lockedAuto&&r.code==-6&&"none".equals(r.path)&&autoSession()&&stopEpoch==consent&&link==stopLink&&rootGranted&&remaining>0&&screenState().stopAction()!=SmartPolicy.ScreenStop.CANCEL){
                    autoArmed=true;autoArmedAt=armedAt;policy.arm(armedAt);stopGuardDeferrals++;
                    h.removeCallbacks(expire);h.postDelayed(expire,remaining);event("停止前屏幕状态变化，未执行命令；保留原期限等待新的熄屏有效帧");return;
                }
                if(r.ok()){stops++;if(launched>=0)officialActiveMs+=Math.max(0,commandDone-launched);}
                if(lockedAuto&&state.verified)autoStopVerified++;
                markVerified(state,stopLink);
            });
        },"official-stop").start();
    }
    private void verifyOfficial(){
        if(rootBusy||!rootGranted||!ownerUser()){event("核验未执行：请先检测Root授权");return;}
        rootBusy=true;final int run=token;final BluetoothGatt checkLink=link;
        new Thread(()->{
            RootOps.State state=new RootOps(getCacheDir()).verify();
            new Handler(Looper.getMainLooper()).post(()->{rootBusy=false;if(active&&token==run&&!destroyed)markVerified(state,checkLink);});
        },"official-verify").start();
    }
    private void markVerified(RootOps.State state,BluetoothGatt checkLink){
        if(state.verified){
            if(verifiedAt<0){stopVerified++;verifiedAt=SystemClock.elapsedRealtime();verifiedLink=link==checkLink?checkLink:null;postRx=postSpeed=postOther=0;postConfirmed=false;lastVerifiedFrame=-1;}
            event("已核验官方停止（时点证据） "+state.diagnostic);
        }else{resetVerification();event("官方停止未核实 "+state.diagnostic);}
    }
    private void finish(String reason){
        if(ending)return;ending=true;
        policy.cancel();h.removeCallbacksAndMessages(null);close();end=SystemClock.elapsedRealtime();active=false;waiting=false;token++;
        status=reason;event(reason);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        destroyed=true;if(instance==this)instance=null;if(active)finish("服务结束");h.removeCallbacksAndMessages(null);try{unregisterReceiver(btState);}catch(RuntimeException ignored){}super.onDestroy();
    }
}


