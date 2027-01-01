package com.sockc.motodash

import android.content.Context
import android.os.SystemClock

/** Observations from existing AA diagnostic publications, not a new renderer,
 * callback, timer, or connection. Deduplicate repeated publications. */
internal class SurfaceAnimationObservedCounter {
    private var lastInitKey:List<Long?>?=null
    private var lastFallbackKey:Pair<List<Long?>,String>?=null
    private var initObserved=0L
    private var fallbackObserved=0L
    fun observe(trace:SurfaceLifecycleTrace){
        val link=listOf(trace.serviceAt,trace.sessionAt,trace.screenAt,trace.surfaceAt,trace.layoutAt,trace.animationInitAt)
        if(trace.animationInitAt!=null&&lastInitKey!=link){initObserved++;lastInitKey=link}
        val reason=trace.fallbackReason
        if(reason==null){lastFallbackKey=null;return}
        val key=link to reason
        if(key!=lastFallbackKey){fallbackObserved++;lastFallbackKey=key}
    }
    fun counts()=initObserved to fallbackObserved
}

/** Deliberately generated from structured, local read-only values. Never copy
 * preference dumps, arbitrary failure messages, BLE bytes, URLs, names,
 * MACs, asset keys, credentials, account IDs, or raw cloud responses. */
internal object UnifiedConnectionDiagnostics {
    // Only categories, no original free-form value. Exception messages and
    // protocol payloads might include sensitive identifiers.
    internal fun reason(value:String?):String{
        val v=value.orEmpty()
        return when{
            v.isBlank()||v=="—"->"—"
            v.contains("权限")||v.contains("PERMISSION",true)||v.contains("SecurityException")->"权限不足"
            v.contains("归属")||v.contains("资产")||v.contains("ASSET",true)||v.contains("绑定")->"资产/绑定核验"
            v.contains("手动")||v.contains("用户停止")||v.contains("已停止")||v.contains("MANUAL_STOP",true)->"手动停止或暂停"
            v.contains("休眠")||v.contains("COOLDOWN",true)||v.contains("SLEEP",true)->"休眠/冷却"
            v.contains("配对")||v.contains("关联")||v.contains("ASSOCIATION",true)||v.contains("PAIR",true)->"系统配对/关联"
            v.contains("蓝牙关闭")||v.contains("开启蓝牙")||v.contains("BLUETOOTH_OFF",true)->"蓝牙关闭"
            v.contains("未保存")||v.contains("NO_DEVICE",true)||v.contains("保存 BMS")->"未保存设备"
            v.contains("未授权")||v.contains("认证")||v.contains("AUTH",true)->"授权/认证"
            v.contains("超时")||v.contains("TIMEOUT",true)->"超时"
            v.contains("频率")||v.contains("退避")||v.contains("BACKOFF",true)||v.contains("RETRY",true)->"退避/频率保护"
            v.contains("断开")||v.contains("断线")||v.contains("DISCONNECT",true)->"断开"
            v.contains("零帧")||v.contains("无有效")||v.contains("无通知")||v.contains("NO_FRAME",true)||v.contains("STALE",true)->"遥测缺失/过期"
            v.contains("协议")||v.contains("校验")||v.contains("GATT",true)||v.contains("CCCD",true)->"协议/GATT核验"
            v.contains("初始化")||v.contains("ROOT",true)||v.contains("前台")->"初始化/前台核验"
            v.contains("扫描")||v.contains("SCAN",true)->"扫描/发现"
            v.contains("靠近")||v.contains("等待")||v.contains("WAIT",true)->"等待有效条件"
            v.contains("拒绝")||v.contains("失败")||v.contains("ERROR",true)||v.contains("FAILED",true)->"失败/拒绝（详情仅本机）"
            v.contains("已连接")||v.contains("有效实时")||v.contains("LIVE",true)->"连接/数据就绪"
            v.contains("连接中")||v.contains("CONNECT",true)->"连接处理"
            else->"其他状态（详情仅本机）"
        }
    }
    private fun age(now:Long,at:Long)=if(at>0L&&now>=at)"${now-at}ms" else "—"
    private fun delta(a:Long?,b:Long?)=if(a!=null&&b!=null&&b>=a)b-a else "—"
    private fun yes(value:Boolean?)=when(value){true->"是";false->"否";null->"未知"}
    private fun known(value:String,allowed:Collection<String>)=value.takeIf{it in allowed}?:"—"
    fun bms(d:Dashboard,now:Long=SystemClock.elapsedRealtime()):String{
        val q=d.diagnostics
        val live=UnifiedEnergy.live(d,UnifiedEnergy.pack(d),now)!=null
        val label=DevicePresentation.bms(d,live).label
        return buildString{
            appendLine("MotoDash BMS diagnostics V${BuildConfig.VERSION_NAME}")
            appendLine("brand=${d.bmsFamily.name} variant=${known(d.bmsJkVariant.orEmpty(),listOf("JK02_24S","JK02_32S"))} protocolVerified=${d.bmsFamilyVerified}")
            appendLine("monitor=${d.active} targetSaved=${d.chosen!=null} state=$label phase=${d.bmsLink.name} bleConnected=${d.bmsLink.bleConnected} preparing=${d.bmsLink.preparing} dataFresh=$live dataAge=${age(now,d.batteryAt)}")
            appendLine("gattOwners=${d.bmsRuntime.gattOwners} setupOwners=${d.bmsRuntime.setupOwners} retryScheduled=${d.bmsRuntime.retryScheduled} scanOwners=${d.bmsRuntime.scanOwners}")
            appendLine("attempts=${q.attempts} failures=${q.failures} requests=${q.requests} notifications=${q.notifications} valid=${q.valid} rejected=${q.rejected}")
            appendLine("stage=${known(q.stage,listOf("SCAN","CONNECT","MTU","DISCOVER","SUBSCRIBE","READ","LIVE","FAILED","IDLE","STOPPED","WAIT"))} mtu=${q.mtu?:"—"} subscription=${known(q.subscription,listOf("NOTIFY","INDICATE"))} candidateCount=${q.candidateCount} lastGattStatus=${q.lastGattStatus?:"—"}")
            appendLine("linkRx=${q.linkNotifications} linkWrites=${q.linkWriteCallbacks} statusReason=${reason(d.status)} lastFailure=${reason(q.lastFailure)}")
            append("原始收发捕获=${q.trace.size} 条（不导出）")
        }
    }
    fun vehicle(v:VehicleState,now:Long=SystemClock.elapsedRealtime()):String{
        val native=MonitorService.verifiedVehicleSpeed.value
        val c=v.candidate
        return buildString{
            appendLine("MotoDash vehicle diagnostics V${BuildConfig.VERSION_NAME}")
            appendLine("saved=${v.selectedAddress!=null} active=${v.active} connected=${v.connected} discovering=${v.discovering} subscribed=${v.subscriptions.size} pending=${v.pending}")
            appendLine("nativeSpeedFresh=${native?.fresh(now)==true} nativeAge=${age(now,native?.at?:0L)}")
            appendLine("rx=${v.received} retained=${v.frames.size} ingress=${v.ingress} modern=${v.callbackModern} legacy=${v.callbackLegacy} transportSession=${v.transportSession}")
            appendLine("speed valid=${c.valid} rejected=${c.rejected} other=${c.other} zero=${c.zero} paired=${c.pairs}")
            appendLine("statusReason=${reason(v.status)}")
            append("原始通知、蓝牙地址及设备名称不导出")
        }
    }
    fun smart(u:NiuAutoSession.Ui=NiuAutoSession.ui.value)=buildString{
        appendLine("Smart BLE V${BuildConfig.VERSION_NAME} cleanup=EXTERNAL_ONLY")
        appendLine("authorized=${u.authorized} longEnabled=${u.longEnabled} manualPause=${u.manualPause} rootBusy=${NiuAutoSession.rootBusy.get()} mode=${known(u.mode,listOf("AUTO","STABLE","SMART_EXPERIMENTAL","SMART","TIMED"))}")
        appendLine("attempts=${u.attempts} launchRequests=${u.launchRequests} launches=${u.launches} launchFailures=${u.launchFailures} launchUncertain=${u.launchUncertain} nextReviewMs=${u.nextReviewMs}")
        appendLine("link=${known(u.linkPhase,listOf("DETACHED","SUBSCRIBED_NO_FRAME","OTHER_VALID","SPEED_VALID","SPEED_STALE","SUBSCRIBED_OTHER","OTHER_TELEMETRY","VALID_SPEED","STALE_SPEED"))} firstNotificationMs=${u.firstNotificationMs} firstSpeedMs=${u.firstSpeedMs}")
        appendLine("postInitObserved=${u.postInitObserved} validSinceInit=${u.postSpeed} otherSinceInit=${u.postOther} restore=${reason(u.restore)} launchMs=${u.launchMs} restoreMs=${u.restoreMs}")
        appendLine("movement=${known(u.movement,listOf("MOVING","STATIONARY","POSSIBLE_MOVING","UNKNOWN"))} interactive=${yes(u.screenInteractive)} locked=${yes(u.deviceLocked)}")
        append("aaRecovery=${u.aaRecoveryCount} aaNextReviewMs=${u.aaNextReviewMs} statusReason=${reason(u.status)} preflight=${reason(u.preflightReason)}")
    }
    fun wake(w:WakeDiagnostic=AutoWake.diagnostics.value)=buildString{
        appendLine("Auto Wake V${BuildConfig.VERSION_NAME} source=${known(w.source,WakeSource.entries.map{it.name})} attempts=${w.attempts} failures=${w.failures}")
        appendLine("reuses=${w.activeReuses} deferrals=${w.phonePresenceDeferrals} staleReceipts=${w.staleReceipts} fallback=${w.phoneFallbacks} gpsForeground=${w.gpsType}")
        appendLine("phoneMode=${known(w.phoneMode,BmsPhoneMode.entries.map{it.name})} evidence=${known(w.phoneEvidence,listOf("DIRECT","GATT_CONNECTED","CONFIRMED_NEAR","FRESH_SIGNAL","PHONE_CONFIRMED_NEAR","PHONE_FRESH_SIGNAL"))} observation=${reason(w.phoneObservation)} lastPhoneBeacon=${w.phoneBeaconFresh} lastPhoneNear=${w.phoneNearFresh} phoneEvidenceAtMs=${w.phoneEvidenceAtMs?:"—"} state=${reason(w.stage)} lastFailure=${reason(w.failure)}")
        appendLine("AA projection=${known(w.projection,listOf("CONNECTED","DISCONNECTED","UNKNOWN"))} screen=${w.carScreen} connected=${w.carConnected}")
        WakeSource.entries.forEach{s->val r=w.receipts[s];appendLine("${s.name} requested=${r?.requests?:0} failures=${r?.failures?:0} decision=${reason(r?.decision)} elapsedMs=${r?.atMs?:-1}")}
    }
    fun aa(d:SurfaceProbeDiagnostic=SurfaceProbeDiagnostics.state.value)=buildString{
        val t=d.trace;val counts=SurfaceProbeDiagnostics.animationCounts()
        appendLine("Android Auto V${BuildConfig.VERSION_NAME} hostApi=${d.hostApi} layout=${known(d.layout,listOf("wide","compact"))} surface=${d.width}x${d.height} dpi=${d.dpi}")
        appendLine("frames=${d.frames} errors=${d.errors} normalFromSurfaceMs=${delta(t.surfaceAt,t.normalFirstAt)} normalFromLayoutMs=${delta(t.layoutAt,t.normalFirstAt)} animationInitToFrameMs=${delta(t.animationInitAt,t.animationFirstAt)}")
        appendLine("animationInitObserved=${counts.first} fallbackTransitionsObserved=${counts.second} (process-local publications)")
        appendLine("animationScene=${known(t.animationScene,SurfaceAnimationScene.entries.map{it.name})} animationTheme=${known(t.animationTheme,StandbyAnimationTheme.entries.map{it.name}+ChargeAnimationTheme.entries.map{it.name})} fps=${t.animationFps?:"—"}")
        append("lastFailure=${reason(t.lastFailure)} fallback=${reason(t.fallbackReason)}")
    }
    fun assets(d:Dashboard)=buildString{
        val p=AssetProjectionCache.current()
        appendLine("phase=${AssetRuntimeCutover.status.name} assetCapture=${AssetCaptureRuntime.ENABLED} cachedProjection=${p!=null}")
        if(p!=null){
            val c=p.catalog
            appendLine("vehicles=${c.vehicles.size} batteries=${c.batteries.size} devices=${c.devices.size} installations=${c.installations.size} bindings=${c.bindings.size}")
            appendLine("selectedVehicle=${p.selectedVehicle!=null} monitoredBattery=${p.monitoredBattery!=null} viewedIsMonitored=${p.viewedBattery==p.monitoredBattery} currentScope=${p.currentPack(d)!=null} carScope=${p.carPack(d)!=null}")
            appendLine("scopes=${p.index.scopes.size} legacyConfirmations=${p.index.legacy.size} engineScope=${p.engineKey(d.pack)!=null} rangeScope=${p.rangeKeyFor(d.pack)!=null}")
        }else appendLine("资产投影未就绪/旧版模式，未执行读库或迁移")
    }
    fun report(c:Context,d:Dashboard=MonitorService.data.value,v:VehicleState=VehicleProbeService.state.value,now:Long=SystemClock.elapsedRealtime()):String{
        val live=UnifiedEnergy.live(d,UnifiedEnergy.pack(d),now)!=null
        return listOf(
            "MotoDash RC5 统一脱敏诊断 · V${BuildConfig.VERSION_NAME}",
            "===== BMS =====\n"+bms(d,now),
            "===== 原车 =====\n"+vehicle(v,now),
            "===== 采集 =====\nmonitor=${d.active} recording=${d.recording} liveBms=$live selectedSpeed=${d.speedSource?.name?:"—"} selectedSpeedAge=${age(now,d.gpsAt)} sourceSwitches=${if(d.active)MonitorService.speedSourceSwitchCount.value?:"未知" else "未知"} gpsReason=${reason(d.gpsStatus)} activeSession=${d.session!=null}",
            "===== Smart BLE =====\n"+smart(),
            "===== 自动连接 =====\n"+wake(),
            "===== 靠近及权限 =====\n"+SmartPresence.diagnostic(c).toString(),
            "===== Android Auto =====\n"+aa(),
            "===== 云端 =====\n"+NiuCloudRuntime.diagnostic(c,d,now,System.currentTimeMillis()).toString(),
            "===== 资产 =====\n"+assets(d),
            "仅本机状态快照；未请求云端、未扫描或连接、未输出原始载荷及凭据。"
        ).joinToString("\n\n")
    }
}
