package com.sockc.motodash

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * User-selected vehicle GATT inspection and managed read-only speed monitoring.
 * No vehicle control, authentication, arbitrary characteristic reads/writes,
 * or vehicle protocol queries. Read-only speed decoding. The only descriptor write is the standard CCCD
 * used to request notifications from explicitly selected characteristics.
 */
@SuppressLint("MissingPermission")
class VehicleProbeService:Service(){
    companion object {
        val state=MutableStateFlow(VehicleState())
        const val AUTO_CONNECT="vehicle.auto_connect"
        const val SAVED_ADDRESS="vehicle_saved_address"
        const val SAVED_NAME="vehicle_saved_name"
        var paused=false
            private set
        fun resumeAutomatic(){paused=false}
        val managed=MutableStateFlow(false)
        const val SCAN="vehicle.scan"
        const val CONNECT="vehicle.connect"
        const val CONNECT_SAVED="vehicle.connect_saved"
        const val SUBSCRIBE="vehicle.subscribe"
        const val UNSUBSCRIBE="vehicle.unsubscribe"
        const val STOP="vehicle.stop"
        const val CLEAR="vehicle.clear"
        const val AUTHORIZE_STABLE="vehicle.authorize_stable"
        const val AUTHORIZE_SMART="vehicle.authorize_smart"
        const val REVOKE_INIT="vehicle.revoke_init"
        const val INIT_NOW="vehicle.init_now"
        private val CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
    private val handler=Handler(Looper.getMainLooper())
    private val adapter get()=getSystemService(BluetoothManager::class.java).adapter
    private var gatt:BluetoothGatt?=null
    private var scanCallback:ScanCallback?=null
    private var foreground=false
    private val smartInit by lazy { NiuAutoInit(this,handler,::event) }
    private val screenReceiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context,intent:Intent){
            if(intent.action==BluetoothDevice.ACTION_BOND_STATE_CHANGED){
                val device=if(Build.VERSION.SDK_INT>=33)intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE,BluetoothDevice::class.java)else intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                if(device!=null&&device.address==prefs.getString(SAVED_ADDRESS,null)&&intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,BluetoothDevice.ERROR)==BluetoothDevice.BOND_NONE&&runCatching{device.bondState==BluetoothDevice.BOND_NONE}.getOrDefault(false))smartInit.cancel("车辆已解除配对 · 关闭长期授权",forget=true)
            }else smartInit.screenChanged(intent.action==Intent.ACTION_USER_PRESENT)
        }
    }
    private var discovered=false
    private val subscriptions=mutableMapOf<String,BluetoothGattCharacteristic>()
    private var pending:BluetoothGattCharacteristic?=null
    private var enabling=false
    private var pendingRefresh=false
    private var pendingQuietRefresh=false
    private var quietTimedOut=false
    private val silentProbe=VehicleRxPolicy.SilentProbe()
    private val freshSession=VehicleRxPolicy.FreshSession()
    private class CallbackEntries {
        val modern=java.util.concurrent.atomic.AtomicLong()
        val legacy=java.util.concurrent.atomic.AtomicLong()
    }
    private var callbackEntries=CallbackEntries()
    private var sessionNumber=0L
    private fun publishCallbackEntries(){
        val e=callbackEntries
        val s=state.value
        val m=e.modern.get();val l=e.legacy.get()
        if(s.callbackModern!=m||s.callbackLegacy!=l)state.update{it.copy(callbackModern=m,callbackLegacy=l)}
    }
    private data class EarlyFrame(val characteristic:BluetoothGattCharacteristic,val value:ByteArray,val at:Long)
    private val earlyFrames=ArrayDeque<EarlyFrame>()
    private var speedSubscribedAt=-1L
    private val deferredUnsubscribe=linkedSetOf<String>()
    private var operation=0L
    private var autoSubscribe=false
    private val aaRecovery=VehicleAaRecoveryPolicy()
    private var lastSpeedAt=-1L
    private val reviewLink=object:Runnable{override fun run(){
        val at=now()
        publishCallbackEntries()
        smartInit.updateLinkPhase(at)
        val motion=VehicleMotion.assess(at)
        val kg=getSystemService(KeyguardManager::class.java)
        val u=NiuAutoSession.ui.value
        val current=u.copy(movement=motion.state.name,movementEvidence=motion.reason,screenInteractive=getSystemService(PowerManager::class.java)?.isInteractive,
            deviceLocked=kg?.isDeviceLocked,keyguardLocked=kg?.isKeyguardLocked)
        if(current!=u)NiuAutoSession.ui.value=current
        smartInit.reviewTimed(at,motion)
        recoverAa(at,motion)
        recoverSilent(at,motion)
        recoverFreshSession(at,motion)
        val d=MonitorService.data.value
        val aa=d.active&&(d.aaConnected||AutoWake.carVisible.value)
        val waiting=smartInitPending()
        handler.postDelayed(this,if(aa||motion.possibleMotion()||waiting)2000L else 5000L)
    }}
    private fun smartInitPending():Boolean{
        val u=NiuAutoSession.ui.value
        return NiuAutoSession.rootBusy.get()||u.authorized&&u.linkPhase in setOf("SUBSCRIBED_NO_FRAME","NOTIFICATION_STALE","RAW_FRAME_ONLY")&&u.nextReviewMs>=0
    }
    private val prefs get()=getSharedPreferences("motodash",MODE_PRIVATE)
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
        val filter=IntentFilter().apply{addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_USER_PRESENT);addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)}
        if(Build.VERSION.SDK_INT>=33)registerReceiver(screenReceiver,filter,Context.RECEIVER_EXPORTED)else registerReceiver(screenReceiver,filter)
        handler.postDelayed(reviewLink,2000L)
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
        if(action!=STOP&&!AssetSwitchCoordinator.connectionAllowed(this)){if(!foreground)stopSelf();return START_NOT_STICKY}
        if(action==null||action==STOP){if(action==STOP){NiuAutoSettings.pause(this);smartInit.cancel("用户主动断开 · 长期授权暂停");paused=true;MonitorService.verifiedVehicleSpeed.value=null};stopSelf();return START_NOT_STICKY}
        if(action==CLEAR){MonitorService.verifiedVehicleSpeed.value=null;state.update{it.copy(frames=emptyList(),received=0,startedAt=now(),candidate=CandidateSpeedStats(),channels=emptyMap(),events=emptyList(),ingress=0,rxReasons=emptyMap(),continuity=FrameContinuity())};event("capture cleared; active subscriptions retained");if(!foreground)stopSelf();return START_NOT_STICKY}
        if(!allowed()){setStatus("缺少蓝牙权限");stopSelf();return START_NOT_STICKY}
        if(!ensureForeground())return START_NOT_STICKY
        when(action){
            SCAN -> {smartInit.cancel("重新扫描车辆 · 暂停监听");paused=true;managed.value=false;autoSubscribe=false;scan()}
            CONNECT -> {
                val target=command.getStringExtra("address")
                val device=state.value.devices.firstOrNull{it.address==target}
                if(device!=null)manualConnect(device)else setStatus("请先扫描并选择自己的小牛车辆")
            }
            CONNECT_SAVED -> {
                val target=prefs.getString(SAVED_ADDRESS,null)
                // Explicit user action only. Never accept an address from the intent; require the same saved bonded vehicle.
                val paired=target?.let{runCatching{adapter.getRemoteDevice(it)}.getOrNull()}?.takeIf{runCatching{it.bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false)}
                if(paired==null) {setStatus("上次车辆未配对 · 请停车扫描并选择车辆");if(gatt==null)stopSelf()}
                else manualConnect(VehicleDevice(paired.address,prefs.getString(SAVED_NAME,"小牛")?:"小牛",0,emptyList()))
            }
            AUTO_CONNECT -> {
                val target=prefs.getString(SAVED_ADDRESS,null)
                if(paused||target==null){if(gatt==null)stopSelf();return START_NOT_STICKY}
                if(gatt==null&&!state.value.discovering){
                    managed.value=true;autoSubscribe=true
                    connect(VehicleDevice(target,prefs.getString(SAVED_NAME,"小牛")?:"小牛",0,emptyList()))
                }
            }
            AUTHORIZE_STABLE,AUTHORIZE_SMART -> {
                val addr=state.value.selectedAddress?.takeIf{it==prefs.getString(SAVED_ADDRESS,null)&&state.value.connected}
                val paired=addr?.let{runCatching{adapter.getRemoteDevice(it).bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false)}==true
                smartInit.authorize(addr,paired,action==AUTHORIZE_SMART)
            }
            INIT_NOW -> smartInit.initializeNow()
            REVOKE_INIT -> smartInit.cancel("用户关闭自动初始化",forget=true)
            SUBSCRIBE -> command.getStringExtra("characteristic")?.let{id->
                // A manual request must not inadvertently clear a queued unsubscribe.
                if(id !in deferredUnsubscribe){
                    val speed=gatt?.let{g->all(g).firstOrNull{key(it)==id}}
                        ?.let{NiuSpeedCandidate.matches(it.service.uuid.toString(),it.uuid.toString())}==true
                    if(select(id,true)&&speed)paused=false
                }
                Unit
            }
            UNSUBSCRIBE -> command.getStringExtra("characteristic")?.let(::requestUnsubscribe)
        }
        return START_NOT_STICKY
    }
    private fun manualConnect(device:VehicleDevice){
        if(AssetCaptureRuntime.ENABLED){
            val next=NiuVehicleScope.resolve(this,device.address)
            if(next==null){setStatus("车辆资产绑定未核验 · 不启动自动初始化");return}
            if(NiuAutoSession.grant?.scope?.let{it!=next}==true)
                smartInit.cancel("切换车辆资产 · 撤销原运行授权")
        }else if((NiuAutoSettings.address(this)!=null&&NiuAutoSettings.address(this)!=device.address)||(NiuAutoSession.grant?.address!=null&&NiuAutoSession.grant?.address!=device.address)){
            smartInit.cancel("切换车辆 · 旧授权已撤销",forget=true)
        }
        freshSession.manualReset()
        paused=false
        prefs.edit().putString(SAVED_ADDRESS,device.address).putString(SAVED_NAME,device.name).apply()
        SmartPresence.vehicleBindingChanged(this)
        NiuAutoSettings.resume(this,device.address,runCatching{adapter.getRemoteDevice(device.address).bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false))
        managed.value=MonitorService.data.value.active
        autoSubscribe=true
        connect(device)
    }
    private fun stopScan(){
        val old=scanCallback;scanCallback=null
        if(old!=null)runCatching{adapter.bluetoothLeScanner?.stopScan(old)}
    }
    private var assetVehicle:CaptureToken?=null
    private fun closeLink(){
        AssetCaptureRuntime.close(assetVehicle);assetVehicle=null
        smartInit.detached()
        MonitorService.verifiedVehicleSpeed.value=null;lastSpeedAt=-1
        val old=gatt;gatt=null;discovered=false;subscriptions.clear();pending=null;pendingRefresh=false;pendingQuietRefresh=false;quietTimedOut=false;earlyFrames.clear();silentProbe.reset();speedSubscribedAt=-1;deferredUnsubscribe.clear();operation++
        runCatching{old?.disconnect();old?.close()}
        state.update{it.copy(connected=false,discovering=false,subscriptions=emptySet(),pending=false,candidate=it.candidate.clearLive())}
    }
    private fun fail(status:String,phase:String="TRANSPORT_FAILURE"){
        event(status);stopScan();closeLink();setStatus(status)
        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(linkPhase=phase)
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
    private fun connect(d:VehicleDevice):Boolean{
        stopScan();closeLink()
        freshSession.linkChanged()
        if(AssetCaptureRuntime.ENABLED){
            assetVehicle=runCatching{AssetCaptureRuntime.open(this,CaptureSource.VEHICLE_BLE,d.address,System.currentTimeMillis())}.getOrNull()
            if(assetVehicle==null){setStatus("车辆资产归属未确认");return false}
        }
        state.update{it.copy(status="小牛连接中…",selectedAddress=d.address,selectedName=d.name,connected=false,discovering=true,characteristics=emptyList(),frames=emptyList(),received=0,startedAt=now(),candidate=CandidateSpeedStats(),events=emptyList(),channels=emptyMap(),ingress=0,rxReasons=emptyMap(),continuity=FrameContinuity())}
        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(linkPhase="CONNECTING")
        // Same four-argument direct LE and standard subscription as RC8.4.
        // A fresh callback instance and counters belong to this GATT only.
        val entries=CallbackEntries();callbackEntries=entries
        sessionNumber++
        state.update{it.copy(transportSession=sessionNumber,callbackModern=0,callbackLegacy=0)}
        event("connectGatt LE · RC8.4 direct transport · session=$sessionNumber")
        val link=try{adapter.getRemoteDevice(d.address).connectGatt(this,false,newCallback(entries),BluetoothDevice.TRANSPORT_LE)}
        catch(e:Exception){fail("小牛连接失败");return false}
        if(link==null){fail("小牛连接失败");return false}
        gatt=link
        handler.postDelayed({if(gatt===link&&!discovered)fail("小牛连接或服务发现超时")},15000)
        return true
    }
    private fun key(c:BluetoothGattCharacteristic)=c.service.uuid.toString()+"/"+c.service.instanceId+"/"+c.uuid+"/"+c.instanceId
    private fun all(g:BluetoothGatt)=g.services.flatMap{it.characteristics}
    /** Honor explicit unsubscribe even if the previous descriptor operation is
     * in flight; never adopt a queued refresh as permission to re-enable it. */
    private fun requestUnsubscribe(id:String){
        val g=gatt?:return
        val c=all(g).firstOrNull{key(it)==id}?:return
        autoSubscribe=false
        if(NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString())){
            paused=true
            MonitorService.verifiedVehicleSpeed.value=null;lastSpeedAt=-1
            smartInit.detached()
        }
        if(pending!=null){
            if(id in subscriptions||pending?.let{key(it)==id&&enabling}==true){
                deferredUnsubscribe+=id
                event("用户取消监听 · 等候当前 CCCD 操作完成")
            }
            return
        }
        select(id,false)
    }
    private fun drainUnsubscribe(){
        while(pending==null&&deferredUnsubscribe.isNotEmpty()){
            val id=deferredUnsubscribe.first()
            deferredUnsubscribe.remove(id)
            if(id in subscriptions&&select(id,false))return
        }
    }
    private fun select(id:String,enable:Boolean,refresh:Boolean=false,expectedLink:BluetoothGatt?=null,quiet:Boolean=false):Boolean{
        fun rejected(reason:String):Boolean{
            if(refresh)event("Smart BLE · 同链路重新订阅未发出 · "+reason)
            return false
        }
        val g=gatt?:return rejected("无连接")
        if(!discovered||pending!=null)return rejected("服务尚未完成或已有描述符操作")
        val c=all(g).filter{key(it)==id}.singleOrNull()?:return rejected("当前连接无唯一对应特征")
        if(refresh){
            // Explicit unsubscribe disables automatic recovery, and a stale
            // characteristic from another GATT must never be re-enabled.
            // Resolve the unique full service/characteristic instance key again
            // on the same GATT rather than relying on Java wrapper identity.
            if(expectedLink!==g||id !in subscriptions||!state.value.connected||paused||!autoSubscribe||(!quiet&&!managed.value)||
                NiuAutoSession.rootBusy.get()||NiuAutoSession.hold(now()))return rejected("连接身份、监听状态或协作条件变化")
        }
        if(!VehicleDiagnostics.subscriptionAllowed(id,subscriptions.keys,enable,refresh)){
            if(!refresh&&enable&&id !in subscriptions)setStatus("请先停止其他监听")
            return rejected("监听规则拒绝")
        }
        val descriptor=c.getDescriptor(CCCD)?:return rejected("当前特征无 CCCD")
        val notify=c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0
        val indicate=c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE!=0
        if(!notify&&!indicate)return rejected("当前特征不支持通知")
        event("CCCD ${if(refresh) "refresh" else if(enable) "enable" else "disable"} $id")
        if(enable){
            val registered=runCatching{g.setCharacteristicNotification(c,true)}.getOrDefault(false)
            event("local notification $registered $id")
            if(!registered){
                rejected("本地通知注册失败")
                if(!quiet&&autoSubscribe&&NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString()))fail("本地通知注册失败 · 等待重新连接") else setStatus("本地通知注册失败 · 保留原链路")
                return false
            }
        }
        earlyFrames.clear();pending=c;enabling=enable;pendingRefresh=refresh;pendingQuietRefresh=quiet;quietTimedOut=false;val op=++operation
        state.update{it.copy(pending=true,status=if(refresh)"正在重新订阅原车通知…" else if(enable)"正在订阅通知…" else "正在取消订阅…")}
        val value=if(!enable)BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                  else if(notify)BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        val result=try{
            if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(descriptor,value)
            else {descriptor.value=value;if(g.writeDescriptor(descriptor)) 0 else -1}
        }catch(e:Exception){-2}
        event("CCCD start=$result $id")
        if(result!=0){
            rejected("CCCD 写入未发出 · code=$result")
            if(quiet){pending=null;pendingRefresh=false;pendingQuietRefresh=false;quietTimedOut=false;state.update{it.copy(pending=false,status="原车探测未发出 · 保留原订阅")}}
            else fail("小牛通知订阅失败，已断开")
            return false
        }
        handler.postDelayed({
            if(gatt===g&&pending===c&&operation==op){
                if(quiet){
                    // An accepted write with no callback is ambiguous. Do not
                    // issue further descriptor writes or Root work on it; a late
                    // callback may complete it or the user can reconnect.
                    quietTimedOut=true
                    setStatus("原车探测回调超时 · 保留链路，必要时手动重连")
                    event("RX silent probe timeout; pending retained, no automatic disconnect")
                    return@postDelayed
                }
                if(refresh){
                    NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(aaRecoveryAction="RESUBSCRIBE_TIMEOUT")
                    event("Smart BLE · 同链路重新订阅回调超时")
                }
                fail("小牛通知订阅超时，已断开")
            }
        },9000)
        return true
    }
    /** A single recovery probe, even without Android Auto. Never disconnect a
     * quiet stationary link merely because it has no frames. Root, explicit
     * unsubscribe, asset ownership and another descriptor operation win. */
    private fun recoverSilent(t:Long,motion:VehicleMotionPolicy.Decision){
        val g=gatt?:return
        val d=MonitorService.data.value
        val aa=d.active&&(d.aaConnected||AutoWake.carVisible.value)
        // Existing AA motion recovery owns its own bounded cycle.
        if(aa&&motion.moving())return
        val target=prefs.getString(SAVED_ADDRESS,null)
        val speed=subscriptions.values.firstOrNull{NiuSpeedCandidate.matches(it.service.uuid.toString(),it.uuid.toString())}?:return
        val eligible=!paused&&autoSubscribe&&pending==null&&deferredUnsubscribe.isEmpty()&&discovered&&state.value.connected&&
            !NiuAutoSession.rootBusy.get()&&!NiuAutoSession.hold(t)&&AssetSwitchCoordinator.connectionAllowed(this)&&AssetCaptureRuntime.canUseVehicle()&&
            target!=null&&target==state.value.selectedAddress&&target==g.device.address&&
            runCatching{g.device.bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false)
        if(!silentProbe.due(t,eligible))return
        silentProbe.attempt()
        val issued=select(key(speed),true,refresh=true,expectedLink=g,quiet=true)
        event("RX silent one-shot probe "+if(issued)"issued; retain existing link" else "not issued; no retry")
    }
    /** Independent manual/auto passive-only comparison, even without AA.
     * Do not reset a Root-owned transaction or a stationary/unknown link.
     * One budget survives reconnect; manual CONNECT explicitly resets it. */
    private fun recoverFreshSession(t:Long,motion:VehicleMotionPolicy.Decision){
        val g=gatt?:return
        val target=prefs.getString(SAVED_ADDRESS,null)
        val d=MonitorService.data.value
        val aa=d.active&&(d.aaConnected||AutoWake.carVisible.value)
        val selected=subscriptions.values.singleOrNull()?.let{NiuSpeedCandidate.matches(it.service.uuid.toString(),it.uuid.toString())}==true
        val observed=callbackEntries.modern.get()>0||callbackEntries.legacy.get()>0
        val eligible=!aa&&!paused&&autoSubscribe&&selected&&discovered&&state.value.connected&&pending==null&&
            deferredUnsubscribe.isEmpty()&&!NiuAutoSession.ui.value.authorized&&!NiuAutoSession.rootBusy.get()&&!NiuAutoSession.hold(t)&&
            AssetSwitchCoordinator.connectionAllowed(this)&&AssetCaptureRuntime.canUseVehicle()&&
            target!=null&&target==state.value.selectedAddress&&target==g.device.address&&
            runCatching{g.device.bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false)
        if(!freshSession.due(t,speedSubscribedAt,eligible,motion.moving(),observed)||target==null)return
        freshSession.attempted()
        val oldSession=sessionNumber
        val issued=connect(VehicleDevice(target,state.value.selectedName?:"小牛",0,emptyList()))
        event("RX fresh session comparison from=$oldSession · zero callbacks / confirmed motion · "+if(issued)"issued once" else "not issued; no retry")
    }
    /** Transport-only recovery while moving. Stationary silence never causes
     * reconnect; root owner and pending descriptor operations are not interrupted. */
    private fun recoverAa(t:Long,motion:VehicleMotionPolicy.Decision){
        val d=MonitorService.data.value
        val aa=d.active&&(d.aaConnected||AutoWake.carVisible.value)
        if(!aa||paused||!autoSubscribe||!managed.value){
            aaRecovery.idle()
            val u=NiuAutoSession.ui.value
            if(u.aaRecoveryCount!=0||u.aaNextReviewMs!=-1L)NiuAutoSession.ui.value=u.copy(aaRecoveryCount=0,aaRecoveryAction="IDLE",aaNextReviewMs=-1)
            return
        }
        val g=gatt?:return // MonitorService owns actual disconnection retry.
        if((pending!=null&&!quietTimedOut)||!discovered||!state.value.connected||
            !AssetSwitchCoordinator.connectionAllowed(this)||!AssetCaptureRuntime.canUseVehicle()||
            NiuAutoSession.rootBusy.get()||NiuAutoSession.hold(t))return
        val target=prefs.getString(SAVED_ADDRESS,null)
        if(target==null||target!=state.value.selectedAddress||target!=g.device.address||
            !runCatching{g.device.bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false))return
        val fresh=lastSpeedAt>=0&&t-lastSpeedAt in 0L..2999L
        val speedChannel=subscriptions.values.firstOrNull{NiuSpeedCandidate.matches(it.service.uuid.toString(),it.uuid.toString())}
        if(speedChannel==null)return // explicit unsubscribe is never undone.
        val action=aaRecovery.review(t,motion.moving(),fresh)
        val issued=when(action){
            VehicleAaRecoveryPolicy.Action.RESUBSCRIBE->{
                // The operation is logged as issued only if standard CCCD
                // writeDescriptor actually accepts it. Callback confirms later.
                silentProbe.issuedByMovingRecovery()
                if(quietTimedOut){event("RX descriptor unresolved; no second write; moving recovery may reconnect after backoff");false}
                else select(key(speedChannel),true,refresh=true,expectedLink=g)
            }
            VehicleAaRecoveryPolicy.Action.RECONNECT->{
                connect(VehicleDevice(target,state.value.selectedName?:"小牛",0,emptyList()))
            }
            VehicleAaRecoveryPolicy.Action.NONE->false
        }
        if(action!=VehicleAaRecoveryPolicy.Action.NONE){
            aaRecovery.completed(t,action,issued)
            event("Smart BLE · Android Auto 原车速恢复 · ${action.name} ${if(issued)"已发出" else "未发出 · 退避"} · ${motion.reason}")
        }
        val u=NiuAutoSession.ui.value
        val delay=aaRecovery.nextAt(t).let{if(it<0)-1L else (it-t).coerceAtLeast(0)}
        if(action!=VehicleAaRecoveryPolicy.Action.NONE||u.aaNextReviewMs!=delay)
            NiuAutoSession.ui.value=u.copy(aaRecoveryCount=u.aaRecoveryCount+(if(issued)1 else 0),
                aaRecoveryAction=if(action==VehicleAaRecoveryPolicy.Action.NONE)u.aaRecoveryAction else action.name+(if(issued)"_ISSUED" else "_REJECTED"),aaNextReviewMs=delay)
    }
    private fun newCallback(entries:CallbackEntries)=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int){handler.post{
            if(gatt!==g)return@post
            event("connection status=$status state=$newState")
            if(status!=BluetoothGatt.GATT_SUCCESS||newState==BluetoothProfile.STATE_DISCONNECTED){fail("小牛蓝牙断开","TRUE_DISCONNECT");return@post}
            if(newState==BluetoothProfile.STATE_CONNECTED){
                NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(linkPhase="CONNECTED_DISCOVERING")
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
            NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(linkPhase="CONNECTED_UNSUBSCRIBED")
            state.update{it.copy(status="小牛已连接 · 等待车辆车速",connected=true,discovering=false,characteristics=rows)}
            event("services discovered=${rows.size}; auto=$autoSubscribe")
            if(autoSubscribe){
                val speed=rows.firstOrNull{NiuSpeedCandidate.matches(it.service,it.uuid)&&(it.notify||it.indicate)}
                if(speed!=null)select(speed.key,true)else fail("未发现支持的车速通道 · 等待重新连接")
            }
        }}
        override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,status:Int){handler.post{
            val c=pending
            if(gatt!==g||c==null||d.uuid!=CCCD||key(d.characteristic)!=key(c))return@post
            event("CCCD callback=$status ${key(c)}")
            val refreshed=pendingRefresh
            val quiet=pendingQuietRefresh
            if(status!=BluetoothGatt.GATT_SUCCESS){
                earlyFrames.clear()
                if(quiet){
                    pending=null;pendingRefresh=false;pendingQuietRefresh=false;quietTimedOut=false
                    state.update{it.copy(pending=false,status="原车探测失败 · 保留原订阅")}
                    event("RX silent probe callback failed code=$status; no automatic disconnect")
                    drainUnsubscribe()
                    return@post
                }
                if(refreshed){
                    NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(aaRecoveryAction="RESUBSCRIBE_CALLBACK_FAILED")
                    event("Smart BLE · 同链路重新订阅回调失败 · code=$status")
                }
                fail("小牛通知订阅失败 "+status);return@post
            }
            val enabled=enabling;pending=null;pendingRefresh=false;pendingQuietRefresh=false;quietTimedOut=false
            if(!refreshed&&NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString())){MonitorService.verifiedVehicleSpeed.value=null;lastSpeedAt=-1}
            if(enabled)subscriptions[key(c)]=c else {runCatching{g.setCharacteristicNotification(c,false)};subscriptions.remove(key(c))}
            state.update{it.copy(pending=false,subscriptions=subscriptions.keys.toSet(),status=if(subscriptions.isNotEmpty())"被动监听中 · 等待车辆数据" else "已停止监听",candidate=if(!refreshed&&NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString()))it.candidate.clearLive() else it.candidate)}
            if(NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString())){
                if(enabled){
                    if(!refreshed){speedSubscribedAt=now();silentProbe.subscribed(speedSubscribedAt)}
                    val enabledKey=key(c)
                    handler.postDelayed({
                        if(gatt===g&&enabledKey in subscriptions&&state.value.channels[enabledKey]?.accepted.let{it==null||it==0L}){
                            setStatus("原车已订阅 · 暂无通知帧（停车可能静默）")
                            event("vehicle subscribed; zero frames after 10s; retain link")
                        }
                    },10000)
                }
                if(refreshed){smartInit.updateLinkPhase();if(!quiet)NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(aaRecoveryAction="RESUBSCRIBE_CONFIRMED");event(if(quiet)"RX silent probe confirmed; preserve initialization evidence" else "Smart BLE · 同链路重新订阅成功 · 保留初始化与遥测证据")}
                else if(enabled&&key(c) !in deferredUnsubscribe)state.value.selectedAddress?.takeIf{it==prefs.getString(SAVED_ADDRESS,null)}?.let{addr->
                    smartInit.subscribed(g,addr,runCatching{g.device.bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false))
                }else smartInit.detached()
            }
            // Replay only recent immutable payloads from this confirmed enable.
            val buffered=earlyFrames.toList();earlyFrames.clear()
            val at=now()
            buffered.forEach{f->
                val id=key(f.characteristic)
                val blocked=id in deferredUnsubscribe||(NiuSpeedCandidate.matches(f.characteristic.service.uuid.toString(),f.characteristic.uuid.toString())&&paused)
                if(VehicleRxPolicy.replay(enabled,gatt===g,id in subscriptions,blocked,at,f.at)&&AssetCaptureRuntime.accepts(assetVehicle,System.currentTimeMillis())){
                    state.update{val stats=it.channels[id]?:VehicleRxStats();it.copy(channels=it.channels+(id to stats.copy(accepted=stats.accepted+1)))}
                    countReason("EARLY_REPLAY")
                    acceptFrame(g,f.characteristic,f.value,f.at)
                }else countReason("EARLY_EXPIRED_OR_BLOCKED")
            }
            drainUnsubscribe()
        }}
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){entries.modern.incrementAndGet();receive(g,c,value.copyOf(),true,now())}
        @Deprecated("legacy Android callback")
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){entries.legacy.incrementAndGet();receive(g,c,if(Build.VERSION.SDK_INT<33)c.value?.copyOf() else null,false,now())}
    }
    private fun countReason(reason:String){
        state.update{it.copy(rxReasons=it.rxReasons+(reason to ((it.rxReasons[reason]?:0L)+1)))}
    }
    private fun receive(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray?,modern:Boolean,t:Long){handler.post{
        val current=gatt===g
        publishCallbackEntries()
        val id=key(c)
        val speedSelected=NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString())
        val pendingKey=pending?.let{key(it)}
        val result=VehicleRxPolicy.classify(current,current&&AssetCaptureRuntime.accepts(assetVehicle,System.currentTimeMillis()),
            value!=null,modern,id in subscriptions,pendingKey==id&&enabling,pendingKey==id&&!enabling,
            id in deferredUnsubscribe,speedSelected&&paused)
        // Count ingress before every admission gate; stale callbacks never
        // enter a current channel or decode. API 33+ legacy-only callbacks are
        // explicit evidence, not reused mutable characteristic values.
        state.update{val stats=it.channels[id]?:VehicleRxStats()
            it.copy(ingress=it.ingress+1,rxReasons=it.rxReasons+(result.name to ((it.rxReasons[result.name]?:0L)+1)),
                channels=if(current)it.channels+(id to stats.step(modern,result==VehicleRxPolicy.Result.ACCEPT,t-it.startedAt)) else it.channels)}
        if(current&&speedSelected&&value!=null&&(id in subscriptions||pendingKey==id&&enabling))silentProbe.observed()
        if(result==VehicleRxPolicy.Result.EARLY&&value!=null){
            if(value.size in 1..VehicleRxPolicy.EARLY_MAX_BYTES&&earlyFrames.size<VehicleRxPolicy.EARLY_LIMIT)earlyFrames.addLast(EarlyFrame(c,value,t))
            else countReason("EARLY_BUFFER_LIMIT")
            return@post
        }
        if(result!=VehicleRxPolicy.Result.ACCEPT||value==null)return@post
        acceptFrame(g,c,value,t)
    }}
    private fun acceptFrame(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray,t:Long){
        val dash=MonitorService.data.value
        val ref=MonitorService.gpsReference.value?.takeIf{it.fresh(t)}
        val gps=ref?.kmh
        val gpsAge=ref?.let{t-it.at}
        val battery=dash.battery?.takeIf{LiveHistory.fresh(t,dash.batteryAt)&&t>=dash.batteryAt}
        val result=NiuSpeedCandidate.decode(c.service.uuid.toString(),c.uuid.toString(),value)
        val candidate=result.kind==NiuSpeedCandidate.Kind.CANDIDATE
        // A buffered replay or delayed callback cannot replace a newer reading
        // or reset its recovery age. A valid zero has exactly the same gate.
        val newSpeed=candidate&&result.kmh!=null&&NativeSpeedPublication.newer(t,lastSpeedAt,now())
        if(candidate&&!newSpeed)countReason("SPEED_DUPLICATE_OLDER_OR_EXPIRED")
        // Pre-confirmation replay may feed speed display, never initialization proof.
        if(NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString())&&t>=speedSubscribedAt&&(!candidate||newSpeed))
            smartInit.frame(g,value,newSpeed,t)
        if(newSpeed){
            lastSpeedAt=t;aaRecovery.validSpeed(t)
            val reading=SpeedReading(checkNotNull(result.kmh).toDouble(),t,SpeedSource.VEHICLE)
            if(MonitorService.data.value.active){
                // Keep physical original-speed evidence; the selected display
                // and recording paths still enforce current asset pairing.
                MonitorService.verifiedVehicleSpeed.value=reading
                if(NativeSpeedPublication.mayDisplay(reading,now(),SpeedMode.parse(prefs.getString("speed_mode",null)),
                        AssetCaptureRuntime.speedAllowed(SpeedSource.VEHICLE))){
                    MonitorService.data.update{if(it.active)it.copy(speed=reading.kmh,gpsAt=reading.at,speedSource=reading.source)else it}
                }
            }
        }
        state.update{s->
            val frame=VehicleDiagnostics.frame(t-s.startedAt,c.uuid.toString(),value,gps,result.kmh,gpsAge).copy(bmsVoltage=battery?.voltage,bmsCurrent=battery?.current,bmsPower=battery?.power,bmsAgeMs=battery?.let{t-dash.batteryAt})
            s.copy(frames=VehicleDiagnostics.append(s.frames,frame),received=s.received+1,candidate=NativeSpeedPublication.diagnostics(s.candidate,result,t,gps,gpsAge,newSpeed),
                continuity=if(NiuSpeedCandidate.matches(c.service.uuid.toString(),c.uuid.toString()))s.continuity.step(t,result.kind.name,value.size)else s.continuity,
                status=if(newSpeed)"原车车速数据接收中" else if(s.received==0L)"收到车辆通知 · 等待有效数据" else s.status)
        }
    }
    override fun onDestroy(){
        foreground=false;managed.value=false;smartInit.destroy();runCatching{unregisterReceiver(screenReceiver)};stopScan();closeLink();handler.removeCallbacksAndMessages(null)
        state.update{it.copy(active=false,status="小牛诊断已停止")}
        super.onDestroy()
    }
}





