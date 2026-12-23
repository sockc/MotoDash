package com.sockc.motodash

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Independent, user-started vehicle GATT inspection.
 * No vehicle control, authentication, arbitrary characteristic reads/writes,
 * or vehicle protocol queries. Shadow-only candidate decoding. The only descriptor write is the standard CCCD
 * used to request notifications from explicitly selected characteristics.
 */
@SuppressLint("MissingPermission")
class VehicleProbeService:Service(){
    companion object {
        val state=MutableStateFlow(VehicleState())
        const val SCAN="vehicle.scan"
        const val CONNECT="vehicle.connect"
        const val SUBSCRIBE="vehicle.subscribe"
        const val UNSUBSCRIBE="vehicle.unsubscribe"
        const val STOP="vehicle.stop"
        const val CLEAR="vehicle.clear"
        private val CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
    private val handler=Handler(Looper.getMainLooper())
    private val adapter get()=getSystemService(BluetoothManager::class.java).adapter
    private var gatt:BluetoothGatt?=null
    private var scanCallback:ScanCallback?=null
    private var foreground=false
    private var discovered=false
    private val subscriptions=mutableMapOf<String,BluetoothGattCharacteristic>()
    private var pending:BluetoothGattCharacteristic?=null
    private var enabling=false
    private var operation=0L
    private fun event(message:String){state.update{it.copy(events=(it.events+"+${(now()-it.startedAt).coerceAtLeast(0)} ms $message").takeLast(64))}}
    private fun now()=SystemClock.elapsedRealtime()
    private fun allowed()=if(Build.VERSION.SDK_INT>=31){
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED &&
        checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED
    }else checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
    override fun onBind(i:Intent?)=null
    override fun onCreate(){
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("vehicle_probe","小牛蓝牙诊断",NotificationManager.IMPORTANCE_LOW))
    }
    private fun setStatus(s:String)=state.update{it.copy(status=s)}
    private fun ensureForeground():Boolean{
        if(foreground)return true
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,304,Intent(this,VehicleProbeService::class.java).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n=Notification.Builder(this,"vehicle_probe").setSmallIcon(R.drawable.ic_dash)
            .setContentTitle("MotoDash · 小牛只读诊断").setContentText("仅监听已选择的蓝牙设备")
            .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null,"断开",stop).build()).build()
        return try{
            if(Build.VERSION.SDK_INT>=29)startForeground(304,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(304,n)
            foreground=true
            state.update{it.copy(active=true)}
            true
        }catch(e:Exception){setStatus("无法启动小牛诊断");stopSelf();false}
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        val command=intent ?: run{stopSelf();return START_NOT_STICKY}
        val action=command.action
        if(action==null||action==STOP){stopSelf();return START_NOT_STICKY}
        if(action==CLEAR){state.update{it.copy(frames=emptyList(),received=0,startedAt=now(),candidate=CandidateSpeedStats(),channels=emptyMap(),events=emptyList())};event("capture cleared; active subscriptions retained");if(!foreground)stopSelf();return START_NOT_STICKY}
        if(!allowed()){setStatus("缺少蓝牙权限");stopSelf();return START_NOT_STICKY}
        if(!ensureForeground())return START_NOT_STICKY
        when(action){
            SCAN -> scan()
            CONNECT -> {
                val target=command.getStringExtra("address")
                val device=state.value.devices.firstOrNull{it.address==target}
                if(device!=null)connect(device) else setStatus("请先扫描并选择自己的小牛车辆")
            }
            SUBSCRIBE -> command.getStringExtra("characteristic")?.let{select(it,true)}
            UNSUBSCRIBE -> command.getStringExtra("characteristic")?.let{select(it,false)}
        }
        return START_NOT_STICKY
    }
    private fun stopScan(){
        val old=scanCallback;scanCallback=null
        if(old!=null)runCatching{adapter.bluetoothLeScanner?.stopScan(old)}
    }
    private fun closeLink(){
        val old=gatt;gatt=null;discovered=false;subscriptions.clear();pending=null;operation++
        runCatching{old?.disconnect();old?.close()}
        state.update{it.copy(connected=false,discovering=false,subscriptions=emptySet(),pending=false,candidate=it.candidate.clearLive())}
    }
    private fun fail(status:String){
        event(status);stopScan();closeLink();setStatus(status)
    }
    private fun scan(){
        stopScan();closeLink()
        state.value=VehicleState(active=true,status="扫描小牛蓝牙…")
        val scanner=runCatching{adapter.bluetoothLeScanner}.getOrNull()
        if(scanner==null){setStatus("请开启蓝牙");return}
        val cb=object:ScanCallback(){
            override fun onScanResult(type:Int,r:ScanResult){handler.post{
                if(scanCallback!==this)return@post
                val name=(r.scanRecord?.deviceName?:runCatching{r.device.name}.getOrNull()?:return@post).trim()
                if(!VehicleDiagnostics.candidate(name))return@post
                val d=VehicleDevice(r.device.address,name,r.rssi,r.scanRecord?.serviceUuids?.map{it.uuid.toString()}?.take(16)?:emptyList())
                state.update{it.copy(devices=(it.devices.filterNot{old->old.address==d.address}+d).sortedByDescending{v->v.rssi}.take(30))}
            }}
            override fun onScanFailed(code:Int){handler.post{if(scanCallback===this){stopScan();setStatus("小牛扫描失败 "+code)}}}
        }
        scanCallback=cb
        try{scanner.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),cb)}
        catch(e:Exception){stopScan();setStatus("无法扫描小牛蓝牙");return}
        handler.postDelayed({if(scanCallback===cb){stopScan();setStatus(if(state.value.devices.isEmpty())"未发现 NIU 名称设备" else "请选择自己的小牛车辆")}},10000L)
    }
    private fun connect(d:VehicleDevice){
        stopScan();closeLink()
        state.update{it.copy(status="小牛连接中…",selectedAddress=d.address,selectedName=d.name,connected=false,discovering=true,characteristics=emptyList(),frames=emptyList(),received=0,startedAt=now(),candidate=CandidateSpeedStats(),events=emptyList(),channels=emptyMap())}
        event("connectGatt LE")
        val link=try{adapter.getRemoteDevice(d.address).connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE)}
        catch(e:Exception){fail("小牛连接失败");return}
        if(link==null){fail("小牛连接失败");return}
        gatt=link
        handler.postDelayed({if(gatt===link&&!discovered)fail("小牛连接或服务发现超时")},15000)
    }
    private fun key(c:BluetoothGattCharacteristic)=c.service.uuid.toString()+"/"+c.service.instanceId+"/"+c.uuid+"/"+c.instanceId
    private fun all(g:BluetoothGatt)=g.services.flatMap{it.characteristics}
    private fun select(id:String,enable:Boolean){
        val g=gatt?:return
        if(!discovered||pending!=null)return
        val c=all(g).firstOrNull{key(it)==id}?:return
        if(enable&&id in subscriptions)return
        if(!enable&&id !in subscriptions)return
        // Only the two known proprietary channels may coexist; other probes remain single-channel.
        if(enable&&!VehicleDiagnostics.canSubscribe(id,subscriptions.keys)){setStatus("请先停止其他监听");return}
        val descriptor=c.getDescriptor(CCCD)?:return
        val notify=c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0
        val indicate=c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE!=0
        if(!notify&&!indicate)return
        event("CCCD ${if(enable) "enable" else "disable"} $id")
        if(enable){
            val registered=runCatching{g.setCharacteristicNotification(c,true)}.getOrDefault(false)
            event("local notification $registered $id")
            if(!registered){setStatus("本地通知注册失败");return}
        }
        pending=c;enabling=enable;val op=++operation
        state.update{it.copy(pending=true,status=if(enable)"正在订阅通知…" else "正在取消订阅…")}
        val value=if(!enable)BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                  else if(notify)BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        val result=try{
            if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(descriptor,value)
            else {descriptor.value=value;if(g.writeDescriptor(descriptor)) 0 else -1}
        }catch(e:Exception){-2}
        event("CCCD start=$result $id")
        if(result!=0){fail("小牛通知订阅失败，已断开");return}
        handler.postDelayed({if(gatt===g&&pending===c&&operation==op)fail("小牛通知订阅超时，已断开")},9000)
    }
    private val callback=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int){handler.post{
            if(gatt!==g)return@post
            event("connection status=$status state=$newState")
            if(status!=BluetoothGatt.GATT_SUCCESS||newState==BluetoothProfile.STATE_DISCONNECTED){fail("小牛蓝牙断开（不自动重连）");return@post}
            if(newState==BluetoothProfile.STATE_CONNECTED){
                state.update{it.copy(status="发现小牛 GATT 服务…",connected=true,discovering=true)}
                if(!runCatching{g.discoverServices()}.getOrDefault(false))fail("小牛服务发现失败")
            }
        }}
        override fun onServicesDiscovered(g:BluetoothGatt,status:Int){handler.post{
            if(gatt!==g)return@post
            if(status!=BluetoothGatt.GATT_SUCCESS){fail("小牛服务发现失败 "+status);return@post}
            val rows=all(g).take(100).map{c->VehicleCharacteristic(
                key(c),c.service.uuid.toString(),c.uuid.toString(),c.properties,
                c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0 && c.getDescriptor(CCCD)!=null,
                c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE!=0 && c.getDescriptor(CCCD)!=null,
                c.properties and BluetoothGattCharacteristic.PROPERTY_READ!=0)}
            discovered=true
            state.update{it.copy(status="小牛已连接 · 尚未验证车速",connected=true,discovering=false,characteristics=rows)}
            event("services discovered=${rows.size}; manual subscription")
        }}
        override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,status:Int){handler.post{
            val c=pending
            if(gatt!==g||c==null||d.uuid!=CCCD||key(d.characteristic)!=key(c))return@post
            event("CCCD callback=$status ${key(c)}")
            if(status!=BluetoothGatt.GATT_SUCCESS){fail("小牛通知订阅失败 "+status);return@post}
            val enabled=enabling;pending=null
            if(enabled)subscriptions[key(c)]=c else {runCatching{g.setCharacteristicNotification(c,false)};subscriptions.remove(key(c))}
            state.update{it.copy(pending=false,subscriptions=subscriptions.keys.toSet(),status=if(subscriptions.isNotEmpty())"被动监听中 · 不发送车辆命令" else "已停止监听",candidate=if(NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString()))it.candidate.clearLive() else it.candidate)}
        }}
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){receive(g,c,value.copyOf(),true,now())}
        @Deprecated("legacy Android callback")
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){receive(g,c,if(Build.VERSION.SDK_INT<33)c.value?.copyOf() else null,false,now())}
    }
    private fun receive(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray?,modern:Boolean,t:Long){handler.post{
        if(gatt!==g)return@post
        val id=key(c)
        val accepted=value!=null&&id in subscriptions
        state.update{val stats=it.channels[id]?:VehicleRxStats();it.copy(channels=it.channels+(id to stats.step(modern,accepted,t-it.startedAt)))}
        // On API 33+ the legacy callback may duplicate the modern callback: count but do not decode it.
        if(!accepted||value==null)return@post
        val dash=MonitorService.data.value
        val gps=dash.speed?.takeIf{dash.speedSource==SpeedSource.GPS&&LiveHistory.fresh(t,dash.gpsAt)&&t>=dash.gpsAt}
        val gpsAge=(t-dash.gpsAt).takeIf{gps!=null&&it>=0}
        val battery=dash.battery?.takeIf{LiveHistory.fresh(t,dash.batteryAt)&&t>=dash.batteryAt}
        val result=NiuSpeedCandidate.decode(c.service.uuid.toString(),c.uuid.toString(),value)
        state.update{s->
            val frame=VehicleDiagnostics.frame(t-s.startedAt,c.uuid.toString(),value,gps,result.kmh,gpsAge).copy(bmsVoltage=battery?.voltage,bmsCurrent=battery?.current,bmsPower=battery?.power,bmsAgeMs=battery?.let{t-dash.batteryAt})
            s.copy(frames=VehicleDiagnostics.append(s.frames,frame),received=s.received+1,candidate=s.candidate.step(result,t,gps,gpsAge))
        }
    }}
    override fun onDestroy(){
        foreground=false;stopScan();closeLink();handler.removeCallbacksAndMessages(null)
        state.update{it.copy(active=false,status="小牛诊断已停止")}
        super.onDestroy()
    }
}
