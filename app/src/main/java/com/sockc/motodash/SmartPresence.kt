package com.sockc.motodash

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/**
 * The 0.2 lab policy is now admitted only for the current saved, bonded vehicle.
 * An explicit address-filtered OS scan can deliver even without a resident Dash process.
 * Local consent and visit tokens never enter portable backup data.
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
internal object SmartPresence {
    private const val FILE="smart_presence_local_v1"
    internal const val ACTION="com.sockc.motodash.PRESENCE_SCAN"
    internal const val GENERATION="presence_generation"
    internal const val REQUEST="presence_request"
    internal const val TARGET="presence_target"
    private const val ADDRESS="address"
    private const val SCOPE="binding"
    private const val BMS="bound_bms"
    private const val REGISTERED="scan_registered"
    private const val OBSERVING="cdm_observing"
    private const val ENABLED="enabled"
    private const val REBOOT="reboot"
    private const val AA="aa_coop"
    private const val THRESHOLD="threshold"
    private const val CONFIRM="seconds"
    private const val REQUEST_CODE=8313
    const val VEHICLE_WINDOW_MS=180_000L
    data class Settings(val enabled:Boolean,val threshold:Int,val seconds:Int,val reboot:Boolean,val aa:Boolean)
    data class SafeDiagnostic(val enabled:Boolean,val permission:Boolean,val radio:Boolean?,val registrationSaved:Boolean,val scanTokenPresent:Boolean?,
        val observationRequested:Boolean,val associationActual:Boolean?,val observationRequestedThisGeneration:Boolean,
        val threshold:Int,val confirmSeconds:Int,val near:Boolean,val signal:Boolean,val filteredRssi:Double?,val visit:String,val requests:Int,val lastReason:String)
    @Volatile private var observedGeneration:String?=null
    @Volatile private var associationKnown:Boolean?=null
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    val status=MutableStateFlow("等待配置")
    private var policy:PresenceProximity?=null
    private var policyGeneration=""
    private var restartProximity:PresenceProximity?=null
    @Volatile private var invalidConsent=false
    private var lastRadioLog=-1L
    private var lastMonitorState=""
    private var diagnosticVisit=""
    private data class Warmup(val generation:String,val address:String,val start:Long,val until:Long)
    @Volatile private var warmup:Warmup?=null
    private val milestones=PresenceWindowPolicy.Milestones()
    private val recoveryHandler=Handler(Looper.getMainLooper())
    private var recovery:Runnable?=null
    private fun clearRecovery(c:Context){
        recovery?.let{recoveryHandler.removeCallbacks(it)};recovery=null
        prefs(c).edit().remove("scan_retry_count").remove("scan_retry_at").commit()
    }
    private fun scheduleScanRecovery(c:Context){
        val p=prefs(c);val n=p.getInt("scan_retry_count",0)
        val delay=PresenceWindowPolicy.scanRetryDelay(n)
        if(delay<0){p.edit().remove("scan_retry_at").commit();event(c,"SCAN_RECOVERY_EXHAUSTED · 手动重新布防");return}
        val due=SystemClock.elapsedRealtime()+delay
        if(!p.edit().putInt("scan_retry_count",n+1).putLong("scan_retry_at",due).commit())return
        event(c,"SCAN_RECOVERY scheduled attempt="+(n+1)+" delayMs="+delay)
        recovery?.let{recoveryHandler.removeCallbacks(it)}
        val app=c.applicationContext
        val gen=generation(c)
        recovery=Runnable{recovery=null;if(gen==generation(app))recoverScan(app)}
        recoveryHandler.postDelayed(recovery!!,delay)
    }
    /** Recover a missing registration with the existing consent and durable
     * visit. Never call arm(): that would create a new wake opportunity. */
    @Synchronized fun resumeRegistration(c:Context,reason:String){
        if(!enabled(c))return
        val p=prefs(c)
        val epoch=bootEpoch(c);val prior=p.getInt("boot_epoch",-1)
        if(epoch>=0&&prior>=0&&epoch!=prior){restored(c,true);return}
        if(p.getBoolean("boot_suspended",false))return
        if(AssetRuntimeCutover.status!=AssetRuntimeCutover.Phase.STARTING)vehicleBindingChanged(c)
        if(!enabled(c))return
        if(p.getBoolean(REGISTERED,false)){
            if(sameTarget(c,storedAddress(c))&&scanTokenPresent(c)==false){
                // Persisted registration alone is not a live OS registration.
                // Repair a missing PendingIntent with the existing durable visit.
                if(!p.edit().putBoolean(REGISTERED,false).putBoolean(OBSERVING,false).commit())return
                stopObserve(c,storedAddress(c));event(c,"SCAN_TOKEN_MISSING · re-register same visit")
            }else{
                reconcileObservation(c)
                return
            }
        }
        val due=p.getLong("scan_retry_at",-1)
        if(due>=0){
            val remaining=due-SystemClock.elapsedRealtime()
            if(remaining<=0)recoverScan(c)
            else if(recovery==null){
                // A replacement process may have the persisted deadline but no timer.
                val app=c.applicationContext;val gen=generation(c)
                recovery=Runnable{recovery=null;if(gen==generation(app))recoverScan(app)}
                recoveryHandler.postDelayed(recovery!!,remaining)
            }
            return
        }
        if(p.getInt("scan_retry_count",0)>0&&PresenceWindowPolicy.scanRetryDelay(p.getInt("scan_retry_count",0))<0){
            report(c,"扫描恢复次数已用完 · 请手动重新布防");return
        }
        register(c,reason)
    }
    @Synchronized fun recoverScan(c:Context){
        val p=prefs(c);val due=p.getLong("scan_retry_at",-1)
        if(due<0||SystemClock.elapsedRealtime()<due||p.getBoolean(REGISTERED,false)||
            p.getBoolean("boot_suspended",false)||!radioEnabled(c))return
        if(!p.edit().remove("scan_retry_at").commit())return
        if(AssetRuntimeCutover.status!=AssetRuntimeCutover.Phase.STARTING)vehicleBindingChanged(c)
        if(!enabled(c))return
        if(busy(c)||!sameTarget(c,storedAddress(c))){report(c,"扫描恢复等待 · "+registrationBlock(c));scheduleScanRecovery(c);return}
        register(c,"扫描异常有界恢复")
    }
    @Synchronized fun startWindow(c:Context,gen:String,mac:String,t:Long,reusedService:Boolean,vehicle:Boolean,rx:Boolean,speed:Boolean,bms:Boolean,aa:Boolean,recording:Boolean){
        if(!windowValid(c,gen)||!sameTarget(c,mac))return
        monitorEnded(c,gen,"NEW_VISIT")
        warmup=Warmup(gen,mac,t,t+VEHICLE_WINDOW_MS)
        milestones.reset(prefs(c).getLong("near_at",t).takeIf{it in 0..t}?:t,t)
        lastMonitorState=""
        diagnosticVisit=gate(c).token.take(8)
        confirmedDepartureAt=-1;confirmedDepartureVisit=""
        milestones.baseline(diagnosticVisit,reusedService,vehicle,rx,speed,bms,aa,recording)
        milestones.observe(t,vehicle,rx,speed,bms,aa,recording)
        event(c,"SERVICE_READY visit=$diagnosticVisit · warmupMs="+VEHICLE_WINDOW_MS)
        event(c,milestones.report())
    }
    fun endWindow(){warmup=null}
    fun warmupValid(c:Context,gen:String)=warmup?.generation==gen&&windowValid(c,gen)
    @Synchronized fun monitorEnded(c:Context,gen:String,reason:String){
        if(gen.isNotEmpty()&&gen==generation(c)&&diagnosticVisit.isNotEmpty()){
            event(c,"MONITOR_END visit=$diagnosticVisit reason=$reason")
            if(reason.startsWith("AWAY_SLEEP")){
                val message="采集已休眠 · 等待再次靠近或手动连接"
                status.value=message;prefs(c).edit().putString("last_status",message).apply()
            }
            diagnosticVisit="";lastMonitorState=""
        }
    }
    /** Persist the new visit before sleep, even if the current collector was started
     * by PHONE/CAR rather than the original Presence request. No proof, no rearm. */
    @Synchronized fun collectorAwaySleep(c:Context,bms:String?,t:Long){
        val epoch=bootEpoch(c)
        if(epoch<0||epoch!=prefs(c).getInt("boot_epoch",-1)||
            !windowValid(c,generation(c))||!radioEnabled(c)||
            !PresenceVisitGate.sameBms(prefs(c).getString(BMS,null),bms))return
        val g=gate(c)
        if(g.absent>=0&&!CompanionObservationPolicy.absenceUsable(associationState(c),prefs(c).getBoolean(OBSERVING,false)))return
        if(!g.rearmAfterAwaySleep(t))return
        if(!save(c,g)){event(c,"DEPARTURE_REARM_PERSIST_FAILED");return}
        confirmedDeparture(c,"DEPARTURE_REARM_SLEEP · CDM_ABSENT · 可以再次靠近唤醒")
    }
    private var confirmedDepartureAt=-1L
    private var confirmedDepartureVisit=""
    /** Absence is only an exit hint; never changes the durable visit or wake budget. */
    @Synchronized fun departureEvidence(c:Context,gen:String,t:Long):String?{
        if(!windowValid(c,gen)||!radioEnabled(c)||diagnosticVisit.isEmpty())return null
        val g=gate(c)
        if(g.state==PresenceVisitGate.State.COMPLETED&&g.returned<0&&g.absent>=0&&t-g.absent>=PresenceVisitGate.AWAY_MS&&
            CompanionObservationPolicy.absenceUsable(associationState(c),prefs(c).getBoolean(OBSERVING,false)))return "CDM_ABSENT"
        if(g.state==PresenceVisitGate.State.ARMED&&confirmedDepartureVisit==diagnosticVisit&&confirmedDepartureAt>=0&&t>=confirmedDepartureAt)return "CONFIRMED_DEPARTURE"
        return null
    }
    @Synchronized fun collectorDiagnostic(c:Context,gen:String,message:String){
        if(gen.isNotEmpty()&&gen==generation(c)&&diagnosticVisit.isNotEmpty())event(c,"visit=$diagnosticVisit $message")
    }
    private fun confirmedDeparture(c:Context,message:String){
        confirmedDepartureAt=SystemClock.elapsedRealtime();confirmedDepartureVisit=diagnosticVisit
        endWindow();policy=null;restartProximity=null
        report(c,message)
    }
    fun initializationDemand(c:Context,address:String,t:Long):Boolean{
        val w=warmup?:return false
        return PresenceWindowPolicy.within(t,w.start,w.until)&&w.address.equals(address,true)&&
            !VehicleProbeService.paused&&SpeedMode.parse(c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString("speed_mode",null))!=SpeedMode.GPS&&!busy(c)&&windowValid(c,w.generation)&&sameTarget(c,address)
    }
    private fun adapter(c:Context)=c.getSystemService(BluetoothManager::class.java)?.adapter
    private fun scope(c:Context,address:String)=NiuVehicleScope.resolve(c,address)?.let{it.profile+":"+it.binding}
    fun supported()=Build.VERSION.SDK_INT>=31
    fun settings(c:Context):Settings{
        val p=prefs(c)
        return Settings(p.getBoolean(ENABLED,false)&&!invalidConsent,p.getInt(THRESHOLD,-70).coerceIn(-90,-45),
            p.getInt(CONFIRM,3).coerceIn(1,15),p.getBoolean(REBOOT,true),p.getBoolean(AA,true))
    }
    private fun saved(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        .getString(VehicleProbeService.SAVED_ADDRESS,null)?.takeIf{BluetoothAdapter.checkBluetoothAddress(it)}
    fun target(c:Context):String?{
        val mac=saved(c)?:return null
        if(!supported()||!AutoWake.bluetoothPermission(c)||scope(c,mac)==null||AutoWake.saved(c)==null)return null
        return mac.takeIf{runCatching{adapter(c)?.let{it.isEnabled&&it.getRemoteDevice(mac).bondState==BluetoothDevice.BOND_BONDED}==true}.getOrDefault(false)}
    }
    fun savedVehicle(c:Context)=saved(c)!=null
    private fun bootEpoch(c:Context)=runCatching{android.provider.Settings.Global.getInt(c.contentResolver,android.provider.Settings.Global.BOOT_COUNT,-1)}.getOrDefault(-1)
    private fun generation(c:Context)=prefs(c).getString(GENERATION,"").orEmpty()
    private fun storedAddress(c:Context)=prefs(c).getString(ADDRESS,"").orEmpty()
    private fun enabled(c:Context)=supported()&&settings(c).enabled
    private fun sameTarget(c:Context,mac:String)=enabled(c)&&mac.isNotEmpty()&&
        mac.equals(storedAddress(c),true)&&mac.equals(target(c),true)&&prefs(c).getString(SCOPE,"")==scope(c,mac)&&sameBms(c)
    private fun sameBms(c:Context)=PresenceVisitGate.sameBms(prefs(c).getString(BMS,null),AutoWake.saved(c))
    private fun busy(c:Context)=LocalBackup.state.value.busy||ConfigBackup.state.value.busy||!AssetSwitchCoordinator.connectionAllowed(c)
    private fun report(c:Context,message:String){
        status.value=message
        prefs(c).edit().putString("last_status",message).apply()
        event(c,message)
    }
    @Synchronized private fun event(c:Context,message:String){
        val p=prefs(c)
        val old=p.getString("events","").orEmpty()
        val stamp=java.text.SimpleDateFormat("MM-dd HH:mm:ss",java.util.Locale.ROOT).format(java.util.Date())
        val power=c.getSystemService(android.os.PowerManager::class.java)?.isInteractive
        val locked=c.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked
        val entry="$stamp pid=${android.os.Process.myPid()} interactive=$power locked=$locked $message"
        p.edit().putString("events",(entry+"\n"+old).take(12000)).apply()
    }
    /** Diagnostic only: no address, token, grant or database mutation. */
    private fun registrationBlock(c:Context):String{
        val p=prefs(c)
        if(!supported())return "系统版本不支持"
        if(!enabled(c))return "智能唤醒已关闭"
        if(p.getBoolean("boot_suspended",false))return "重启恢复已关闭"
        if(AssetRuntimeCutover.status==AssetRuntimeCutover.Phase.STARTING)return "资产启动核验中"
        if(!AutoWake.bluetoothPermission(c))return "缺少蓝牙权限"
        if(!radioEnabled(c))return "蓝牙未开启"
        val mac=saved(c)?:return "未保存当前原车"
        if(AutoWake.saved(c)==null)return "未保存当前 BMS"
        if(!storedAddress(c).equals(mac,true)||!sameBms(c))return "车辆或 BMS 授权目标不匹配"
        val binding=scope(c,mac)?:return "当前原车资产作用域未就绪"
        if(p.getString(SCOPE,"")!=binding)return "车辆授权范围已变化 · 需重新布防"
        if(generation(c).isEmpty())return "缺少监听凭证 · 需重新布防"
        if(!runCatching{adapter(c)?.getRemoteDevice(mac)?.bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false))return "原车蓝牙未配对"
        if(busy(c))return "资产操作或备份恢复中"
        return "无前置阻断"
    }
    fun registrationSummary(c:Context):String{
        val p=prefs(c);val actual=associationState(c)
        val scan=if(p.getBoolean(REGISTERED,false)&&scanTokenPresent(c)==true)"已提交注册" else "未核实注册"
        val association=when(actual){true->"已关联";false->"无关联";null->"待核验"}
        val observation=when{actual!=true->"不可确认";p.getBoolean(OBSERVING,false)&&observedGeneration==generation(c)->"本轮已申请";else->"待申请"}
        return "扫描："+scan+" · 系统关联："+association+" · 伴侣观察："+observation+" · "+registrationBlock(c)
    }
    fun latestStatus(c:Context)=prefs(c).getString("last_status",null)?:status.value
    /** Read-only Smart Home projection of the current valid visit. No registration,
     * dispatch, consent changes, or recovery operations can be triggered here. */
    @Synchronized fun homeSnapshot(c:Context,now:Long):SmartHomePresence {
        val p=prefs(c);val enabled=settings(c).enabled;val radio=if(AutoWake.bluetoothPermission(c))radioEnabled(c) else null
        val g=gate(c)
        val boot=bootEpoch(c);val savedBoot=p.getInt("boot_epoch",-1)
        val identity=enabled&&radio==true&&runCatching{sameTarget(c,storedAddress(c))}.getOrDefault(false)
        // Elapsed times are only accepted within the same known boot. In-process
        // milestones cannot be mistaken for a previous durable visit.
        val currentMilestones=diagnosticVisit.isNotEmpty()&&g.token.isNotEmpty()&&diagnosticVisit==g.token.take(8)
        val epochValid=boot>=0&&boot==savedBoot||currentMilestones
        val valid=identity&&epochValid&&!p.getBoolean("boot_suspended",false)
        val nearAt=if(valid)p.getLong("near_at",-1).takeIf{it>=0&&now>=it} else null
        val requestAt=if(valid)g.lastRequest.takeIf{it>=0&&now>=it} else null
        val near=nearAt!=null&&g.absent<0&&(g.state in setOf(PresenceVisitGate.State.NEAR,PresenceVisitGate.State.REQUESTED,
            PresenceVisitGate.State.STARTED,PresenceVisitGate.State.DENIED)||g.state==PresenceVisitGate.State.COMPLETED&&currentMilestones)
        val pending=valid&&g.state in setOf(PresenceVisitGate.State.REQUESTED,PresenceVisitGate.State.STARTED)
        val timeline:Triple<Map<String,Long>,Map<String,Boolean>,Pair<Long?,Long?>> = if(valid&&currentMilestones)SmartHomePresence.milestones(milestones.report())
            else Triple(emptyMap(),emptyMap(),null to null)
        return SmartHomePresence(enabled=enabled,radioOn=radio,registered=p.getBoolean(REGISTERED,false)&&identity,
            observing=p.getBoolean(OBSERVING,false)&&identity&&associationKnown==true&&observedGeneration==generation(c),bindingValid=identity,visit=if(valid)g.state.name else "UNCERTAIN",
            confirmedNear=near,pending=pending,completed=valid&&g.state==PresenceVisitGate.State.COMPLETED,
            reusedService=timeline.second["service"],nearAt=nearAt,requestAt=requestAt,
            timeline=timeline.first,bmsLeadMs=timeline.third.first,speedLeadMs=timeline.third.second,
            reusedAtStart=timeline.second,revision=nearAt?.toString()).forNow(now)
    }
    fun report(c:Context):String{
        val p=prefs(c);val s=settings(c);val g=gate(c);val now=SystemClock.elapsedRealtime()
        return "Smart Presence V${BuildConfig.VERSION_NAME} · bluetoothOn=${radioEnabled(c)} registered=${p.getBoolean(REGISTERED,false)} observing=${p.getBoolean(OBSERVING,false)} bmsMatch=${sameBms(c)} scanToken=${scanTokenPresent(c)} observerThisGeneration=${observedGeneration==generation(c)} · enabled=${s.enabled} threshold=${s.threshold}dBm confirm=${s.seconds}s departure=30s reboot=${s.reboot} aa=${s.aa} companion=${associationState(c)} observationRequested=${p.getBoolean(OBSERVING,false)} visit=${g.state} requests=${g.requests} recoverySource=${g.recoverySource.ifEmpty{"—"}} recoveryOpen=${g.recoveryOpen(now)} recoveryRequests=${g.recoveryRequests} recoveryRemainingMs=${if(g.recoveryOpen(now))PresenceVisitGate.RECOVERY_MS-(now-g.recoveryAt) else -1}\n"+
            "registrationCheck="+registrationBlock(c)+"\n"+(p.getString("last_status",null)?:status.value)+"\n"+p.getString("events","").orEmpty()
    }
    /** Only fixed safe fields; no addresses, tokens, ownership IDs or raw events. */
    @Synchronized fun diagnostic(c:Context):SafeDiagnostic{
        val p=prefs(c);val s=settings(c);val now=SystemClock.elapsedRealtime();val g=gate(c)
        val allowed=AutoWake.bluetoothPermission(c);val mac=storedAddress(c)
        val signal=allowed&&phoneEvidence(c,mac,false,now)
        val near=allowed&&phoneEvidence(c,mac,true,now)
        val filtered=policy?.filtered?.takeIf{signal&&it.isFinite()}
        return SafeDiagnostic(s.enabled,allowed,if(allowed)radioEnabled(c)else null,p.getBoolean(REGISTERED,false),scanTokenPresent(c),
            p.getBoolean(OBSERVING,false),associationState(c),observedGeneration==generation(c),s.threshold,s.seconds,near,signal,filtered,
            g.state.name,g.requests,registrationBlock(c))
    }
    private fun gate(c:Context):PresenceVisitGate{
        val p=prefs(c)
        val state=runCatching{PresenceVisitGate.State.valueOf(p.getString("visit_state","ARMED")!!)}.getOrDefault(PresenceVisitGate.State.UNCERTAIN)
        return PresenceVisitGate(state).apply{
            absent=p.getLong("absent",-1);returned=p.getLong("returned",-1);lastRequest=p.getLong("request_at",-1)
            requests=p.getInt("requests",0);token=p.getString("request_token","").orEmpty()
            recoveryAt=p.getLong("restart_at",-1);recoverySource=p.getString("restart_source","").orEmpty()
            recoveryRequests=p.getInt("restart_requests",0);recoveryTicket=p.getBoolean("restart_ticket",false)
        }
    }
    private fun save(c:Context,g:PresenceVisitGate,nearAt:Long?=null,radioDown:Boolean=false,radioOnAt:Long?=null,boot:Int?=null,bootAllowed:Boolean?=null):Boolean=prefs(c).edit()
        .putString("visit_state",g.state.name).putLong("absent",g.absent).putLong("returned",g.returned).putLong("request_at",g.lastRequest)
        .putInt("requests",g.requests).putString("request_token",g.token)
        .putLong("restart_at",g.recoveryAt).putString("restart_source",g.recoverySource)
        .putInt("restart_requests",g.recoveryRequests).putBoolean("restart_ticket",g.recoveryTicket).apply{
            if(radioDown)putBoolean("radio_down",true).putBoolean(REGISTERED,false).putBoolean(OBSERVING,false)
            if(radioOnAt!=null)remove("radio_down").putLong("radio_on_at",radioOnAt)
            if(boot!=null&&boot>=0)putInt("boot_epoch",boot)
            if(bootAllowed!=null){
                remove("radio_down").remove("radio_on_at").remove("near_at")
                putBoolean(REGISTERED,false).putBoolean(OBSERVING,false)
                putBoolean("boot_reconciled",true).putBoolean("boot_suspended",!bootAllowed)
            }
            if(g.state==PresenceVisitGate.State.ARMED)remove("near_at")
            else if(nearAt!=null)putLong("near_at",nearAt)
        }.commit()
    private fun pending(c:Context,g:String,flags:Int):PendingIntent?{
        if(g.isEmpty())return null
        val i=Intent(c,SmartPresenceScanReceiver::class.java).setAction(ACTION).setData(Uri.parse("motodash-presence://scan/"+g))
        return PendingIntent.getBroadcast(c,REQUEST_CODE,i,PendingIntent.FLAG_MUTABLE or flags)
    }
    private fun scanTokenPresent(c:Context):Boolean?{
        val gen=generation(c)
        if(gen.isEmpty())return false
        return runCatching{pending(c,gen,PendingIntent.FLAG_NO_CREATE)!=null}.getOrNull()
    }
    /** Necessary evidence for using the existing background filtered scan; a
     * PendingIntent token still cannot certify that frames are being delivered. */
    @Synchronized fun phoneObservationRegistered(c:Context,mac:String):Boolean=
        windowValid(c,generation(c))&&sameTarget(c,mac)&&scanTokenPresent(c)==true
    private fun stopScan(c:Context,g:String){
        runCatching{
            pending(c,g,PendingIntent.FLAG_NO_CREATE)?.let{pi->
                try{adapter(c)?.bluetoothLeScanner?.stopScan(pi)}finally{pi.cancel()}
            }
        }
    }
    private fun stopObserve(c:Context,address:String){
        observedGeneration=null;associationKnown=null
        if(supported()&&address.isNotBlank())runCatching{c.getSystemService(CompanionDeviceManager::class.java)?.stopObservingDevicePresence(address)}
    }
    @Synchronized fun update(c:Context,threshold:Int,seconds:Int,reboot:Boolean,aa:Boolean){
        val p=prefs(c)
        val changed=p.getInt(THRESHOLD,-70)!=threshold||p.getInt(CONFIRM,3)!=seconds
        if(p.edit().putInt(THRESHOLD,threshold.coerceIn(-90,-45)).putInt(CONFIRM,seconds.coerceIn(1,15))
                .putBoolean(REBOOT,reboot).putBoolean(AA,aa).commit()&&changed){policy=null;restartProximity=null}
    }
    @Synchronized fun disable(c:Context,reason:String="已关闭靠近唤醒"){
        monitorEnded(c,generation(c),"DISABLED")
        endWindow();clearRecovery(c)
        invalidConsent=true // cancellation precedes scanner teardown, including storage failure
        val g=generation(c);val address=storedAddress(c)
        val ok=prefs(c).edit().putBoolean(ENABLED,false).remove(GENERATION).remove(ADDRESS).remove(SCOPE).remove(BMS).putBoolean(REGISTERED,false).putBoolean(OBSERVING,false).commit()
        stopScan(c,g);stopObserve(c,address);policy=null;restartProximity=null
        save(c,PresenceVisitGate(PresenceVisitGate.State.ARMED))
        if(ok)invalidConsent=false
        report(c,if(ok)reason else "当前扫描已取消，但关闭设置保存失败 · 请重试")
    }
    @Synchronized fun arm(c:Context):Boolean{
        val mac=target(c)?:run{report(c,"需要已配对的当前车辆及蓝牙权限");return false}
        val binding=scope(c,mac)?:return false
        val bms=AutoWake.saved(c)?:return false
        if(busy(c)||!AssetSwitchCoordinator.bmsAllowed(c,bms)){report(c,"当前 BMS 或资产操作不可用");return false}
        // New explicit opt-in; stop old registration and reject any queued old scan intent.
        disable(c)
        val g=UUID.randomUUID().toString()
        invalidConsent=true
        if(!save(c,PresenceVisitGate(PresenceVisitGate.State.ARMED))||
            !prefs(c).edit().putBoolean(ENABLED,true).putString(ADDRESS,mac).putString(SCOPE,binding).putString(BMS,bms)
                .putString(GENERATION,g).putInt("boot_epoch",bootEpoch(c)).putBoolean("boot_reconciled",true).remove("radio_down").remove("radio_on_at").remove("near_at").remove("boot_suspended").commit()){report(c,"布防保存失败");return false}
        invalidConsent=false
        register(c,"手动布防")
        return prefs(c).getBoolean(REGISTERED,false)
    }
    @Synchronized fun vehicleBindingChanged(c:Context){
        if(!enabled(c))return
        val mac=saved(c)
        val nextScope=mac?.let{scope(c,it)}
        if(!storedAddress(c).equals(mac,true)||!sameBms(c)||(nextScope!=null&&prefs(c).getString(SCOPE,"")!=nextScope))
            disable(c,"车辆/BMS 绑定已变化或需要新版确认 · 请重新布防")
    }
    private fun radioEnabled(c:Context)=runCatching{adapter(c)?.isEnabled==true}.getOrDefault(false)
    fun associated(c:Context):Boolean=associationState(c)==true
    private fun associationState(c:Context):Boolean?{
        if(!supported()){associationKnown=false;return false}
        // Association is a system grant, not the current radio state or saved observation request.
        val mac=saved(c)?:run{associationKnown=false;return false}
        val actual=runCatching{
            val manager=c.getSystemService(CompanionDeviceManager::class.java)?:return@runCatching null
            if(Build.VERSION.SDK_INT>=33)manager.myAssociations.any{it.deviceMacAddress?.toString()?.equals(mac,true)==true}
            else manager.associations.any{it.equals(mac,true)}
        }.getOrNull()
        associationKnown=actual
        return actual
    }
    private fun clearRevokedObservation(c:Context){
        val p=prefs(c)
        if(!p.getBoolean(OBSERVING,false)&&gate(c).absent<0)return
        observedGeneration=null
        val g=gate(c)
        // A revoked/unknown association is not evidence that the vehicle left.
        // Clear only CDM absence, never reset the visit/request budget.
        g.clearAbsence()
        if(!p.edit().putBoolean(OBSERVING,false).commit()||!save(c,g))event(c,"CDM_REVOKED_PERSIST_FAILED")
        else event(c,"CDM_ASSOCIATION_REVOKED · scan visit preserved")
        stopObserve(c,storedAddress(c));associationKnown=false
    }
    private fun reconcileObservation(c:Context){
        if(!sameTarget(c,storedAddress(c)))return
        val p=prefs(c);val actual=associationState(c)
        when(CompanionObservationPolicy.reconcile(actual,p.getBoolean(OBSERVING,false),observedGeneration==generation(c))){
            CompanionObservationAction.CLEAR_REVOKED->clearRevokedObservation(c)
            CompanionObservationAction.REQUEST->observe(c)
            CompanionObservationAction.NONE->if(actual==false&&gate(c).absent>=0)clearRevokedObservation(c)
            else->Unit // Unknown does not claim an observer or manufacture departure.
        }
    }
    @Synchronized fun observe(c:Context):Boolean{
        val mac=storedAddress(c);val actual=associationState(c)
        if(actual==false){clearRevokedObservation(c);return false}
        if(actual!=true||!sameTarget(c,mac)||!prefs(c).getBoolean(REGISTERED,false))return false
        if(observedGeneration==generation(c)&&prefs(c).getBoolean(OBSERVING,false))return true
        return runCatching{
            val manager=c.getSystemService(CompanionDeviceManager::class.java)?:return false
            manager.startObservingDevicePresence(mac)
            val ok=prefs(c).edit().putBoolean(OBSERVING,true).commit()
            if(!ok)stopObserve(c,mac)
            else {observedGeneration=generation(c);associationKnown=true}
            event(c,if(ok)"CDM_OBSERVE_REQUESTED" else "CDM_OBSERVE_NOT_PERSISTED")
            ok
        }.getOrElse{observedGeneration=null;prefs(c).edit().putBoolean(OBSERVING,false).apply();event(c,"CDM_OBSERVE_FAILED "+it.javaClass.simpleName);false}
    }
    @Synchronized fun register(c:Context,reason:String){
        if(!enabled(c)||prefs(c).getBoolean("boot_suspended",false))return
        // STARTING may not yet expose the verified vehicle scope; do not revoke
        // durable consent or mistake that barrier for a different vehicle.
        val starting=AssetRuntimeCutover.status==AssetRuntimeCutover.Phase.STARTING
        if(!starting)vehicleBindingChanged(c)
        if(!enabled(c))return
        val mac=storedAddress(c);val g=generation(c)
        if(starting||g.isEmpty()||!sameTarget(c,mac)||busy(c)){
            prefs(c).edit().putBoolean(REGISTERED,false).putBoolean(OBSERVING,false).commit()
            stopScan(c,g);stopObserve(c,mac)
            report(c,"等待靠近监听 · "+registrationBlock(c)+" · "+reason)
            if(g.isNotEmpty()&&radioEnabled(c)&&(starting||gate(c).recoveryOpen(SystemClock.elapsedRealtime())))
                scheduleScanRecovery(c)
            return
        }
        val a=adapter(c)
        val scanner=runCatching{a?.bluetoothLeScanner}.getOrNull()
        if(scanner==null){prefs(c).edit().putBoolean(REGISTERED,false).putBoolean(OBSERVING,false).commit();report(c,"等待开启蓝牙 · "+reason);scheduleScanRecovery(c);return}
        // New generation also fences old queued results from interrupted registration.
        val nextGen=UUID.randomUUID().toString()
        monitorEnded(c,g,"SCAN_REREGISTRATION")
        val priorVisit=gate(c)
        val epoch=bootEpoch(c)
        val retained=priorVisit.keepAbsenceAcrossRegistration(SystemClock.elapsedRealtime(),
            epoch>=0&&epoch==prefs(c).getInt("boot_epoch",-1)&&!prefs(c).getBoolean("radio_down",false))
        if(!save(c,priorVisit)){report(c,"注册前状态保存失败");return}
        if(retained)event(c,"DEPARTURE_EVIDENCE_RETAINED · awaiting fresh packet")
        if(!prefs(c).edit().putString(GENERATION,nextGen).putBoolean(REGISTERED,false).putBoolean(OBSERVING,false).commit()){report(c,"注册保存失败");return}
        stopScan(c,g);stopObserve(c,mac);policy=null;restartProximity=null;lastRadioLog=-1;lastMonitorState=""
        AutoWake.releasePhoneBeaconForBackground(mac)
        val succeeded=runCatching{
            val pi=pending(c,nextGen,PendingIntent.FLAG_UPDATE_CURRENT)?:return@runCatching false
            val result=scanner.startScan(listOf(ScanFilter.Builder().setDeviceAddress(mac).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).setReportDelay(0)
                    .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES).build(),pi)
            val registered=result==0&&prefs(c).edit().putBoolean(REGISTERED,true).commit()
            report(c,if(registered)"已注册低功耗靠近监听 · "+reason else "扫描注册未成功 · code="+result)
            registered
        }.getOrElse{report(c,"扫描注册失败 · "+it.javaClass.simpleName);false}
        if(!succeeded){stopScan(c,nextGen);scheduleScanRecovery(c)}
        else {
            clearRecovery(c)
            val visit=gate(c);val wasWaiting=visit.recoveryAt==PresenceVisitGate.WAIT_RADIO
            visit.openRecovery(SystemClock.elapsedRealtime())
            if(wasWaiting&&save(c,visit))event(c,"RECOVERY_WINDOW source=${visit.recoverySource} durationMs="+PresenceVisitGate.RECOVERY_MS)
        }
        if(succeeded)reconcileObservation(c)
    }
    /** Reboot invalidates all old elapsedRealtime evidence. Only a completed visit
     * with a nonempty receipt can receive one fresh restart opportunity. */
    @Synchronized fun restored(c:Context,boot:Boolean){
        if(!enabled(c))return
        val p=prefs(c);val epoch=bootEpoch(c);val prior=p.getInt("boot_epoch",-1)
        val changedBoot=epoch>=0&&prior>=0&&epoch!=prior
        val realBoot=boot||changedBoot
        // Bluetooth ON can arrive before BOOT_COMPLETED. Do not grant a second
        // window when the later broadcast arrives for this same boot.
        if(boot&&epoch>=0&&prior==epoch&&p.getBoolean("boot_reconciled",false))return
        clearRecovery(c)
        if(realBoot){
            endWindow();policy=null;restartProximity=null
            val old=gate(c);val allowed=settings(c).reboot
            old.reboot(allowed&&epoch>=0)
            if(!save(c,old,boot=epoch,bootAllowed=allowed))return
            if(!allowed){
                report(c,"重启自动恢复已关闭 · 请手动布防")
                stopObserve(c,storedAddress(c));return
            }
            if(radioEnabled(c)){
                val now=SystemClock.elapsedRealtime()
                old.openRecovery(now)
                if(!save(c,old,radioOnAt=now))return
                if(old.recoveryOpen(now))event(c,"RECOVERY_WINDOW source=BOOT durationMs="+PresenceVisitGate.RECOVERY_MS)
            }
        }else if(epoch>=0&&prior<0){
            if(!p.edit().putInt("boot_epoch",epoch).commit())return
        }
        if(!p.getBoolean("boot_suspended",false))register(c,if(realBoot)"重启恢复" else "系统更新 / 蓝牙开启")
    }
    @Synchronized fun radioOn(c:Context,previous:Int=-1){
        if(!enabled(c)||!radioEnabled(c))return
        val p=prefs(c);val epoch=bootEpoch(c);val prior=p.getInt("boot_epoch",-1)
        if(epoch>=0&&prior>=0&&epoch!=prior){restored(c,true);return}
        if(p.getBoolean("boot_suspended",false))return
        val now=SystemClock.elapsedRealtime();val down=p.getBoolean("radio_down",false)
        val last=p.getLong("radio_on_at",-1)
        val confirmedOn=previous==BluetoothAdapter.STATE_TURNING_ON&&epoch>=0&&prior==epoch
        val missedOff=!down&&confirmedOn&&(last<0||now-last !in 0..5000)
        if(!down&&!missedOff&&(p.getBoolean(REGISTERED,false)||p.getLong("scan_retry_at",-1)>=0))return
        val g=gate(c)
        if(missedOff){
            // Actual TURNING_ON -> ON repairs stale registration if OFF was missed.
            // Do not overwrite a boot recovery already waiting for radio.
            if(g.recoveryAt!=PresenceVisitGate.WAIT_RADIO)g.radioInterrupted()
            event(c,"RADIO_ON_RECOVER_MISSED_OFF")
        }
        g.openRecovery(now);restartProximity=null
        if(!save(c,g,radioOnAt=now,boot=epoch))return
        if(g.recoveryOpen(now))event(c,"RECOVERY_WINDOW source=${g.recoverySource} durationMs="+PresenceVisitGate.RECOVERY_MS)
        restored(c,false)
    }
    @Synchronized fun radioOff(c:Context){
        if(!enabled(c))return
        val p=prefs(c)
        if(p.getBoolean("radio_down",false)&&!p.getBoolean(REGISTERED,false)&&!p.getBoolean(OBSERVING,false))return
        monitorEnded(c,generation(c),"RADIO_OFF")
        endWindow();clearRecovery(c)
        val g=gate(c)
        // Radio off is not physical departure. Commit visit and invalidated scan together.
        g.radioInterrupted();policy=null;restartProximity=null
        val persisted=save(c,g,radioDown=true)
        if(!persisted)invalidConsent=true
        stopScan(c,generation(c))
        stopObserve(c,storedAddress(c))
        report(c,if(persisted)"蓝牙关闭 · 保留本次靠近状态" else "蓝牙关闭 · 状态保存失败，需重新布防")
    }
    @Synchronized fun manualRearm(c:Context):Boolean=arm(c)
    private fun scanAllowed(c:Context,g:String):Boolean{
        val p=prefs(c);val epoch=bootEpoch(c);val savedEpoch=p.getInt("boot_epoch",-1)
        return enabled(c)&&g.isNotEmpty()&&g==generation(c)&&
            (epoch<0||savedEpoch<0||epoch==savedEpoch)&&
            !p.getBoolean("boot_suspended",false)&&p.getBoolean(REGISTERED,false)
    }
    @Synchronized fun scanError(c:Context,g:String,error:Int){
        if(scanAllowed(c,g)){
            prefs(c).edit().putBoolean(REGISTERED,false).putBoolean(OBSERVING,false).commit()
            stopScan(c,g);stopObserve(c,storedAddress(c));policy=null;restartProximity=null
            report(c,"系统扫描异常 · code="+error+" · 等待有界恢复")
            scheduleScanRecovery(c)
        }
    }
    // Read only: evidence is tied to the currently registered vehicle/BMS and this boot.
    @Synchronized fun phoneEvidence(c:Context,mac:String,near:Boolean,now:Long):Boolean{
        if(!AutoWake.bluetoothPermission(c)||!radioEnabled(c)||!windowValid(c,generation(c))||
            !sameTarget(c,mac)||policyGeneration!=generation(c)||gate(c).absent>=0)return false
        val p=policy?:return false
        return if(near)p.freshNear(now,settings(c).seconds*1_000L) else p.freshSignal(now)
    }
    @Synchronized fun scan(c:Context,generation:String,r:ScanResult){
        if(!scanAllowed(c,generation)||!AutoWake.bluetoothPermission(c))return
        vehicleBindingChanged(c)
        val mac=runCatching{r.device.address}.getOrNull()?:return
        if(!sameTarget(c,mac))return
        val now=SystemClock.elapsedRealtime();val at=r.timestampNanos/1_000_000L
        val rssi=r.rssi
        if(at<0||now-at>12_000||at>now+1_000||rssi !in -127..0)return
        var g=gate(c)
        if(policy!=null&&policyGeneration==generation&&policy!!.last>=at)return
        if(g.expire(now)){if(!save(c,g))return;report(c,"唤醒回执未确认 · 本次靠近不重复请求")}
        if(g.expireRecovery(now)){restartProximity=null;if(!save(c,g))return;event(c,"RECOVERY_WINDOW_EXPIRED")}
        if(g.absent>=0&&!CompanionObservationPolicy.absenceUsable(associationState(c),prefs(c).getBoolean(OBSERVING,false))){
            g.clearAbsence();if(!save(c,g))return
            event(c,"CDM_ABSENCE_UNVERIFIED · ignored")
        }
        if(g.absent>=0){
            if(at<g.absent)return
            val rearmed=g.present(at)
            if(!save(c,g))return
            if(rearmed)confirmedDeparture(c,"离开已确认 · 新广播核验 · 可以再次靠近唤醒")
        }
        if(policy==null||policyGeneration!=generation||policy!!.latched!=g.latched()){
            policy=PresenceProximity(g.latched());policyGeneration=generation
        }
        val p=policy!!;val previous=p.last;val s=settings(c)
        val triggered=p.sample(at,rssi,s.threshold,s.seconds*1_000L)
        if(p.last==previous)return
        if(triggered){g.near();if(!save(c,g,now)){policy=null;return};report(c,"靠近确认 · 正在核验唤醒条件")}
        if(g.latched()&&!p.latched){
            if(g.state==PresenceVisitGate.State.REQUESTED||g.state==PresenceVisitGate.State.STARTED)policy=PresenceProximity(true)
            else {g.rearm();if(!save(c,g)){policy=null;return};confirmedDeparture(c,"持续弱信号 ≥30 秒 · 可以再次靠近唤醒")}
        }
        if(lastRadioLog<0||now-lastRadioLog>=(if(g.latched())60000L else 15000L)||triggered){
            lastRadioLog=now;event(c,"RSSI=$rssi filtered=${Math.round(p.filtered)} visit=${g.state} requests=${g.requests}")
        }
        // Run after this delivery has completed the normal background visit admission.
        if(MonitorService.phoneVisible.value)recoveryHandler.post{AutoWake.onPresenceEvidence(c.applicationContext)}
        val freshNear=rssi>=s.threshold&&p.filtered>=s.threshold
        // Normal departure/arrival has priority. A restart ticket is independent
        // of the original visit request count and requires NEW consecutive packets.
        val monitorActive=MonitorService.data.value.active
        val aaBlocked=!s.aa&&(AutoWake.carVisible.value||MonitorService.data.value.aaConnected)
        val restartReady=if(g.recoveryOpen(now)&&at>=g.recoveryAt&&!monitorActive&&!aaBlocked&&!busy(c)){
            val rp=restartProximity?:PresenceProximity(false).also{restartProximity=it}
            val confirmed=rp.sample(at,rssi,s.threshold,s.seconds*1_000L)
            if(confirmed||rssi<s.threshold)restartProximity=null
            confirmed&&freshNear&&g.canRecover(now,true,monitorActive)
        }else{restartProximity=null;false}
        if(!restartReady&&!g.canRequest(now,freshNear))return
        if(!s.aa&&(AutoWake.carVisible.value||MonitorService.data.value.aaConnected)){
            g.state=PresenceVisitGate.State.COMPLETED;save(c,g)
            report(c,"当前监控 / 手动暂停状态保留 · 不重复启动")
            return
        }
        if(busy(c))return // temporary maintenance does not consume the visit budget
        val bms=AutoWake.saved(c)?:return
        if(!AssetSwitchCoordinator.bmsAllowed(c,bms))return
        val id=UUID.randomUUID().toString()
        if(restartReady){
            if(!g.requestRecovery(now,id))return
            restartProximity=null
        }else g.request(now,id)
        if(!save(c,g,if(restartReady)now else null)){report(c,"请求保存失败 · 未启动");return}
        if(restartReady)event(c,"RECOVERY_REQUEST source=${g.recoverySource} recoveryRequests=${g.recoveryRequests} visitRequests=${g.requests}")
        when(AutoWake.requestPresence(c,generation,id,mac,bms)){
            PresenceWakeResult.REQUESTED->report(c,if(restartReady)"恢复唤醒请求已发送 · 单次额度已使用" else "已请求采集服务 · 本次第 ${g.requests} 次")
            PresenceWakeResult.ALREADY_ACTIVE->{g.state=PresenceVisitGate.State.COMPLETED;save(c,g);report(c,"采集已运行 · 保留原连接")}
            PresenceWakeResult.DENIED->{g.denied(id);save(c,g);report(c,if(restartReady)"恢复唤醒被拒绝 · 本轮不重复，可手动连接" else "后台启动未获准 · 有界退避 / 可手动连接")}
            PresenceWakeResult.UNCERTAIN->{g.state=PresenceVisitGate.State.UNCERTAIN;save(c,g);report(c,"启动状态未确认 · 不重复请求")}
        }
    }
    @Synchronized fun appeared(c:Context,address:String){
        if(!sameTarget(c,address)||prefs(c).getBoolean("boot_suspended",false))return
        val actual=associationState(c)
        if(actual==false){clearRevokedObservation(c);return}
        if(!CompanionObservationPolicy.absenceUsable(actual,prefs(c).getBoolean(OBSERVING,false)))return
        val g=gate(c);val now=SystemClock.elapsedRealtime()
        val expired=g.expire(now);val changed=g.appeared(now)
        if((changed||expired)&&save(c,g))event(c,"CDM_APPEARED awaitFreshPacket=${g.returned>=0}")
    }
    @Synchronized fun disappeared(c:Context,address:String){
        if(!sameTarget(c,address)||prefs(c).getBoolean("boot_suspended",false))return
        val actual=associationState(c)
        if(actual==false){clearRevokedObservation(c);return}
        if(!CompanionObservationPolicy.absenceUsable(actual,prefs(c).getBoolean(OBSERVING,false)))return
        val g=gate(c)
        if(g.absent<0||g.returned>=0){g.absent(SystemClock.elapsedRealtime());if(save(c,g))event(c,"CDM_DISAPPEARED pending")}
    }
    @Synchronized fun beginDelivery(c:Context,i:Intent):Boolean{
        val gen=i.getStringExtra(GENERATION).orEmpty();val id=i.getStringExtra(REQUEST).orEmpty();val mac=i.getStringExtra(TARGET).orEmpty()
        if(!scanAllowed(c,gen)||!sameTarget(c,mac)||busy(c)||!PresenceVisitGate.sameBms(i.getStringExtra("presence_bms"),AutoWake.saved(c))||
            (!settings(c).aa&&(AutoWake.carVisible.value||MonitorService.data.value.aaConnected)))return false
        val g=gate(c)
        val now=SystemClock.elapsedRealtime()
        if(g.expire(now)){save(c,g);return false}
        if(g.recoveryTicket&&g.ticketFresh(now,id)&&MonitorService.data.value.active){
            g.state=PresenceVisitGate.State.COMPLETED
            if(save(c,g))event(c,"RECOVERY_ALREADY_ACTIVE · 保留原采集")
            return false
        }
        return g.ticketFresh(now,id)&&g.started(id)&&save(c,g)
    }
    @Synchronized fun finishDelivery(c:Context,i:Intent,success:Boolean){
        if(i.getStringExtra(GENERATION)!=generation(c))return
        val g=gate(c);val token=i.getStringExtra(REQUEST).orEmpty()
        if(!g.matches(token)||g.state!=PresenceVisitGate.State.STARTED)return
        if(success)g.completed(token)else g.state=PresenceVisitGate.State.UNCERTAIN
        save(c,g)
        report(c,if(success&&g.recoveryTicket)"RECOVERY_COMPLETED · 已恢复采集" else if(success)"已唤醒采集 · 原车与保护板使用现有连接策略" else "服务启动未核实 · 本次靠近不重复启动")
    }
    fun windowValid(c:Context,gen:String):Boolean=gen.isNotEmpty()&&scanAllowed(c,gen)&&sameTarget(c,storedAddress(c))
    @Synchronized fun monitorEvidence(c:Context,gen:String,t:Long,vehicle:Boolean,rxSeen:Boolean,rxFresh:Boolean,
        nativeSpeed:Double?,gpsSpeed:Double?,bms:Boolean,bmsLink:String,aa:Boolean,recording:Boolean){
        if(!windowValid(c,gen)||diagnosticVisit.isEmpty())return
        val speed=nativeSpeed!=null
        val state="MONITOR visit=$diagnosticVisit vehicle=$vehicle rxSeen=$rxSeen rxFresh=$rxFresh speed=$speed motion=${PresenceWindowPolicy.speedState(vehicle,nativeSpeed,gpsSpeed)} bms=$bms bmsLink=$bmsLink aa=$aa recording=$recording"
        if(lastMonitorState!=state){lastMonitorState=state;event(c,state)}
        if(milestones.observe(t,vehicle,rxFresh,speed,bms,aa,recording))event(c,milestones.report())
    }
    @Synchronized fun suppressCurrentVisit(c:Context){
        endWindow()
        if(!enabled(c))return
        val g=gate(c)
        g.manualStop()
        if(!save(c,g))invalidConsent=true
        policy=null;restartProximity=null
        report(c,"用户停止监控 · 再次离开并靠近才会唤醒")
    }
}
enum class PresenceWakeResult { REQUESTED,ALREADY_ACTIVE,DENIED,UNCERTAIN }

