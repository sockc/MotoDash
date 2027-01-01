package com.sockc.motodash

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.annotation.SuppressLint
import java.util.Locale
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class BmsPhoneMode(val title:String,val description:String){
    SMART("智能靠近","确认靠近车辆后自动连接"),
    SIGNAL("车辆信号","车辆已连接或收到有效广播后连接"),
    DIRECT("直接连接","打开 Dash 即尝试连接");
    companion object{
        fun resolve(raw:String?,hasVehicle:Boolean):BmsPhoneMode=
            if(!hasVehicle)DIRECT else entries.firstOrNull{it.name==raw}?:SMART
    }
}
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
    fun phoneEvidenceAllowed(mode:BmsPhoneMode,near:Boolean,signal:Boolean,connected:Boolean)=when(mode){
        BmsPhoneMode.SMART->near
        BmsPhoneMode.SIGNAL->signal||connected
        BmsPhoneMode.DIRECT->true
    }
    fun shouldConnect(target:String?,current:String?,scanning:Boolean)=target!=null&&current==null&&!scanning
    // Only a real active connection target can justify phone reuse, not an enabled setting.
    fun phoneDefersToPresence(source:WakeSource,explicit:Boolean,presenceActive:Boolean)=
        source==WakeSource.PHONE&&!explicit&&presenceActive
    fun reuseBms(target:String,current:String?,channel:AntChannel,currentChannel:AntChannel,hasGatt:Boolean,retryPending:Boolean)=
        current!=null&&target.equals(current,true)&&channel==currentChannel&&(hasGatt||retryPending)
    fun locationEligible(api:Int,foregroundGrant:Boolean,phoneVisible:Boolean,backgroundGrant:Boolean,promoted:Boolean)=
        foregroundGrant&&(api<29||phoneVisible||backgroundGrant||promoted)
}
data class WakeDiagnostic(val source:String="—",val stage:String="等待打开车机/手机",val attempts:Int=0,val failures:Int=0,val failure:String="—",val gpsType:Boolean=false,val phonePresenceDeferrals:Int=0,val activeReuses:Int=0,val phoneFallbacks:Int=0,val lastDecision:String="—",val phoneMode:String="—",val phoneEvidence:String="—",val projection:String="UNKNOWN",val carScreen:Boolean=false,val carConnected:Boolean=false,val receipts:Map<WakeSource,WakeSourceReceipt> = emptyMap(),val phoneObservation:String="IDLE",val phoneBeaconFresh:Boolean=false,val phoneNearFresh:Boolean=false,val phoneEvidenceAtMs:Long?=null,val staleReceipts:Int=0){
    fun report()="MotoDash Auto Wake V${BuildConfig.VERSION_NAME}\nsource=$source stage=$stage attempts=$attempts failures=$failures\nlastFailure=$failure gpsForeground=$gpsType\nphonePresenceDeferrals=$phonePresenceDeferrals activeReuses=$activeReuses phoneFallbacks=$phoneFallbacks decision=$lastDecision mode=$phoneMode evidence=$phoneEvidence observation=$phoneObservation beaconFreshAtLastCheck=$phoneBeaconFresh nearFreshAtLastCheck=$phoneNearFresh evidenceCheckAtMs=${phoneEvidenceAtMs?:-1} staleReceipts=$staleReceipts\nAA projection=$projection screen=$carScreen connected=$carConnected\n"+WakeSource.entries.joinToString("\n"){s->val r=receipts[s]?:WakeSourceReceipt();"$s decision=${r.decision} atElapsedMs=${r.atMs} requests=${r.requests} failures=${r.failures}"}
}
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
object AutoWake {
    val diagnostics=MutableStateFlow(WakeDiagnostic())
    val carVisible=MutableStateFlow(false)
    private val carTokens=mutableSetOf<Any>()
    private val main by lazy{Handler(Looper.getMainLooper())}
    private var aaState=AaWakeState()
    private var projectionSource:LiveData<Int>?=null
    private var projectionStarted=false
    private var carWakeRequestEpoch=-1L
    private var carWakeTarget:String?=null
    private var carScreenRetryUsed=false
    private val dispatchFence=WakeDispatchFence()
    private var phoneSleepAt:Long?=null
    private val requestEpoch=java.util.concurrent.atomic.AtomicLong()
    @Volatile private var phoneEntry=0L
    @Volatile private var phoneAttempted=false
    private var manualStopAt:Long?=null
    private var phoneWait:PhoneWakeIdentity?=null
    private class PhoneWindow(val identity:PhoneWakeIdentity,val until:Long,var threshold:Int,var confirmMs:Long){
        var proximity=PresenceProximity(false)
        fun ensurePolicy(settings:SmartPresence.Settings){
            val duration=settings.seconds*1000L
            if(threshold!=settings.threshold||confirmMs!=duration){
                threshold=settings.threshold;confirmMs=duration;proximity=PresenceProximity(false)
            }
        }
        fun resetRadio(){proximity=PresenceProximity(false)}
    }
    private var phoneWindow:PhoneWindow?=null
    private val phoneScope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private var phoneLinkJob:Job?=null
    private var phoneReview:Runnable?=null
    private var phoneAcl:Pair<Context,BroadcastReceiver>?=null
    private class BeaconScan(val identity:PhoneWakeIdentity,val scanner:BluetoothLeScanner,val callback:ScanCallback)
    private val phoneScanLock=Any()
    @Volatile private var phoneScan:BeaconScan?=null
    fun vehicle(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        .getString(VehicleProbeService.SAVED_ADDRESS,null)?.takeIf{BluetoothAdapter.checkBluetoothAddress(it)}
    private fun scope(c:Context,mac:String)=NiuVehicleScope.resolve(c,mac)?.let{it.profile+":"+it.binding}
    private fun modeKey(c:Context,bms:String)=if(AssetCaptureRuntime.ENABLED)AssetAutomationProfiles.modeCacheKey(c)
        else "phone_bms_mode_"+bms.uppercase(Locale.ROOT)
    fun phoneMode(c:Context,bms:String?=saved(c)):BmsPhoneMode=BmsPhoneMode.resolve(
        bms?.let{modeKey(c,it)}?.let{c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(it,null)},vehicle(c)!=null)
    fun setPhoneMode(c:Context,bms:String,mode:BmsPhoneMode){
        if(!PresenceVisitGate.sameBms(bms,saved(c)))return
        val key=modeKey(c,bms)?:return
        c.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit().putString(key,mode.name).apply()
        phoneConfigChanged()
    }
    fun phoneConfigChanged(){phoneEntry++;clearPhoneWait();phoneAttempted=true}
    fun phoneClosed(){phoneEntry++;clearPhoneWait();phoneAttempted=false}
    private fun matchingConnected(c:Context,mac:String):Boolean{
        if(!bluetoothPermission(c))return false
        val v=VehicleProbeService.state.value
        if(v.connected&&mac.equals(v.selectedAddress,true))return true
        return runCatching{c.getSystemService(BluetoothManager::class.java)
            .getConnectedDevices(BluetoothProfile.GATT).any{mac.equals(it.address,true)}}.getOrDefault(false)
    }
    private fun phoneIdentityCurrent(c:Context,identity:PhoneWakeIdentity)=identity.matches(vehicle(c),saved(c),
        vehicle(c)?.let{scope(c,it)},phoneMode(c),phoneEntry,requestEpoch.get())
    private fun stopPhoneScan(expected:PhoneWakeIdentity?=null){
        synchronized(phoneScanLock){
            val scan=phoneScan?:return
            if(expected!=null&&scan.identity!=expected)return
            phoneScan=null
            runCatching{scan.scanner.stopScan(scan.callback)}
        }
    }
    /** Before background presence submits its address-filtered registration,
     * release the same-address phone-only scanner. No concurrent fallback scans. */
    internal fun releasePhoneBeaconForBackground(mac:String){
        val scan=phoneScan?:return
        if(scan.identity.vehicle.equals(mac,true))stopPhoneScan(scan.identity)
    }
    private fun clearPhoneWait(retainProof:Boolean=false){
        phoneWait=null
        stopPhoneScan()
        phoneReview?.let{main.removeCallbacks(it)};phoneReview=null
        phoneLinkJob?.cancel();phoneLinkJob=null
        phoneAcl?.let{(ctx,receiver)->runCatching{ctx.unregisterReceiver(receiver)}};phoneAcl=null
        if(!retainProof)phoneWindow=null
        diagnostics.update{it.copy(phoneObservation=if(retainProof)"EVIDENCE_USED" else "IDLE",
            phoneBeaconFresh=if(retainProof)it.phoneBeaconFresh else false,phoneNearFresh=if(retainProof)it.phoneNearFresh else false,phoneEvidenceAtMs=if(retainProof)it.phoneEvidenceAtMs else null)}
    }
    private fun startPhoneBeacon(c:Context,w:PhoneWakeIdentity){
        if(phoneWait!=w||phoneWindow?.identity!=w||!MonitorService.phoneVisible.value||!phoneIdentityCurrent(c,w)||
            !bluetoothPermission(c)||SmartPresence.phoneObservationRegistered(c,w.vehicle))return
        val scanner=runCatching{c.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner}.getOrNull()?:return
        val cb=object:ScanCallback(){
            override fun onScanResult(type:Int,result:ScanResult){main.post{phoneBeacon(c,w,this,result)}}
            override fun onBatchScanResults(results:MutableList<ScanResult>){main.post{results.sortedBy{it.timestampNanos}.takeLast(64).forEach{phoneBeacon(c,w,this,it)}}}
            override fun onScanFailed(errorCode:Int){main.post{
                if(phoneScan?.callback===this){stopPhoneScan(w);diagnostics.update{it.copy(phoneObservation="PHONE_SCAN_FAILED_"+errorCode)}}
            }}
        }
        synchronized(phoneScanLock){
            if(phoneScan!=null)return
            phoneScan=BeaconScan(w,scanner,cb)
            try{
                scanner.startScan(listOf(ScanFilter.Builder().setDeviceAddress(w.vehicle).build()),
                    ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).setReportDelay(0).build(),cb)
                diagnostics.update{it.copy(phoneObservation="PHONE_FILTERED_SCAN")}
            }catch(e:Exception){
                phoneScan=null
                diagnostics.update{it.copy(phoneObservation="PHONE_SCAN_REJECTED_"+e.javaClass.simpleName)}
            }
        }
        if(SmartPresence.phoneObservationRegistered(c,w.vehicle))stopPhoneScan(w)
    }
    private fun phoneBeacon(c:Context,w:PhoneWakeIdentity,callback:ScanCallback,r:ScanResult){
        val scan=phoneScan
        val window=phoneWindow?:return
        val now=SystemClock.elapsedRealtime()
        if(scan?.callback!==callback||phoneWait!=w||window.identity!=w||now>=window.until||
            !MonitorService.phoneVisible.value||!phoneIdentityCurrent(c,w)||!bluetoothPermission(c))return
        val actual=runCatching{r.device.address}.getOrNull()
        val at=r.timestampNanos/1_000_000L
        if(!PhoneWakeEvidencePolicy.validPacket(w.vehicle,actual,now,at,r.rssi))return
        val settings=SmartPresence.settings(c);window.ensurePolicy(settings)
        window.proximity.sample(at,r.rssi,window.threshold,window.confirmMs)
        onPresenceEvidence(c)
    }
    private fun startPhoneWait(c:Context,w:PhoneWakeIdentity){
        if(phoneWait==w&&phoneWindow?.identity==w)return
        clearPhoneWait()
        phoneWait=w
        val setting=SmartPresence.settings(c)
        val window=PhoneWindow(w,SystemClock.elapsedRealtime()+PhoneWakeEvidencePolicy.observationDuration(setting.seconds),setting.threshold,setting.seconds*1000L)
        phoneWindow=window
        // Observe only the selected vehicle connection edge while this phone
        // entry is visible. No new GATT or root initialization is requested.
        phoneLinkJob=phoneScope.launch{
            VehicleProbeService.state.map{it.connected&&w.vehicle.equals(it.selectedAddress,true)}.distinctUntilChanged().collect{
                if(it&&phoneWait==w)onPresenceEvidence(c)
            }
        }
        val acl=object:BroadcastReceiver(){
            override fun onReceive(context:Context,intent:Intent){
                if(phoneWait!=w)return
                if(intent.action==BluetoothAdapter.ACTION_STATE_CHANGED){
                    if(intent.getIntExtra(BluetoothAdapter.EXTRA_STATE,-1) in setOf(BluetoothAdapter.STATE_OFF,BluetoothAdapter.STATE_TURNING_OFF)){
                        window.resetRadio();stopPhoneScan(w)
                        diagnostics.update{it.copy(phoneObservation="PHONE_RADIO_OFF",phoneBeaconFresh=false,phoneNearFresh=false,phoneEvidenceAtMs=null)}
                    }
                    return
                }
                if(intent.action!=BluetoothDevice.ACTION_ACL_CONNECTED||!bluetoothPermission(c))return
                val device=runCatching{
                    if(Build.VERSION.SDK_INT>=33)intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE,BluetoothDevice::class.java)
                    else intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                }.getOrNull()
                if(runCatching{w.vehicle.equals(device?.address,true)}.getOrDefault(false))
                    onPresenceEvidence(c) // broadcast itself is never connection proof
            }
        }
        runCatching{ContextCompat.registerReceiver(c,acl,IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED).apply{addAction(BluetoothAdapter.ACTION_STATE_CHANGED)},ContextCompat.RECEIVER_EXPORTED)}
            .onSuccess{phoneAcl=c to acl}
        val review=object:Runnable{
            override fun run(){
                if(phoneWait!=w||!MonitorService.phoneVisible.value||!phoneIdentityCurrent(c,w)||!bluetoothPermission(c)){
                    if(phoneWait==w)clearPhoneWait()
                    return
                }
                if(MonitorService.data.value.active){
                    phoneAttempted=true;clearPhoneWait();recordSource(WakeSource.PHONE,"PHONE_ACTIVE_REUSE");return
                }
                onPresenceEvidence(c)
                if(phoneWait!=w)return
                if(SystemClock.elapsedRealtime()>=window.until){
                    stopPhoneScan(w);phoneReview=null
                    diagnostics.update{it.copy(phoneObservation="PHONE_SCAN_WINDOW_ENDED",phoneBeaconFresh=false,phoneNearFresh=false)}
                    return
                }
                val radio=runCatching{c.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled==true}.getOrDefault(false)
                if(!radio){window.resetRadio();stopPhoneScan(w);diagnostics.update{it.copy(phoneObservation="PHONE_RADIO_OFF",phoneBeaconFresh=false,phoneNearFresh=false,phoneEvidenceAtMs=null)}}
                else if(SmartPresence.phoneObservationRegistered(c,w.vehicle)){
                    stopPhoneScan(w);diagnostics.update{it.copy(phoneObservation="REUSE_PRESENCE_SCAN")}
                }else if(phoneScan==null&&diagnostics.value.phoneObservation.let{!it.startsWith("PHONE_SCAN_FAILED")&&!it.startsWith("PHONE_SCAN_REJECTED")})
                    startPhoneBeacon(c,w)
                main.postDelayed(this,1000L)
            }
        }
        phoneReview=review;main.post(review)
    }
    private fun evidence(c:Context,mac:String?,mode:BmsPhoneMode):String?{
        if(mode==BmsPhoneMode.DIRECT)return "DIRECT"
        if(mac==null||scope(c,mac)==null||!bluetoothPermission(c)||
            !runCatching{c.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled==true}.getOrDefault(false))return null
        val now=SystemClock.elapsedRealtime()
        val settings=SmartPresence.settings(c)
        val local=phoneWindow?.takeIf{phoneIdentityCurrent(c,it.identity)}?.let{it.ensurePolicy(settings);it.proximity}
        val localNear=mode==BmsPhoneMode.SMART&&local?.freshNear(now,settings.seconds*1000L)==true
        val localSignal=mode==BmsPhoneMode.SIGNAL&&local?.freshSignal(now)==true
        val near=mode==BmsPhoneMode.SMART&&SmartPresence.phoneEvidence(c,mac,true,now)
        val connected=mode==BmsPhoneMode.SIGNAL&&matchingConnected(c,mac)
        val signal=mode==BmsPhoneMode.SIGNAL&&SmartPresence.phoneEvidence(c,mac,false,now)
        diagnostics.update{it.copy(phoneBeaconFresh=signal||localSignal,phoneNearFresh=near||localNear,phoneEvidenceAtMs=now)}
        if(!AutoWakePolicy.phoneEvidenceAllowed(mode,near||localNear,signal||localSignal,connected))return null
        return when{near->"CONFIRMED_NEAR";localNear->"PHONE_CONFIRMED_NEAR";connected->"GATT_CONNECTED";signal->"FRESH_SIGNAL";else->"PHONE_FRESH_SIGNAL"}
    }
    internal fun onPresenceEvidence(c:Context){
        val w=phoneWait?:return
        if(!MonitorService.phoneVisible.value||phoneAttempted||!phoneIdentityCurrent(c,w)){
            clearPhoneWait();return
        }
        if(MonitorService.data.value.active){phoneAttempted=true;clearPhoneWait();recordSource(WakeSource.PHONE,"PHONE_ACTIVE_REUSE");return}
        if(evidence(c,w.vehicle,w.mode)!=null)requestInternal(c,WakeSource.PHONE,false,null)
    }
    internal fun phoneAdmission(c:Context,i:Intent):Boolean{
        if(i.getStringExtra("wake_source")!=WakeSource.PHONE.name||i.getBooleanExtra("wake_explicit",false))return true
        val mode=phoneMode(c);val mac=vehicle(c)
        return MonitorService.phoneVisible.value&&i.getLongExtra("phone_entry",-1)==phoneEntry&&
            i.getStringExtra("phone_mode")==mode.name&&i.getStringExtra("phone_vehicle")==mac&&
            (mac==null||scope(c,mac)==i.getStringExtra("phone_scope"))&&evidence(c,mac,mode)!=null
    }
    internal fun invalidatePending(manualStop:Boolean=true){
        // Asset cache replay can call from its worker. Fence all old callbacks
        // immediately, stop the exact scan, then serialize UI/receipt teardown.
        val epoch=requestEpoch.incrementAndGet()
        stopPhoneScan()
        val apply=Runnable{
            if(requestEpoch.get()!=epoch)return@Runnable
            phoneConfigChanged();dispatchFence.reset()
            if(manualStop){manualStopAt=SystemClock.elapsedRealtime();markPhoneSleep()}
            else {manualStopAt=null;phoneSleepAt=null}
        }
        if(Looper.myLooper()==Looper.getMainLooper())apply.run() else main.post(apply)
    }
    internal fun manualCooldown(now:Long)=ReconnectPolicy.phoneCooling(now,manualStopAt)
    internal fun currentRequest(intent:Intent)=!intent.hasExtra("wake_epoch")||intent.getLongExtra("wake_epoch",-1)==requestEpoch.get()
    fun markPhoneSleep(){phoneSleepAt=SystemClock.elapsedRealtime()}
    /** Application lifetime observer; independent of MonitorService and no
     * extra service, BLE scan, Surface or animation work. Main-thread only. */
    fun initializeProjection(context:Context){
        if(projectionStarted)return
        projectionStarted=true
        val app=context.applicationContext
        runCatching{
            projectionSource=CarConnection(app).type.also{source->
                source.observeForever(Observer<Int>{value->updateCarLink(app,projected=value==CarConnection.CONNECTION_TYPE_PROJECTION)})
            }
        }.onFailure{recordSource(WakeSource.CAR,"PROJECTION_OBSERVER_FAILED:"+it.javaClass.simpleName,failure=true)}
    }
    private var carApp:Context?=null
    private fun updateCarLink(context:Context,projected:Boolean?=aaState.projected){
        val app=context.applicationContext
        carApp=app
        val old=aaState
        aaState=old.update(projected,carTokens.isNotEmpty())
        carVisible.value=aaState.screen
        MonitorService.data.update{it.copy(aaConnected=aaState.connected)}
        diagnostics.update{it.copy(projection=when(aaState.projected){true->"CONNECTED";false->"DISCONNECTED";null->"UNKNOWN"},carScreen=aaState.screen,carConnected=aaState.connected)}
        if(!old.connected&&aaState.connected){
            // Post after the Screen lifecycle callback: no synchronous database
            // admission or GATT work in Surface registration.
            val ticket=aaState.epoch
            val request=requestEpoch.get()
            val target=saved(app)
            carWakeRequestEpoch=request;carWakeTarget=target;carScreenRetryUsed=aaState.screen
            recordSource(WakeSource.CAR,"CONNECTION_EDGE")
            main.post{carWake(app,ticket,request,target,0)}
        }else if(old.connected&&!aaState.connected)recordSource(WakeSource.CAR,"DISCONNECTED")
        else if(old.connected&&!old.screen&&aaState.screen)
            maybeRetryCarAfterScreen(app,diagnostics.value.receipts[WakeSource.CAR]?.decision.orEmpty())
    }
    private fun maybeRetryCarAfterScreen(c:Context,decision:String){
        // Projection may deliver first, screen eligibility and rejection can
        // arrive in either order. Consume the one screen retry only on failure.
        if(!AaWakeState.screenRetryEligible(aaState.screen,carScreenRetryUsed,carWakeRequestEpoch==requestEpoch.get(),carWakeTarget==saved(c),decision))return
        carScreenRetryUsed=true
        val ticket=aaState.epoch;val epoch=carWakeRequestEpoch;val target=carWakeTarget
        main.postDelayed({if(aaState.screen)carWake(c,ticket,epoch,target,0)},1800L)
    }
    private fun carWake(c:Context,ticket:Long,epoch:Long,target:String?,attempt:Int){
        if(!aaState.accepts(ticket)||epoch!=requestEpoch.get()||saved(c)!=target)return
        if(AssetRuntimeCutover.status==AssetRuntimeCutover.Phase.STARTING){
            recordSource(WakeSource.CAR,"WAIT_ASSET_STARTUP")
            val delay=AaWakeState.startupDelay(attempt)
            if(delay!=null)main.postDelayed({carWake(c,ticket,epoch,target,attempt+1)},delay)
            else recordSource(WakeSource.CAR,"ASSET_STARTUP_TIMEOUT")
            return
        }
        requestInternal(c,WakeSource.CAR,false,null)
    }
    fun carOpened(context:Context,token:Any){
        if(!carTokens.add(token))return
        updateCarLink(context)
    }
    fun carClosed(token:Any){
        if(!carTokens.remove(token))return
        carApp?.let{updateCarLink(it)}
    }
    internal fun carAdmission(i:Intent):Boolean=
        i.getStringExtra("wake_source")!=WakeSource.CAR.name||i.getBooleanExtra("wake_explicit",false)||
            aaState.accepts(i.getLongExtra("wake_car_epoch",-1L))
    internal fun assetStartupReady(c:Context){
        SmartPresence.resumeRegistration(c,"资产核验完成")
        if(MonitorService.phoneVisible.value&&!phoneAttempted){
            val epoch=requestEpoch.get()
            main.post{if(epoch==requestEpoch.get()&&MonitorService.phoneVisible.value&&!phoneAttempted)request(c,WakeSource.PHONE)}
        }
    }
    internal fun recordSource(source:WakeSource,decision:String,request:Boolean=false,failure:Boolean=false){
        diagnostics.update{it.copy(receipts=it.receipts.recordWake(source,decision,SystemClock.elapsedRealtime(),request,failure))}
    }
    internal fun serviceReceipt(i:Intent?,result:String){
        if(i==null)return
        val source=WakeSource.entries.firstOrNull{it.name==i.getStringExtra("wake_source")}?:return
        val explicit=i.getBooleanExtra("wake_explicit",false)
        val stale=!currentRequest(i)||!explicit&&when(source){
            WakeSource.CAR->i.hasExtra("wake_car_epoch")&&!aaState.accepts(i.getLongExtra("wake_car_epoch",-1L))
            WakeSource.PHONE->i.hasExtra("phone_entry")&&i.getLongExtra("phone_entry",-1L)!=phoneEntry
            WakeSource.PRESENCE->false
        }
        if(stale){diagnostics.update{it.copy(staleReceipts=it.staleReceipts+1)};return}
        recordSource(source,result)
        if(source==WakeSource.CAR)carApp?.let{maybeRetryCarAfterScreen(it,result)}
    }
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
    private fun requestInternal(context:Context,source:WakeSource,explicit:Boolean,presence:Array<String>?):PresenceWakeResult{
        val c=context.applicationContext
        if(source==WakeSource.PHONE&&!phoneAttempted)SmartPresence.resumeRegistration(c,"手机打开")
        val presenceEnabled=SmartPresence.supported()&&SmartPresence.settings(c).enabled
        val epoch=requestEpoch.get()
        val normalPhone=source==WakeSource.PHONE&&!explicit
        val mode=phoneMode(c)
        val mac=vehicle(c)
        val coolingAt=if(normalPhone&&mode!=BmsPhoneMode.DIRECT)manualStopAt else phoneSleepAt
        if(normalPhone&&ReconnectPolicy.phoneCooling(SystemClock.elapsedRealtime(),coolingAt)&&!MonitorService.data.value.active){
            diagnostics.update{it.copy(source=source.name,stage="离车休眠冷却 · 可手动连接",lastDecision="PHONE_COOLDOWN")};recordSource(source,"PHONE_COOLDOWN");return PresenceWakeResult.DENIED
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
            else if(normalPhone)true else MonitorService.hasConnectionTarget.value)
        val decision=AutoWakePolicy.decide(enabled,target!=null,allowed,
            if(allowed)runCatching{c.getSystemService(BluetoothManager::class.java).adapter?.isEnabled==true}.getOrDefault(false) else false,
            LocalBackup.state.value.busy||ConfigBackup.state.value.busy||!AssetSwitchCoordinator.connectionAllowed(c)||
                (target!=null&&!AssetSwitchCoordinator.bmsAllowed(c,target)),active)
        diagnostics.update{it.copy(source=source.name,lastDecision=decision.name,phoneMode=mode.name)}
        recordSource(source,decision.name)
        when(decision){
            WakeDecision.DISABLED->stage("自动连接已关闭")
            WakeDecision.BACKUP->{val reason=when{AssetRuntimeCutover.status==AssetRuntimeCutover.Phase.STARTING->"资产启动核验";LocalBackup.state.value.busy||ConfigBackup.state.value.busy->"备份恢复中";!AssetSwitchCoordinator.connectionAllowed(c)->"资产采集未就绪 / 操作中";else->"当前 BMS 归属未通过"};stage(reason+" · 暂不连接");recordSource(source,reason)}
            WakeDecision.ALREADY_ACTIVE->{
                if(normalPhone){clearPhoneWait();phoneAttempted=true}
                diagnostics.update{it.copy(stage="采集服务已运行 · 保留当前连接",activeReuses=it.activeReuses+1,
                    phonePresenceDeferrals=it.phonePresenceDeferrals+if(AutoWakePolicy.phoneDefersToPresence(source,explicit,presenceEnabled&&active))1 else 0)}
                return PresenceWakeResult.ALREADY_ACTIVE
            }
            WakeDecision.NO_DEVICE->stage("请先在手机保存 BMS")
            WakeDecision.NO_PERMISSION->stage("需要手机蓝牙权限")
            WakeDecision.BLUETOOTH_OFF->stage("请开启手机蓝牙")
            WakeDecision.START->{
                if(normalPhone&&(!MonitorService.phoneVisible.value||phoneAttempted)){recordSource(source,"PHONE_ENTRY_CLOSED_OR_USED");return PresenceWakeResult.DENIED}
                val proof=if(normalPhone)evidence(c,mac,mode)else "INDEPENDENT"
                if(normalPhone&&proof==null){
                    val binding=mac?.let{scope(c,it)}
                    if(mac!=null&&target!=null&&binding!=null)startPhoneWait(c,PhoneWakeIdentity(mac,target,binding,mode,phoneEntry,epoch))
                    else clearPhoneWait()
                    diagnostics.update{it.copy(stage=if(mode==BmsPhoneMode.SMART)"等待智能靠近" else "等待车辆信号",lastDecision="PHONE_WAIT",phoneEvidence="NONE")}
                    recordSource(source,"PHONE_WAIT_"+mode.name)
                    return PresenceWakeResult.DENIED
                }
                val now=SystemClock.elapsedRealtime()
                val key=WakeDispatchKey(source,epoch,requireNotNull(target),when(source){WakeSource.PHONE->phoneEntry;WakeSource.CAR->aaState.epoch;WakeSource.PRESENCE->0L},presence?.getOrNull(1))
                if(!explicit&&dispatchFence.duplicate(key,now)){diagnostics.update{it.copy(lastDecision="DUPLICATE_REQUEST")};recordSource(source,"DUPLICATE_REQUEST");return PresenceWakeResult.DENIED}
                dispatchFence.dispatched(key,now)
                if(normalPhone){clearPhoneWait(retainProof=true);phoneAttempted=true}
                val fallback=source==WakeSource.PHONE&&presenceEnabled&&!explicit
                diagnostics.update{it.copy(stage=if(normalPhone)"${mode.title} · 正在连接 BMS" else "正在唤醒采集服务",attempts=it.attempts+1,
                    phoneFallbacks=it.phoneFallbacks+if(fallback)1 else 0,lastDecision=if(normalPhone)"PHONE_"+mode.name else "START",phoneEvidence=proof?:"NONE")}
                try{
                    val intent=Intent(c,MonitorService::class.java).setAction(MonitorService.AUTO_CONNECT).putExtra("wake_source",source.name).putExtra("wake_explicit",explicit).putExtra("wake_epoch",epoch).putExtra("wake_target",target)
                    if(source==WakeSource.CAR)intent.putExtra("wake_car_epoch",aaState.epoch)
                    if(normalPhone)intent.putExtra("phone_entry",phoneEntry).putExtra("phone_mode",mode.name).putExtra("phone_vehicle",mac).putExtra("phone_scope",mac?.let{scope(c,it)})
                    if(presence!=null)intent.putExtra(SmartPresence.GENERATION,presence[0]).putExtra(SmartPresence.REQUEST,presence[1]).putExtra(SmartPresence.TARGET,presence[2]).putExtra("presence_bms",presence[3])
                    ContextCompat.startForegroundService(c,intent)
                    recordSource(source,"SERVICE_REQUESTED",request=true)
                    return PresenceWakeResult.REQUESTED
                }catch(ex:Exception){
                    dispatchFence.rejected(key);failure("后台启动被系统拒绝 · "+ex.javaClass.simpleName)
                    recordSource(source,"SERVICE_START_REJECTED:"+ex.javaClass.simpleName,request=true,failure=true)
                    if(source==WakeSource.CAR){maybeRetryCarAfterScreen(c,"SERVICE_START_REJECTED:"+ex.javaClass.simpleName);notifyFallback(c)}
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


