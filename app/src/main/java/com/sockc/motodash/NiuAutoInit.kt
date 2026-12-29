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
    internal class Grant(val address:String,val started:Long,val policy:SmartPolicy,val persistent:Boolean,val scope:NiuVehicleScope.Scope){var wakeWindows=0;val timedEnabled get()=persistent||policy.experimental()}
    @Volatile internal var grant:Grant?=null
        private set
    @Volatile private var holdUntil=0L
    val rootBusy=AtomicBoolean(false)
    data class Ui(val authorized:Boolean=false,val mode:String="STABLE",val status:String="未授权 · 被动监听",val longEnabled:Boolean=false,val manualPause:Boolean=false,
        val launches:Int=0,val verified:Boolean=false,val postSpeed:Long=0,val postOther:Long=0,
        val reason:String="—",val postState:String="NOT_VERIFIED",val attempts:Int=0,
        val restore:String="NOT_ATTEMPTED",val proof:String="NOT_ATTEMPTED",val proofChecks:Int=0,
        val stopDetail:String="NOT_ATTEMPTED",val launchMs:Long=-1,val restoreMs:Long=-1,val runMs:Long=-1,
        val verifiedMs:Long=-1,val targetSeconds:Int=0,val timerOrigin:String="NOT_CONFIRMED",val linkPhase:String="DETACHED",
        val launchRequests:Int=0,val launchFailures:Int=0,val launchUncertain:Int=0,val nextReviewMs:Long=-1,
        val preflightReason:String="—",val proofDetail:String="—",val firstNotificationMs:Long=-1,val firstSpeedMs:Long=-1,
        val movement:String="UNKNOWN",val movementEvidence:String="NO_FRESH_SPEED",val screenInteractive:Boolean?=null,
        val deviceLocked:Boolean?=null,val keyguardLocked:Boolean?=null,val rootState:String="UNKNOWN",
        val aaRecoveryCount:Int=0,val aaRecoveryAction:String="IDLE",val aaNextReviewMs:Long=-1,
        val postFirstNotificationMs:Long=-1,val postFirstSpeedMs:Long=-1,val runDeltaMs:Long=-1) {
        fun report()="Smart BLE V${BuildConfig.VERSION_NAME} · link=$linkPhase · mode=$mode authorized=$authorized longEnabled=$longEnabled manualPause=$manualPause attempts=$attempts launches=$launches launchRequests=$launchRequests launchFailures=$launchFailures launchUncertain=$launchUncertain nextReviewMs=$nextReviewMs preflight=$preflightReason firstNotificationMs=$firstNotificationMs firstSpeedMs=$firstSpeedMs stopReason=$reason stopVerified=$verified postStopState=$postState validSinceVerifiedStop=$postSpeed qualifiedOtherSinceStop=$postOther restore=$restore proof=$proof proofChecks=$proofChecks stop=$stopDetail timer=$timerOrigin targetSeconds=$targetSeconds launchMs=$launchMs restoreMs=$restoreMs runMs=$runMs verifiedMs=$verifiedMs · movement=$movement/$movementEvidence interactive=$screenInteractive deviceLocked=$deviceLocked keyguardLocked=$keyguardLocked rootState=$rootState aaRecovery=$aaRecoveryCount/$aaRecoveryAction aaNextReviewMs=$aaNextReviewMs postFirstRxMs=$postFirstNotificationMs postFirstSpeedMs=$postFirstSpeedMs runDeltaMs=$runDeltaMs · processProof=$proofDetail · $status"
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
        if((!enabled||paused||grant?.scope!=NiuVehicleScope.selected(c))&&grant?.persistent==true)revokeRuntime("长期授权暂停或不存在 · 保留被动监听")
        val current=ui.value
        ui.value=current.copy(longEnabled=enabled,manualPause=paused,authorized=valid(grant),
            status=if(paused)"长期授权已暂停 · 手动连接或恢复后生效" else if(enabled&&!current.longEnabled&&!valid(grant))"长期授权已保存 · 等待同车连接" else current.status)
    }
    internal fun install(c:Context,address:String,smart:Boolean,persistent:Boolean){
        val scope=NiuVehicleScope.resolve(c,address)?:return
        val g=Grant(address,SystemClock.elapsedRealtime(),SmartPolicy(smart&&!persistent),persistent,scope)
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
        if(g!=null&&valid(g)&&g.address==address&&g.scope==NiuVehicleScope.resolve(c,address)&&(g.persistent||SystemClock.elapsedRealtime()-g.started<SmartPolicy.SESSION_MS-SmartPolicy.INIT_WAIT_MS)){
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

/** All accepted launches use the same timed worker, independently of keyguard transitions. */
internal class NiuAutoInit(private val c:Context,private val h:Handler,private val event:(String)->Unit) {
    private fun now()=SystemClock.elapsedRealtime()
    private fun unlocked()=c.getSystemService(KeyguardManager::class.java)?.let{!it.isDeviceLocked&&!it.isKeyguardLocked}==true
    private fun owner()=android.os.Process.myUid()/100000==0
    @Volatile private var link:BluetoothGatt?=null
    @Volatile private var address:String?=null
    @Volatile private var bonded=false
    @Volatile private var closed=false
    @Volatile private var epoch=0L
    private var subscribedAt=0L
    private var frameStats=ProbeStats()
    private var lastFrameAt=-1L
    private var lastSpeedAt=-1L
    private var lastQualifiedAt=-1L
    private val timed by lazy { NiuTimedInit(c,Handler(Looper.getMainLooper()),event) {
        eligible(NiuAutoSession.grant,link,epoch)
    } }
    private fun log(s:String){event("Smart BLE · "+s);NiuAutoSession.update(s)}
    @SuppressLint("MissingPermission")
    private fun eligible(g:NiuAutoSession.Grant?,l:BluetoothGatt?,e:Long):Boolean=
        !closed&&!VehicleProbeService.state.value.pending&&l!=null&&link===l&&epoch==e&&bonded&&runCatching{l.device.bondState==BluetoothDevice.BOND_BONDED}.getOrDefault(false)&&address==g?.address&&NiuAutoSession.valid(g)&&owner()&&
            g!!.scope==NiuVehicleScope.resolve(c,address)&&(!g.persistent||NiuAutoSettings.matches(c,address,bonded))&&
            c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null)==address
    fun authorize(target:String?,isBonded:Boolean,smart:Boolean){
        if(target==null||!isBonded||!owner()||!unlocked()){log("请停车、解锁手机并连接已配对车辆");return}
        if(!NiuAutoSession.rootBusy.compareAndSet(false,true)){log("已有 Root 操作");return}
        cancel("正在检查 Root 权限")
        val e=epoch
        Thread({
            val r=RootOps(c.cacheDir).check()
            h.post{
                NiuAutoSession.rootBusy.set(false)
                if(closed||epoch!=e)return@post
                if(!r.root()){log("Root 未获授权 · 保留手动激活");return@post}
                if(!unlocked()||address!=target||!bonded){log("授权期间车辆或屏幕状态变化，请重新确认");return@post}
                if(!NiuAutoSettings.enable(c,target)){log("无法保存长期授权 · 未启用");return@post}
                NiuAutoSession.install(c,target,false,true)
                if(link!=null&&address==target){
                    updateLinkPhase()
                    timed.attach()
                    MonitorService.verifiedVehicleSpeed.value?.takeIf{it.fresh(now())}?.let{timed.frame(it.at,true,false)}
                }
            }
        },"niu-root-consent").start()
    }
    fun initializeNow(){
        if(!eligible(NiuAutoSession.grant,link,epoch)){log("请连接已配对车辆并开启自动初始化");return}
        timed.requestNow()
    }
    fun cancel(message:String="用户撤销自动初始化",forget:Boolean=false){
        timed.detach();epoch++
        if(forget)NiuAutoSession.disable(c,message)else NiuAutoSession.revokeRuntime(message)
        event("Smart BLE · "+message)
    }
    fun subscribed(l:BluetoothGatt,addr:String,isBonded:Boolean){
        detached()
        link=l;address=addr;bonded=isBonded;subscribedAt=now();frameStats=ProbeStats();lastFrameAt=-1;lastSpeedAt=-1;lastQualifiedAt=-1
        NiuAutoSession.prepare(c,addr,isBonded)
        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(verified=false,postSpeed=0,postOther=0,reason="—",postState="NOT_VERIFIED",linkPhase="SUBSCRIBED_NO_FRAME",firstNotificationMs=-1,firstSpeedMs=-1,postFirstNotificationMs=-1,postFirstSpeedMs=-1)
        if(eligible(NiuAutoSession.grant,l,epoch))timed.attach()
    }
    // A lock/unlock broadcast changes launch admission, never revokes in-flight ownership.
    fun screenChanged(userPresent:Boolean=false){timed.screenChanged(userPresent)}
    fun reviewTimed(at:Long,motion:VehicleMotionPolicy.Decision){if(link!=null&&NiuAutoSession.grant?.timedEnabled==true)timed.reviewExternal(at,motion)}
    fun frame(l:BluetoothGatt,value:ByteArray,speed:Boolean,at:Long){
        if(link!==l)return
        val oldOther=frameStats.qualifiedOther;frameStats.receive(value,at-subscribedAt)
        val qualified=speed||frameStats.qualifiedOther>oldOther
        lastFrameAt=maxOf(lastFrameAt,at)
        if(speed)lastSpeedAt=maxOf(lastSpeedAt,at)
        if(qualified)lastQualifiedAt=maxOf(lastQualifiedAt,at)
        val u=NiuAutoSession.ui.value
        val firstFrame=if(u.firstNotificationMs<0)(at-subscribedAt).coerceAtLeast(0) else u.firstNotificationMs
        val firstSpeed=if(speed&&u.firstSpeedMs<0)(at-subscribedAt).coerceAtLeast(0) else u.firstSpeedMs
        if(firstFrame!=u.firstNotificationMs)event("Smart BLE · 第一帧通知 ${firstFrame}ms（订阅后）")
        if(firstSpeed!=u.firstSpeedMs)event("Smart BLE · 第一帧有效车速 ${firstSpeed}ms（订阅后）")
        if(firstFrame!=u.firstNotificationMs||firstSpeed!=u.firstSpeedMs)
            NiuAutoSession.ui.value=u.copy(firstNotificationMs=firstFrame,firstSpeedMs=firstSpeed)
        updateLinkPhase(at)
        timed.frame(at,speed,frameStats.qualifiedOther>oldOther)
    }
    /** Speed validity and transport validity are independent. Zero is a speed
     * sample; loss of any notification is a distinct subscribed state. */
    fun updateLinkPhase(at:Long=now()){
        if(link==null)return
        val phase=when{
            lastSpeedAt>=0&&at-lastSpeedAt in 0L..2999L->"VALID_SPEED"
            lastSpeedAt>=0&&lastQualifiedAt>=0&&at-lastQualifiedAt<TimedInitPolicy.LOSS_MS->"SPEED_STALE_OTHER"
            lastSpeedAt>=0->"SPEED_STALE"
            lastQualifiedAt>=0&&at-lastQualifiedAt<TimedInitPolicy.LOSS_MS->"QUALIFIED_OTHER"
            lastFrameAt<0->"SUBSCRIBED_NO_FRAME"
            at-lastFrameAt>=TimedInitPolicy.LOSS_MS->"NOTIFICATION_STALE"
            else->"RAW_FRAME_ONLY"
        }
        val u=NiuAutoSession.ui.value
        if(u.linkPhase!=phase){
            NiuAutoSession.ui.value=u.copy(linkPhase=phase)
            event("Smart BLE · link="+phase)
        }
    }
    fun detached(){
        timed.detach();epoch++;link=null;address=null;bonded=false
        NiuAutoSession.ui.value=NiuAutoSession.ui.value.let{it.copy(linkPhase="DETACHED",postState=if(it.verified)"LINK_ENDED" else it.postState)}
    }
    fun destroy(){closed=true;detached()}
}


