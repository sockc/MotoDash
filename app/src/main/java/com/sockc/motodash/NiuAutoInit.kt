package com.sockc.motodash

import android.app.KeyguardManager
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A separately confirmed local long-term opt-in is bound to the selected bonded vehicle.
 * Persistent authorization has no 4-hour expiry; each launch remains bounded and vehicle-local.
 * The existing VehicleProbeService remains the only GATT owner.
 */
internal object NiuAutoSession {
    internal class Grant(val address:String,val started:Long,val policy:SmartPolicy,val persistent:Boolean){var wakeWindows=0;val timedEnabled get()=persistent||policy.experimental()}
    @Volatile internal var grant:Grant?=null
        private set
    @Volatile private var holdUntil=0L
    val rootBusy=AtomicBoolean(false)
    data class Ui(val authorized:Boolean=false,val mode:String="STABLE",val status:String="未授权 · 被动监听",val longEnabled:Boolean=false,val manualPause:Boolean=false,
        val launches:Int=0,val verified:Boolean=false,val postSpeed:Long=0,val postOther:Long=0,
        val reason:String="—",val postState:String="NOT_VERIFIED",val attempts:Int=0) {
        fun report()="Smart BLE V0.33 · mode=$mode authorized=$authorized longEnabled=$longEnabled manualPause=$manualPause attempts=$attempts launches=$launches stopReason=$reason stopVerified=$verified postStopState=$postState validSinceVerifiedStop=$postSpeed qualifiedOtherSinceStop=$postOther · $status"
    }
    val ui=MutableStateFlow(Ui())
    fun valid(g:Grant?,now:Long=SystemClock.elapsedRealtime())=
        g!=null&&grant===g&&now>=g.started&&(g.persistent||SmartPolicy.sessionEligible(now-g.started))
    fun deadline(g:Grant)=if(g.persistent)Long.MAX_VALUE else g.started+SmartPolicy.SESSION_MS
    fun hold(now:Long)=valid(grant,now)&&now<holdUntil
    internal fun holdUntil(until:Long){holdUntil=until}
    internal fun update(message:String){ui.value=ui.value.copy(status=message,authorized=valid(grant))}
    internal fun refresh(c:Context){
        val saved=c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null)
        val stored=NiuAutoSettings.address(c)
        val enabled=stored!=null&&stored==saved
        if(stored!=null&&stored!=saved){disable(c,"已更换原车车辆 · 旧长期授权已关闭");return}
        val paused=enabled&&NiuAutoSettings.paused(c)
        if((!enabled||paused)&&grant?.persistent==true)revokeRuntime("长期授权暂停或不存在 · 保留被动监听")
        val current=ui.value
        ui.value=current.copy(longEnabled=enabled,manualPause=paused,authorized=valid(grant),
            status=if(paused)"长期授权已暂停 · 手动连接或恢复后生效" else if(enabled&&!current.longEnabled&&!valid(grant))"长期授权已保存 · 等待同车连接" else current.status)
    }
    internal fun install(c:Context,address:String,smart:Boolean,persistent:Boolean){
        val g=Grant(address,SystemClock.elapsedRealtime(),SmartPolicy(smart&&!persistent),persistent)
        grant=g;holdUntil=0
        ui.value=Ui(authorized=true,mode=if(persistent)"AUTO" else g.policy.mode(),status=if(persistent)"自动初始化已开启 · 等待原车数据" else "Root 已授权 · 等待 Android Auto 和原车数据",longEnabled=NiuAutoSettings.address(c)==address)
        if(!persistent)Handler(Looper.getMainLooper()).postDelayed({
            if(grant===g)revokeRuntime(if(ui.value.longEnabled)"当前运行授权到期 · 下次同车连接自动恢复" else "4 小时实验授权到期 · 保留被动监听")
        },SmartPolicy.SESSION_MS)
    }
    internal fun prepare(c:Context,address:String,paired:Boolean){
        refresh(c)
        if(!paired){if(NiuAutoSettings.address(c)==address)disable(c,"车辆已解除配对 · 长期授权已关闭")else if(grant?.address==address)revokeRuntime("车辆未配对 · 暂停自动初始化");return}
        val g=grant
        if(g!=null&&valid(g)&&g.address==address&&(g.persistent||SystemClock.elapsedRealtime()-g.started<SmartPolicy.SESSION_MS-SmartPolicy.INIT_WAIT_MS)){
            if(g.persistent&&!rootBusy.get()){g.policy.resetConnection();g.wakeWindows=0}
            return
        }
        if(g!=null)revokeRuntime("本次运行授权结束")
        if(NiuAutoSettings.matches(c,address,paired)){
            install(c,address,false,true)
            update("已恢复长期自动初始化 · 等待原车数据")
        }
    }
    internal fun revokeRuntime(message:String){
        grant?.policy?.cancel();grant=null;holdUntil=0
        ui.value=ui.value.copy(authorized=false,status=message)
    }
    internal fun disable(c:Context,message:String="已关闭长期自动初始化"){
        revokeRuntime(message)
        val ok=NiuAutoSettings.disable(c)
        ui.value=ui.value.copy(longEnabled=false,manualPause=false,status=if(ok)message else "本次已暂停 · 保存关闭状态失败，请重试关闭")
    }
}

