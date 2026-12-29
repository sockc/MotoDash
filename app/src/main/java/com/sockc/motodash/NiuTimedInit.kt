package com.sockc.motodash

import android.app.KeyguardManager
import android.content.Context
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import kotlin.math.max

/**
 * Persistent, vehicle-local authorization. A single serialized worker owns launch/restore/stop;
 * its cleanup may finish on AA/link loss, but never on explicit authorization revocation.
 * The vehicle GATT remains wholly owned by VehicleProbeService.
 */
internal class NiuTimedInit(
    private val c:Context, private val h:Handler, private val event:(String)->Unit,
    private val eligible:()->Boolean
){
    private fun now()=SystemClock.elapsedRealtime()
    private fun locked():Boolean=c.getSystemService(KeyguardManager::class.java)?.let{it.isDeviceLocked||it.isKeyguardLocked}==true
    private fun dark():Boolean=c.getSystemService(PowerManager::class.java)?.isInteractive==false
    private fun aa():Boolean=MonitorService.data.value.let{it.active&&(it.aaConnected||AutoWake.carVisible.value)}
    private fun demand()=aa()||!NiuAutoSettings.aaLinked(c)||locked()&&dark()
    private fun launchMode():Int {
        val keyguard=c.getSystemService(KeyguardManager::class.java)?:return TimedInitPolicy.PRESENTATION_TRANSIENT
        val power=c.getSystemService(PowerManager::class.java)?:return TimedInitPolicy.PRESENTATION_TRANSIENT
        return TimedInitPolicy.presentationMode(keyguard.isDeviceLocked||keyguard.isKeyguardLocked,power.isInteractive)
    }
    private fun admitted(t:Long):Boolean {
        val mode=launchMode()
        return mode!=TimedInitPolicy.PRESENTATION_TRANSIENT&&TimedInitPolicy.admit(NiuAutoSettings.aaLinked(c),aa(),mode==TimedInitPolicy.PRESENTATION_DARK,VehicleMotion.assess(t).possibleMotion())
    }
    private fun authorized(g:NiuAutoSession.Grant)=NiuAutoSession.valid(g)&&g.scope==NiuVehicleScope.resolve(c,g.address)&&
        (!g.persistent||NiuAutoSettings.matches(c,g.address,true))&&
        c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null)==g.address
    private fun moving(t:Long)=VehicleMotion.assess(t).moving()
    private fun userTask(task:RootOps.Task?)=task?.takeUnless{it.pkg in setOf("android","com.android.systemui","com.android.keyguard")}
    private val policy=TimedInitPolicy()
    @Volatile private var generation=0L
    @Volatile private var attached=false
    @Volatile private var userPresentEpoch=0L
    @Volatile private var lastData=-1L
    @Volatile private var lastSpeedAt=-1L
    private var nextReviewAt=0L
    private var preflightChecks=0
    private var lastPreflightAt=-1L
    private var wasAdmitted=false
    private var running=false
    private var manualEnded=false
    private var lastAa=false
    private val manualObservation=TimedInitPolicy.ManualObservation()
    private var wasDemand=false
    private var wasDark=false
    private var wasMoving=false
    private var postAt=-1L
    private var postSpeed=0L
    private var postOther=0L
    private var postUiAt=-1L
    private var postFirstRx=-1L
    private var postFirstSpeed=-1L
    private data class AttemptFrame(val at:Long,val speed:Boolean,val other:Boolean)
    private val attemptFrames=java.util.ArrayDeque<AttemptFrame>()
    private var wake:PowerManager.WakeLock?=null
    private var admissionWake:PowerManager.WakeLock?=null
    private var admissionWakeUsed=false
    private val tick=Runnable{review()}
    private fun log(s:String){event("Smart BLE · "+s);NiuAutoSession.update(s)}
    private fun currentGrant()=NiuAutoSession.grant?.takeIf{it.timedEnabled&&authorized(it)}
    private fun releaseAdmissionWake(){
        admissionWake?.let{runCatching{if(it.isHeld)it.release()}};admissionWake=null
    }
    private fun prepareLockAdmission(){
        if(!attached||running||admissionWakeUsed||!dark()||aa()||currentGrant()==null||lastData>=0)return
        admissionWakeUsed=true
        if(!NiuAutoSettings.reserveWake(c))return
        try{
            admissionWake=c.getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoDash:NiuAdmission")?.apply{
                setReferenceCounted(false);acquire(25000L)
            }
            if(!NiuAutoSession.rootBusy.get())NiuAutoSession.holdUntil(now()+30000L)
        }catch(_:RuntimeException){releaseAdmissionWake()}
    }
    fun attach(){
        detach()
        attached=true;manualEnded=false;lastAa=false;manualObservation.clear();wasDemand=false;wasDark=false;wasMoving=false;lastData=-1;lastSpeedAt=-1;nextReviewAt=0;preflightChecks=0;lastPreflightAt=-1;wasAdmitted=false;postAt=-1;postSpeed=0;postOther=0
        policy.attach(now());policy.demand(true,now());admissionWakeUsed=false;prepareLockAdmission()
        if(!NiuAutoSession.rootBusy.get()&&demand())NiuAutoSession.holdUntil(now()+30000)
        h.post(tick)
    }
    fun detach(){
        generation++;attached=false;h.removeCallbacks(tick);postAt=-1;attemptFrames.clear();releaseAdmissionWake()
        // Do not release an in-flight worker's bounded wake lock or permit another worker.
    }
    fun screenChanged(userPresent:Boolean=false){
        if(userPresent||!locked()&&!dark())userPresentEpoch++
        if(attached){prepareLockAdmission();h.removeCallbacks(tick);h.post(tick)}
    }
    fun frame(at:Long,speed:Boolean,other:Boolean){
        if(!attached||currentGrant()==null)return
        if(speed)lastSpeedAt=max(lastSpeedAt,at)
        if(speed||other){lastData=max(lastData,at);releaseAdmissionWake()}
        // Preserve a bounded tail for the worker-to-handler handover. Only
        // frames observed on the same link after read-only stop proof count.
        if(running){
            if(attemptFrames.size>=256)attemptFrames.removeFirst()
            attemptFrames.addLast(AttemptFrame(at,speed,other))
            return
        }
        policy.frame(at,speed,other)
        observePost(at,speed,other)
    }
    private fun observePost(at:Long,speed:Boolean,other:Boolean){
        if(postAt<0||at<postAt)return
        val first=postFirstRx<0
        val firstSpeed=speed&&postFirstSpeed<0
        if(first)postFirstRx=at-postAt
        if(firstSpeed)postFirstSpeed=at-postAt
        if(speed)postSpeed++
        if(other)postOther++
        if(other&&postOther==3L)policy.verifiedOther()
        if(first||firstSpeed||now()-postUiAt>=1000||postSpeed==3L||postOther==3L){
            postUiAt=now()
            NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(postSpeed=postSpeed,postOther=postOther,
                postFirstNotificationMs=postFirstRx,postFirstSpeedMs=postFirstSpeed,
                postState=when{postSpeed>=3->"SPEED_CONFIRMED";postOther>=3->"TELEMETRY_CONFIRMED";now()-postAt>=15000->"WAITING_FOR_RIDE";else->"WAITING_SILENT"})
        }
    }
    fun reviewExternal(t:Long,motion:VehicleMotionPolicy.Decision){
        h.removeCallbacks(tick)
        review(t,motion)
    }
    private fun review(t:Long=now(),motion:VehicleMotionPolicy.Decision=VehicleMotion.assess(t)){
        val g=currentGrant()?:return
        if(!attached)return
        if(!eligible())return
        prepareLockAdmission()
        val wanted=demand()
        val darkNow=locked()&&dark()
        val movingNow=motion.moving()
        val activeAa=aa()
        val admittedNow=admitted(t)
        // A genuinely safe new screen/motion/AA state may advance a prior rejected
        // preflight, but rapid toggles may not restart the Root polling loop.
        if(!running&&!manualEnded&&preflightChecks>0&&admittedNow&&!wasAdmitted&&lastPreflightAt>=0&&t-lastPreflightAt>=15000L)
            nextReviewAt=minOf(nextReviewAt,t+1000L)
        wasAdmitted=admittedNow
        if(manualEnded&&((darkNow&&!wasDark)||(movingNow&&!wasMoving&&wanted)||(activeAa&&!lastAa)||(wanted&&!wasDemand))){
            manualObservation.newDemand(t)
        }
        wasDark=darkNow;wasMoving=movingNow;wasDemand=wanted
        if(activeAa&&!lastAa&&!manualEnded)policy.resume(t)
        lastAa=activeAa
        val evidenceAt=if(movingNow)lastSpeedAt else lastData
        val telemetryFresh=evidenceAt>=0&&t-evidenceAt in 0L until TimedInitPolicy.LOSS_MS
        val manualDue=manualEnded&&manualObservation.due(t,wanted,telemetryFresh)
        val next=if(manualEnded)manualObservation.nextAt() else nextReviewAt
        val rootDue=if(!running&&wanted&&next>0&&(manualEnded&&!telemetryFresh||!manualEnded&&admittedNow&&policy.needsObservation(t,movingNow))) (next-t).coerceAtLeast(0) else -1L
        val u=NiuAutoSession.ui.value
        if(u.nextReviewMs!=rootDue)NiuAutoSession.ui.value=u.copy(nextReviewMs=rootDue)
        if(manualDue&&!running&&NiuAutoSession.rootBusy.compareAndSet(false,true)){
            val gen=generation
            manualObservation.checked(t)
            Thread({
                val state=runCatching{OfficialLaunch.resolve(c).takeIf{it.valid()}?.let{RootOps(c.cacheDir).verifyTimed(it.uid)}}.getOrNull()
                h.post{
                    NiuAutoSession.rootBusy.set(false)
                    if(attached&&gen==generation&&currentGrant()===g){
                        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(rootState=state?.classification?:"ROOT_UNAVAILABLE")
                        if(state?.verified==true){
                            manualEnded=false;manualObservation.clear();preflightChecks=0;lastPreflightAt=-1;nextReviewAt=now();policy.resume(now())
                            log("官方已由用户停止 · 恢复按需监听")
                        }else if(manualObservation.sleeping()){
                            log("官方保留用户使用或状态未知 · 有界复核结束，等待新的车机/移动/锁屏需求")
                        }else if(manualObservation.checks()<=2||manualObservation.checks()%5==0){
                            log("官方保留用户使用 · 只读复核 "+(state?.diagnostic?:"核验不可用")+" · 下次 ${((manualObservation.nextAt()-now()).coerceAtLeast(0))/1000}s")
                        }
                    }
                }
            },"niu-manual-review").start()
        }
        if(wanted&&!manualEnded&&!running&&activeAa&&policy.canRenewAa(t,movingNow))policy.resume(t)
        if(postAt>=0&&t-postAt>=15000&&postSpeed<3&&postOther<3&&NiuAutoSession.ui.value.postState=="WAITING_SILENT")
            NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(postState=if(lastData<postAt)"WAITING_NO_VALID_DATA" else "WAITING_FOR_RIDE")
        if(!running&&!manualEnded&&wanted&&t>=nextReviewAt&&admittedNow&&policy.shouldLaunch(t,movingNow,activeAa)&&
            !NiuAutoSession.rootBusy.get()){
            // A recent valid notification suppresses a launch unless speed is missing during evidence of motion.
            if((lastSpeedAt<0||t-lastSpeedAt>=TimedInitPolicy.LOSS_MS)&&(lastData<0||t-lastData >=TimedInitPolicy.LOSS_MS||movingNow)){
                val seconds=NiuAutoSettings.stopSeconds(c)
                if(NiuAutoSession.deadline(g)-t>=seconds*1000L+40000&&
                    NiuAutoSession.rootBusy.compareAndSet(false,true)){
                    val remaining=NiuAutoSettings.timedRemaining(c)
                    if(remaining==0L)runAttempt(g,seconds)
                    else{
                        nextReviewAt=t+remaining
                        NiuAutoSession.rootBusy.set(false)
                        log("全局启动频率保护 · 下次 ${remaining/1000}s")
                    }
                }
            }
        }
        // VehicleProbeService owns the periodic link/motion/recovery loop.
        // Keep only near-deadline expedited review on this handler.
        if(attached&&currentGrant()!=null&&!running&&wanted){
            val due=if(manualEnded)manualObservation.nextAt() else nextReviewAt
            if(due>t&&due-t<=3000L&&(!manualEnded||!telemetryFresh))h.postDelayed(tick,(due-t).coerceIn(250L,1000L))
        }
    }
    fun requestNow(){
        val g=currentGrant()
        if(g==null||!attached||!eligible()||running||VehicleMotion.assess(now()).possibleMotion()){log("等待已授权车辆连接或当前任务完成");return}
        if(lastData>=0&&now()-lastData<TimedInitPolicy.LOSS_MS){log("已有有效原车数据 · 无需启动");return}
        if(!NiuAutoSession.rootBusy.compareAndSet(false,true)){log("已有 Root 操作");return}
        if(NiuAutoSettings.timedRemaining(c)>0){NiuAutoSession.rootBusy.set(false);log("启动频率保护 · 稍后重试");return}
        manualEnded=false;manualObservation.clear();runAttempt(g,NiuAutoSettings.stopSeconds(c),true)
    }
    private fun runAttempt(g:NiuAutoSession.Grant,seconds:Int,manualRequest:Boolean=false){
        running=true
        val gen=generation
        val started=now()
        postAt=-1;attemptFrames.clear();postFirstRx=-1;postFirstSpeed=-1
        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(attempts=NiuAutoSession.ui.value.attempts+1,
            verified=false,postSpeed=0,postOther=0,reason="TIMED",postState="NOT_VERIFIED",restore="NOT_ATTEMPTED",proof="NOT_ATTEMPTED",proofChecks=0,stopDetail="NOT_ATTEMPTED",launchMs=-1,restoreMs=-1,runMs=-1,verifiedMs=-1,targetSeconds=seconds,timerOrigin="NOT_CONFIRMED",proofDetail="—",preflightReason="—",nextReviewMs=-1,rootState="CHECKING",postFirstNotificationMs=-1,postFirstSpeedMs=-1,runDeltaMs=-1)
        NiuAutoSession.holdUntil(minOf(NiuAutoSession.deadline(g),started+seconds*1000L+45000))
        try{
            wake=c.getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MotoDash:NiuTimed")?.apply{
                setReferenceCounted(false);acquire(seconds*1000L+45000)
            }
        }catch(_:RuntimeException){wake=null}
        releaseAdmissionWake()
        log("定时初始化 · ${seconds}s · 核验官方与前台任务")
        Thread({
            val root=RootOps(c.cacheDir)
            var message="未执行启动"
            var verified=false
            var manual=false
            var stoppedAt=-1L
            var actualMs=-1L
            var launchMs=-1L
            var restoreMs=-1L
            var timerOrigin="NOT_CONFIRMED"
            var verifiedMs=-1L
            var restoreState="NOT_ATTEMPTED"
            var actualLaunch=false
            var actualRequest=false
            var uncertainRequest=false
            var launchRequestedAt=-1L
            var proofDetail="—"
            var preflightReason="—"
            var proofState="NOT_ATTEMPTED"
            var proofAttempts=0
            var proofToken:String?=null
            var proofObserved:String?=null
            var pendingCohort:String?=null
            var stopDetail="NOT_ATTEMPTED"
            var rootState="UNKNOWN"
            try{
                run {
                    val entry=OfficialLaunch.resolve(c)
                    if(!entry.valid()){message="官方入口不可用";return@run}
                    val hz=try{android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK)}catch(_:Exception){-1L}
                    if(entry.uid !in 10000..99999||hz<=0){message="官方 UID 或系统时钟不可核验 · 不启动";return@run}
                    var before=root.verifyTimed(entry.uid)
                    // Transient proc disappearance is rechecked within this attempt;
                    // never override a real running official process.
                    for(i in 0..1){
                        if(!before.retryable||!authorized(g)||generation!=gen)break
                        Thread.sleep(1000)
                        before=root.verifyTimed(entry.uid)
                    }
                    rootState=before.classification
                    if(!before.verified){manual=!before.retryable;preflightReason=if(before.retryable)"PROC_TRANSIENT" else "OFFICIAL_RUNNING_OR_UNPROVEN";message="官方已在运行或无法核验 · 不接管 · "+before.diagnostic;return@run}
                    // Snapshot Android presentation and task as a pair, then recheck
                    // the pair before reserving an actual-launch token. A transition
                    // requests a new preflight instead of reusing stale dark mode.
                    val mode=launchMode()
                    val lockedDark=mode==TimedInitPolicy.PRESENTATION_DARK
                    val launchPresentationEpoch=userPresentEpoch
                    fun taskSnapshot():RootOps.Task?=userTask(root.foregroundTimed())?:if(locked()&&dark())userTask(root.lockedFocusTimed())else null
                    fun currentPresentation()=launchMode()==mode&&userPresentEpoch==launchPresentationEpoch
                    fun launchStillEligible():Boolean=authorized(g)&&generation==gen&&attached&&eligible()&&currentPresentation()&&
                        (manualRequest||admitted(now()))&&(!VehicleMotion.assess(now()).possibleMotion()||lockedDark)&&
                        !(lastSpeedAt>=0&&now()-lastSpeedAt<TimedInitPolicy.LOSS_MS)&&
                        !(lastData>=0&&now()-lastData<TimedInitPolicy.LOSS_MS&&!moving(now()))
                    if(mode==TimedInitPolicy.PRESENTATION_TRANSIENT||!launchStillEligible()){
                        preflightReason="ANDROID_PRESENTATION_UNSAFE";message="屏幕/行驶状态或授权变化 · 等待安全时机";return@run
                    }
                    val foregroundCheck=root.launchTaskCheck(lockedDark)
                    val previous=userTask(foregroundCheck.task)
                    val previousFromLockFocus=previous!=null&&lockedDark
                    if(previous?.niu()==true){manual=true;preflightReason="OFFICIAL_FOREGROUND";message="官方已在前台 · 不接管";return@run}
                    if(previous==null&&(!lockedDark||foregroundCheck.reason!="KNOWN_NO_PHYSICAL_TASK")){
                        preflightReason=foregroundCheck.reason;message="前台任务/屏幕无法核验 · 不启动 · "+foregroundCheck.reason+(if(foregroundCheck.powerDetail.isNotEmpty())" · power="+foregroundCheck.powerDetail else "");return@run
                    }
                    if(!launchStillEligible()){
                        preflightReason="PRESENTATION_CHANGED_BEFORE_RESERVE";message="启动前屏幕/任务或行驶条件变化 · 已取消";return@run
                    }
                    val reservation=NiuAutoSettings.reserveTimedToken(c)
                    if(reservation==null){preflightReason="GLOBAL_BUDGET";message="全局启动频率保护 · 未启动";return@run}
                    if(!launchStillEligible()){
                        NiuAutoSettings.refundRejectedTimed(c,reservation)
                        preflightReason="PRESENTATION_CHANGED_BEFORE_COMMAND";message="启动前授权、屏幕或连接变化 · 已取消";return@run
                    }
                    val launchStarted=now()
                    val activeClockStart=SystemClock.uptimeMillis()
                    launchRequestedAt=launchStarted
                    val result=root.startTimed(entry.component,entry.category,previous,lockedDark,entry.uid)
                    val launchAt=now()
                    val activeClockEnd=SystemClock.uptimeMillis()
                    launchMs=launchAt-launchStarted
                    if(result.preLaunchRejected()){
                        val refunded=NiuAutoSettings.refundRejectedTimed(c,reservation)
                        preflightReason="GUARD_"+result.code+"_"+result.guardPhase()
                        message="启动前复核失败 · 未启动 · phase="+result.guardPhase()+" · exit="+result.code+" · expected="+(if(lockedDark)"LOCKED_DARK" else "AWAKE")+" · quotaRefund="+refunded+(RootOps.powerDiagnostic(result).let{if(it.isNotEmpty())" · power="+it else ""})
                        manual=result.code==43||result.code==45
                        return@run
                    }
                    actualRequest=result.launchRequested()||result.coldLaunched()
                    uncertainRequest=!actualRequest
                    if(!result.coldLaunched()){
                        manual=result.launched()||uncertainRequest
                        message="官方冷启动未确认 · 不停止 · "+result.diagnostic(false)
                        return@run
                    }
                    actualLaunch=true
                    val bootStart=RootOps.bootClockMs(result.output,"md_boot_start")
                    val bootEnd=RootOps.bootClockMs(result.output,"md_boot_end")
                    val prewarmed=RootOps.prewarmTokens(result.output)
                    val statOffset=RootOps.kernelStatOffset(RootOps.shellTicks(result.output),hz,bootStart,launchStarted,launchAt,activeClockStart,activeClockEnd)
                    proofDetail="kernelStart=$bootStart kernelEnd=$bootEnd elapsed=$launchStarted..$launchAt uptime=$activeClockStart..$activeClockEnd hz=$hz statOffset=$statOffset usapCandidates="+prewarmed.size
                    var timerStart=launchStarted
                    var deadline=TimedInitPolicy.runDeadline(timerStart,seconds)
                    timerOrigin="NOT_CONFIRMED"
                    // Restore first, even if the official process is not yet visible to ps.
                    // Only the just-launched official physical task can be moved away from.
                    var front=taskSnapshot()
                    // Keyguard transition can briefly obscure the real physical task.
                    // Recheck only inside this cold launch; never reacquire after a
                    // genuine other task has appeared.
                    val restoreLimit=launchAt+3500L
                    for(i in 0..1){
                        if(front!=null||previous==null||!authorized(g)||now()>=restoreLimit)break
                        Thread.sleep(150)
                        front=taskSnapshot()
                    }
                    val owned=front?.takeIf{it.niu()}
                    var restored:RootOps.Result?=null
                    val restoreStarted=now()
                    fun restoreExact(task:RootOps.Task):RootOps.Result?{
                        val old=previous?:return null
                        if(!authorized(g))return null
                        return if(locked()&&dark())root.restoreLockedTimed(old,task) else root.restoreTimed(old,task)
                    }
                    if(previous!=null&&owned!=null&&authorized(g)){
                        restored=restoreExact(owned)
                        // A guard rejection means the restore command was NOT
                        // entered. Retry at most once after lock/power transition,
                        // only if the same exact official task is still resumed.
                        if(restored?.code in listOf(61,63,64)&&now()<restoreLimit&&authorized(g)&&userPresentEpoch==launchPresentationEpoch){
                            val observed=taskSnapshot()
                            if(owned.exact(observed))restored=restoreExact(owned)
                            else front=observed
                        }
                        restoreMs=now()-restoreStarted
                    }
                    val after=taskSnapshot()
                    restoreState=when {
                        previous!=null&&previous.exact(after)->if(previousFromLockFocus)"LOCKED_ORIGINAL_TASK" else "ORIGINAL_TASK"
                        after!=null&&!after.niu()->"OTHER_TASK"
                        previous==null->"LOCKED_NO_TASK"
                        owned==null->"OFFICIAL_TASK_UNCONFIRMED"
                        restored==null->"NOT_ATTEMPTED"
                        else->"UNCONFIRMED_"+restored.code
                    }
                    // Once another genuine user task appears or a restore may
                    // have succeeded, never pull the user back to an old task.
                    val restoreMayHaveMoved=restored!=null&&restored.code !in listOf(61,62,63,64)
                    var away=front?.niu()==false||after!=null&&!after.niu()||restoreMayHaveMoved
                    fun safeForeground(current:RootOps.Task?):Boolean{
                        if(current!=null&&!current.niu()){away=true;return true}
                        if(away&&current?.niu()==true)return false
                        if(!(locked()&&dark()))return false
                        // Never acquire a different official task after launch.
                        if(userPresentEpoch!=launchPresentationEpoch)return false
                        if(current!=null&&(owned==null||!owned.exact(current)))return false
                        // A dark, unambiguous cold-start session is still
                        // protected by the final shell foreground + power guard.
                        return true
                    }
                    fun confirmForeground(initial:RootOps.Task?):Boolean{
                        var candidate=initial
                        // Brief unlock/keyguard transition is not itself user
                        // ownership loss. Re-read only an obscured task, never
                        // a visible official task after the user has returned.
                        for(i in 0..1){
                            if(candidate!=null||locked()&&dark()||!away||!authorized(g))break
                            Thread.sleep(100)
                            candidate=taskSnapshot()
                        }
                        return safeForeground(candidate)
                    }
                    if(!confirmForeground(after)){
                        message="前台恢复未确认或用户已接管 · 不自动停止";manual=true;return@run
                    }
                    // Delay in process discovery is permitted, not an unlimited search.
                    // Only a process born in this cold-launch window can be owned.
                    // A first proof may complete after the desired stop time if root is slow,
                    // but no new PID may be acquired outside the bounded proof window.
                    val proofLimit=launchAt+5000L
                    do {
                        if(!authorized(g)){message="授权已撤销 · 不停止";return@run}
                        if(proofToken==null){
                            if(proofAttempts>=3||now()>proofLimit){
                                message="官方进程归属核验超时 · 不停止";manual=true;return@run
                            }
                            val captureStarted=now()
                            val proof=root.captureTimedCohort(entry.uid)
                            val captureEnded=now()
                            proofAttempts++
                            proofState=proof.reason
                            val token=proof.token
                            if(token!=null){
                                proofObserved=token
                                val birth=RootOps.proveKernelBirth(token,bootStart,bootEnd,proof.bootMs,hz,
                                    launchStarted,launchAt,captureStarted,captureEnded,prewarmed,statOffset)
                                proofDetail=birth.reason+" · kernel=$bootStart..$bootEnd capture="+proof.bootMs+" hz=$hz statOffset=$statOffset shellTicks="+RootOps.shellTicks(result.output)+" · elapsed=$launchStarted..$launchAt/$captureStarted..$captureEnded uptime=$activeClockStart..$activeClockEnd"
                                if(birth.elapsedMs<0){
                                    proofState=birth.reason.substringBefore(' ')
                                    message="进程归属/时钟无法核验 · 不停止";manual=true;return@run
                                }
                                // More than one genuine main requires two matching observations.
                                // Never acquire a new cohort once ownership has been committed.
                                if(token.contains(',')&&pendingCohort!=token){
                                    pendingCohort=token
                                    proofState+=" · 待连续核验"
                                }else{
                                    timerStart=birth.elapsedMs;deadline=TimedInitPolicy.runDeadline(timerStart,seconds)
                                    timerOrigin=if(birth.prewarmed)"PREWARM_UPPER_BOUND" else if(token.contains(','))"COHORT_LATEST_BIRTH" else "PROCESS_BIRTH"
                                    proofToken=token
                                }
                            }else if(!proof.retryable){
                                message="官方进程归属未确认 · 不停止";manual=true;return@run
                            }else pendingCohort=null
                        }
                        if(!confirmForeground(taskSnapshot())){
                            manual=true;message="官方前台变化或任务不明确 · 用户优先";return@run
                        }
                        if(proofToken!=null&&now()>=deadline)break
                        val remain=if(proofToken==null)proofLimit-now() else deadline-now()
                        if(remain>0)Thread.sleep(minOf(if(proofToken==null)1000L else if(remain>10000L)1500L else 500L,remain))
                    }while(true)
                    val identity=proofToken?:return@run
                    if(!authorized(g)||now()-started>seconds*1000L+40000){message="授权或执行窗口已结束 · 不停止";return@run}
                    actualMs=now()-timerStart
                    val stopped=root.stopTimedCohortGuarded(identity,entry.uid,locked()&&dark()&&userPresentEpoch==launchPresentationEpoch,if(away)null else owned)
                    val removedDetail=stopped.output.lineSequence().firstOrNull{it.matches(Regex("cohort_removed=[0-8]"))}?.let{" "+it}.orEmpty()
                    stopDetail="exit="+stopped.code+removedDetail
                    if(!stopped.ok()){manual=true;message="停止保护触发 · 不重复执行 · "+stopped.diagnostic(false);return@run}
                    stoppedAt=now()
                    // Force-stop is sent once. A slow Thanox/process teardown may need
                    // bounded read-only verification, never another force-stop.
                    val verificationDelays=longArrayOf(200L,500L,1000L)
                    for(i in 0..verificationDelays.size){
                        val state=root.verifyTimed(entry.uid)
                        verified=state.verified;rootState=state.classification
                        stopDetail="COMMAND_OK "+(if(verified)"EXIT_VERIFIED" else if(state.processesGone)"PROCESS_EXITED_FLAG_UNVERIFIED" else "EXIT_UNVERIFIED")+" check="+(i+1)+removedDetail+" "+state.diagnostic
                        if(verified||!authorized(g)||now()-started>seconds*1000L+40000L)break
                        if(i<verificationDelays.size)Thread.sleep(verificationDelays[i])
                    }
                    if(verified){stoppedAt=now();verifiedMs=stoppedAt-timerStart}
                    message=if(verified)"已核验定时停止 · 继续原链路监听" else "停止未核实 · 不重复停止"
                    if(!verified)manual=true
                }
            }catch(_:InterruptedException){Thread.currentThread().interrupt();message="定时任务中断 · 不重复停止"}
            catch(e:Exception){message="定时任务异常 "+e.javaClass.simpleName}
            finally{
                wake?.let{runCatching{if(it.isHeld)it.release()}};wake=null
                h.post{
                    running=false;NiuAutoSession.rootBusy.set(false)
                    NiuAutoSession.holdUntil(0)
                    if(generation!=gen||!attached||currentGrant()!==g){attemptFrames.clear();return@post}
                    if(actualRequest||uncertainRequest)policy.launch(launchRequestedAt.coerceAtLeast(started))
                    if(actualRequest||uncertainRequest){preflightChecks=0;lastPreflightAt=-1}else{preflightChecks=(preflightChecks+1).coerceAtMost(20);lastPreflightAt=now()}
                    nextReviewAt=now()+(if(actualRequest||uncertainRequest)TimedInitPolicy.COOLDOWN_MS else TimedInitPolicy.preflightDelay(preflightChecks,preflightReason))
                    if(manual){manualEnded=true;manualObservation.enter(now());policy.abandon()}
                    val old=NiuAutoSession.ui.value
                    NiuAutoSession.ui.value=old.copy(launches=old.launches+(if(actualLaunch)1 else 0),
                        launchRequests=old.launchRequests+(if(actualRequest)1 else 0),
                        launchFailures=old.launchFailures+(if(actualRequest&&!actualLaunch)1 else 0),
                        launchUncertain=old.launchUncertain+(if(uncertainRequest)1 else 0),
                        nextReviewMs=(if(manual)manualObservation.nextAt() else nextReviewAt)-now(),
                        preflightReason=preflightReason,proofDetail=proofDetail,rootState=rootState)
                    if(verified){
                        postAt=stoppedAt;postSpeed=0;postOther=0;postUiAt=-1
                        NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(verified=true,postState="WAITING_SILENT")
                        attemptFrames.forEach{f->if(f.at>=postAt){policy.frame(f.at,f.speed,f.other);observePost(f.at,f.speed,f.other)}}
                    }
                    attemptFrames.clear()
                    NiuAutoSession.ui.value=NiuAutoSession.ui.value.copy(restore=restoreState,proof=proofState,proofChecks=proofAttempts,
                        stopDetail=stopDetail,launchMs=launchMs,restoreMs=restoreMs,runMs=actualMs,verifiedMs=verifiedMs,targetSeconds=seconds,timerOrigin=timerOrigin,runDeltaMs=if(actualMs<0)-1 else actualMs-seconds*1000L)
                    log(message+" · restore=$restoreState · proof=$proofState · proofAttempts=$proofAttempts"+
                        (proofObserved?.let{" · verifiedMainCount="+it.split(',').size}?:"")+" · stop=$stopDetail"+
                        (if(launchMs>=0)" · 启动 ${launchMs}ms" else "")+
                        (if(restoreMs>=0)" · 恢复命令 ${restoreMs}ms" else "")+
                        (if(actualMs>=0)" · 进程启动至停止请求 ${actualMs}ms / 目标 ${seconds}s" else ""))
                }
            }
        },"niu-timed-init").start()
    }
}




