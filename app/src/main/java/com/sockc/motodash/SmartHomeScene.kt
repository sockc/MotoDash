package com.sockc.motodash

/** Home rendering only. This policy does not admit, finish, recover or persist a session,
 * select a speed source, wake a device, or extend a collector's lifetime. Monotonic times
 * are supplied by the existing dashboard refresh; no new timer or service is required. */
internal enum class SmartHomeSceneLayout { OFFLINE, PREPARING, RIDING, PARKED, CHARGING, UNKNOWN }
internal enum class SmartHomeScene(val title:String,val layout:SmartHomeSceneLayout) {
    OFFLINE("离线待机",SmartHomeSceneLayout.OFFLINE),
    APPROACHING("已确认靠近",SmartHomeSceneLayout.PREPARING),
    PREPARING("连接准备",SmartHomeSceneLayout.PREPARING),
    RIDING("骑行中",SmartHomeSceneLayout.RIDING),
    TEMPORARY_STOP("临时停车",SmartHomeSceneLayout.RIDING),
    PARKED("停车观察",SmartHomeSceneLayout.PARKED),
    CHARGING("充电中",SmartHomeSceneLayout.CHARGING),
    CHARGE_PAUSED("充电暂停 / 待确认",SmartHomeSceneLayout.CHARGING),
    UNKNOWN("场景待确认",SmartHomeSceneLayout.UNKNOWN)
}
internal enum class SmartHomeMotion { MOVING, STATIONARY, POSSIBLE_MOVING, UNKNOWN }

/** Bounded, read-only view of the current visit. No addresses, consent tokens or raw payloads.
 * A completed visit is not evidence of recent proximity; the near time must still be fresh. */