/** Main-thread lifecycle plus one serialized root worker. Commands target only the public NIU launcher
 * and only force-stop an app this session actually started from a verified stopped state. */
internal class NiuAutoInit(private val c:Context,private val h:Handler,private val event:(String)->Unit) {
    private fun now()=SystemClock.elapsedRealtime()
    private data class Screen(val interactive:Boolean,val device:Boolean,val keyguard:Boolean){
        fun action()=SmartPolicy.screenStop(interactive,device,keyguard)
        fun retainsOwnership()=SmartPolicy.mayRetainOwnership(device,keyguard)
    }
    private fun screen():Screen {
        val p=c.getSystemService(PowerManager::class.java)
        val k=c.getSystemService(KeyguardManager::class.java)
        return Screen(p==null||p.isInteractive,k?.isDeviceLocked==true,k?.isKeyguardLocked==true)
    }
    private fun owner()=android.os.Process.myUid()/100000==0
    @Volatile private var link:BluetoothGatt?=null
    @Volatile private var address:String?=null
    @Volatile private var bonded=false
    @Volatile private var hasSpeed=false
    @Volatile private var closed=false
    @Volatile private var epoch=0L
    @Volatile private var screenEpoch=0L
    @Volatile private var launchAllowed=false
    private var subscribedAt=0L
    private var attempted=false
    private var launchPending=false
    private var stopPending=false
    private var frameStats=ProbeStats()
    private var reviews=0
    private var armedAt=-1L
    private var armGrant:NiuAutoSession.Grant?=null
    // Memory-only ownership of a specific confirmed cold start, never restored on restart.
    private var launchIdentity:String?=null
    private var cleanupWaiting=false
    private var cleanupWake:PowerManager.WakeLock?=null
    private var verifiedLink:BluetoothGatt?=null
    private var verifiedAt=-1L
    private var postSpeed=0L
    private var postOther=0L
    private var lastUi=0L
    private var wake:PowerManager.WakeLock?=null
    private val timed by lazy { NiuTimedInit(c,Handler(Looper.getMainLooper()),event) {
        val g=NiuAutoSession.grant
        g?.timedEnabled==true&&eligible(g,link,epoch)&&!legacyBusy()
    } }
    private fun aaActive()=MonitorService.data.value.let{it.active&&(it.aaConnected||AutoWake.carVisible.value)}
    private fun legacyAllowed(g:NiuAutoSession.Grant?)=SmartPolicy.legacyRoute(g?.persistent==true,NiuAutoSettings.aaLinked(c),aaActive())
    private fun legacyBusy()=armGrant!=null||launchPending||stopPending
    private var legacyWanted=false
    private val routeReview=object:Runnable{
        override fun run(){
            val g=NiuAutoSession.grant
            if(!eligible(g,link,epoch))return
            val wanted=legacyAllowed(g)
            if(wanted!=legacyWanted&&(!wanted||!NiuAutoSession.rootBusy.get())){
                legacyWanted=wanted
                if(wanted&&!legacyBusy()&&!attempted&&!hasSpeed){reviews=0;coldWake();schedule(0)}
                else if(!wanted&&!legacyBusy()){h.removeCallbacks(review);releaseWake();if(!NiuAutoSession.rootBusy.get())NiuAutoSession.holdUntil(0)}
            }
            h.postDelayed(this,2000)
        }
    }
    private fun startRoutes(){
        val g=NiuAutoSession.grant?:return
        if(g.timedEnabled)timed.attach()
        legacyWanted=legacyAllowed(g)
        if(legacyWanted&&!hasSpeed){coldWake();schedule(20000)}
        h.removeCallbacks(routeReview);h.post(routeReview)
    }
    private val resultHandler=Handler(Looper.getMainLooper())
    private val review=Runnable{tryInit()}
    private val expiry=Runnable{expire()}
    private val postReview=Runnable{
        if(verifiedLink!=null&&postSpeed<3&&postOther<3)
            NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(postSpeed=postSpeed,postOther=postOther,postState="WAITING_FOR_RIDE")
    }
    private fun log(s:String){event("Smart BLE · "+s);NiuAutoSession.update(s)}
    @SuppressLint("MissingPermission")
    private fun eligible(g:NiuAutoSession.Grant?,l:BluetoothGatt?,e:Long):Boolean=
        !closed&&l!=null&&link===l&&epoch==e&&bonded&&runCatching{l.device.bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false)&&address==g?.address&&NiuAutoSession.valid(g)&&owner()&&
            (!g!!.persistent||NiuAutoSettings.matches(c,address,bonded))&&
            c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null)==address
    private fun releaseWake(){wake?.let{runCatching{if(it.isHeld)it.release()}};wake=null}
    private fun releaseCleanupWake(){cleanupWake?.let{runCatching{if(it.isHeld)it.release()}};cleanupWake=null}
    private fun keepCleanupAwake(g:NiuAutoSession.Grant){
        if(!g.policy.experimental())return
        releaseCleanupWake()
        try{
            val p=c.getSystemService(PowerManager::class.java)?:return
            cleanupWake=p.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoDash:VehicleCleanup").apply{
                setReferenceCounted(false);acquire(g.policy.stopWindowMs()+15000)
            }
        }catch(_:RuntimeException){cleanupWake=null}
    }
    private fun coldWake(){
        val g=NiuAutoSession.grant?:return
        if(!NiuAutoSession.valid(g)||g.wakeWindows>=SmartPolicy.MAX_WAKE_WINDOWS||wake!=null||NiuAutoSettings.launchRemaining(c)>SmartPolicy.LAUNCH_COOLDOWN_MS||!NiuAutoSettings.reserveWake(c))return
        try{
            val p=c.getSystemService(PowerManager::class.java)?:return
            wake=p.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoDash:VehicleInit").apply{
                setReferenceCounted(false);acquire(SmartPolicy.COLD_WAKE_MS)
            }
            g.wakeWindows++
        }catch(_:RuntimeException){wake=null}
    }
    private fun clearArm(){
        armGrant?.policy?.cancel();armGrant=null;armedAt=-1;launchIdentity=null;cleanupWaiting=false
        h.removeCallbacks(expiry);NiuAutoSession.holdUntil(0);releaseWake();releaseCleanupWake()
    }
    private fun expire(){
        val g=armGrant?:return
        val l=link
        val elapsed=now()-armedAt
        if(!eligible(g,l,epoch)||l==null||launchIdentity==null||elapsed<0){
            clearArm();log("初始化授权/连接归属已变化 · 不自动停止官方");return
        }
        if(elapsed<SmartPolicy.INIT_WAIT_MS){
            h.removeCallbacks(expiry);h.postDelayed(expiry,SmartPolicy.INIT_WAIT_MS-elapsed);return
        }
        if(!g.policy.cleanupDue(elapsed)){
            clearArm();log("初始化超时 · 未确认成功，不自动停止官方");return
        }
        // Timeout cleanup is not an initialization success signal. The temporary experiment
        // authorizes one stop only for our verified cold start, while still locked.
        when(screen().action()){
            SmartPolicy.ScreenStop.CANCEL->{clearArm();log("已解锁 · 放弃超时清理")}
            SmartPolicy.ScreenStop.PAUSE->{
                h.removeCallbacks(expiry)
                h.postDelayed(expiry,minOf(2000L,g.policy.stopWindowMs()-elapsed))
                if(!cleanupWaiting){cleanupWaiting=true;log("初始化5分钟未确认 · 锁屏亮起，限时等待安全清理")}
            }
            SmartPolicy.ScreenStop.ALLOW->stopOfficial(g,l,SmartPolicy.StopReason.TIMEOUT_CLEANUP)
        }
    }
    /** Called only by the explicit confirmation in the visible UI. */
    fun authorize(target:String?,isBonded:Boolean,smart:Boolean){
        if(target==null||!isBonded||!owner()||screen().action()!=SmartPolicy.ScreenStop.CANCEL){
            log("请停车、解锁手机并连接已配对车辆");return
        }
        if(!NiuAutoSession.rootBusy.compareAndSet(false,true)){log("已有 Root 操作");return}
        cancel("正在检查 Root 权限")
        val e=epoch
        Thread({
            val r=RootOps(c.cacheDir).check()
            resultHandler.post{
                NiuAutoSession.rootBusy.set(false)
                if(closed||epoch!=e)return@post
                if(!r.root()){log("Root 未获授权 · 保留手动激活");return@post}
                if(screen().action()!=SmartPolicy.ScreenStop.CANCEL||address!=target||!bonded){log("授权期间车辆或屏幕状态变化，请重新确认");return@post}
                if(!NiuAutoSettings.enable(c,target)){log("无法保存长期授权 · 未启用");return@post}
                NiuAutoSession.install(c,target,false,true)
                attempted=false;reviews=0
                if(link!=null&&address==target){
                    startRoutes()
                    MonitorService.verifiedVehicleSpeed.value?.takeIf{it.fresh(now())}?.let{timed.frame(it.at,true,false)}
                }
                if(hasSpeed)log("原车已有有效车速 · 无需启动官方，下次自动恢复")
            }
        },"niu-root-consent").start()
    }
    fun initializeNow(){
        val g=NiuAutoSession.grant
        if(legacyBusy()||!eligible(g,link,epoch)){log("请连接已配对车辆并开启自动初始化，等待当前任务完成");return}
        timed.requestNow()
    }
    fun cancel(message:String="用户撤销自动初始化",forget:Boolean=false){
        timed.detach();h.removeCallbacks(routeReview);legacyWanted=false
        epoch++;screenEpoch++;launchAllowed=false;launchPending=false;stopPending=false
        h.removeCallbacks(review);h.removeCallbacks(postReview);verifiedLink=null;clearArm()
        if(forget)NiuAutoSession.disable(c,message)else NiuAutoSession.revokeRuntime(message)
        event("Smart BLE · "+message)
    }
    fun subscribed(l:BluetoothGatt,addr:String,isBonded:Boolean){
        detached()
        link=l;address=addr;bonded=isBonded;hasSpeed=false;subscribedAt=now()
        attempted=false;reviews=0;frameStats=ProbeStats()
        NiuAutoSession.prepare(c,addr,isBonded)
        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(verified=false,postSpeed=0,postOther=0,reason="—",postState="NOT_VERIFIED")
        if(NiuAutoSession.valid(NiuAutoSession.grant)&&NiuAutoSession.grant?.address==addr&&isBonded){
            startRoutes()
        }
    }
    private fun schedule(delay:Long){
        val g=NiuAutoSession.grant
        if(!legacyAllowed(g)||!eligible(g,link,epoch)||attempted||hasSpeed||reviews>=SmartPolicy.MAX_REVIEWS)return
        h.removeCallbacks(review)
        // Do not allow the existing idle policy to end an authorized initialization window.
        if(!NiuAutoSession.rootBusy.get())NiuAutoSession.holdUntil(minOf(NiuAutoSession.deadline(g!!),
            subscribedAt+20000+g.policy.stopWindowMs()+60000))
        h.postDelayed(review,maxOf(delay,20000-(now()-subscribedAt),0L))
    }
    private fun tryInit(){
        val g=NiuAutoSession.grant;val l=link;val e=epoch
        if(!legacyAllowed(g)||!eligible(g,l,e)||g==null||hasSpeed||attempted){if(!NiuAutoSession.rootBusy.get())NiuAutoSession.holdUntil(0);releaseWake();return}
        if(reviews>=SmartPolicy.MAX_REVIEWS){NiuAutoSession.holdUntil(0);releaseWake();return}
        reviews++
        val remain=maxOf(g.policy.launchRemaining(now()),NiuAutoSettings.launchRemaining(c))
        if(remain>SmartPolicy.LAUNCH_COOLDOWN_MS){
            NiuAutoSession.holdUntil(0);releaseWake();log("跨进程启动预算/时钟限制 · 等待下次同车连接");return
        }
        // A fresh GPS movement reading suppresses a launch; silence alone never reconnects.
        val moving=MonitorService.gpsReference.value?.let{it.fresh(now())&&it.kmh>=2}==true
        if(screen().action()!=SmartPolicy.ScreenStop.ALLOW||moving||remain>0||NiuAutoSession.rootBusy.get()){
            val delay=SmartPolicy.reviewDelay(reviews)
            if(delay>=0)schedule(maxOf(delay,remain))else{NiuAutoSession.holdUntil(0);releaseWake();log("锁屏复核结束 · 等待真实断链或手动激活")}
            return
        }
        if(NiuAutoSession.deadline(g)-now()<g.policy.stopWindowMs()+30000){
            NiuAutoSession.holdUntil(0);releaseWake();log("授权剩余时间不足 · 等待下次连接");return
        }
        if(!g.policy.autoAvailable()){NiuAutoSession.holdUntil(0);releaseWake();log("本次授权的初始化次数已用完");return}
        if(!NiuAutoSession.rootBusy.compareAndSet(false,true)){schedule(5000);return}
        if(!g.policy.reserveAutoLaunch(now())||!NiuAutoSettings.reserveLaunch(c)){NiuAutoSession.rootBusy.set(false);NiuAutoSession.holdUntil(0);releaseWake();return}
        attempted=true;launchAllowed=true;launchPending=true
        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(launches=g.policy.automaticLaunches())
        log("锁屏初始化 · 先核验官方 App 已停止")
        Thread({
            val root=RootOps(c.cacheDir)
            val entry=OfficialLaunch.resolve(c)
            val before=if(entry.valid())root.verify()else null
            val se=screenEpoch
            val currentlyMoving=MonitorService.gpsReference.value?.let{it.fresh(now())&&it.kmh>=2}==true
            val result=if(before?.verified==true&&legacyAllowed(g)&&eligible(g,l,e)&&launchAllowed&&!hasSpeed&&!currentlyMoving&&screen().action()==SmartPolicy.ScreenStop.ALLOW&&screenEpoch==se)
                root.startOfficial(entry.component,entry.category) else null
            val identity=if(result?.coldLaunched()==true&&eligible(g,l,e)&&screen().retainsOwnership())
                root.captureIdentity() else null
            resultHandler.post{
                NiuAutoSession.rootBusy.set(false)
                if(!eligible(g,l,e))return@post
                launchAllowed=false;launchPending=false
                if(result==null){NiuAutoSession.holdUntil(0);releaseWake();log("未启动官方 · "+(before?.diagnostic?:entry.detail));return@post}
                event("Smart BLE · "+result.launchDiagnostic())
                if(!result.coldLaunched()||identity==null){NiuAutoSession.holdUntil(0);releaseWake();log("官方冷启动/进程归属未确认 · 不执行停止");return@post}
                if(screen().action()==SmartPolicy.ScreenStop.CANCEL){NiuAutoSession.holdUntil(0);releaseWake();log("已解锁 · 不自动停止官方");return@post}
                if(!screen().retainsOwnership()){NiuAutoSession.holdUntil(0);releaseWake();log("启动核验期间锁定状态无法确认 · 不执行停止");return@post}
                launchIdentity=identity;armGrant=g;armedAt=now();g.policy.arm(armedAt)
                keepCleanupAwake(g)
                NiuAutoSession.holdUntil(minOf(NiuAutoSession.deadline(g),armedAt+g.policy.stopWindowMs()))
                h.removeCallbacks(expiry);h.postDelayed(expiry,SmartPolicy.INIT_WAIT_MS)
                log("官方冷启动归属已确认 · "+g.policy.mode()+" · 最多等待5分钟")
            }
        },"niu-locked-launch").start()
    }
    fun screenChanged(){
        screenEpoch++
        when(screen().action()){
            SmartPolicy.ScreenStop.CANCEL->{
                launchAllowed=false
                if(verifiedLink!=null){
                    h.removeCallbacks(postReview);verifiedLink=null
                    NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(postSpeed=postSpeed,postOther=postOther,
                        postState=if(postSpeed>=3)"SPEED_CONFIRMED" else if(postOther>=3)"TELEMETRY_CONFIRMED" else "USER_RESUMED")
                }
                if(armGrant!=null||launchPending||stopPending){epoch++;launchPending=false;stopPending=false;clearArm();log("已解锁 · 取消本链路自动停止")}
            }
            SmartPolicy.ScreenStop.PAUSE->{
                launchAllowed=false;armGrant?.policy?.clearEvidence()
                if(armGrant!=null)log("锁屏亮起 · 暂停，熄屏后重新累计")
            }
            SmartPolicy.ScreenStop.ALLOW->{
                if(armGrant!=null&&now()-armedAt>=SmartPolicy.INIT_WAIT_MS)expire()
                else if(!hasSpeed&&!attempted)schedule(3000)
            }
        }
    }
    fun frame(l:BluetoothGatt,value:ByteArray,speed:Boolean,at:Long){
        if(link!==l)return
        val g=NiuAutoSession.grant
        val oldOther=frameStats.qualifiedOther;frameStats.receive(value,at-subscribedAt)
        val other=frameStats.qualifiedOther>oldOther
        if(g?.timedEnabled==true&&!legacyBusy())timed.frame(at,speed,other)
        if(verifiedLink===l&&screen().action()==SmartPolicy.ScreenStop.CANCEL){
            h.removeCallbacks(postReview);verifiedLink=null
            NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(postSpeed=postSpeed,postOther=postOther,postState=if(postSpeed>=3)"SPEED_CONFIRMED" else if(postOther>=3)"TELEMETRY_CONFIRMED" else "USER_RESUMED")
        }
        if(verifiedLink===l&&at>=verifiedAt){
            if(speed)postSpeed++
            if(other)postOther++
            if(now()-lastUi>=1000||postSpeed==3L||postOther==3L){
                lastUi=now()
                NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(postSpeed=postSpeed,postOther=postOther,
                    postState=when{
                        postSpeed>=3->"SPEED_CONFIRMED"
                        postOther>=3->"TELEMETRY_CONFIRMED"
                        now()-verifiedAt>=SmartPolicy.POST_VERIFY_MS->"WAITING_FOR_RIDE"
                        else->"WAITING_SILENT"
                    })
            }
        }
        if(speed){
            if(!hasSpeed){hasSpeed=true;h.removeCallbacks(review);releaseWake();if(armGrant==null&&!attempted&&!NiuAutoSession.rootBusy.get())NiuAutoSession.holdUntil(0)}
            g?.policy?.goodFrame()
        }
        val a=armGrant?:return
        if(!eligible(a,l,epoch)){clearArm();log("初始化授权/连接已变化");return}
        if(now()-armedAt>=SmartPolicy.INIT_WAIT_MS){if(!cleanupWaiting)expire();return}
        when(screen().action()){
            SmartPolicy.ScreenStop.CANCEL->{epoch++;clearArm();log("已解锁 · 取消自动停止")}
            SmartPolicy.ScreenStop.PAUSE->a.policy.clearEvidence()
            SmartPolicy.ScreenStop.ALLOW->{
                val reason=a.policy.onEvidence(at,speed,frameStats.lastQualifiedField)
                if(reason!=SmartPolicy.StopReason.NONE)stopOfficial(a,l,reason)
            }
        }
    }
    private fun stopOfficial(g:NiuAutoSession.Grant,l:BluetoothGatt,reason:SmartPolicy.StopReason){
        val identity=launchIdentity?:run{clearArm();log("启动归属丢失 · 不自动停止");return}
        if(!NiuAutoSession.rootBusy.compareAndSet(false,true)){
            g.policy.arm(armedAt)
            h.removeCallbacks(expiry)
            h.postDelayed(expiry,if(reason==SmartPolicy.StopReason.TIMEOUT_CLEANUP)1000 else maxOf(0L,SmartPolicy.INIT_WAIT_MS-(now()-armedAt)))
            return
        }
        val e=epoch;val se=screenEpoch;val original=armedAt
        h.removeCallbacks(expiry);g.policy.cancel();armGrant=null;stopPending=true
        releaseWake()
        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(reason=reason.name)
        log(if(reason==SmartPolicy.StopReason.TIMEOUT_CLEANUP)"5分钟未确认初始化 · 请求一次安全清理（非成功）" else "请求停止本次启动的官方 App · "+reason.name)
        Thread({
            val ops=RootOps(c.cacheDir)
            // Fast in-process checks plus exact pid/start-time check inside the root shell.
            val result=if(eligible(g,l,e)&&screenEpoch==se&&screen().action()==SmartPolicy.ScreenStop.ALLOW&&g.policy.mayStop(now()-original,reason))
                ops.stopOwned(identity) else null
            val checked=if(result?.ok()==true)ops.verify()else null
            resultHandler.post{
                NiuAutoSession.rootBusy.set(false)
                if(!eligible(g,l,e)){releaseCleanupWake();return@post}
                stopPending=false
                if(result==null&&screen().action()!=SmartPolicy.ScreenStop.CANCEL&&now()-original in 0L until g.policy.stopWindowMs()){
                    armGrant=g;armedAt=original;g.policy.arm(original)
                    h.postDelayed(expiry,maxOf(0L,SmartPolicy.INIT_WAIT_MS-(now()-original)))
                    log("停止前安全条件变化 · 未发命令，等待限时复核");return@post
                }
                clearArm()
                if(checked?.verified==true){
                    val locked=screen().retainsOwnership()
                    verifiedLink=if(locked)l else null;verifiedAt=now();postSpeed=0;postOther=0;lastUi=0
                    NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(verified=true,postSpeed=0,postOther=0,postState=if(locked)"WAITING_SILENT" else "USER_RESUMED")
                    h.removeCallbacks(postReview);if(locked)h.postDelayed(postReview,SmartPolicy.POST_VERIFY_MS)
                    log("已核验官方停止 · 同链路被动等待后续数据 · "+checked.diagnostic)
                }else log("停止未核实/进程归属变化 · 不重复执行 · "+(checked?.diagnostic?:result?.diagnostic(false)?:"条件已变化"))
            }
        },"niu-locked-stop").start()
    }
    fun detached(){
        timed.detach();h.removeCallbacks(routeReview);legacyWanted=false
        epoch++;screenEpoch++;launchAllowed=false;launchPending=false;stopPending=false;h.removeCallbacks(review);h.removeCallbacks(postReview);clearArm()
        if(verifiedLink!=null)NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(postSpeed=postSpeed,postOther=postOther,postState="LINK_ENDED")
        verifiedLink=null;link=null;address=null;bonded=false;hasSpeed=false
    }
    fun destroy(){closed=true;detached()}
}


