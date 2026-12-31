package com.sockc.motodash

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.Looper
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class WakeSource { PHONE, CAR, PRESENCE }
enum class WakeDecision { START, DISABLED, NO_DEVICE, NO_PERMISSION, BACKUP, ALREADY_ACTIVE, BLUETOOTH_OFF }
object AutoWakePolicy {
    fun decide(enabled:Boolean,validAddress:Boolean,permission:Boolean,bluetoothOn:Boolean,busy:Boolean,active:Boolean):WakeDecision=when{
        !enabled->WakeDecision.DISABLED
        busy->WakeDecision.BACKUP
        active->WakeDecision.ALREADY_ACTIVE
        !validAddress->WakeDecision.NO_DEVICE
        !permission->WakeDecision.NO_PERMISSION
        !bluetoothOn->WakeDecision.BLUETOOTH_OFF
        else->WakeDecision.START
    }
    fun automaticEnabled(source:WakeSource,explicit:Boolean,phoneEnabled:Boolean,carEnabled:Boolean,presenceEnabled:Boolean)=when(source){
        WakeSource.PHONE->explicit||phoneEnabled
        WakeSource.CAR->explicit||carEnabled
        WakeSource.PRESENCE->presenceEnabled
    }
    const val PHONE_SIGNAL_MS=8_000L
    fun phoneSignalReady(vehicle:String?,observed:String?,at:Long,now:Long)=
        vehicle!=null&&vehicle.equals(observed,true)&&at>=0&&now>=at&&now-at<=PHONE_SIGNAL_MS
    fun shouldConnect(target:String?,current:String?,scanning:Boolean)=target!=null&&current==null&&!scanning
    // Only a real active connection target can justify phone reuse, not an enabled setting.
    fun phoneDefersToPresence(source:WakeSource,explicit:Boolean,presenceActive:Boolean)=
        source==WakeSource.PHONE&&!explicit&&presenceActive
    fun reuseBms(target:String,current:String?,channel:AntChannel,currentChannel:AntChannel,hasGatt:Boolean,retryPending:Boolean)=
        current!=null&&target.equals(current,true)&&channel==currentChannel&&(hasGatt||retryPending)
    fun locationEligible(api:Int,foregroundGrant:Boolean,phoneVisible:Boolean,backgroundGrant:Boolean,promoted:Boolean)=
        foregroundGrant&&(api<29||phoneVisible||backgroundGrant||promoted)
}
data class WakeDiagnostic(val source:String="—",val stage:String="等待打开车机/手机",val attempts:Int=0,val failures:Int=0,val failure:String="—",val gpsType:Boolean=false,val phonePresenceDeferrals:Int=0,val activeReuses:Int=0,val phoneFallbacks:Int=0,val lastDecision:String="—"){
    fun report()="MotoDash Auto Wake RC8.32\nsource=$source stage=$stage attempts=$attempts failures=$failures\nlastFailure=$failure gpsForeground=$gpsType\nphonePresenceDeferrals=$phonePresenceDeferrals activeReuses=$activeReuses phoneFallbacks=$phoneFallbacks decision=$lastDecision"
}
@SuppressLint("MissingPermission")
object AutoWake {
    val diagnostics=MutableStateFlow(WakeDiagnostic())
    val carVisible=MutableStateFlow(false)
    private val carTokens=mutableSetOf<Any>()
    private var lastRequestAt=-10000L
    private var lastSource:WakeSource?=null
    private var phoneSleepAt:Long?=null
    private val requestEpoch=java.util.concurrent.atomic.AtomicLong()
    private data class VehicleEvidence(val address:String,val at:Long,val scope:String)
    private var lastVehicleEvidence:VehicleEvidence?=null
    private val phoneHandler=Handler(Looper.getMainLooper())
    private var phoneProbe:ScanCallback?=null
    private var probeScanner:BluetoothLeScanner?=null
    private var probeTimeout:Runnable?=null
    private var manualStopAt:Long?=null
    internal fun invalidatePending(){requestEpoch.incrementAndGet();cancelPhoneProbe();lastVehicleEvidence=null;lastRequestAt=-10000L;manualStopAt=SystemClock.elapsedRealtime();markPhoneSleep()}
    internal fun phoneClosed(){cancelPhoneProbe()}
    private fun cancelPhoneProbe(){
        probeTimeout?.let{phoneHandler.removeCallbacks(it)};probeTimeout=null
        val cb=phoneProbe;phoneProbe=null
        val scanner=probeScanner;probeScanner=null
        if(cb!=null)runCatching{scanner?.stopScan(cb)}
    }
    private fun vehicle(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        .getString(VehicleProbeService.SAVED_ADDRESS,null)?.takeIf{BluetoothAdapter.checkBluetoothAddress(it)}
    private fun vehicleScope(c:Context,address:String)=NiuVehicleScope.resolve(c,address)?.let{it.profile+":"+it.binding}
    internal fun noteVehicleSignal(c:Context,address:String,at:Long){
        val scope=vehicleScope(c,address)?:return
        val now=SystemClock.elapsedRealtime()
        if(AutoWakePolicy.phoneSignalReady(address,address,at,now)&&at>=(lastVehicleEvidence?.at?:-1L))
            lastVehicleEvidence=VehicleEvidence(address,at,scope)
    }
    private fun evidence(c:Context,mac:String):VehicleEvidence?{
        val now=SystemClock.elapsedRealtime()
        val scope=vehicleScope(c,mac)?:return null
        val v=VehicleProbeService.state.value
        if(v.connected&&mac.equals(v.selectedAddress,true))return VehicleEvidence(mac,now,scope)
        return lastVehicleEvidence?.takeIf{it.scope==scope&&AutoWakePolicy.phoneSignalReady(mac,it.address,it.at,now)}
    }
    private fun probeVehicle(c:Context,mac:String,bms:String,scope:String,epoch:Long){
        if(phoneProbe!=null)return
        val scanner=runCatching{c.getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner}.getOrNull()
        if(scanner==null){stage("车辆信号探测不可用 · 保持待机");return}
        val started=SystemClock.elapsedRealtime()
        val cb=object:ScanCallback(){
            override fun onScanResult(callbackType:Int,result:ScanResult){phoneHandler.post{
                if(phoneProbe!==this)return@post
                val at=result.timestampNanos/1_000_000L
                val addr=runCatching{result.device.address}.getOrNull()
                val now=SystemClock.elapsedRealtime()
                if(at<started||result.rssi !in -127..0||!AutoWakePolicy.phoneSignalReady(mac,addr,at,now))return@post
                cancelPhoneProbe()
                if(!MonitorService.phoneVisible.value||epoch!=requestEpoch.get()||vehicle(c)!=mac||
                    saved(c)!=bms||vehicleScope(c,mac)!=scope)return@post
                val proof=VehicleEvidence(mac,at,scope)
                lastVehicleEvidence=proof
                requestInternal(c,WakeSource.PHONE,false,null,proof)
            }}
            override fun onScanFailed(errorCode:Int){phoneHandler.post{
                if(phoneProbe!==this)return@post
                cancelPhoneProbe()
                if(!MonitorService.data.value.active)diagnostics.update{it.copy(stage="车辆信号探测失败 · 保持待机",lastDecision="PHONE_SCAN_FAILED",failure="scan=$errorCode")}
            }}
        }
        phoneProbe=cb;probeScanner=scanner
        diagnostics.update{it.copy(stage="正在查找车辆信号",lastDecision="PHONE_SIGNAL_PROBE")}
        try{
            scanner.startScan(listOf(ScanFilter.Builder().setDeviceAddress(mac).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(),cb)
        }catch(e:Exception){
            cancelPhoneProbe();diagnostics.update{it.copy(stage="车辆信号探测不可用 · 保持待机",lastDecision="PHONE_SCAN_FAILED",failure=e.javaClass.simpleName)};return
        }
        probeTimeout=Runnable{
            if(phoneProbe===cb){
                cancelPhoneProbe()
                if(MonitorService.phoneVisible.value&&!MonitorService.data.value.active&&epoch==requestEpoch.get()&&
                    vehicle(c)==mac&&saved(c)==bms&&vehicleScope(c,mac)==scope){
                    val cached=evidence(c,mac)
                    if(cached!=null){requestInternal(c,WakeSource.PHONE,false,null,cached);return@Runnable}
                    diagnostics.update{it.copy(stage="未发现车辆 · 保持待机",lastDecision="PHONE_NO_SIGNAL")}
                }
            }
        }.also{phoneHandler.postDelayed(it,AutoWakePolicy.PHONE_SIGNAL_MS)}
    }
    internal fun phoneAdmission(c:Context,i:Intent):Boolean{
        if(i.getStringExtra("wake_source")!=WakeSource.PHONE.name||i.getBooleanExtra("wake_explicit",false))return true
        val mac=vehicle(c)?:return !i.hasExtra("phone_vehicle")
        return MonitorService.phoneVisible.value&&vehicleScope(c,mac)!=null&&
            vehicleScope(c,mac)==i.getStringExtra("phone_scope")&&
            AutoWakePolicy.phoneSignalReady(mac,i.getStringExtra("phone_vehicle"),i.getLongExtra("phone_vehicle_at",-1),SystemClock.elapsedRealtime())
    }
    internal fun currentRequest(intent:Intent)=!intent.hasExtra("wake_epoch")||intent.getLongExtra("wake_epoch",-1)==requestEpoch.get()
    fun markPhoneSleep(){phoneSleepAt=SystemClock.elapsedRealtime()}
    fun carOpened(context:Context,token:Any){
        if(!carTokens.add(token))return
        carVisible.value=true
        request(context,WakeSource.CAR)
    }
    fun carClosed(token:Any){carTokens.remove(token);carVisible.value=carTokens.isNotEmpty()}
    fun stage(message:String)=diagnostics.update{it.copy(stage=message)}
    fun failure(message:String){diagnostics.update{it.copy(stage=message,failures=it.failures+1,failure=message)}}
    fun gpsPromoted(value:Boolean)=diagnostics.update{it.copy(gpsType=value)}
    fun saved(context:Context)=context.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString("address",null)?.takeIf{BluetoothAdapter.checkBluetoothAddress(it)}
    fun bluetoothPermission(context:Context)=if(Build.VERSION.SDK_INT>=31)
        listOf(Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN).all{context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED}
        else context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
    fun request(context:Context,source:WakeSource,explicit:Boolean=false){
        requestInternal(context,source,explicit,null)
    }
    internal fun requestPresence(c:Context,generation:String,id:String,address:String,bms:String):PresenceWakeResult =
        requestInternal(c,WakeSource.PRESENCE,false,arrayOf(generation,id,address,bms))
    private fun requestInternal(context:Context,source:WakeSource,explicit:Boolean,presence:Array<String>?,phoneEvidence:VehicleEvidence?=null):PresenceWakeResult{
        val c=context.applicationContext
        if(source==WakeSource.PHONE)SmartPresence.recoverScan(c)
        val presenceEnabled=SmartPresence.supported()&&SmartPresence.settings(c).enabled
        val epoch=requestEpoch.get()
        val mac=if(source==WakeSource.PHONE&&!explicit)vehicle(c)else null
        val coolingAt=if(mac!=null)manualStopAt else phoneSleepAt
        if(source==WakeSource.PHONE&&!explicit&&ReconnectPolicy.phoneCooling(SystemClock.elapsedRealtime(),coolingAt)&&!MonitorService.data.value.active){
            diagnostics.update{it.copy(source=source.name,stage="离车休眠冷却 · 可手动连接",lastDecision="PHONE_COOLDOWN")};return PresenceWakeResult.DENIED
        }
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val enabled=AutoWakePolicy.automaticEnabled(source,explicit,p.getBoolean("auto_connect",true),p.getBoolean("aa_auto_wake",true),presence!=null&&presenceEnabled)
        val target=saved(c)
        val allowed=bluetoothPermission(c)
        val d=MonitorService.data.value
        // An active same-target collector can accept a presence window without restarting;
        // an active manual scan or different target is never overridden.
        val active=d.active&&(if(source==WakeSource.PRESENCE)
            !MonitorService.hasConnectionTarget.value||!PresenceVisitGate.sameBms(presence?.getOrNull(3),d.chosen)
            else if(source==WakeSource.PHONE&&!explicit)d.active else MonitorService.hasConnectionTarget.value)
        val decision=AutoWakePolicy.decide(enabled,target!=null,allowed,
            if(allowed)runCatching{c.getSystemService(BluetoothManager::class.java).adapter?.isEnabled==true}.getOrDefault(false) else false,
            LocalBackup.state.value.busy||ConfigBackup.state.value.busy||!AssetSwitchCoordinator.connectionAllowed(c)||
                (target!=null&&!AssetSwitchCoordinator.bmsAllowed(c,target)),active)
        diagnostics.update{it.copy(source=source.name,lastDecision=decision.name)}
        when(decision){
            WakeDecision.DISABLED->stage("自动连接已关闭")
            WakeDecision.BACKUP->stage("备份恢复中 · 暂不连接")
            WakeDecision.ALREADY_ACTIVE->{
                diagnostics.update{it.copy(stage="采集服务已运行 · 保留当前连接",activeReuses=it.activeReuses+1,
                    phonePresenceDeferrals=it.phonePresenceDeferrals+if(AutoWakePolicy.phoneDefersToPresence(source,explicit,presenceEnabled&&active))1 else 0)}
                return PresenceWakeResult.ALREADY_ACTIVE
            }
            WakeDecision.NO_DEVICE->stage("请先在手机保存 BMS")
            WakeDecision.NO_PERMISSION->stage("需要手机蓝牙权限")
            WakeDecision.BLUETOOTH_OFF->stage("请开启手机蓝牙")
            WakeDecision.START->{
                val scope=mac?.let{vehicleScope(c,it)}
                val proof=if(mac!=null)phoneEvidence?:evidence(c,mac) else null
                if(mac!=null){
                    if(!MonitorService.phoneVisible.value||scope==null||target==null){
                        cancelPhoneProbe();stage("车辆绑定未就绪 · 保持待机");return PresenceWakeResult.DENIED
                    }
                    if(proof?.scope!=scope||!AutoWakePolicy.phoneSignalReady(mac,proof?.address,proof?.at?:-1,SystemClock.elapsedRealtime())){
                        if(phoneEvidence!=null){stage("车辆信号已过期 · 保持待机");return PresenceWakeResult.DENIED}
                        probeVehicle(c,mac,target,scope,epoch);return PresenceWakeResult.DENIED
                    }
                    cancelPhoneProbe()
                }
                val now=SystemClock.elapsedRealtime()
                if(!explicit&&lastSource==source&&now-lastRequestAt in 0..1800){diagnostics.update{it.copy(lastDecision="DUPLICATE_REQUEST")};return PresenceWakeResult.DENIED}
                lastRequestAt=now;lastSource=source
                val fallback=source==WakeSource.PHONE&&presenceEnabled&&!explicit
                diagnostics.update{it.copy(stage=if(proof!=null)"已发现车辆 · 正在连接 BMS" else if(fallback)"智能唤醒未建立采集 · 手机兜底连接" else "正在唤醒采集服务",attempts=it.attempts+1,
                    phoneFallbacks=it.phoneFallbacks+if(fallback)1 else 0,lastDecision=if(proof!=null)"PHONE_VEHICLE_SIGNAL" else if(fallback)"PHONE_FALLBACK" else "START")}
                try{
                    val intent=Intent(c,MonitorService::class.java).setAction(MonitorService.AUTO_CONNECT).putExtra("wake_source",source.name).putExtra("wake_explicit",explicit).putExtra("wake_epoch",epoch).putExtra("wake_target",target)
                    if(proof!=null)intent.putExtra("phone_vehicle",proof.address).putExtra("phone_vehicle_at",proof.at).putExtra("phone_scope",scope)
                    if(presence!=null)intent.putExtra(SmartPresence.GENERATION,presence[0]).putExtra(SmartPresence.REQUEST,presence[1]).putExtra(SmartPresence.TARGET,presence[2]).putExtra("presence_bms",presence[3])
                    ContextCompat.startForegroundService(c,intent)
                    return PresenceWakeResult.REQUESTED
                }catch(ex:Exception){
                    lastRequestAt=-10000L;failure("后台启动被系统拒绝 · "+ex.javaClass.simpleName)
                    if(source==WakeSource.CAR)notifyFallback(c)
                    if(source==WakeSource.PRESENCE&&ex !is SecurityException&&ex !is IllegalStateException)return PresenceWakeResult.UNCERTAIN
                }
            }
        }
        return PresenceWakeResult.DENIED
    }
    fun notifyFallback(c:Context){
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return
        runCatching{
            val nm=c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("auto_wake","车机自动唤醒",NotificationManager.IMPORTANCE_DEFAULT))
            val open=PendingIntent.getActivity(c,40,Intent(c,MainActivity::class.java).putExtra("wake_retry",true),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(40,Notification.Builder(c,"auto_wake").setSmallIcon(R.drawable.ic_dash).setContentTitle("MotoDash 需要启动监控").setContentText("系统限制后台启动，请停车后点击恢复").setContentIntent(open).setAutoCancel(true).build())
        }
    }
}