@Suppress("DEPRECATION")
class SmartPresenceScanReceiver:BroadcastReceiver(){
    override fun onReceive(c:Context,i:Intent){
        if(Build.VERSION.SDK_INT<31||i.action!=SmartPresence.ACTION)return
        val g=i.data?.lastPathSegment?:return
        val err=i.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE,0)
        if(err!=0){SmartPresence.scanError(c,g,err);return}
        val results=if(Build.VERSION.SDK_INT>=33)i.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT,ScanResult::class.java)
            else i.getParcelableArrayListExtra<ScanResult>(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT)
        results?.sortedBy{it.timestampNanos}?.takeLast(64)?.forEach{runCatching{SmartPresence.scan(c,g,it)}}
    }
}
@Suppress("DEPRECATION","MissingPermission")
class SmartPresenceRestoreReceiver:BroadcastReceiver(){
    override fun onReceive(c:Context,i:Intent){
        if(Build.VERSION.SDK_INT<31)return
        when(i.action){
            Intent.ACTION_BOOT_COMPLETED->SmartPresence.restored(c,true)
            Intent.ACTION_MY_PACKAGE_REPLACED->SmartPresence.restored(c,false)
            BluetoothAdapter.ACTION_STATE_CHANGED->when(i.getIntExtra(BluetoothAdapter.EXTRA_STATE,-1)){
                BluetoothAdapter.STATE_ON->SmartPresence.radioOn(c,i.getIntExtra(BluetoothAdapter.EXTRA_PREVIOUS_STATE,-1))
                BluetoothAdapter.STATE_OFF,BluetoothAdapter.STATE_TURNING_OFF->SmartPresence.radioOff(c)
                else->Unit
            }
            BluetoothDevice.ACTION_BOND_STATE_CHANGED->{
                val d=if(Build.VERSION.SDK_INT>=33)i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE,BluetoothDevice::class.java)
                    else i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                val selected=c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null)
                if(SmartPresence.settings(c).enabled&&selected!=null&&runCatching{d?.address==selected}.getOrDefault(false)){
                    when(i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,-1)){
                        BluetoothDevice.BOND_NONE->if(runCatching{d?.bondState==BluetoothDevice.BOND_NONE}.getOrDefault(false))SmartPresence.disable(c,"车辆解除配对 · 请重新授权")
                        BluetoothDevice.BOND_BONDED->SmartPresence.resumeRegistration(c,"原车配对完成")
                    }
                }
            }
        }
    }
}
@Suppress("DEPRECATION")
class SmartPresenceCompanionService:CompanionDeviceService(){
    override fun onDeviceAppeared(address:String){SmartPresence.appeared(this,address)}
    override fun onDeviceDisappeared(address:String){SmartPresence.disappeared(this,address)}
}