internal data class SmartHomePresence(
    val enabled:Boolean=false,val radioOn:Boolean?=null,val registered:Boolean=false,val observing:Boolean=false,
    val bindingValid:Boolean=false,val visit:String="—",val confirmedNear:Boolean=false,val pending:Boolean=false,
    val completed:Boolean=false,val reusedService:Boolean?=null,val nearAt:Long?=null,val requestAt:Long?=null,
    val timeline:Map<String,Long> = emptyMap(),val bmsLeadMs:Long?=null,val speedLeadMs:Long?=null,
    val reusedAtStart:Map<String,Boolean> = emptyMap(),val revision:String?=null
) {
    val statusText:String get()=when {
        !enabled->"智能唤醒未开启"
        radioOn==false->"蓝牙关闭 · 等待恢复"
        !bindingValid->"当前绑定待核验"
        pending->"已请求采集 · 等待确认"
        visit=="DENIED"||visit=="UNCERTAIN"->"本次唤醒待确认"
        confirmedNear&&!completed->"已确认靠近"
        completed&&confirmedNear->"本次唤醒已完成"
        registered||observing->"已布防 · 等待靠近"
        else->"等待布防"
    }
    fun forNow(now:Long):SmartHomePresence {
        val near=confirmedNear&&nearAt?.let{now-it in 0 until SmartPresence.VEHICLE_WINDOW_MS}==true
        val request=pending&&requestAt?.let{now-it in 0 until (if(visit=="STARTED")30_000L else 20_000L)}==true
        return copy(confirmedNear=near&&bindingValid&&radioOn!=false,pending=request&&bindingValid&&radioOn!=false)
    }
    companion object {
        /** Existing English diagnostic protocol, not localized UI text. Only the current
         * synchronized milestone snapshot is supplied by SmartPresence.homeSnapshot. */
        fun milestones(report:String):Triple<Map<String,Long>,Map<String,Boolean>,Pair<Long?,Long?>> {
            if(!report.startsWith("TIMELINE visit="))return Triple(emptyMap(),emptyMap(),null to null)
            val numeric=Regex("""(?:^|\s)([A-Za-z]+)=(-?\d+)(?=\s|$)""").findAll(report)
                .mapNotNull{m->m.groupValues[2].toLongOrNull()?.let{m.groupValues[1] to it}}.toMap()
            val durations=numeric.filter{(k,v)->k in setOf("service","vehicle","rx","speed","bms","aa","recording")&&v>=0}
            val reused=report.substringAfter(" reusedAtStart=","").substringBefore(" relativeToNearMs").split(",")
                .mapNotNull{field->val p=field.split(":");if(p.size==2&&p[0] in setOf("service","vehicle","rx","speed","bms","aa","recording")&&p[1] in setOf("true","false"))p[0] to (p[1]=="true") else null}.toMap()
            // A negative lead is evidence readiness happened after AA; -1 is a valid lead,
            // whereas the original protocol uses a dash for an unobserved milestone.
            val bms=numeric["bmsLeadMs"]?.takeIf{durations.containsKey("aa")&&durations.containsKey("bms")}
            val speed=numeric["speedLeadMs"]?.takeIf{durations.containsKey("aa")&&durations.containsKey("speed")}
            return Triple(durations,reused,bms to speed)
        }
    }
}
internal data class SmartHomeEvidence(
    val now:Long,val assetKey:String?,val monitorActive:Boolean=false,val bmsLive:Boolean=false,
    val vehicleConnected:Boolean=false,val vehiclePreparing:Boolean=false,val vehicleRx:Boolean=false,
    val vehicleSpeedFresh:Boolean=false,val aaConnected:Boolean=false,val rideActive:Boolean=false,
    val chargeActive:Boolean=false,val chargePaused:Boolean=false,val chargeAwaitingObservation:Boolean=false,
    val motion:SmartHomeMotion=SmartHomeMotion.UNKNOWN,val presence:SmartHomePresence=SmartHomePresence(),
    val parkedEvidence:Boolean=false,val speedSource:String?=null,val speedFresh:Boolean=false,val bmsAgeMs:Long?=null,
    val bmsConnected:Boolean=false,val speedAgeMs:Long?=null,val bmsStage:String?=null
) {
    companion object {
        private fun liveCharge(data:HomeData):SessionRecord?=data.d.session?.takeIf{
            data.d.active&&data.pack!=null&&it.pack==data.pack&&it.kind==SessionKind.CHARGE&&it.qualified&&it.evidence?.chargeProof?.open==true
        }
        /** Open persisted proof is a pending summary only, never a claim of current charge.
         * Respect exact current storage scope, no newer record, no confirmed bill, and a
         * monitor which is still attempting collection (not an unrelated offline history). */
        private fun awaitingCharge(data:HomeData):SessionRecord?{
            if(!data.d.active||data.d.recording||data.battery!=null||data.pack==null||!data.history.loaded||data.history.error!=null)return null
            return data.rows.asSequence().filter{it.pack==data.pack&&it.qualified}.maxWithOrNull(compareBy<SessionRecord>{it.end}.thenBy{it.start})
                ?.takeIf{it.kind==SessionKind.CHARGE&&it.id !in data.bills&&it.evidence?.chargeProof?.open==true}
        }
        fun chargeRecord(data:HomeData):SessionRecord?{
            val actual=liveCharge(data)
            if(actual!=null){
                return data.liveCharge?.takeIf{it.kind==SessionKind.CHARGE&&it.pack==actual.pack&&
                    (it.id==actual.id||actual.id in ChargeContinuity.rawIds(it))}?:actual
            }
            return awaitingCharge(data)
        }
        fun capture(data:HomeData,now:Long,presence:SmartHomePresence,motion:SmartHomeMotion,
            assetKey:String?=data.pack,parkedEvidence:Boolean=false):SmartHomeEvidence {
            val d=data.d;val v=data.vehicle
            val bmsLive=data.battery!=null&&UnifiedEnergy.live(d,data.pack,now)!=null
            val phase=liveCharge(data)?.evidence?.chargeProof?.phase
            val sameLinkScope=d.active&&(d.pack==null||d.pack==data.pack)
            val stage=(if(d.bmsLink==BmsLinkState.UNSPECIFIED)d.diagnostics.stage else d.bmsLink.name).takeIf{sameLinkScope}
            val selectedSource=d.speedSource
            val speedMeasured=d.active&&!data.speedEstimated&&selectedSource!=null&&
                d.speed?.let{SpeedReading(it,d.gpsAt,selectedSource).fresh(now)}==true
            val speedFresh=speedMeasured
            return SmartHomeEvidence(now,assetKey,monitorActive=sameLinkScope,bmsLive=bmsLive,
                vehicleConnected=v.connected,vehiclePreparing=v.discovering||v.pending||
                    (v.active&&!v.connected),vehicleRx=v.connected&&v.received>0,
                vehicleSpeedFresh=v.connected&&v.subscriptions.isNotEmpty()&&v.candidate.fresh(now)!=null,
                aaConnected=d.aaConnected,
                rideActive=d.active&&((d.recording&&d.pack==data.pack&&data.pack!=null)||
                    (data.trip?.let{it.kind==SessionKind.RIDE&&it.pack==data.pack}==true)),
                chargeActive=phase!=null,chargePaused=phase==ChargePhase.PAUSED,
                chargeAwaitingObservation=phase==null&&awaitingCharge(data)!=null,
                motion=motion,presence=presence.forNow(now),parkedEvidence=parkedEvidence,
                speedSource=if(data.speedEstimated&&data.speed!=null)"ESTIMATED" else d.speedSource?.name?.takeIf{speedMeasured},
                speedFresh=speedFresh,bmsAgeMs=d.batteryAt.takeIf{it>0&&now>=it}?.let{now-it},
                bmsConnected=bmsLive||sameLinkScope&&(if(d.bmsLink==BmsLinkState.UNSPECIFIED)stage in setOf("MTU","DISCOVER","SUBSCRIBE","READ","LIVE") else d.bmsLink.bleConnected),
                speedAgeMs=d.gpsAt.takeIf{it>0&&now>=it}?.let{now-it},bmsStage=stage)
        }
    }
}
internal data class SmartHomeSceneState(
    val scene:SmartHomeScene,val previousScene:SmartHomeScene?,val enteredAt:Long,val reason:String,
    val switches:Int=0,val assetKey:String?,val pendingScene:SmartHomeScene?=null,val pendingSince:Long?=null,
    val holdReason:String?=null
) {
    fun diagnostic(e:SmartHomeEvidence)=buildString {
        appendLine("Smart Home V${BuildConfig.VERSION_NAME}")
        appendLine("scene=${scene.name} previous=${previousScene?.name?:"—"} switchAtElapsedMs=$enteredAt heldMs=${(e.now-enteredAt).coerceAtLeast(0)} count=$switches")
        appendLine("reason=$reason pending=${pendingScene?.name?:"—"} hold=${holdReason?:"—"}")
        appendLine("ride=${e.rideActive} charge=${e.chargeActive} paused=${e.chargePaused} awaiting=${e.chargeAwaitingObservation}")
        appendLine("motion=${e.motion.name} speedSource=${e.speedSource?:"—"} speedFresh=${e.speedFresh} speedAgeMs=${e.speedAgeMs?:"—"}")
        appendLine("monitor=${e.monitorActive} BMS=${e.bmsConnected} live=${e.bmsLive} ageMs=${e.bmsAgeMs?:"—"} stage=${e.bmsStage?:"—"}")
        appendLine("vehicle=${e.vehicleConnected} preparing=${e.vehiclePreparing} RX=${e.vehicleRx} nativeSpeed=${e.vehicleSpeedFresh} AA=${e.aaConnected}")
        append("presence=${e.presence.visit} enabled=${e.presence.enabled} radio=${e.presence.radioOn?:"—"} bound=${e.presence.bindingValid} near=${e.presence.confirmedNear} pending=${e.presence.pending}")
    }
}
internal object SmartHomeScenePolicy {
    private data class Decision(val scene:SmartHomeScene,val reason:String,val immediate:Boolean=false)
    private fun classify(e:SmartHomeEvidence):Decision {
        if(e.chargeActive&&e.rideActive)return Decision(SmartHomeScene.UNKNOWN,"CONFLICT_RIDE_AND_CHARGE",true)
        if(e.chargeActive&&e.motion==SmartHomeMotion.MOVING)return Decision(SmartHomeScene.UNKNOWN,"CONFLICT_CHARGE_AND_MOTION",true)
        if(e.chargeActive){
            return if(e.chargePaused||!e.bmsLive)Decision(SmartHomeScene.CHARGE_PAUSED,
                if(!e.bmsLive)"OPEN_CHARGE_BMS_UNOBSERVED" else "CONFIRMED_CHARGE_PAUSE",true)
            else Decision(SmartHomeScene.CHARGING,"CONFIRMED_CHARGE",true)
        }
        if(e.rideActive){
            return if(e.motion==SmartHomeMotion.STATIONARY)Decision(SmartHomeScene.TEMPORARY_STOP,"ACTIVE_RIDE_FRESH_ZERO")
            else Decision(SmartHomeScene.RIDING,when(e.motion){
                SmartHomeMotion.MOVING->"ACTIVE_RIDE_MOVING"
                SmartHomeMotion.POSSIBLE_MOVING->"ACTIVE_RIDE_POSSIBLE_MOVEMENT"
                else->"ACTIVE_RIDE_SPEED_UNCONFIRMED"
            },true)
        }
        if(e.chargeAwaitingObservation&&e.motion!=SmartHomeMotion.MOVING)
            return Decision(SmartHomeScene.CHARGE_PAUSED,"OPEN_HISTORY_AWAITING_BMS",true)
        if(e.motion==SmartHomeMotion.MOVING||e.motion==SmartHomeMotion.POSSIBLE_MOVING)
            return Decision(SmartHomeScene.UNKNOWN,"MOTION_WITHOUT_ADMITTED_RIDE")
        val p=e.presence
        val bmsCanPrepare=e.bmsStage !in setOf("IDLE","SELECTING","BLOCKED","SLEEPING")
        if(p.radioOn!=false&&p.bindingValid){
            if(p.confirmedNear&&!e.monitorActive&&!e.vehicleConnected&&!p.pending)
                return Decision(SmartHomeScene.APPROACHING,"CURRENT_NEAR_CONFIRMED")
            if(p.pending||p.confirmedNear&&(e.monitorActive||e.vehicleConnected)&&(bmsCanPrepare||e.vehiclePreparing)&&(!e.bmsLive||!e.vehicleSpeedFresh))
                return Decision(SmartHomeScene.PREPARING,"CURRENT_VISIT_PREPARING")
        }
        // Archived parking evidence alone is not proof of the vehicle's current position;
        // callers provide it only for the relevant current observed parking window.
        if(e.parkedEvidence&&
            (e.monitorActive||e.vehicleConnected||e.bmsLive))
            return Decision(SmartHomeScene.PARKED,"CONFIRMED_PARK_OBSERVATION")
        if(p.radioOn==false&&!e.vehicleConnected&&!e.bmsLive)
            return Decision(if(e.aaConnected)SmartHomeScene.UNKNOWN else SmartHomeScene.OFFLINE,"RADIO_OFF")
        if(e.bmsStage=="BLOCKED"&&!e.vehiclePreparing)
            return Decision(SmartHomeScene.UNKNOWN,"BMS_CONNECTION_BLOCKED")
        if(e.vehiclePreparing||e.monitorActive&&!e.bmsLive&&bmsCanPrepare)
            return Decision(SmartHomeScene.PREPARING,"COLLECTOR_OR_TRANSPORT_PREPARING")
        if(!e.monitorActive&&!e.bmsLive&&!e.vehicleConnected&&!e.aaConnected)
            return Decision(SmartHomeScene.OFFLINE,if(p.radioOn==false)"RADIO_OFF" else "NO_ACTIVE_COLLECTION")
        return Decision(SmartHomeScene.UNKNOWN,if(e.aaConnected)"AA_WITHOUT_CONFIRMED_SESSION" else "CONNECTED_WITHOUT_SCENE_EVIDENCE")
    }
    fun reduce(previous:SmartHomeSceneState?,e:SmartHomeEvidence):SmartHomeSceneState {
        val next=classify(e)
        // Never carry a scene, pending evidence, or presentation hold across a new
        // acquisition identity or elapsedRealtime epoch.
        if(previous==null||previous.assetKey!=e.assetKey||e.now<previous.enteredAt||
            previous.pendingSince?.let{e.now<it}==true){
            return if(next.scene==SmartHomeScene.TEMPORARY_STOP)
                SmartHomeSceneState(SmartHomeScene.RIDING,null,e.now,"ACTIVE_RIDE_STATIONARY_PENDING",assetKey=e.assetKey,
                    pendingScene=next.scene,pendingSince=e.now,holdReason="FRESH_ZERO_DWELL")
            else SmartHomeSceneState(next.scene,null,e.now,next.reason,assetKey=e.assetKey)
        }
        if(previous.scene==next.scene)return previous.copy(reason=next.reason,pendingScene=null,pendingSince=null,holdReason=null)
        fun switch()=SmartHomeSceneState(next.scene,previous.scene,e.now,next.reason,previous.switches+1,e.assetKey)
        // Confirmed session or conflict takes precedence over all UI holds. A
        // stale/missing speed immediately stops labeling an active ride as stationary.
        if(next.immediate)return switch()
        // Entering a ride from any other layout is immediate; only the temporary-stop
        // label requires repeated stationary evidence. Both use the same layout.
        if(next.scene==SmartHomeScene.TEMPORARY_STOP&&previous.scene.layout!=SmartHomeSceneLayout.RIDING){
            return SmartHomeSceneState(SmartHomeScene.RIDING,previous.scene,e.now,"ACTIVE_RIDE_STATIONARY_PENDING",previous.switches+1,e.assetKey,
                pendingScene=next.scene,pendingSince=e.now,holdReason="FRESH_ZERO_DWELL")
        }
        val since=if(previous.pendingScene==next.scene)previous.pendingSince?:e.now else e.now
        val dwell=when(next.scene){SmartHomeScene.TEMPORARY_STOP->6000L;SmartHomeScene.APPROACHING,SmartHomeScene.PREPARING->1500L;else->4000L}
        val minimum=if(previous.scene.layout==SmartHomeSceneLayout.RIDING||previous.scene.layout==SmartHomeSceneLayout.CHARGING)2500L else 1000L
        if(e.now-since>=dwell&&e.now-previous.enteredAt>=minimum)return switch()
        return previous.copy(pendingScene=next.scene,pendingSince=since,
            holdReason=if(next.scene==SmartHomeScene.TEMPORARY_STOP)"FRESH_ZERO_DWELL" else "SCENE_DWELL "+next.reason)
    }
}
