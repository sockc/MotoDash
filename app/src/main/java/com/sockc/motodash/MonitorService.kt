package com.sockc.motodash

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.*
import android.os.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.abs

data class Device(val name:String,val address:String,val rssi:Int)
data class Dashboard(val status:String="未连接",val devices:List<Device> = emptyList(),val battery:Battery?=null,val batteryAt:Long=0,val speed:Double?=null,val gpsAt:Long=0,val km:Double=0.0,val wh:Double=0.0,val pairedKm:Double=0.0,val active:Boolean=false,val chosen:String?=null,val gpsStatus:String="未启动",val history:List<LivePoint> = emptyList(),val logs:AntLogPage=AntLogPage(),val session:SessionRecord?=null,val pack:String?=null,val reminders:Set<Reminder> = emptySet(),val overlay:Boolean=false,val overlayStatus:String="",val diagnostics:AntDiagnostics=AntDiagnostics())
@SuppressLint("MissingPermission")
class MonitorService:Service(){
    companion object {
        val data=MutableStateFlow(Dashboard())
        const val SCAN="scan"; const val CONNECT="connect"; const val STOP="stop"; const val RESET="reset"; const val LOG_READ="log_read"; const val LOG_STOP="log_stop";const val OVERLAY_ON="overlay_on";const val OVERLAY_OFF="overlay_off"
        private val SERVICE=UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val CHAR=UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val CCC=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
    private val handler=Handler(Looper.getMainLooper())
    private val adapter get()=getSystemService(BluetoothManager::class.java).adapter
    private val loc get()=getSystemService(LocationManager::class.java)
    private var gatt:BluetoothGatt?=null
    private var characteristic:BluetoothGattCharacteristic?=null
    private var address:String?=null
    private var scanning=false; private var scanSession:ScanCallback?=null; private var ready=false; private var pending=false; private var retry=0
    private var generation=0L;private var pendingAt=0L
    private var lastBattery:Battery?=null; private var lastBatteryAt=0L
    private var lastLocation:Location?=null; private var lastLocationAt=0L
    private var gpsRunning=false; private var foreground=false
    private val tracker=SessionTracker()
    private val overlay by lazy{OverlayDashboard(this){opened,message->data.update{it.copy(overlay=opened,overlayStatus=message)}}}
    private val reminders=ReminderEngine()
    private var packKey:String?=null
    private var healthPack:String?=null;private var healthAt=0L
    private val sampleHistory=object:Runnable {
        override fun run(){
            if(!foreground)return
            val t=now()
            val d=data.value
            val b=d.battery?.takeIf{LiveHistory.fresh(t,d.batteryAt)}
            val k=packKey
            val sample=if(b!=null&&k!=null)SessionSample(k,t,System.currentTimeMillis(),d.speed?.takeIf{LiveHistory.fresh(t,d.gpsAt)},b.power.toDouble(),b.current,b.soc,b.delta,(b.temperatures+listOf(b.mos,b.balanceTemp)).maxOrNull()?:b.mos) else null
            tracker.step(sample).forEach{SessionStore.save(this@MonitorService,it)}
            if(b!=null&&k!=null&&(healthPack!=k||t-healthAt>=BatteryHealth.PERIOD_MS)){
                BatteryHealth.snapshot(System.currentTimeMillis(),b)?.let{snapshot->
                    healthPack=k;healthAt=t;BmsArchiveStore.saveCells(this@MonitorService,k,snapshot)
                }
            }
            val alertPrefs=RidePreferences.read(this@MonitorService,k)
            val warning=reminders.step(t,b,alertPrefs)
            if(b!=null&&k!=null&&warning.raised.isNotEmpty())AlarmHistory.append(this@MonitorService,warning.raised.map{AlarmEvent.from(k,System.currentTimeMillis(),it,b,alertPrefs)})
            warning.raised.forEach{notifyReminder(it)}
            data.update{v->v.copy(history=LiveHistory.append(v.history,LiveHistory.sample(v,t)),session=tracker.active,pack=k,reminders=warning.active)}
            if(data.value.overlay)overlay.render(data.value,t)
            handler.postDelayed(this,1000L)
        }
    }
    private val assembler=AntAssembler()
    private var logIndex:Int?=null;private var logSentAt=0L;private var lastWriteWasLog=false
    private val prefs get()=getSharedPreferences("motodash",MODE_PRIVATE)
    private fun now()=SystemClock.elapsedRealtime()
    private fun notifyReminder(r:Reminder){
        if(Build.VERSION.SDK_INT>=33&&!permission(Manifest.permission.POST_NOTIFICATIONS))return
        val nm=getSystemService(NotificationManager::class.java)
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(this,"battery_reminders").setSmallIcon(R.drawable.ic_dash).setContentTitle(r.label).setContentText("已超过自定义提醒阈值，请停车后核对 BMS；非保护指令").setContentIntent(open).setAutoCancel(true).build()
        runCatching{nm.notify(100+r.ordinal,notification)}
    }
    private fun status(s:String)=data.update { it.copy(status=s) }
    private fun diag(transform:(AntDiagnostics)->AntDiagnostics)=data.update{it.copy(diagnostics=transform(it.diagnostics))}
    private fun permission(p:String)=checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    override fun onBind(intent:Intent?)=null
    override fun onCreate(){ super.onCreate(); SessionStore.load(this); data.update { it.copy(chosen=prefs.getString("address",null)) }; getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("monitor","实时仪表",NotificationManager.IMPORTANCE_LOW));getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("battery_reminders","电池自定义提醒",NotificationManager.IMPORTANCE_DEFAULT)) }
    private fun startMonitor():Boolean {
        if(foreground)return true
        val bt=if(Build.VERSION.SDK_INT>=31) permission(Manifest.permission.BLUETOOTH_CONNECT)&&permission(Manifest.permission.BLUETOOTH_SCAN) else permission(Manifest.permission.ACCESS_FINE_LOCATION)
        if(!bt){status("需要蓝牙权限");stopSelf();return false}
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,1,Intent(this,MonitorService::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(this,"monitor").setSmallIcon(R.drawable.ic_dash).setContentTitle("MotoDash 实时监控").setContentText("只读采集 BMS 和 GPS").setContentIntent(open).addAction(Notification.Action.Builder(null,"停止",stop).build()).setOngoing(true).build()
        val gps=permission(Manifest.permission.ACCESS_FINE_LOCATION)
        try {
            if(Build.VERSION.SDK_INT>=29)startForeground(1,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or (if(gps)ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)) else startForeground(1,notification)
        } catch(e:Exception){status("无法启动后台监控");stopSelf();return false}
        foreground=true;data.update{it.copy(active=true,history=emptyList())};startGps();handler.post(sampleHistory);return true
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){
            STOP -> {stopSelf();return START_NOT_STICKY}
            OVERLAY_ON -> {if(foreground){overlay.show();overlay.render(data.value,now())}else stopSelf();return START_NOT_STICKY}
            OVERLAY_OFF -> {overlay.hide();if(!foreground)stopSelf();return START_NOT_STICKY}
            LOG_READ -> {
                if(ready&&lastBatteryAt>0&&now()-lastBatteryAt in 0..3000&&!data.value.logs.running){
                    logIndex=null;logSentAt=0
                    val args=intent.getStringExtra("address").orEmpty().split(":")
                    val start=args.getOrNull(0)?.toIntOrNull()?:1
                    val count=args.getOrNull(1)?.toIntOrNull()?:20
                    data.update{it.copy(logs=it.logs.begin(start,count))}
                }
                return START_NOT_STICKY
            }
            LOG_STOP -> {stopLogs("已停止读取");return START_NOT_STICKY}
            RESET -> {lastLocation=null;lastBattery=null;lastBatteryAt=0;data.update{it.copy(km=0.0,wh=0.0,pairedKm=0.0,history=emptyList())};return START_NOT_STICKY}
        }
        if(!startMonitor())return START_NOT_STICKY
        when(intent?.action){
            SCAN -> scan()
            CONNECT -> intent.getStringExtra("address")?.let{address=it;retry=0;data.update{d->d.copy(logs=AntLogPage())};prefs.edit().putString("address",it).apply();data.update{d->d.copy(chosen=it)};connect()}
        }
        return START_NOT_STICKY
    }
    private fun scan(){
        address=null;closeLink();stopScan();data.update{it.copy(pack=null,devices=emptyList(),battery=null,batteryAt=0,status="扫描中…",logs=AntLogPage())}
        val scanner=runCatching{adapter.bluetoothLeScanner}.getOrNull()
        if(scanner==null){status("请开启蓝牙");return}
        val cb=object:ScanCallback(){
            override fun onScanResult(type:Int,r:ScanResult){handler.post{
                if(scanSession!==this)return@post
                val name=r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull() ?: return@post
                if(!name.startsWith("ANT@BLE",true)&&!name.startsWith("ANT-BLE",true))return@post
                val d=Device(name.trim(),r.device.address,r.rssi)
                data.update{it.copy(devices=(it.devices.filterNot{old->old.address==d.address}+d).sortedByDescending{v->v.rssi})}
            }}
            override fun onScanFailed(errorCode:Int){handler.post{if(scanSession===this){stopScan();status("扫描失败 $errorCode")}}}
        }
        scanSession=cb;scanning=true
        try{scanner.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),cb)}catch(e:Exception){stopScan();status("无法扫描蓝牙");return}
        handler.postDelayed({if(scanSession===cb){stopScan();status(if(data.value.devices.isEmpty())"未发现蚂蚁设备" else "请选择保护板")}},10000)
    }
    private fun stopScan(){val cb=scanSession;scanSession=null;if(scanning&&cb!=null)runCatching{adapter.bluetoothLeScanner?.stopScan(cb)};scanning=false}
    private fun stopLogs(message:String){logIndex=null;logSentAt=0;data.update{it.copy(logs=it.logs.stop(message))}}
    private fun finishSession(){tracker.finish()?.let{SessionStore.save(this,it)};packKey=null;reminders.reset();data.update{it.copy(session=null,reminders=emptySet())}}
    private fun closeLink(){generation++;pendingAt=0L;finishSession();stopLogs("连接断开，保留已读取记录");ready=false;pending=false;lastWriteWasLog=false;characteristic=null;assembler.clear();lastBattery=null;lastBatteryAt=0;val old=gatt;gatt=null;runCatching{old?.disconnect();old?.close()};data.update{it.copy(battery=null,batteryAt=0)}}
    private fun connect(){
        stopScan();closeLink();val addr=address?:return
        packKey=SessionStore.pack(addr)
        data.update{it.copy(pack=packKey)}
        status("连接中…")
        diag{it.copy(attempts=it.attempts+1)}
        try{gatt=adapter.getRemoteDevice(addr).connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE)}catch(e:Exception){fail("连接失败");return}
        val attempt=gatt;if(attempt==null){fail("连接未建立");return};handler.postDelayed({if(gatt===attempt&&!ready)fail("连接超时")},15000)
    }
    private fun fail(s:String){
        closeLink();status(s);diag{it.copy(failures=it.failures+1,lastFailure=s)};val target=address?:return
        val token=generation
        val delay=(2000L shl retry.coerceAtMost(4)).coerceAtMost(30000L);retry++
        handler.postDelayed({if(generation==token&&address==target&&gatt==null&&foreground)connect()},delay)
    }
    private val callback=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int){handler.post{
            if(gatt!==g)return@post
            if(status!=BluetoothGatt.GATT_SUCCESS||newState==BluetoothProfile.STATE_DISCONNECTED){fail("蓝牙断开 · 重连中");return@post}
            if(newState==BluetoothProfile.STATE_CONNECTED&&!runCatching{g.discoverServices()}.getOrDefault(false))fail("服务发现失败")
        }}
        override fun onServicesDiscovered(g:BluetoothGatt,status:Int){handler.post{
            if(gatt!==g)return@post
            val c=g.getService(SERVICE)?.getCharacteristic(CHAR)
            val d=c?.getDescriptor(CCC)
            if(status!=BluetoothGatt.GATT_SUCCESS||c==null||d==null||c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE==0||c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY==0){fail("不兼容的 ANT BLE 服务");return@post}
            characteristic=c
            if(!runCatching{g.setCharacteristicNotification(c,true)}.getOrDefault(false)){fail("通知订阅失败");return@post}
            val ok=runCatching{if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(d,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)==BluetoothStatusCodes.SUCCESS else {d.value=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;g.writeDescriptor(d)}}.getOrDefault(false)
            if(!ok)fail("通知订阅失败")
        }}
        override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,status:Int){handler.post{
            if(gatt!==g||d.uuid!=CCC)return@post
            if(status!=BluetoothGatt.GATT_SUCCESS){fail("通知订阅失败");return@post}
            ready=true;this@MonitorService.status("等待实时数据"); handler.postDelayed({if(gatt===g&&lastBatteryAt==0L)fail("未收到有效数据 · 检查官方 App 是否占用")},10000); poll(g)
        }}
        override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,status:Int){handler.post{if(gatt===g){pending=false;pendingAt=0L;if(status!=BluetoothGatt.GATT_SUCCESS)fail("读取请求失败")}}}
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){receive(g,c,value.copyOf())}
        @Deprecated("legacy Android callback")
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){if(Build.VERSION.SDK_INT<33)receive(g,c,c.value?.copyOf()?:return)}
    }
    private fun poll(g:BluetoothGatt){
        if(gatt!==g||!ready)return
        val c=characteristic?:return
        val t=now()
        if(pending&&t-pendingAt>=2500L){fail("BLE 写回调超时 · 重连中");return}
        if(lastBatteryAt>0&&t-lastBatteryAt>5000){fail("数据超时 · 重连中");return}
        if(logIndex!=null&&t-logSentAt>=3500L)stopLogs("日志读取无响应或格式不兼容；不代表无历史记录")
        if(!pending){
            val page=data.value.logs
            // Alternate history queries with live reads; one outstanding history index.
            val useLog=page.running&&logIndex==null&&!lastWriteWasLog&&lastBatteryAt>0&&t-lastBatteryAt in 0..2000
            val req=if(useLog)AntLogProtocol.request(page.next) else AntProtocol.request()
            if(useLog){logIndex=page.next;logSentAt=t}
            lastWriteWasLog=useLog
            pending=true;pendingAt=t
            diag{it.packet(t,"TX",req).copy(requests=it.requests+1)}
            val ok=runCatching{if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(c,req,BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)==BluetoothStatusCodes.SUCCESS else {c.writeType=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;c.value=req;g.writeCharacteristic(c)}}.getOrDefault(false)
            if(!ok){fail("读取请求失败");return}
        }
        handler.postDelayed({poll(g)},750)
    }
    private fun receive(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){handler.post{
        if(gatt!==g||c.uuid!=CHAR)return@post
        diag{it.packet(now(),"RX",value).copy(notifications=it.notifications+1)}
        for(frame in assembler.feedFrames(value)){
            if(AntProtocol.u(frame,2)==0x13){
                val log=AntLogProtocol.decode(frame)
                if(log!=null&&log.index==logIndex&&data.value.logs.running){
                    packKey?.let{BmsArchiveStore.saveLog(this,it,log,System.currentTimeMillis())}
                    data.update{it.copy(logs=it.logs.accept(log))};logIndex=null;logSentAt=0
                }
                continue
            }
            val b=AntProtocol.decode(frame)?:run{diag{it.copy(rejected=it.rejected+1)};null}?:continue
            diag{it.copy(valid=it.valid+1)}
            val t=now();val old=lastBattery;val dt=t-lastBatteryAt
            val valid=old!=null&&dt in 1..3000&&t-lastLocationAt<3000
            val energy=if(valid) (old!!.power.coerceAtLeast(0)+b.power.coerceAtLeast(0))/2.0*dt/3600000.0 else 0.0
            lastBattery=b;lastBatteryAt=t;retry=0
            data.update{it.copy(battery=b,batteryAt=t,status="BMS 已连接",wh=it.wh+energy)}
        }
    }}
    private val listener=LocationListener{l->
        val t=l.elapsedRealtimeNanos/1000000
        val accurate=l.hasAccuracy()&&l.accuracy<=25f&&now()-t in 0..3000
        val speed=if(accurate&&l.hasSpeed()&&(!l.hasSpeedAccuracy()||l.speedAccuracyMetersPerSecond<=3f))l.speed.toDouble()*3.6 else null
        val old=lastLocation; val dt=t-lastLocationAt
        val distance=if(accurate&&old!=null&&dt in 1..5000&&speed!=null&&speed>=2.0){val meters=old.distanceTo(l).toDouble();if(meters<=dt/1000.0*60&&meters>=2)meters/1000 else 0.0}else 0.0
        val paired=lastBatteryAt>0&&now()-lastBatteryAt<3000
        lastLocation=if(accurate)l else null;lastLocationAt=if(accurate)t else 0L
        diag{it.copy(gpsAccuracy=l.accuracy.takeIf{l.hasAccuracy()},gpsSpeedAccuracy=l.speedAccuracyMetersPerSecond.takeIf{Build.VERSION.SDK_INT>=26&&l.hasSpeedAccuracy()}?.times(3.6f),gpsSampleAt=t)}
        data.update{it.copy(speed=speed,gpsAt=if(speed!=null)t else 0L,gpsStatus=if(speed!=null)"GPS" else "GPS 定位中",km=it.km+distance,pairedKm=it.pairedKm+if(paired)distance else 0.0)}
    }
    private fun startGps(){
        if(!permission(Manifest.permission.ACCESS_FINE_LOCATION)){data.update{it.copy(gpsStatus="未授予精确定位")};return}
        try{loc.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000L,0f,listener,Looper.getMainLooper());gpsRunning=true;data.update{it.copy(gpsStatus="GPS 定位中")}}catch(e:Exception){data.update{it.copy(gpsStatus="GPS 不可用")}}
    }
    override fun onConfigurationChanged(newConfig:android.content.res.Configuration){super.onConfigurationChanged(newConfig);if(data.value.overlay)overlay.clamp()}
    override fun onDestroy(){if(data.value.overlay)overlay.hide();foreground=false;address=null;stopScan();closeLink();handler.removeCallbacksAndMessages(null);if(gpsRunning)runCatching{loc.removeUpdates(listener)};data.update{it.copy(active=false,status="已停止",speed=null,gpsAt=0,gpsStatus="已停止",diagnostics=it.diagnostics.copy(capture=false))};super.onDestroy()}
}
