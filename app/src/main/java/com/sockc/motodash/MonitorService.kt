package com.sockc.motodash

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.*
import android.os.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.abs

data class Device(val name:String,val address:String,val rssi:Int,val familyHint:BmsFamily?=null)
data class Dashboard(val status:String="未连接",val devices:List<Device> = emptyList(),val battery:Battery?=null,val batteryAt:Long=0,val speed:Double?=null,val gpsAt:Long=0,val km:Double=0.0,val wh:Double=0.0,val pairedKm:Double=0.0,val active:Boolean=false,val chosen:String?=null,val gpsStatus:String="未启动",val history:List<LivePoint> = emptyList(),val logs:AntLogPage=AntLogPage(),val session:SessionRecord?=null,val pack:String?=null,val reminders:Set<Reminder> = emptySet(),val overlay:Boolean=false,val overlayStatus:String="",val diagnostics:AntDiagnostics=AntDiagnostics(),val antChannel:AntChannel=AntChannel.STANDARD,val speedSource:SpeedSource?=null,val aaConnected:Boolean=false,val recording:Boolean=false,val peakKw:Double?=null,val tripLive:SessionRecord?=null,val rideEndReason:String?=null,val estimate:SpeedReading?=null,val extendedHistory:List<LiveDetailPoint> = emptyList(),val bmsFamily:BmsFamily=BmsFamily.ANT,val bmsFamilyVerified:Boolean=false,val bmsHardwareVersion:String?=null,val bmsJkVariant:String?=null,val bmsModel:String?=null,val bmsSoftwareVersion:String?=null,val bmsJkIdentityHistorical:Boolean=false,val bmsJkRefusal:String?=null,val bmsLink:BmsLinkState=BmsLinkState.UNSPECIFIED,val bmsRuntime:BmsRuntimeCounts=BmsRuntimeCounts())
@SuppressLint("MissingPermission")
class MonitorService:Service(){
    companion object {
        val data=MutableStateFlow(Dashboard(bmsLink=BmsLinkState.IDLE))
        val manualRide=MutableStateFlow(false)
        val phoneVisible=MutableStateFlow(false)
        val hasConnectionTarget=MutableStateFlow(false)
        // Read-only vehicle speed and separate GPS diagnostic reference.
        internal val verifiedVehicleSpeed=MutableStateFlow<SpeedReading?>(null)
        internal val gpsReference=MutableStateFlow<SpeedReading?>(null)
        internal val speedSourceSwitchCount=MutableStateFlow<Long?>(null)
        const val WEB_ON="web_on";const val WEB_OFF="web_off";const val SCAN="scan"; const val CONNECT="connect"; const val AUTO_CONNECT="auto_connect_saved"; const val STOP="stop"; const val RESET="reset"; const val LOG_READ="log_read"; const val LOG_STOP="log_stop";const val OVERLAY_ON="overlay_on";const val OVERLAY_OFF="overlay_off"
        private val SERVICE=UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private fun characteristicId(n:Int)=UUID.fromString("0000"+n.toString(16)+"-0000-1000-8000-00805f9b34fb")
        private val CCC=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
    private val handler=Handler(Looper.getMainLooper())
    private val adapter get()=getSystemService(BluetoothManager::class.java).adapter
    private val loc get()=getSystemService(LocationManager::class.java)
    private var gatt:BluetoothGatt?=null
    private var characteristic:BluetoothGattCharacteristic?=null
    private var notifyCharacteristic:BluetoothGattCharacteristic?=null
    private var address:String?=null
    private var scanning=false; private var scanSession:ScanCallback?=null; private var ready=false; private var pending=false; private var retry=0
    private var generation=0L;private var pendingAt=0L
    private var bmsRetryPending=false
    private var assetBms:CaptureToken?=null
    private var assetGps:CaptureToken?=null
    private var waitingMtu=false;private var profileIndex=0;private var profile:AntLinkProfile?=null
    private var route:AntRoute?=null;private var preferredRoute:String?=null;private var routeCount=1
    private var antChannel=AntChannel.STANDARD
    private var infoPending=false;private var linkRx=0L;private var linkWrites=0L
    private var lastBattery:Battery?=null; private var lastBatteryAt=0L
    private var lastPhysicalSpeed:SpeedReading?=null
    private var lastPhysicalWall=0L
    private var lastPhysicalClockConflict=false
    private var lastPhysicalChargeObservation:ChargeCounterObservation?=null
    // Same committed physical samples, no extra polling or timer. The existing
    // archive worker receives at most one bounded batch per 30s / actual link
    // boundary. Only a confirmed capture scope is eligible for counter accounting.
    private val counterProcess=java.util.UUID.randomUUID().toString()
    private val counterFrames=mutableListOf<CounterEnergyFrame>()
    private var counterPack:String?=null
    private fun flushCounterEnergy(close:Boolean=false,invalid:Boolean=false){
        val key=counterPack
        val frames=counterFrames.toList();counterFrames.clear()
        if(frames.isNotEmpty()||close&&key!=null)
            BmsArchiveStore.saveCounterEnergy(this,frames,key.takeIf{close},counterProcess,invalid)
        if(close)counterPack=null
    }
    private fun captureCounterEnergy(key:String,b:Battery,wall:Long,t:Long,boot:Long?,speed:SpeedReading?){
        if(!AssetCaptureRuntime.ENABLED||assetBms?.scope?.storageKey!=key||assetBms?.scope?.device==null)return
        val device=address?.let(SessionStore::pack)?:return
        if(counterPack!=null&&counterPack!=key)flushCounterEnergy(close=true,invalid=true)
        val stationary=speed?.source in setOf(SpeedSource.VEHICLE,SpeedSource.GPS)&&
            speed?.kmh?.let{it.isFinite()&&it in 0.0..0.5}==true&&b.current in 0.0..1.0&&b.power>=0&&
            !rideGate.admitted&&tracker.liveRide==null&&!openCharge()
        val f=CounterEnergyFrame.from(key,device,b,wall,t,boot,counterProcess,stationary)
        if(!f.valid){flushCounterEnergy(close=true,invalid=true);return}
        counterPack=key;counterFrames+=f
        if(counterFrames.size>=64||counterFrames.last().elapsed-counterFrames.first().elapsed>=30000L)flushCounterEnergy()
    }
    private data class PhysicalFrame(val battery:Battery,val frame:ByteArray,val wall:Long,val speed:SpeedReading?)
    private val admission=PhysicalAdmission<PhysicalFrame>({a,b->a.battery==b.battery},::commitPhysical)
    // One callback per open acquisition bucket; guard queued work at disconnect/switch.
    private val flushAdmission=object:Runnable{
        override fun run(){
            admission.flush(now())
            if(admission.pending)handler.postDelayed(this,1L)
        }
    }
    /** Capture only actual decoded BLE data and the exact receive wall/monotonic pair.
     * These references are on the same handler as pack ownership and history sampling. */
    private fun latestPhysicalGapBaseline():CounterGapBaseline?{
        val key=packKey?:return null
        val b=lastBattery?:return null
        if(lastBatteryAt<=0L||lastPhysicalWall<=0L||lastPhysicalClockConflict)return null
        val point=batteryLog.observedPoint(key,lastBatteryAt)?.takeIf{it.at==lastPhysicalWall}
            ?:BatteryLogPoint.from(lastPhysicalWall,b,speed=lastPhysicalSpeed)
        return CounterGapBaseline(key,point,lastBatteryAt)
    }
    private fun resetBatteryLog(reason:BatteryLogRecoveryReason){
        val safeReason=if(lastPhysicalClockConflict)BatteryLogRecoveryReason.CLOCK_RESET else reason
        flushCounterEnergy(close=true,invalid=safeReason in setOf(BatteryLogRecoveryReason.CLOCK_RESET,BatteryLogRecoveryReason.PACK_CHANGED))
        batteryLog.reset(safeReason,latestPhysicalGapBaseline())?.let{base->
            // A single metadata-labelled raw sample at interruption, not an extra integral.
            BmsArchiveStore.saveTelemetry(this,base.pack,listOf(base.archivePoint()))
        }
    }
    private var gpsReading:SpeedReading?=null; private var fusedReading:SpeedReading?=null
    private var routeFix:RouteFix?=null;private var routeFixElapsed=0L
    private var lastGpsAttempt=0L;private var lastGpsCallback=0L
    private val rideGate=RideGate();private var lastEnergy:EnergySample?=null
    private fun selectedSpeed(t:Long)=NativeSpeedPublication.selectAllowed(SpeedMode.parse(prefs.getString("speed_mode",null)),t,
        gpsReading,verifiedVehicleSpeed.value,fusedReading,AssetCaptureRuntime::speedAllowed)
    private var vehicleAttempts=0
    private var vehicleAttemptAt:Long?=null
    private var vehicleWaitingSince:Long?=null
    private var vehicleDemand=false
    private var vehicleWasAa=false
    private var presenceVehicleUntil=0L
    private var presenceGeneration=""
    private var presenceStarted=0L
    private var presenceDiagnosticGeneration=""
    private var presenceOwned=false
    private val presenceExit=PresenceExitPolicy()
    private val speedContinuity=SpeedContinuity()
    private var speedContinuityTarget:String?=null
    private val frameEvidence=LastFrameEvidence()
    private var lastExitReason=""
    private var lastContinuityReport=-1L
    private var rideEndedAt=-1L
    private fun explicitDemand()=manualRide.value||phoneVisible.value||data.value.overlay||scanning||data.value.logs.running||DashboardWeb.state.value.starting||DashboardWeb.state.value.url!=null
    private fun openCharge()=chargeTrackers.values.any{it.captureRecord?.evidence?.chargeProof?.open==true}
    private fun protectPresenceFailure(t:Long)=presenceOwned&&(explicitDemand()||openCharge()&&missingSince?.let{t-it in 0..300000L}!=false)
    private fun collectorLog(message:String)=SmartPresence.collectorDiagnostic(this,presenceDiagnosticGeneration,message)
    private var lastNotificationState=""
    private fun presenceRetry(t:Long)=PresenceWindowPolicy.within(t,presenceStarted,presenceVehicleUntil)&&
        SmartPresence.warmupValid(this,presenceGeneration)
    private fun sleepForFailures(t:Long,aa:Boolean)=!presenceRetry(t)&&!rideGate.canWaitForBms(t)&&!protectPresenceFailure(t)&&
        (ReconnectPolicy.shouldSleep(aa,transportFailures,protocolFailures)||!aa&&jkIdentityRefusal!=null)
    private fun cancelPresenceWindow(){
        presenceVehicleUntil=0;presenceGeneration="";presenceStarted=0
        SmartPresence.endWindow()
    }
    private fun updateConnectionNotification(t:Long,bms:Boolean,aa:Boolean){
        val v=VehicleProbeService.state.value
        val connected=v.connected&&!v.discovering&&v.selectedAddress!=null&&v.selectedAddress==prefs.getString(VehicleProbeService.SAVED_ADDRESS,null)
        val speed=connected&&verifiedVehicleSpeed.value?.fresh(t)==true
        val source=if(presenceDiagnosticGeneration.isNotEmpty())"靠近唤醒 · " else ""
        val body=source+"BMS "+(if(bms)"数据接收中" else "等待数据")+" · 原车 "+(if(speed)"速度接收中" else if(connected)"已连接，等待速度" else "未连接")+" · AA "+(if(aa)"已连接" else "未连接")
        if(body==lastNotificationState)return
        val old=monitorNotification?:return
        runCatching{
            val n=Notification.Builder.recoverBuilder(this,old).setContentText(body).setStyle(Notification.BigTextStyle().bigText(body)).setOnlyAlertOnce(true).build()
            getSystemService(NotificationManager::class.java).notify(1,n)
            monitorNotification=n;lastNotificationState=body
        }
    }
    private fun manageVehicle(t:Long,wanted:Boolean){
        if(!wanted||!AssetCaptureRuntime.canUseVehicle()){
            if(VehicleProbeService.managed.value)stopService(Intent(this,VehicleProbeService::class.java))
            vehicleDemand=false;vehicleWasAa=false;vehicleAttempts=0;vehicleAttemptAt=null;vehicleWaitingSince=null
            return
        }
        if(!vehicleDemand){vehicleDemand=true;vehicleAttempts=0;vehicleAttemptAt=null;vehicleWaitingSince=t}
        val v=VehicleProbeService.state.value
        val aaNow=data.value.aaConnected||AutoWake.carVisible.value
        if(aaNow&&!vehicleWasAa&&vehicleAttempts>=3&&!v.connected&&!v.discovering)vehicleAttempts=0
        vehicleWasAa=aaNow
        if(VehicleProbeService.paused||prefs.getString(VehicleProbeService.SAVED_ADDRESS,null)==null){vehicleWaitingSince=null;return}
        if(v.connected&&!v.discovering){if(v.selectedAddress==prefs.getString(VehicleProbeService.SAVED_ADDRESS,null))VehicleProbeService.managed.value=true;if(verifiedVehicleSpeed.value?.fresh(t)==true){vehicleWaitingSince=null;if(NiuAutoSession.grant?.let{it.timedEnabled&&NiuAutoSession.valid(it,t)}==true){vehicleAttempts=0;vehicleAttemptAt=null}};return}
        if(v.discovering||v.active&&!VehicleProbeService.managed.value)return
        // A continuing AA session can recover a genuinely disconnected GATT after
        // a bounded quiet window. Parked non-AA use remains one attempt episode.
        if(vehicleAttempts>=3&&(data.value.aaConnected||AutoWake.carVisible.value)&&vehicleAttemptAt?.let{t-it>=300000L}==true)vehicleAttempts=0
        if(vehicleAttempts>=3||vehicleAttemptAt?.let{t-it<60000L}==true)return
        vehicleAttempts++;vehicleAttemptAt=t
        runCatching{startForegroundService(Intent(this,VehicleProbeService::class.java).setAction(VehicleProbeService.AUTO_CONNECT))}
    }
    private var gpsRunning=false; private var foreground=false
    private var gpsPromoted=false;private var gpsBlock:String?=null
    private var monitorNotification:Notification?=null
    private val gpsPolicy=GpsPowerPolicy()
    private val speedHandoff=SpeedGpsHandoff()
    private var gpsDemand=GpsDemand(false,"定位休眠")
    private var missingSince:Long?=null
    private var reconnectSleeping=false
    private var transportFailures=0;private var protocolFailures=0
    private var sleepingStop=false
    private var snapshotFrame:ByteArray?=null;private var snapshotWall=0L;private var snapshotAt=0L
    private fun flushSnapshot(){val frame=snapshotFrame?:return;BatterySnapshotStore.save(this,packKey,frame,snapshotWall,lastBattery);snapshotFrame=null}
    private fun gpsMode()=GpsMode.parse(prefs.getString("gps_mode",null))
    private fun manualWake()=RecordMode.parse(prefs.getString("record_mode",null))==RecordMode.MANUAL&&manualRide.value
    private val tracker=SessionTracker()
    private val chargeTrackers=mutableMapOf<String,PersistentChargeTracker>()
    private fun saveCaptured(record:SessionRecord,point:SessionPoint?){
        if(!AssetCaptureRuntime.ENABLED){SessionStore.save(this,record,point);return}
        val owner=AssetCaptureRuntime.pin(record)?:return
        SessionStore.saveOwned(this,record,point,owner)
    }
    private fun saveCharge(update:ChargeUpdate){
        saveCaptured(update.record,update.point)
        if(AssetCaptureRuntime.ENABLED&&update.record.evidence?.chargeProof?.phase in setOf(ChargePhase.COMPLETE,ChargePhase.REVIEW))AssetCaptureRuntime.finish(update.record.id)
        val r=update.record
        if(r.qualified){
            when(r.evidence?.chargeProof?.phase){
                ChargePhase.CHARGING->if(r.end-r.start in 0..120000L)NoticeCenter.record(this,NoticeRules.session(r,NoticeKind.CHARGE_START))
                ChargePhase.PAUSED->NoticeCenter.record(this,NoticeRules.session(r,NoticeKind.CHARGE_PAUSE))
                ChargePhase.COMPLETE,ChargePhase.REVIEW->{NoticeCenter.record(this,NoticeRules.session(r,NoticeKind.CHARGE_END));CorrectionNoticeQueue.sessionFinished(this,r)}
                else->Unit
            }
        }
    }
    private fun pauseCharge(){chargeTrackers.values.forEach{it.detach()?.let(::saveCharge)}}
    private val batteryLog=BatteryLogSampler()
    private val overlay by lazy{OverlayDashboard(this){opened,message->data.update{it.copy(overlay=opened,overlayStatus=message)}}}
    private val reminders=ReminderEngine()
    private val noticeObserver=NoticeObserver()
    private var packKey:String?=null
    private var healthPack:String?=null;private var healthAt=0L
    private val sampleHistory=object:Runnable {
        override fun run(){
            if(!foreground)return
            val t=now()
            val d=data.value
            // Hold the last valid displayed snapshot, but never use it for a new
            // integration interval while the acquisition boundary is unresolved.
            val b=d.battery?.takeIf{LiveHistory.fresh(t,d.batteryAt)&&!lastPhysicalClockConflict}
            if(b!=null)missingSince=null else if(missingSince==null)missingSince=t
            val mode=gpsMode()
            val manual=manualWake()
            val phone=phoneVisible.value||d.overlay
            val aa=d.aaConnected||AutoWake.carVisible.value
            if(address!=null&&b==null&&gatt==null&&!scanning&&sleepForFailures(t,aa)){sleepAway();return}
            val speedMode=SpeedMode.parse(prefs.getString("speed_mode",null))
            val motion=selectedSpeed(t)
            val requested=gpsPolicy.step(t,mode,phone,aa,manual,b?.power?.toDouble(),b?.current,motion?.kmh)
            // A confirmed ride already owns a bounded BMS-loss grace interval.
            // Keep its existing location/native demand through that same interval;
            // never create an idle/unknown ride just because GPS is available.
            val rideContinuity=rideGate.admitted&&(b!=null||rideGate.canWaitForBms(t))
            val baseDemand=if(mode==GpsMode.SMART&&rideContinuity&&!requested.enabled)
                GpsDemand(true,"骑行采集中 · 短时 BMS 缺失保留定位") else requested
            val timedAa=aa&&NiuAutoSettings.aaLinked(this@MonitorService)&&(NiuAutoSettings.authorizedSelection(this@MonitorService)||NiuAutoSession.grant?.let{it.timedEnabled&&NiuAutoSession.valid(it,t)}==true)
            // The presence window can initiate a bounded attempt; once a ride is active or
            // fresh native motion is available, expiry alone is not a reason to end its GATT.
            val presenceRide=presenceVehicleUntil>0&&(rideGate.admitted||motion?.kmh?.let{it>=2}==true)
            if(presenceVehicleUntil>0){
                val valid=SmartPresence.warmupValid(this@MonitorService,presenceGeneration)
                // Revocation ends the extra warmup, not an already admitted ride on the same target.
                val retainRide=rideGate.admitted&&PresenceVisitGate.sameBms(address,AutoWake.saved(this@MonitorService))
                if((!valid&&!retainRide)||(t>=presenceVehicleUntil&&!presenceRide)){
                    cancelPresenceWindow()
                }else if(!valid){presenceVehicleUntil=minOf(presenceVehicleUntil,t)}
            }
            val presenceDemand=!VehicleProbeService.paused&&presenceVehicleUntil>0&&(t<presenceVehicleUntil||presenceRide)
            val vehicleWanted=speedMode!=SpeedMode.GPS&&(aa||baseDemand.enabled||mode==GpsMode.BATTERY_ONLY&&phone&&b!=null||NiuAutoSession.hold(t)||timedAa||presenceDemand)
            manageVehicle(t,vehicleWanted)
            val normalDemand=speedHandoff.step(baseDemand,speedMode,verifiedVehicleSpeed.value?.takeIf{AssetCaptureRuntime.speedAllowed(SpeedSource.VEHICLE)},t,vehicleWaitingSince,manual||b?.power?.let{it>=100}==true,rideActive=rideContinuity)
            val routeEnabled=prefs.getBoolean("record_gps_route",false)
            val routeDemand=routeEnabled&&rideGate.admitted&&b!=null&&mode!=GpsMode.BATTERY_ONLY&&(mode!=GpsMode.AA_ONLY||aa)
            val nextDemand=if(routeDemand)GpsDemand(true,"可选 GPS 轨迹采集")else normalDemand
            val wake=nextDemand.enabled&&!gpsDemand.enabled
            gpsDemand=nextDemand
            if(!nextDemand.enabled){if(gpsRunning)stopGps()}else if(wake||t-lastGpsAttempt>=15000L&&(!gpsRunning||t-lastGpsCallback>=15000L))startGps()
            val speed=selectedSpeed(t)
            val k=packKey
            val allow=AssetCaptureRuntime.canUseVehicle()&&rideGate.step(t,RecordMode.parse(prefs.getString("record_mode",null)),aa,manualRide.value,speed?.kmh,b?.power?.toDouble(),b?.current)
            val wall=System.currentTimeMillis()
            // Recording modes affect rides only; charge and battery health remain independent.
            val historySpeed=speed?.takeIf{it.source!=SpeedSource.VEHICLE||t-it.at<=1500}
            val observed=lastPhysicalChargeObservation?.takeIf{b!=null&&d.batteryAt==lastBatteryAt}
            val capacitySample=if(b!=null&&k!=null&&lastPhysicalWall>0L&&d.batteryAt==lastBatteryAt&&!lastPhysicalClockConflict)MeasureSample(d.batteryAt,lastPhysicalWall,b,historySpeed,allow)else null
            if(capacitySample!=null&&k!=null)AdvancedStore.sample(this@MonitorService,k,capacitySample,observed)else AdvancedStore.pause(this@MonitorService)
            val rideSpeed=RideSpeedSample.measured(speed,t)
            val sample=if(b!=null&&k!=null)SessionSample(k,t,wall,rideSpeed?.kmh,b.power.toDouble(),b.current,b.soc,b.delta,b.maxTemperature?:BMS_UNKNOWN_TEMPERATURE,rideSpeed?.source,b.counters.chargeAh,b.counters.dischargeAh,b.voltage,b.remaining,routeFix?.takeIf{routeEnabled&&allow&&t-routeFixElapsed in 0..2999},b.counters.chargeSeconds,historySpeed?.takeIf{kotlin.math.abs(it.at-d.batteryAt)<=1500}?.let{d.batteryAt}) else null
            val logPoints=if(b!=null&&k!=null&&lastBatteryAt==d.batteryAt&&lastBattery==b&&lastPhysicalWall>0L&&!lastPhysicalClockConflict)
                batteryLog.step(k,d.batteryAt,lastPhysicalWall,b,lastPhysicalSpeed,allow)
                else {resetBatteryLog(BatteryLogRecoveryReason.SAMPLE_UNAVAILABLE);emptyList()}
            val physicalPoint=k?.let{batteryLog.observedPoint(it,d.batteryAt)}
            val energy=if(allow&&historySpeed!=null&&k!=null&&b!=null)EnergySample(k,historySpeed.source,t,historySpeed.kmh,b.power.toDouble()) else null
            val priorTrip=tracker.liveRide
            tracker.step(sample.takeIf{allow},keepRide=allow,trackCharge=false).forEach{saveCaptured(it.record,it.point)}
            if(priorTrip!=null&&priorTrip.id!=tracker.liveRide?.id)AssetCaptureRuntime.finish(priorTrip.id)
            // Do not start a parallel charge session during an admitted ride.
            val charges=if(k!=null&&SessionStore.state.value.loaded)chargeTrackers.getOrPut(k){
                val latest=SessionStore.state.value.rows.filter{it.pack==k}.maxByOrNull{it.start}
                PersistentChargeTracker().apply{restore(latest?.takeIf{it.id !in ChargeBills.state.value})}
            }else null
            val modelPack=if(AssetCaptureRuntime.ENABLED)AssetModelKeys.engine(assetBms?.scope)else k
            val priorCharge=charges?.captureRecord
            charges?.step(sample?.takeIf{lastPhysicalWall>0L&&d.batteryAt==lastBatteryAt}?.copy(elapsed=d.batteryAt,wall=lastPhysicalWall,speed=historySpeed?.kmh,speedSource=historySpeed?.source),
                allow&&tracker.liveRide!=null,observed?.qualified==true,ChargeBills.state.value.keys,observed)?.forEach(::saveCharge)
            val afterCharge=charges?.captureRecord
            if(k!=null&&counterPack==k&&priorCharge!=null&&afterCharge!=null&&priorCharge.id==afterCharge.id&&
                priorCharge.pack==k&&afterCharge.pack==k&&afterCharge.end>priorCharge.end){
                val before=priorCharge.evidence?.chargeProof?.recoveredAh
                val after=afterCharge.evidence?.chargeProof?.recoveredAh
                if(before!=null&&after!=null&&after-before>0.0){
                    // Queue physical endpoint(s) before the overlap receipt;
                    // existing archive worker sees it before delayed settle.
                    flushCounterEnergy()
                    BmsArchiveStore.noteCounterChargeCoverage(this@MonitorService,k,
                        CounterEnergyChargeCover(priorCharge.end,afterCharge.end,after-before,afterCharge.id),counterProcess)
                }
            }
            val alertPrefs=AssetBatteryPreferences.read(this@MonitorService,k)
            CapacityPrompts.observe(this@MonitorService,k,charges?.captureRecord,capacitySample,alertPrefs.ratedAh)
            if(k!=null&&logPoints.isNotEmpty())BmsArchiveStore.saveTelemetry(this@MonitorService,k,logPoints,deliverNotices=true,
                gapContext=CounterGapContext(batteryLog.recoveryReason,CounterGapCharge.from(priorCharge,charges?.captureRecord),
                     batteryLog.recoveryClock,batteryLog.recoveryBaseline,requirePhysicalClock=true,
                     counterLedgerOwnsNotice=AssetCaptureRuntime.ENABLED&&assetBms?.scope?.storageKey==k&&b?.family==BmsFamily.ANT))
            if(AssetCaptureRuntime.ENABLED){
                if(priorCharge!=null&&priorCharge.id!=charges?.captureRecord?.id)AssetCaptureRuntime.finish(priorCharge.id)
                charges?.captureRecord?.let{AssetCaptureRuntime.pin(it)}
                tracker.liveRide?.let{AssetCaptureRuntime.pin(it)}
            }
            val updatedTrip=tracker.liveRide
            if(priorTrip!=null&&priorTrip.id!=updatedTrip?.id){rideEndedAt=t;collectorLog("RIDE_ENDED reason=${rideGate.endReason?:"tracker"}")}
            if(priorTrip?.qualified==true&&priorTrip.id!=updatedTrip?.id){NoticeCenter.record(this@MonitorService,NoticeRules.session(priorTrip,NoticeKind.RIDE_END));CorrectionNoticeQueue.sessionFinished(this@MonitorService,priorTrip)}
            val rideDistance=if(updatedTrip!=null&&priorTrip!=null&&updatedTrip.id==priorTrip.id)(updatedTrip.km-priorTrip.km).coerceAtLeast(0.0) else 0.0
            val rangePack=if(AssetCaptureRuntime.ENABLED)AssetModelKeys.range(assetBms?.scope)else k
            RangeLearningStore.select(this@MonitorService,rangePack,speed?.source?:RangeLearningStore.state.value.source)
            val pairedEnergy=energy?.takeIf{historySpeed!=null&&kotlin.math.abs(historySpeed.at-d.batteryAt)<=1500}
                ?.copy(at=d.batteryAt)
            RangeLearningStore.step(this@MonitorService,if(AssetCaptureRuntime.ENABLED)rangePack?.let{key->pairedEnergy?.copy(pack=key)}else pairedEnergy,wall)
            val segment=RangeSegments.between(lastEnergy,energy)?.first
            val previous=lastEnergy
            val usedWh=if(previous!=null&&energy!=null&&previous.source==energy.source&&previous.pack==energy.pack&&energy.at-previous.at in 1..2500)
                (previous.power.coerceAtLeast(0.0)+energy.power.coerceAtLeast(0.0))/2*(energy.at-previous.at)/3600000.0 else 0.0
            lastEnergy=energy
            val estimate=if(allow&&b!=null&&speedMode!=SpeedMode.GPS&&AssetCaptureRuntime.speedAllowed(SpeedSource.VEHICLE))
                verifiedVehicleSpeed.value?.takeIf{it.kmh>=2&&t-it.at in 0..5000} else null
            data.update{it.copy(speed=speed?.kmh,gpsAt=speed?.at?:0L,speedSource=speed?.source,estimate=estimate,recording=allow,rideEndReason=rideGate.endReason?:it.rideEndReason,
                gpsStatus=if(!gpsDemand.enabled)gpsDemand.reason else if(speed!=null&&speed.source==SpeedSource.VEHICLE)"原车蓝牙 · GPS 对照中" else if(speed!=null)speed.source.label else if(!permission(Manifest.permission.ACCESS_FINE_LOCATION))"未授予精确定位" else if(!gpsRunning)(gpsBlock?:"GPS 不可用 / 等待重试") else "定位中 / 等待有效速度",
                peakKw=if(energy!=null)maxOf(it.peakKw?:0.0,energy.power.coerceAtLeast(0.0)/1000.0)else it.peakKw,
                km=it.km+rideDistance,pairedKm=it.pairedKm+(segment?.km?:0.0),wh=it.wh+usedWh)}
            if(b!=null&&k!=null&&(healthPack!=k||t-healthAt>=BatteryHealth.PERIOD_MS)){
                BatteryHealth.snapshot(System.currentTimeMillis(),b)?.let{snapshot->
                    healthPack=k;healthAt=t;BmsArchiveStore.saveCells(this@MonitorService,k,snapshot)
                }
            }
            val warning=reminders.step(t,b,alertPrefs,NoticePrefs.reminderDurations(this@MonitorService))
            if(b!=null&&k!=null){
                val at=physicalPoint?.at?:wall-(t-d.batteryAt)
                if(warning.raised.isNotEmpty()){
                    val alerts=warning.raised.map{AlarmEvent.from(k,at,it,b,alertPrefs)}
                    AlarmHistory.append(this@MonitorService,alerts)
                    // The original observed sample anchors the custom event, without another BLE read.
                    physicalPoint?.let{BmsArchiveStore.saveTelemetry(this@MonitorService,k,listOf(it.copy(event="")))}
                    alerts.forEach{NoticeCenter.record(this@MonitorService,NoticeRules.threshold(it))}
                }
                val conditions=ReminderEngine.conditions(b,alertPrefs)
                NoticeCenter.reconcileFlags(this@MonitorService,k,b,at,conditions,alertPrefs.alerts)
                if(UnifiedBatteryStatus.low(b)&&Reminder.SOC !in warning.active){
                    val key=NoticeProjection.LOW_KEY
                    if(NoticeCenter.state.value.rows.none{it.pack==k&&it.activeKey==key&&it.open}){
                        val e="BMS 低电量提示"
                        physicalPoint?.let{BmsArchiveStore.saveTelemetry(this@MonitorService,k,listOf(it.copy(event=e)))}
                        NoticeCenter.record(this@MonitorService,NoticeEntry.of(k,at,NoticeKind.SOC_LOW,"低电量提示","BMS 原始电量 ${b.soc}% · 共用车机提示阈值",event=e.takeIf{physicalPoint!=null},activeKey=key))
                    }
                }
                NoticeCenter.reconcileLowSoc(this@MonitorService,k,at,UnifiedBatteryStatus.low(b),alertPrefs.alerts&&(Reminder.SOC in conditions||Reminder.SOC in warning.active))
            }
            noticeObserver.observe(this@MonitorService,t,wall,b,d.batteryAt,k,address?.let(SessionStore::pack),allow||aa,charges?.present,alertPrefs,physicalPoint){
                if(b==null||k==null)null else {
                    val profile=RangeLearningStore.prediction(this@MonitorService,rangePack,wall)
                    val history=UnifiedEnergy.historical(SessionStore.state.value.rows,charges?.present?:tracker.active,k)
                    val display=BatteryEngineStore.display(this@MonitorService,modelPack,b,wall-(t-d.batteryAt),true)
                    display.range(DynamicRange.overall(profile,history).consumption,alertPrefs)
                }
            }
            val extended=LiveDetailPoint(t,wall,speed?.kmh,b?.power?.toDouble()?.div(1000),b?.voltage,b?.current,b?.soc?.toDouble(),b?.remaining,b?.delta?.toDouble(),b?.maxTemperature?.toDouble(),b?.mosTemperature?.toDouble())
            data.update{v->v.copy(extendedHistory=LiveDetail.append(if(v.pack==k)v.extendedHistory else emptyList(),extended),history=LiveHistory.append(v.history,LiveHistory.sample(if(lastPhysicalClockConflict)v.copy(battery=null,batteryAt=0)else v,t)),session=charges?.present?:tracker.active,tripLive=tracker.liveRide,pack=k,reminders=warning.active)}
            if(presenceDiagnosticGeneration.isNotEmpty()&&!SmartPresence.windowValid(this@MonitorService,presenceDiagnosticGeneration))presenceDiagnosticGeneration=""
            if(presenceDiagnosticGeneration.isNotEmpty()){
                val v=VehicleProbeService.state.value
                val connected=v.connected&&!v.discovering&&v.selectedAddress!=null&&v.selectedAddress==prefs.getString(VehicleProbeService.SAVED_ADDRESS,null)
                val rxAt=v.frames.lastOrNull()?.let{v.startedAt+it.elapsedMs}?:-1L
                SmartPresence.monitorEvidence(this@MonitorService,presenceDiagnosticGeneration,t,connected,connected&&v.received>0,
                    connected&&PresenceWindowPolicy.freshRx(t,rxAt),
                    verifiedVehicleSpeed.value?.takeIf{connected&&it.fresh(t)}?.kmh,
                    gpsReading?.takeIf{it.fresh(t)}?.kmh,b!=null,
                    if(ready&&gatt!=null)"READY" else if(gatt!=null)"CONNECTING" else "DISCONNECTED",
                    d.aaConnected,tracker.liveRide!=null)
            }
            val vehicleState=VehicleProbeService.state.value
            val vehicleConnected=vehicleState.connected&&!vehicleState.discovering&&vehicleState.selectedAddress!=null&&vehicleState.selectedAddress==prefs.getString(VehicleProbeService.SAVED_ADDRESS,null)
            frameEvidence.observe(vehicleState.selectedAddress,vehicleState.transportSession,vehicleState.continuity)
            val nativeFresh=vehicleConnected&&verifiedVehicleSpeed.value?.fresh(t)==true
            val continuityTarget=prefs.getString(VehicleProbeService.SAVED_ADDRESS,null)
            if(speedContinuityTarget!=continuityTarget){
                speedContinuityTarget=continuityTarget;speedContinuity.reset();lastContinuityReport=-1L
            }
            // Demand spans genuine native GATT loss/reconnect, not just the
            // connected callback window. GPS/null fallback remains measurable.
            val expectedNative=continuityTarget!=null&&!VehicleProbeService.paused&&
                vehicleWanted&&(aa||allow)&&speedMode!=SpeedMode.GPS
            val gapEvent=speedContinuity.observe(t,expectedNative,nativeFresh,speed?.source?.name)
            speedSourceSwitchCount.value=speedContinuity.sourceChanges
            if(gapEvent!=null)collectorLog(gapEvent)
            if(lastContinuityReport<0||t-lastContinuityReport>=60000L){
                lastContinuityReport=t;collectorLog(speedContinuity.report(t)+" "+frameEvidence.report(vehicleState.selectedAddress,vehicleState.transportSession,vehicleState.continuity))
            }
            if(presenceOwned){
                val departure=SmartPresence.departureEvidence(this@MonitorService,presenceDiagnosticGeneration,t)
                val hold=presenceExit.evaluate(t,departure,aa,explicitDemand(),allow||rideGate.admitted||tracker.liveRide!=null,
                    openCharge(),b!=null,vehicleConnected||vehicleState.discovering,presenceRetry(t))
                if(hold!=lastExitReason){lastExitReason=hold;collectorLog("POWER_HOLD reason=$hold departure="+(departure?:"—"))}
                if(hold=="SLEEP"){sleepAway("PRESENCE_DEPARTURE");return}
            }
            updateConnectionNotification(t,b!=null,d.aaConnected)
            if(data.value.overlay)overlay.render(data.value,t)
            handler.postDelayed(this,1000L)
        }
    }
    private var bmsDriver:BmsReadDriver=AntReadDriver()
    private var bmsFamily=BmsFamily.ANT
    private var jbdRequestAt=0L;private var jbdSubscribedAt=0L
    private var selectedJkVariant:JkVariant?=null
    private var jkRequestAt=0L;private var jkSubscribedAt=0L
    private var jkIdentityRefusal:String?=null
    private var logIndex:Int?=null;private var logSentAt=0L;private var lastWriteWasLog=false
    private val prefs get()=getSharedPreferences("motodash",MODE_PRIVATE)
    private fun now()=SystemClock.elapsedRealtime()
    private fun status(s:String)=data.update { it.copy(status=s) }
    private fun bmsOwners()=BmsRuntimeCounts.fromFlags(gatt!=null,ready,bmsRetryPending,scanning&&scanSession!=null)
    private fun publishBmsOwners()=data.update{it.copy(bmsRuntime=bmsOwners())}
    private fun phase(p:BmsLinkState,s:String?=null)=data.update{it.copy(bmsLink=p,status=s?:it.status,bmsRuntime=bmsOwners())}
    private fun refuseConnection(s:String){
        if(gatt==null&&!bmsRetryPending&&!scanning)phase(BmsLinkState.BLOCKED,s)else status(s)
    }
    private fun diag(transform:(AntDiagnostics)->AntDiagnostics)=data.update{it.copy(diagnostics=transform(it.diagnostics))}
    private fun permission(p:String)=checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED
    override fun onBind(intent:Intent?)=null
    override fun onCreate(){ super.onCreate(); SessionStore.load(this);ChargeBills.load(this);NoticeCenter.load(this);NoticePublisher.prepare(this); data.update { it.copy(chosen=prefs.getString("address",null),bmsFamily=BmsDeviceProfile.saved(this,prefs.getString("address",null)),bmsJkVariant=BmsDeviceProfile.savedVariant(this,prefs.getString("address",null))?.name,bmsLink=BmsLinkState.IDLE,bmsRuntime=BmsRuntimeCounts()).withSavedJkIdentity(this,prefs.getString("address",null)) }; getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("monitor","实时仪表",NotificationManager.IMPORTANCE_LOW));getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("battery_reminders","电池自定义提醒",NotificationManager.IMPORTANCE_DEFAULT)) }
    private fun startMonitor(resumeVehicle:Boolean=true):Boolean {
        if(foreground)return true
        val bt=if(Build.VERSION.SDK_INT>=31) permission(Manifest.permission.BLUETOOTH_CONNECT)&&permission(Manifest.permission.BLUETOOTH_SCAN) else permission(Manifest.permission.ACCESS_FINE_LOCATION)
        if(!bt){status("需要蓝牙权限");AutoWake.failure("采集服务缺少蓝牙权限");stopSelf();return false}
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,1,Intent(this,MonitorService::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(this,"monitor").setSmallIcon(R.drawable.ic_dash).setContentTitle("MotoDash 实时监控").setContentText("只读采集 BMS、车辆速度及按需定位").setContentIntent(open).addAction(Notification.Action.Builder(null,"停止",stop).build()).setOngoing(true).build()
        try {
            if(Build.VERSION.SDK_INT>=29)startForeground(1,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(1,notification)
        } catch(e:Exception){status("无法启动后台监控");AutoWake.failure("采集服务启动失败 · "+e.javaClass.simpleName);if(AutoWake.carVisible.value)AutoWake.notifyFallback(this);stopSelf();return false}
        monitorNotification=notification;gpsPromoted=false;AutoWake.gpsPromoted(false)
        foreground=true;manualRide.value=false;if(resumeVehicle)VehicleProbeService.resumeAutomatic()
        data.update{it.copy(active=true,history=emptyList(),extendedHistory=emptyList())}
        gpsPolicy.reset();speedHandoff.reset();speedContinuity.reset();speedContinuityTarget=null;speedSourceSwitchCount.value=null
        gpsDemand=GpsDemand(false,"等待监控需求");missingSince=null;reconnectSleeping=false
        handler.post(sampleHistory);return true
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action!=STOP&&!AssetSwitchCoordinator.connectionAllowed(this)){AutoWake.serviceReceipt(intent,"SERVICE_ASSET_BLOCKED");if(!foreground)stopSelf();return START_NOT_STICKY}
        when(intent?.action){
            STOP -> {AutoWake.invalidatePending();SmartPresence.suppressCurrentVisit(this);DashboardWeb.stop();stopSelf();return START_NOT_STICKY}
            WEB_ON -> {if(foreground)DashboardWeb.start(this);else stopSelf();return START_NOT_STICKY}
            WEB_OFF -> {DashboardWeb.stop();if(!foreground)stopSelf();return START_NOT_STICKY}
            OVERLAY_ON -> {if(foreground){overlay.show();overlay.render(data.value,now())}else stopSelf();return START_NOT_STICKY}
            OVERLAY_OFF -> {overlay.hide();if(!foreground)stopSelf();return START_NOT_STICKY}
            LOG_READ -> {
                if(bmsFamily==BmsFamily.ANT&&ready&&lastBatteryAt>0&&now()-lastBatteryAt in 0..3000&&!data.value.logs.running){
                    logIndex=null;logSentAt=0
                    val args=intent.getStringExtra("address").orEmpty().split(":")
                    val start=args.getOrNull(0)?.toIntOrNull()?:1
                    val count=args.getOrNull(1)?.toIntOrNull()?:20
                    data.update{it.copy(logs=it.logs.begin(start,count))}
                }
                return START_NOT_STICKY
            }
            LOG_STOP -> {stopLogs("已停止读取");return START_NOT_STICKY}
            RESET -> {lastEnergy=null;data.update{it.copy(km=0.0,wh=0.0,pairedKm=0.0,peakKw=null,history=emptyList(),extendedHistory=emptyList())};return START_NOT_STICKY}
        }
        if(intent?.action==AUTO_CONNECT){
            val source=intent.getStringExtra("wake_source")
            val isCar=source==WakeSource.CAR.name
            val isPresence=source==WakeSource.PRESENCE.name
            val explicit=intent.getBooleanExtra("wake_explicit",false)
            val wakeSource=if(isPresence)WakeSource.PRESENCE else if(isCar)WakeSource.CAR else WakeSource.PHONE
            val allowed=AutoWakePolicy.automaticEnabled(wakeSource,explicit,prefs.getBoolean("auto_connect",true),prefs.getBoolean("aa_auto_wake",true),SmartPresence.settings(this).enabled)
            val target=AutoWake.saved(this)
            if(!allowed||target==null||!AutoWake.currentRequest(intent)||!AutoWake.phoneAdmission(this,intent)||!AutoWake.carAdmission(intent)||
                (intent.hasExtra("wake_target")&&!PresenceVisitGate.sameBms(intent.getStringExtra("wake_target"),target))||
                !AssetSwitchCoordinator.bmsAllowed(this,target)||LocalBackup.state.value.busy||ConfigBackup.state.value.busy||
                (isPresence&&!SmartPresence.beginDelivery(this,intent))){
                AutoWake.stage("自动连接已取消/无已保存设备");AutoWake.serviceReceipt(intent,"SERVICE_ADMISSION_DENIED")
                if(!foreground)stopSelf()
                return START_NOT_STICKY
            }
            val alreadyForeground=foreground
            if(isPresence&&(scanning||alreadyForeground&&!PresenceVisitGate.sameBms(target,address)||!AssetSwitchCoordinator.bmsAllowed(this,target))){
                SmartPresence.finishDelivery(this,intent,false)
                if(!foreground)stopSelf()
                return START_NOT_STICKY
            }
            if(!startMonitor(resumeVehicle=!isPresence)){
                AutoWake.serviceReceipt(intent,"SERVICE_FOREGROUND_FAILED")
                if(isPresence)SmartPresence.finishDelivery(this,intent,false)
                return START_NOT_STICKY
            }
            // If a manual/AA start won the race, don't replace an existing monitor,
            // scan, current ride/charge or connection. This is the normal AUTO_CONNECT path.
            if(!isPresence&&intent.getBooleanExtra("wake_explicit",false))presenceOwned=false
            if(isPresence){
                presenceOwned=presenceOwned||!alreadyForeground;presenceExit.reset();lastExitReason="";rideEndedAt=-1
                speedContinuity.reset();speedSourceSwitchCount.value=null;frameEvidence.reset();lastContinuityReport=-1
                presenceStarted=now();presenceVehicleUntil=presenceStarted+SmartPresence.VEHICLE_WINDOW_MS
                presenceGeneration=intent.getStringExtra(SmartPresence.GENERATION).orEmpty()
                presenceDiagnosticGeneration=presenceGeneration
                val v=VehicleProbeService.state.value
                val connected=v.connected&&!v.discovering&&v.selectedAddress==intent.getStringExtra(SmartPresence.TARGET)
                val rxAt=v.frames.lastOrNull()?.let{v.startedAt+it.elapsedMs}?:-1L
                val d=data.value
                SmartPresence.startWindow(this,presenceGeneration,intent.getStringExtra(SmartPresence.TARGET).orEmpty(),presenceStarted,
                    alreadyForeground,connected,connected&&PresenceWindowPolicy.freshRx(presenceStarted,rxAt),
                    connected&&verifiedVehicleSpeed.value?.fresh(presenceStarted)==true,
                    d.battery!=null&&LiveHistory.fresh(presenceStarted,d.batteryAt)&&!lastPhysicalClockConflict,d.aaConnected,tracker.liveRide!=null)
            }
            // Main-thread service admission is the common arbiter: queued PHONE/CAR/PRESENCE
            // requests may race, but only the first target selection can create a GATT.
            if((!isPresence||!alreadyForeground)&&AutoWakePolicy.shouldConnect(target,address,scanning)){
                selectAddress(target,null,source.orEmpty().ifEmpty{"AUTO"})
                if(jkIdentityRefusal==null)AutoWake.stage("已唤醒 · 正在连接已保存 BMS")
                AutoWake.serviceReceipt(intent,if(jkIdentityRefusal==null)"SERVICE_CONNECT_PATH" else "SERVICE_IDENTITY_REFUSED")
            }else {
                bmsRequestEvent(source.orEmpty().ifEmpty{"AUTO"},"REUSE_AUTO")
                AutoWake.stage("已唤醒 · 保留原连接/扫描");AutoWake.serviceReceipt(intent,"SERVICE_REUSED")
            }
            if(isPresence)SmartPresence.finishDelivery(this,intent,true)
            return START_NOT_STICKY
        }
        if(!startMonitor())return START_NOT_STICKY
        if(intent?.action==SCAN||intent?.action==CONNECT)presenceOwned=false
        when(intent?.action){
            SCAN -> scan()
            CONNECT -> intent.getStringExtra("address")?.let{selectAddress(it,intent.getStringExtra("ant_channel"),"MANUAL",intent.getStringExtra("bms_family")?.let{raw->BmsFamily.entries.firstOrNull{f->f.name==raw}},intent.getStringExtra("bms_jk_variant"))}
        }
        return START_NOT_STICKY
    }
    private fun bmsRequestEvent(source:String,result:String){
        diag{it.copy(events=(it.events+"BMS_REQUEST source=$source result=$result generation=$generation").takeLast(40))}
        collectorLog("BMS_REQUEST source=$source result=$result generation=$generation")
    }
    private fun selectAddress(target:String,channel:String?,source:String,requestedFamily:BmsFamily?=null,requestedJkVariant:String?=null){
        if(!AssetSwitchCoordinator.bmsAllowed(this,target)){refuseConnection("BMS 必须先绑定到当前监控电池");return}
        val pack=SessionStore.pack(target)
        val assigned=BmsDeviceProfile.assetFamily(this,target)
        if(assigned!=null&&requestedFamily!=null&&assigned!=requestedFamily){refuseConnection("连接拒绝 · 保护板品牌与资产绑定不符");return}
        val selectedFamily=requestedFamily?:BmsDeviceProfile.saved(this,target)
        val jkVariant=if(selectedFamily!=BmsFamily.JK)null else when(requestedJkVariant){
            "AUTO"->BmsDeviceProfile.assetVariant(this,target)?:BmsDeviceProfile.verifiedVariant(this,target)
            null->BmsDeviceProfile.savedVariant(this,target)
            else->BmsDeviceProfile.variant(requestedJkVariant)?:run{refuseConnection("连接拒绝 · 未知 JK 协议版本");return}
        }
        if(selectedFamily==BmsFamily.JK&&source!="MANUAL"){
            val refusal=BmsDeviceProfile.blockedJkReason(this,target)
            if(refusal!=null){
                if(address==null||address?.equals(target,true)==true){
                    address=target;hasConnectionTarget.value=true;bmsFamily=BmsFamily.JK;selectedJkVariant=jkVariant
                    bmsDriver=JkReadDriver(jkVariant);jkIdentityRefusal=refusal
                    data.update{it.copy(chosen=target,bmsFamily=BmsFamily.JK,bmsJkVariant=jkVariant?.name,bmsFamilyVerified=false,bmsLink=BmsLinkState.BLOCKED,bmsRuntime=bmsOwners()).withSavedJkIdentity(this,target)}
                }
                refuseConnection("连接拒绝 · "+refusal);diag{it.copy(stage="FAILED",lastFailure=refusal)}
                AutoWake.failure(refusal);return
            }
        }
        if(BmsReadDrivers.open(selectedFamily,jkVariant)==null){refuseConnection("此保护板协议尚未支持");return}
        val selectedChannel=AntChannel.parse(channel?:prefs.getString("ant_channel_"+pack,null))
        if(selectedFamily==bmsFamily&&jkVariant==selectedJkVariant&&AutoWakePolicy.reuseBms(target,address,selectedChannel,antChannel,gatt!=null,bmsRetryPending)){
            bmsRequestEvent(source,if(bmsRetryPending)"REUSE_BACKOFF" else if(lastBatteryAt>0)"REUSE_LINK" else "REUSE_INITIALIZING")
            return
        }
        if(!BmsDeviceProfile.save(this,target,selectedFamily,jkVariant)){refuseConnection("连接拒绝 · 历史来源协议已绑定或待核验，请确认新设备资产");return}
        if(selectedFamily==BmsFamily.JK&&source=="MANUAL"&&!BmsDeviceProfile.clearJkRefusal(this,target)){refuseConnection("连接拒绝 · JK 手动重试授权未保存");return}
        jkIdentityRefusal=null
        val sameTarget=address?.equals(target,true)==true
        bmsRequestEvent(source,if(sameTarget&&selectedChannel!=antChannel)"CHANGE_CHANNEL" else "START")
        val familyChanged=selectedFamily!=bmsFamily||selectedFamily==BmsFamily.JK&&jkVariant!=selectedJkVariant
        if(address!=null&&(!sameTarget||familyChanged)){cancelPresenceWindow();presenceDiagnosticGeneration=""}
        if(!sameTarget||familyChanged){
            // Close the old physical bucket and persist its last display snapshot
            // before finishSession removes packKey or the new address is installed.
            handler.removeCallbacks(flushAdmission);admission.finish();flushSnapshot()
            chargeTrackers.values.forEach{it.invalidateInterval()?.let(::saveCharge)}
            AdvancedStore.invalidateAllIntervals(this);finishSession("连接目标变更")
        }
        // Publish connection demand before the separate target flow can wake UI/cloud.
        phase(BmsLinkState.CONNECTING)
        address=target;hasConnectionTarget.value=true;retry=0;profileIndex=0;snapshotAt=0L;reconnectSleeping=false;transportFailures=0;protocolFailures=0;sleepingStop=false;gpsPolicy.reset();missingSince=null
        if(familyChanged){closeLink(nextPhase=BmsLinkState.CONNECTING);bmsFamily=selectedFamily;selectedJkVariant=jkVariant;bmsDriver=checkNotNull(BmsReadDrivers.open(selectedFamily,jkVariant))}
        antChannel=selectedChannel
        preferredRoute=prefs.getString("ant_route_"+pack+"_"+antChannel.name,null)
        data.update{d->d.copy(extendedHistory=if(familyChanged||!sameTarget)emptyList()else d.extendedHistory,logs=AntLogPage(),chosen=target,antChannel=antChannel,bmsFamily=selectedFamily,bmsFamilyVerified=false,bmsLink=BmsLinkState.CONNECTING,bmsRuntime=bmsOwners(),bmsHardwareVersion=null,bmsJkVariant=jkVariant?.name,bmsModel=null,bmsSoftwareVersion=null,diagnostics=if(selectedFamily==BmsFamily.JK)d.diagnostics.copy(capture=false) else d.diagnostics).withSavedJkIdentity(this,target)}
        prefs.edit().putString("address",target).apply{if(selectedFamily==BmsFamily.ANT)putString("ant_channel_"+pack,antChannel.name)}.apply()
        connect()
    }
    private fun scan(){
        cancelPresenceWindow();presenceDiagnosticGeneration=""
        chargeTrackers.values.forEach{it.invalidateInterval()?.let(::saveCharge)};AdvancedStore.invalidateAllIntervals(this)
        reconnectSleeping=false;gpsPolicy.reset();closeLink(nextPhase=BmsLinkState.SCANNING);address=null;hasConnectionTarget.value=false;stopScan();data.update{it.copy(pack=null,devices=emptyList(),battery=null,batteryAt=0,status="扫描中…",logs=AntLogPage(),bmsLink=BmsLinkState.SCANNING)}
        val scanner=runCatching{adapter.bluetoothLeScanner}.getOrNull()
        if(scanner==null){phase(BmsLinkState.BLOCKED,"请开启蓝牙");return}
        val cb=object:ScanCallback(){
            override fun onScanResult(type:Int,r:ScanResult){handler.post{
                if(scanSession!==this)return@post
                val name=r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull()
                val advertised=r.scanRecord?.serviceUuids.orEmpty().map{it.uuid}
                val hint=BmsDiscovery.hint(name.orEmpty())
                // Unnamed unrelated peripherals are not candidates. Named devices
                // may be manually identified, even when their advertisement omits a UUID.
                if(name.isNullOrBlank()&&advertised.none{it==SERVICE||it==JbdProtocol.SERVICE_UUID})return@post
                val d=Device(name?.trim()?.takeIf{it.isNotBlank()}?:"未命名蓝牙设备",r.device.address,r.rssi,hint)
                data.update{it.copy(devices=(it.devices.filterNot{old->old.address==d.address}+d).sortedByDescending{v->v.rssi})}
            }}
            override fun onScanFailed(errorCode:Int){handler.post{if(scanSession===this){stopScan();phase(BmsLinkState.BLOCKED,"扫描失败 $errorCode")}}}
        }
        scanSession=cb;scanning=true;publishBmsOwners()
        try{scanner.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),cb)}catch(e:Exception){stopScan();phase(BmsLinkState.BLOCKED,"无法扫描蓝牙");return}
        handler.postDelayed({if(scanSession===cb){stopScan();if(data.value.devices.isEmpty())phase(BmsLinkState.IDLE,"未发现保护板候选设备")else phase(BmsLinkState.SELECTING,"请选择保护板")}},10000)
    }
    private fun stopScan(){val cb=scanSession;scanSession=null;if(scanning&&cb!=null)runCatching{adapter.bluetoothLeScanner?.stopScan(cb)};scanning=false;publishBmsOwners()}
    private fun stopLogs(message:String){logIndex=null;logSentAt=0;data.update{it.copy(logs=it.logs.stop(message))}}
    private fun finishSession(reason:String="监控停止"){
        val wasRide=tracker.liveRide!=null||rideGate.admitted
        val ending=tracker.liveRide
        tracker.finish(gap=true)?.let{saveCaptured(it.record,it.point);NoticeCenter.record(this,NoticeRules.session(it.record,NoticeKind.RIDE_END));CorrectionNoticeQueue.sessionFinished(this,it.record)}
        ending?.let{AssetCaptureRuntime.finish(it.id)}
        rideGate.reset(reason);lastEnergy=null;RangeLearningStore.step(this,null,System.currentTimeMillis())
        flushCounterEnergy(close=true,invalid=reason=="连接目标变更")
        packKey=null;reminders.reset()
        data.update{it.copy(session=null,tripLive=null,recording=false,reminders=emptySet(),rideEndReason=if(wasRide)reason else it.rideEndReason)}
    }
    private fun closeLink(allowRideResume:Boolean=false,nextPhase:BmsLinkState=BmsLinkState.IDLE){
        bmsRetryPending=false
        handler.removeCallbacks(flushAdmission);admission.finish()
        pauseCharge();AdvancedStore.pause(this);resetBatteryLog(if(gatt!=null)BatteryLogRecoveryReason.TRANSPORT_CLOSED else BatteryLogRecoveryReason.SAMPLE_UNAVAILABLE);BatteryEngineStore.pause(this)
        flushSnapshot();generation++;pendingAt=0L;jbdRequestAt=0L;jbdSubscribedAt=0L;jkRequestAt=0L;jkSubscribedAt=0L;waitingMtu=false;profile=null;route=null;notifyCharacteristic=null;infoPending=false;linkRx=0;linkWrites=0
        val resume=allowRideResume&&rideGate.admitted&&tracker.liveRide!=null&&(if(AssetCaptureRuntime.ENABLED)tracker.liveRide?.pack==packKey else address?.let{SessionStore.pack(it)}==packKey)
        if(resume){
            tracker.step(null,keepRide=true).forEach{saveCaptured(it.record,it.point)}
            lastEnergy=null;RangeLearningStore.step(this,null,System.currentTimeMillis());reminders.reset()
            data.update{it.copy(session=tracker.active,tripLive=tracker.liveRide,reminders=emptySet())}
        }else finishSession(if(allowRideResume)"连接中断" else "监控停止或切换设备")
        stopLogs("连接断开，保留已读取记录");ready=false;pending=false;lastWriteWasLog=false;characteristic=null;bmsDriver.clear();lastBattery=null;lastBatteryAt=0;lastPhysicalSpeed=null;lastPhysicalWall=0L;lastPhysicalClockConflict=false;lastPhysicalChargeObservation=null
        AssetCaptureRuntime.close(assetBms);assetBms=null
        val old=gatt;gatt=null;runCatching{old?.disconnect();old?.close()};data.update{it.copy(battery=null,batteryAt=0,bmsFamilyVerified=false,bmsLink=nextPhase,bmsRuntime=bmsOwners(),bmsHardwareVersion=null,bmsJkVariant=selectedJkVariant?.name,bmsModel=null,bmsSoftwareVersion=null).withSavedJkIdentity(this,it.chosen)}
    }
    private fun connect(){
        reconnectSleeping=false;stopScan();closeLink(allowRideResume=true,nextPhase=BmsLinkState.CONNECTING);val addr=address?:return
        if(bmsFamily==BmsFamily.JK)bmsDriver=JkReadDriver(selectedJkVariant)
        if(AssetCaptureRuntime.ENABLED){
            assetBms=runCatching{AssetCaptureRuntime.open(this,CaptureSource.BMS,addr,System.currentTimeMillis())}.getOrNull()
            if(assetBms==null){phase(BmsLinkState.BLOCKED,"连接拒绝 · BMS 资产归属未确认");return}
        }
        packKey=AssetCaptureRuntime.pack(assetBms,SessionStore.pack(addr))
        data.update{it.copy(pack=packKey,extendedHistory=if(it.pack==packKey)it.extendedHistory else emptyList())}
        phase(BmsLinkState.CONNECTING,"连接中… · "+if(bmsFamily==BmsFamily.ANT)antChannel.title else bmsFamily.title)
        diag{it.copy(attempts=it.attempts+1,stage="CONNECT",mtu=null,properties="",profile="",linkNotifications=0,linkWriteCallbacks=0,subscription="",services="")}
        try{gatt=adapter.getRemoteDevice(addr).connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE)}catch(e:Exception){fail("连接失败");return}
        val attempt=gatt;if(attempt==null){fail("连接未建立");return};publishBmsOwners();handler.postDelayed({if(gatt===attempt&&!ready)fail("连接超时")},15000)
    }
    private fun fail(s:String,advance:Boolean=false){
        val detail=data.value.diagnostics
        val probe=advance&&lastBatteryAt==0L&&bmsFamily==BmsFamily.ANT
        if(probe)profileIndex=(profileIndex+1)%1024
        closeLink(allowRideResume=true,nextPhase=BmsLinkState.RETRY_WAIT);status(s);diag{it.copy(failures=it.failures+1,lastFailure=s,stage="FAILED",events=(it.events+"失败: ${detail.profile} · RX=${detail.linkNotifications} · ACK=${detail.linkWriteCallbacks} · $s").takeLast(40))};val target=address?:run{phase(BmsLinkState.IDLE);return}
        val token=generation
        val ordinary=if(probe){if(profileIndex%routeCount.coerceAtLeast(1)==0)15000L else 1200L} else (2000L shl retry.coerceAtMost(4)).coerceAtMost(30000L);retry++
        val t=now();if(missingSince==null)missingSince=t
        if(probe)protocolFailures++ else transportFailures++
        val aa=data.value.aaConnected||AutoWake.carVisible.value
        if(sleepForFailures(t,aa)){sleepAway();return}
        val delay=if(presenceRetry(t))PresenceWindowPolicy.retryDelay(ordinary) else ordinary
        bmsRetryPending=true;publishBmsOwners()
        bmsRequestEvent("RECOVERY","BACKOFF_${delay}ms")
        handler.postDelayed({
            if(generation==token&&address==target&&gatt==null&&foreground&&bmsRetryPending){
                bmsRetryPending=false;publishBmsOwners()
                if(sleepForFailures(now(),data.value.aaConnected||AutoWake.carVisible.value))sleepAway()
                else {bmsRequestEvent("RECOVERY","START");connect()}
            }
        },delay)
    }
    private fun sleepAway(reason:String="RECONNECT_LIMIT"){
        if(sleepingStop)return
        sleepingStop=true;reconnectSleeping=true
        AutoWake.markPhoneSleep()
        val v=VehicleProbeService.state.value
        collectorLog(speedContinuity.report(now())+" "+frameEvidence.report(v.selectedAddress,v.transportSession,v.continuity))
        if(tracker.liveRide==null&&!openCharge())SmartPresence.collectorAwaySleep(this,address,now())
        SmartPresence.monitorEnded(this,presenceDiagnosticGeneration,"AWAY_SLEEP reason=$reason transport=$transportFailures protocol=$protocolFailures rideEndToSleepMs=${if(rideEndedAt>=0)now()-rideEndedAt else -1}")
        cancelPresenceWindow()
        AutoWake.stage("离车休眠 · 等待车机或再次靠近")
        phase(if(jkIdentityRefusal!=null)BmsLinkState.BLOCKED else BmsLinkState.SLEEPING,jkIdentityRefusal?.let{"连接拒绝 · "+it}?:"离车休眠")
        gpsDemand=GpsDemand(false,"离车休眠");manageVehicle(now(),false);stopGps()
        stopSelf()
    }
    private fun discover(g:BluetoothGatt){
        if(gatt!==g||!waitingMtu||!data.value.bmsLink.canBeginDiscovery)return
        waitingMtu=false;phase(BmsLinkState.DISCOVERING)
        diag{it.copy(stage="DISCOVER")}
        if(!runCatching{g.discoverServices()}.getOrDefault(false))fail("服务发现失败")
    }
    private val callback=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int){handler.post{
            if(gatt!==g)return@post
            if(status!=BluetoothGatt.GATT_SUCCESS||newState==BluetoothProfile.STATE_DISCONNECTED){fail("蓝牙断开 · 重连中");return@post}
            if(newState==BluetoothProfile.STATE_CONNECTED){
                if(!data.value.bmsLink.acceptsConnectedCallback)return@post
                phase(BmsLinkState.BLE_CONNECTED)
                diag{it.copy(stage="MTU")}
                waitingMtu=true
                // The platform may negotiate a different MTU; never require a particular value.
                if((profileIndex/minOf(routeCount.coerceAtLeast(1),7))%2!=0||!runCatching{g.requestMtu(247)}.getOrDefault(false))discover(g)
                else handler.postDelayed({discover(g)},3500)
            }
        }}
        override fun onMtuChanged(g:BluetoothGatt,mtu:Int,status:Int){handler.post{
            if(gatt!==g)return@post
            diag{it.copy(mtu=mtu.takeIf{status==BluetoothGatt.GATT_SUCCESS})}
            discover(g)
        }}
        override fun onServicesDiscovered(g:BluetoothGatt,status:Int){handler.post{
            if(gatt!==g||!data.value.bmsLink.acceptsServicesCallback)return@post
            if(bmsFamily==BmsFamily.JK){
                val services=g.services.filter{it.uuid==JkProtocol.SERVICE_UUID}
                val service=services.singleOrNull()
                val candidates=service?.characteristics.orEmpty().filter{it.uuid==JkProtocol.NOTIFY_UUID}
                val features=candidates.map{c->JkGattFeature(c.instanceId,
                    c.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0,
                    c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0,c.getDescriptor(CCC)!=null)}
                val plan=JkGattRoutePlan.select(features)
                val tx=plan?.let{p->candidates.singleOrNull{it.instanceId==p.tx&&it.uuid==JkProtocol.WRITE_UUID}}
                val rx=plan?.let{p->candidates.singleOrNull{it.instanceId==p.rx}}
                val d=rx?.getDescriptor(CCC)
                if(status!=BluetoothGatt.GATT_SUCCESS||tx==null||rx==null||d==null){
                    fail("JK 只读 GATT 实例未核验或存在歧义");return@post
                }
                characteristic=tx;notifyCharacteristic=rx;phase(BmsLinkState.SUBSCRIBING)
                diag{it.copy(stage="SUBSCRIBE",profile="JK FFE0/FFE1 "+(if(tx.instanceId==rx.instanceId)"combined" else "split"),properties="TX:0x"+tx.properties.toString(16)+" RX:0x"+rx.properties.toString(16),subscription="NOTIFY",candidateCount=features.size,services="FFE0/FFE1 instance-verified")}
                if(!runCatching{g.setCharacteristicNotification(rx,true)}.getOrDefault(false)){fail("JK 通知订阅失败");return@post}
                val v=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                val ok=runCatching{if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(d,v)==BluetoothStatusCodes.SUCCESS else {d.value=v;g.writeDescriptor(d)}}.getOrDefault(false)
                if(!ok)fail("JK 通知订阅失败")
                return@post
            }
            if(bmsFamily==BmsFamily.JBD){
                val service=g.getService(JbdProtocol.SERVICE_UUID)
                val tx=service?.getCharacteristic(JbdProtocol.WRITE_UUID)
                val rx=service?.getCharacteristic(JbdProtocol.NOTIFY_UUID)
                val d=rx?.getDescriptor(CCC)
                val write=tx!=null&&tx.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0
                val notify=rx!=null&&rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0
                if(status!=BluetoothGatt.GATT_SUCCESS||tx==null||rx==null||d==null||!write||!notify){
                    fail("JBD 只读服务未核验 · 请核对保护板品牌");return@post
                }
                characteristic=tx;notifyCharacteristic=rx;phase(BmsLinkState.SUBSCRIBING)
                diag{it.copy(stage="SUBSCRIBE",profile="JBD FF00/FF02→FF01",properties="TX:0x"+tx.properties.toString(16)+" RX:0x"+rx.properties.toString(16),subscription="NOTIFY",candidateCount=1,services="FF00/FF01/FF02")}
                if(!runCatching{g.setCharacteristicNotification(rx,true)}.getOrDefault(false)){fail("JBD 通知订阅失败");return@post}
                val v=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                val ok=runCatching{if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(d,v)==BluetoothStatusCodes.SUCCESS else {d.value=v;g.writeDescriptor(d)}}.getOrDefault(false)
                if(!ok)fail("JBD 通知订阅失败")
                return@post
            }
            val service=g.getService(SERVICE)
            val ids=listOf(0xffe1,0xfff1,0xfff2,0xfff3,0xfff4,0xfff5,0xfff6)
            val features=ids.mapNotNull{id->service?.getCharacteristic(characteristicId(id))?.let{q->AntGattFeature(id,q.properties,q.getDescriptor(CCC)!=null)}}
            val routes=AntChannelPlan.routes(features,antChannel,preferredRoute)
            routeCount=routes.size.coerceAtLeast(1)
            val selected=routes.getOrNull(profileIndex%routeCount)
            val tx=selected?.let{service?.getCharacteristic(characteristicId(it.tx))}
            val rx=selected?.let{service?.getCharacteristic(characteristicId(it.rx))}
            val d=rx?.getDescriptor(CCC)
            diag{it.copy(services=features.joinToString(","){q->q.id.toString(16)+":0x"+q.properties.toString(16)+(if(q.hasCcc)"+CCC" else "")},candidateCount=routes.size)}
            if(status!=BluetoothGatt.GATT_SUCCESS||selected==null||tx==null||rx==null||d==null){fail("所选通道不受支持 · 请停车核对官方 App");return@post}
            val notify=rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0
            route=selected;profile=selected.profile;characteristic=tx;notifyCharacteristic=rx;phase(BmsLinkState.SUBSCRIBING)
            diag{it.copy(stage="SUBSCRIBE",profile=selected.label,properties="TX:0x"+tx.properties.toString(16)+" RX:0x"+rx.properties.toString(16),subscription=if(notify)"NOTIFY" else "INDICATE",events=(it.events+"尝试 ${selected.label}").takeLast(40))}
            val descriptorValue=if(notify)BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if(!runCatching{g.setCharacteristicNotification(rx,true)}.getOrDefault(false)){fail("通知订阅失败",true);return@post}
            val ok=runCatching{if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(d,descriptorValue)==BluetoothStatusCodes.SUCCESS else {d.value=descriptorValue;g.writeDescriptor(d)}}.getOrDefault(false)
            if(!ok)fail("通知订阅失败",true)
        }}
        override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,status:Int){handler.post{
            if(gatt!==g||!data.value.bmsLink.acceptsSubscriptionCallback(ready)||d.uuid!=CCC||!matchesBmsCharacteristic(d.characteristic,notifyCharacteristic))return@post
            if(status!=BluetoothGatt.GATT_SUCCESS){fail("通知订阅失败 · GATT $status",true);return@post}
            ready=true;phase(BmsLinkState.SUBSCRIBED);infoPending=bmsFamily==BmsFamily.ANT&&route?.tx==0xffe1
            diag{it.copy(stage="READ")}
            this@MonitorService.status("等待 BMS 响应 · "+(when(bmsFamily){BmsFamily.JK->"JK 实验性";BmsFamily.JBD->"JBD 实验性";BmsFamily.ANT->route?.label.orEmpty()}))
            if(bmsFamily==BmsFamily.JK){jkSubscribedAt=now();handler.postDelayed({poll(g)},350);return@post}
            if(bmsFamily==BmsFamily.JBD){jbdSubscribedAt=now();handler.postDelayed({poll(g)},350);return@post}
            handler.postDelayed({if(gatt===g&&lastBatteryAt==0L&&linkRx==0L)fail("当前通道无 BLE 通知 · 尝试其他读取模式",true)},6500)
            handler.postDelayed({if(gatt===g&&lastBatteryAt==0L)fail(if(linkRx==0L)"无 BLE 通知 · 尝试其他读取模式" else "收到通知但无有效实时帧 · 尝试其他读取模式",true)},12000)
            handler.postDelayed({poll(g)},350)
        }}
        override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,status:Int){handler.post{if(gatt===g&&data.value.bmsLink.acceptsWriteCallback(ready,pending)&&matchesBmsCharacteristic(c,characteristic)){
            pending=false;pendingAt=0L;linkWrites++
            diag{it.copy(writeCallbacks=it.writeCallbacks+1,linkWriteCallbacks=linkWrites,lastGattStatus=status)}
            if(status!=BluetoothGatt.GATT_SUCCESS)fail("读取请求失败 · GATT $status",true)
        }}}
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){receive(g,c,value.copyOf())}
        @Deprecated("legacy Android callback")
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){receive(g,c,c.value?.copyOf()?:return)}
    }
    private fun poll(g:BluetoothGatt){
        if(gatt!==g||!ready)return
        val c=characteristic?:return
        if(bmsFamily==BmsFamily.JK){pollJk(g,c);return}
        if(bmsFamily==BmsFamily.JBD){pollJbd(g,c);return}
        val mode=profile?:return
        val writeType=if(mode.noResponse)BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val t=now()
        if(pending&&t-pendingAt>=2500L){fail("BLE 写回调超时 · 重连中",true);return}
        if(lastBatteryAt>0&&t-lastBatteryAt>5000){fail("数据超时 · 重连中");return}
        if(logIndex!=null&&t-logSentAt>=3500L)stopLogs("日志读取无响应或格式不兼容；不代表无历史记录")
        if(!pending){
            val page=data.value.logs
            // Alternate history queries with live reads; one outstanding history index.
            val useInfo=infoPending
            infoPending=false
            val useLog=!useInfo&&page.running&&logIndex==null&&!lastWriteWasLog&&lastBatteryAt>0&&t-lastBatteryAt in 0..2000
            val operation=when{useInfo->BmsReadOperation.DeviceInfo;useLog->BmsReadOperation.History(page.next);else->BmsReadOperation.Live(mode.full)}
            val req=bmsDriver.request(operation)?:run{fail("当前保护板不支持该读取操作");return}
            if(useLog){logIndex=page.next;logSentAt=t}
            lastWriteWasLog=useLog
            pending=true;pendingAt=t
            diag{it.packet(t,"TX "+route?.tx?.toString(16).orEmpty(),req).copy(requests=it.requests+1)}
            val ok=runCatching{if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(c,req,writeType)==BluetoothStatusCodes.SUCCESS else {c.writeType=writeType;c.value=req;g.writeCharacteristic(c)}}.getOrDefault(false)
            if(!ok){fail("读取请求被系统拒绝",true);return}
        }
        handler.postDelayed({poll(g)},750)
    }
    private fun pollJbd(g:BluetoothGatt,c:BluetoothGattCharacteristic){
        val driver=bmsDriver as? JbdReadDriver?:return
        val t=now()
        if(lastBatteryAt==0L&&t-jbdSubscribedAt>12000L||lastBatteryAt>0L&&t-lastBatteryAt>6000L){fail("JBD 未收到完整有效实时数据 · 重连中");return}
        if(pending&&t-pendingAt>=2000L){fail("JBD 读请求写回调超时");return}
        if(driver.awaiting&&t-jbdRequestAt>=2000L){
            if(driver.waitingForInfo&&!pending){
                driver.abandonInfo()
                diag{it.copy(events=(it.events+"JBD 设备信息读取超时 · 可选字段不可用").takeLast(40))}
            }else{fail("JBD 只读响应超时 · 请检查型号及是否需要厂商授权");return}
        }
        if(!pending&&!driver.awaiting){
            val operation=driver.nextOperation()
            val req=driver.request(operation)?:run{fail("JBD 读取状态异常");return}
            val writeType=if(c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE!=0)
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            jbdRequestAt=t;pending=true;pendingAt=t
            diag{it.packet(t,"TX JBD FF02",req).copy(requests=it.requests+1)}
            val ok=runCatching{if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(c,req,writeType)==BluetoothStatusCodes.SUCCESS else {c.writeType=writeType;c.value=req;g.writeCharacteristic(c)}}.getOrDefault(false)
            if(!ok){fail("JBD 读取请求被系统拒绝");return}
        }
        handler.postDelayed({poll(g)},500)
    }
    /** JK uses two characteristic instances with identical UUID on some
     * adapters; callbacks on the other instance may not complete requests. */
    private fun matchesBmsCharacteristic(actual:BluetoothGattCharacteristic,expected:BluetoothGattCharacteristic?):Boolean {
        if(expected==null||actual.uuid!=expected.uuid)return false
        if(bmsFamily!=BmsFamily.JK)return true
        val a=actual.service?:return false;val e=expected.service?:return false
        return JkGattIdentity(a.uuid,a.instanceId,actual.uuid,actual.instanceId)==JkGattIdentity(e.uuid,e.instanceId,expected.uuid,expected.instanceId)
    }
    private fun rejectJk(reason:String){
        if(!JkIdentityRefusal.recognized(reason)){fail("JK 读取状态异常");return}
        jkIdentityRefusal=reason
        val durable=address?.let{BmsDeviceProfile.rejectJk(this,it,reason)}==true
        // A contradictory identity invalidates an uncommitted physical bucket.
        handler.removeCallbacks(flushAdmission);admission.clear()
        closeLink(nextPhase=BmsLinkState.BLOCKED);status("连接拒绝 · "+reason)
        data.update{it.copy(bmsJkRefusal=reason)}
        diag{it.copy(stage="FAILED",failures=it.failures+1,lastFailure=reason,events=(it.events+(reason+(if(durable)" · 已阻止自动重试" else " · 本次阻止自动重试"))).takeLast(40))}
        AutoWake.failure(reason)
    }
    private fun pollJk(g:BluetoothGatt,c:BluetoothGattCharacteristic){
        val driver=bmsDriver as? JkReadDriver?:return
        val t=now()
        driver.rejection?.let{rejectJk(it);return}
        when(JkLinkPolicy.timeout(t,jkSubscribedAt,lastBatteryAt,pending,pendingAt,driver.awaitingInfo,jkRequestAt)){
            JkLinkTimeout.NO_LIVE->{fail("JK 未收到有效实时推送 · 重连中");return}
            JkLinkTimeout.WRITE_CALLBACK->{fail("JK 只读请求写回调超时");return}
            JkLinkTimeout.DEVICE_INFO->{fail("JK 设备信息响应超时 · 未核验型号，拒绝实时解码");return}
            null->Unit
        }
        if(!pending){
            val operation=driver.nextOperation()
            if(operation!=null){
                val req=driver.request(operation)?:run{rejectJk("JK 读取状态异常");return}
                val writeType=if(c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE!=0)
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                jkRequestAt=t;pending=true;pendingAt=t
                diag{it.packet(t,"TX JK FFE1",req).copy(requests=it.requests+1)}
                val ok=runCatching{if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(c,req,writeType)==BluetoothStatusCodes.SUCCESS else {c.writeType=writeType;c.value=req;g.writeCharacteristic(c)}}.getOrDefault(false)
                if(!ok){fail("JK 只读请求被系统拒绝");return}
            }
        }
        // No repeated request for each pushed frame. Stalled streams reconnect
        // through the existing bounded transport recovery policy.
        handler.postDelayed({poll(g)},500)
    }
    private fun receive(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){handler.post{
        val p=data.value.bmsLink
        if(gatt!==g||!p.acceptsNotifications(ready)||!matchesBmsCharacteristic(c,notifyCharacteristic))return@post
        if(!AssetCaptureRuntime.accepts(assetBms,System.currentTimeMillis()))return@post
        linkRx++;diag{if(bmsFamily==BmsFamily.JK)it.copy(notifications=it.notifications+1,linkNotifications=linkRx) else it.packet(now(),"RX "+(if(bmsFamily==BmsFamily.JBD)"JBD FF01" else route?.rx?.toString(16).orEmpty()),value).copy(notifications=it.notifications+1,linkNotifications=linkRx)}
        val messages=bmsDriver.receive(value)
        (bmsDriver as? JkReadDriver)?.rejection?.let{rejectJk(it);return@post}
        for(message in messages){
            if(message is BmsReadFrame.JkInfo){
                val i=message.info
                if(!BmsDeviceProfile.sameJkHardware(BmsDeviceProfile.savedJkIdentity(this,address),i)){rejectJk(JkIdentityRefusal.BINDING_MISMATCH);return@post}
                data.update{it.copy(bmsHardwareVersion=i.hardwareVersion,bmsJkVariant=i.variant.name,bmsModel=i.model,bmsSoftwareVersion=i.softwareVersion,bmsJkIdentityHistorical=false)};continue
            }
            if(message is BmsReadFrame.JbdInfo){data.update{it.copy(bmsHardwareVersion=message.hardwareVersion)};continue}
            if(message is BmsReadFrame.AntHistory){
                val log=message.log
                if(log!=null&&log.index==logIndex&&data.value.logs.running){
                    packKey?.let{BmsArchiveStore.saveLog(this,it,log,System.currentTimeMillis())}
                    data.update{it.copy(logs=it.logs.accept(log))};logIndex=null;logSentAt=0
                }
                continue
            }
            val live=message as? BmsReadFrame.Live?:continue
            val b=live.battery?:run{diag{it.copy(rejected=it.rejected+1)};null}?:continue
            val t=now()
            admission.offer(t,PhysicalFrame(b,live.raw.copyOf(),System.currentTimeMillis(),selectedSpeed(t)?.takeIf{abs(it.at-t)<=1500}))
            handler.removeCallbacks(flushAdmission)
            handler.postDelayed(flushAdmission,1L)
        }
    }}
    private fun commitPhysical(t:Long,frames:List<PhysicalFrame>){
        val first=frames.firstOrNull()?:return
        if(!AssetCaptureRuntime.accepts(assetBms,first.wall))return
        val key=packKey?:return
        if(first.battery.family!=bmsFamily)return
        if(lastBatteryAt==0L){
            val target=address?:return
            val info=(bmsDriver as? JkReadDriver)?.info
            val variant=info?.variant
            if(!BmsDeviceProfile.markVerified(this,target,bmsFamily,variant,info)){fail("保护板协议归属未保存 · 拒绝采集");return}
            if(bmsFamily==BmsFamily.JK)selectedJkVariant=variant
        }
        val modelPack=if(AssetCaptureRuntime.ENABLED)AssetModelKeys.engine(assetBms?.scope)else key
        if(frames.size>1||t<=lastBatteryAt&&lastBatteryAt!=0L){
            // No bucket member was used by the engine/snapshot/history yet. Make the
            // interval unavailable to every accumulator, keep the last display snapshot,
            // and preserve all conflicting evidence as explicitly NON-accounting rows.
            lastPhysicalClockConflict=true;lastPhysicalChargeObservation=null
            // A conflicting physical bucket is unavailable to every live presenter
            // immediately, not just to accounting. Keep the last valid snapshot.
            flushSnapshot()
            data.update{it.copy(battery=null,batteryAt=0,bmsLink=BmsLinkState.SUBSCRIBED,status="BMS 同一时点数据冲突 · 等待复核")}
            resetBatteryLog(BatteryLogRecoveryReason.CLOCK_RESET)
            chargeTrackers[key]?.invalidateInterval()?.let(::saveCharge)
            AdvancedStore.invalidateInterval(this,key)
            tracker.step(null,keepRide=true,trackCharge=false).forEach{saveCaptured(it.record,it.point)}
            lastEnergy=null;RangeLearningStore.step(this,null,first.wall)
            BatteryEngineStore.invalidateInterval(this,modelPack)
            val evidence=frames.flatMapIndexed{index,f->
                val point=BatteryLogPoint.from(first.wall,f.battery,speed=f.speed)
                listOf(point.copy(event=PhysicalSample.CONFLICT_PREFIX+" · 单调 "+t+" ms · 原始时间 "+f.wall+" · #"+(index+1)))+
                    // A real reported BMS flag is still evidence; ambiguous numeric
                    // readings may not resolve a previous protection or fuel gauge.
                    UnifiedBatteryStatus.reported(f.battery).map{point.copy(event="BMS 首次观察 "+it)}
            }
            BmsArchiveStore.saveTelemetry(this,key,evidence,deliverNotices=true)
            frames.firstOrNull{UnifiedBatteryStatus.low(it.battery)}?.let{f->
                val at=first.wall;val lowKey=NoticeProjection.LOW_KEY
                val event=evidence.firstOrNull{it.event.startsWith(PhysicalSample.CONFLICT_PREFIX)&&it.soc==f.battery.soc}?.event
                if(NoticeCenter.state.value.rows.none{it.pack==key&&it.activeKey==lowKey&&it.open})
                    NoticeCenter.record(this,NoticeEntry.of(key,at,NoticeKind.SOC_LOW,"低电量提示","BMS 原始电量 "+f.battery.soc+"% · 冲突采样，保留安全提醒",event=event,activeKey=lowKey))
            }
            diag{it.copy(rejected=it.rejected+frames.size,events=(it.events+"同一采样时点冲突 · 拒绝进入计算").takeLast(40))}
            return
        }
        val b=first.battery;val receivedWall=first.wall
        if(lastBatteryAt==0L){
            AutoWake.stage("BMS 已收到有效实时数据")
            val selected=route
            if(selected!=null){
                preferredRoute=selected.key;profileIndex=0
                prefs.edit().putString("ant_route_"+key+"_"+antChannel.name,selected.key).apply()
                diag{it.copy(events=(it.events+"有效实时帧: "+selected.label).takeLast(40))}
            }
        }
        diag{it.copy(valid=it.valid+1,stage="LIVE")}
        if(lastBatteryAt>0L&&lastPhysicalWall>0L){
            val clockChanged=t<lastBatteryAt||receivedWall<=lastPhysicalWall||
                abs((receivedWall-lastPhysicalWall).toDouble()-(t-lastBatteryAt).toDouble())>2000
            if(clockChanged||t-lastBatteryAt>2500L)
                resetBatteryLog(if(clockChanged)BatteryLogRecoveryReason.CLOCK_RESET else BatteryLogRecoveryReason.SAMPLE_GAP)
        }
        lastPhysicalWall=receivedWall;lastPhysicalSpeed=first.speed;lastPhysicalClockConflict=false
        lastBattery=b;lastBatteryAt=t;retry=0;transportFailures=0;protocolFailures=0
        snapshotFrame=first.frame;snapshotWall=receivedWall
        val boot=BatteryEngineStore.bootIdentity(this)
        captureCounterEnergy(key,b,receivedWall,t,boot,first.speed)
        val engineSample=EngineSample.from(receivedWall,t,b,first.speed?.kmh,rideGate.admitted,chargeTrackers[key]?.active!=null,boot)
        val rated=AssetBatteryPreferences.read(this,key).ratedAh
        if(AssetCaptureRuntime.ENABLED)assetBms?.scope?.takeIf{sc->AssetProjectionCache.current()?.catalog?.batteries?.any{it.id==sc.battery&&it.ratedMah!=null}==true}?.let{BatteryEngineStore.sampleAsset(this,it,engineSample,rated)}
        else BatteryEngineStore.sample(this,key,engineSample,rated)
        val source=if(AssetCaptureRuntime.ENABLED)assetBms?.scope?.storageKey else address?.let(SessionStore::pack)
        val qualified=modelPack?.let{BatteryEngineStore.load(this,it)}?.let{it.verifiedIn&&it.verifiedOut&&it.last==engineSample}==true
        lastPhysicalChargeObservation=source?.let{ChargeCounterObservation(it,boot,qualified)}
        if(snapshotAt==0L||t-snapshotAt>=10000L){flushSnapshot();snapshotAt=t}
        data.update{it.copy(battery=b,batteryAt=t,status="BMS 已连接",bmsFamilyVerified=true,bmsLink=BmsLinkState.DATA_READY)}
    }
    private val listener=LocationListener{l->
        val now=now();val t=l.elapsedRealtimeNanos/1000000
        if(!gpsRunning||!gpsDemand.enabled||t<lastGpsAttempt)return@LocationListener
        if(!AssetCaptureRuntime.accepts(assetGps,System.currentTimeMillis()))return@LocationListener
        val source=if(l.provider==LocationManager.GPS_PROVIDER)SpeedSource.GPS else SpeedSource.FUSED
        val old=if(source==SpeedSource.GPS)gpsReading else fusedReading
        val accurate=l.hasAccuracy()&&l.accuracy<=25f&&now-t in 0..2999
        if(source==SpeedSource.GPS&&t>=routeFixElapsed){
            routeFixElapsed=t
            routeFix=if(accurate&&prefs.getBoolean("record_gps_route",false)&&rideGate.admitted)RouteFix(System.currentTimeMillis()-(now-t),l.latitude,l.longitude)else null
        }
        val raw=l.speed.toDouble()*3.6
        val valid=accurate&&l.hasSpeed()&&raw.isFinite()&&raw in 0.0..216.0&&
            (!l.hasSpeedAccuracy()||l.speedAccuracyMetersPerSecond<=2f)&&
            (source!=SpeedSource.FUSED||l.hasSpeedAccuracy())&&
            (old==null||t>old.at)
        if(old==null||t>old.at){
            val jump=old!=null&&t-old.at in 1..1500&&abs(raw-old.kmh)>35.0
            val reading=if(valid&&!jump)SpeedReading(raw,t,source)else null
            if(source==SpeedSource.GPS)gpsReading=reading else fusedReading=reading
        }
        lastGpsCallback=now
        gpsReference.value=gpsReading?.takeIf{it.fresh(now)}
        val selected=selectedSpeed(now)
        diag{it.copy(gpsAccuracy=l.accuracy.takeIf{l.hasAccuracy()},gpsSpeedAccuracy=l.speedAccuracyMetersPerSecond.takeIf{l.hasSpeedAccuracy()}?.times(3.6f),gpsSampleAt=t)}
        data.update{it.copy(speed=selected?.kmh,gpsAt=selected?.at?:0L,speedSource=selected?.source,gpsStatus=selected?.source?.label?:"定位中")}
    }
    private fun stopGps(){
        AssetCaptureRuntime.close(assetGps);assetGps=null
        gpsRunning=false;gpsReading=null;fusedReading=null;gpsReference.value=null;routeFix=null;routeFixElapsed=0L
        runCatching{loc.removeUpdates(listener)}
        diag{it.copy(gpsSampleAt=0L,gpsAccuracy=null,gpsSpeedAccuracy=null)}
        val selected=selectedSpeed(now())
        data.update{it.copy(speed=selected?.kmh,gpsAt=selected?.at?:0L,speedSource=selected?.source,gpsStatus=gpsDemand.reason)}
    }
    private fun startGps(){
        AssetCaptureRuntime.close(assetGps);assetGps=null
        lastGpsAttempt=now();lastGpsCallback=lastGpsAttempt
        if(gpsRunning)runCatching{loc.removeUpdates(listener)}
        gpsRunning=false;gpsReading=null;fusedReading=null;gpsReference.value=null;routeFix=null;routeFixElapsed=0L
        gpsBlock=null
        val fine=permission(Manifest.permission.ACCESS_FINE_LOCATION)
        val bg=Build.VERSION.SDK_INT<29||permission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        if(!AutoWakePolicy.locationEligible(Build.VERSION.SDK_INT,fine,phoneVisible.value,bg,gpsPromoted)){
            gpsBlock=if(!fine)"未授予精确定位" else "后台定位未授权 · BMS 正常"
            data.update{it.copy(gpsStatus=gpsBlock!!)};return
        }
        if(Build.VERSION.SDK_INT>=29&&!gpsPromoted){
            val n=monitorNotification?:return
            try{
                startForeground(1,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                gpsPromoted=true;AutoWake.gpsPromoted(true)
            }catch(ex:Exception){
                gpsBlock="GPS 启动受限 · BMS 继续工作";data.update{it.copy(gpsStatus=gpsBlock!!)};return
            }
        }
        if(AssetCaptureRuntime.ENABLED){
            assetGps=runCatching{AssetCaptureRuntime.open(this,CaptureSource.GPS,null,System.currentTimeMillis())}.getOrNull()
            if(assetGps==null){gpsBlock="GPS 资产归属未确认";return}
        }
        val providers=runCatching{loc.allProviders}.getOrDefault(emptyList())
        for(provider in listOf(LocationManager.GPS_PROVIDER,"fused").filter{it in providers}){
            runCatching{loc.requestLocationUpdates(provider,1000L,0f,listener,Looper.getMainLooper());gpsRunning=true}
        }
        val selected=selectedSpeed(now())
        data.update{it.copy(gpsStatus=if(gpsRunning)"GPS 定位中" else "GPS 不可用",speed=selected?.kmh,gpsAt=selected?.at?:0L,speedSource=selected?.source)}
    }
    override fun onConfigurationChanged(newConfig:android.content.res.Configuration){super.onConfigurationChanged(newConfig);if(data.value.overlay)overlay.clamp()}
    override fun onDestroy(){SmartPresence.monitorEnded(this,presenceDiagnosticGeneration,"SERVICE_DESTROYED");cancelPresenceWindow();DashboardWeb.stop();if(data.value.overlay)overlay.hide();foreground=false;manualRide.value=false;manageVehicle(now(),false);verifiedVehicleSpeed.value=null;stopScan();closeLink(nextPhase=if(jkIdentityRefusal!=null)BmsLinkState.BLOCKED else if(sleepingStop)BmsLinkState.SLEEPING else BmsLinkState.IDLE);address=null;hasConnectionTarget.value=false;handler.removeCallbacksAndMessages(null);stopGps();gpsPolicy.reset();gpsPromoted=false;monitorNotification=null;AutoWake.gpsPromoted(false);data.update{it.copy(active=false,status=jkIdentityRefusal?.let{"连接拒绝 · "+it}?:if(sleepingStop)"离车休眠" else "已停止",speed=null,gpsAt=0,gpsStatus=if(sleepingStop)"离车休眠" else "已停止",recording=false,speedSource=null,diagnostics=it.diagnostics.copy(capture=false))};super.onDestroy()}
}









