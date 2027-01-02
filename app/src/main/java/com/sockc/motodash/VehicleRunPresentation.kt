package com.sockc.motodash

import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.delay

/** Phone display only; never starts a scan, a session or a control command. */
internal enum class VehicleRunState(val title:String){
    OFF("已关机"),ON("已开机"),RIDING("骑行中"),CHARGING("充电中"),
    HISTORICAL_OFF("历史关机"),HISTORICAL_ON("历史开机"),UNKNOWN("状态待确认"),CONTROL_PENDING("结果待核对")
}
internal data class VehicleRunDisplay(val state:VehicleRunState,val reason:String,val source:String,val at:Long?,val confidence:String,val blocksControl:Boolean,val motionConfirmed:Boolean=false,val pendingHazard:Boolean=false){
    val actualPower:Boolean? get()=when(state){VehicleRunState.ON->true;VehicleRunState.OFF->false;else->null}
    val historical get()=state in setOf(VehicleRunState.HISTORICAL_ON,VehicleRunState.HISTORICAL_OFF)
    fun detail()=state.title+" · "+source+" · "+confidence+" · "+reason+(at?.let{" · "+cloudClock(it)}?:"")
}
internal data class VehicleRunEvidence(
    val now:Long,val wall:Long,val raw:Double?=null,val rawAt:Long?=null,val gps:Double?=null,val gpsAt:Long?=null,
    val ride:Boolean=false,val charge:Boolean=false,val current:Double?=null,val currentAt:Long?=null,
    val cloud:NiuCloudRead?=null,val cached:Boolean=true,val scoped:Boolean=false,val pending:Boolean=false,
    val cloudChargeVisual:Boolean=false,val cloudChargeAt:Long?=null,val rideMotion:Boolean=false,val cloudChargeQueriedAt:Long?=null
)
internal object VehicleRunPolicy{
    fun decide(e:VehicleRunEvidence):VehicleRunDisplay{
        fun fresh(at:Long?,ttl:Long)=at!=null&&at>0L&&e.now-at in 0L..ttl
        fun speed(v:Double?,at:Long?)=v?.takeIf{it.isFinite()&&it in 0.0..216.0&&fresh(at,2999)}
        fun localAt(at:Long?)=at?.takeIf{it>0&&it<=e.now}?.let{e.wall-(e.now-it)}
        val r=e.cloud?.takeIf{e.scoped}
        val at=r?.validVehicleReportAt(e.wall)
        val recentCloud=r?.online==true&&at?.let{e.wall-it<=30_000L}==true
        val cloudFresh=recentCloud&&!e.cached&&r?.vehicleEvidenceUncertain!=true
        // A recent charging indication remains a reason to refuse control
        // when the read is uncertain, not evidence of live charging.
        val uncertainCharge=r?.charging==true&&((recentCloud&&!cloudFresh)||at==null)
        val raw=speed(e.raw,e.rawAt);val gps=speed(e.gps,e.gpsAt)
        val nativeMoving=raw?.let{it>=2}==true||e.rideMotion
        val gpsMoving=gps?.let{it>=3}==true
        val powerAid=e.current?.let{it.isFinite()&&it<0&&fresh(e.currentAt,2999)}==true
        val recentMotion=e.raw?.let{it>=2&&fresh(e.rawAt,30_000)}==true
        val charging=e.charge||(cloudFresh&&r?.charging==true)||(e.cloudChargeVisual&&e.cloudChargeQueriedAt!=null&&!cloudTimestampStale(e.cloudChargeAt,HomeCloudChargePolicy.FRESH_MS,false,e.wall,e.cloudChargeQueriedAt))
        fun out(state:VehicleRunState,reason:String,source:String,stamp:Long?,confidence:String,blocked:Boolean)=VehicleRunDisplay(state,reason,source,stamp,confidence,blocked)
        if(e.pending)return out(VehicleRunState.CONTROL_PENDING,"未决操作不可重发","执行记录",null,"待核对",true).copy(pendingHazard=charging||uncertainCharge||nativeMoving||e.ride||gpsMoving||recentMotion||powerAid)
        if((charging&&(nativeMoving||e.ride||gpsMoving))||(nativeMoving&&cloudFresh&&r?.acc==false))
            return out(VehicleRunState.UNKNOWN,"运动/充电或电源证据冲突","本地与云端",localAt(e.rawAt)?:at,"冲突",true)
        if(nativeMoving||e.ride)return out(VehicleRunState.RIDING,if(nativeMoving)"可信移动证据" else "活动骑行会话",if(nativeMoving)"本地速度" else "本地会话",localAt(e.rawAt),"已确认",true).copy(motionConfirmed=nativeMoving)
        if(charging)return out(VehicleRunState.CHARGING,if(e.charge)"活动充电会话" else "云端上报充电",if(e.charge)"本地会话" else "云端",if(e.charge)localAt(e.currentAt) else at?:e.cloudChargeAt,if(e.charge)"已确认" else "云端上报",true)
        if(uncertainCharge)return out(VehicleRunState.UNKNOWN,"近期充电上报尚未核验","云端历史",at,"待确认",true)
        if(gpsMoving||raw?.let{it>0}==true||recentMotion||powerAid)
            return out(VehicleRunState.UNKNOWN,"移动或充电辅助证据尚未解除","本地辅助",localAt(e.rawAt?:e.gpsAt?:e.currentAt),"待确认",true)
        if(cloudFresh&&r?.acc!=null)return out(if(r.acc)VehicleRunState.ON else VehicleRunState.OFF,
            "电源上报；车锁 "+(when(r.locked){true->"锁定";false->"未锁定";null->"未知"}),"云端",at,"新鲜上报",false)
        if(at!=null&&r?.acc!=null)return out(if(r.acc)VehicleRunState.HISTORICAL_ON else VehicleRunState.HISTORICAL_OFF,
            "上报过期、离线或历史缓存","云端历史",at,"历史",false)
        return out(VehicleRunState.UNKNOWN,"缺少有效电源证据","未知",null,"未知",false)
    }
}
@Composable internal fun rememberVehicleRunDisplay(binding:NiuCloudBinding?,read:NiuCloudRead?,cached:Boolean,receipt:NiuControlReceipt?,d:Dashboard,evidence:SmartHomeEvidence?=null,cloudCharge:HomeCloudCharge?=null,cloudChargeAllowed:Boolean=false):VehicleRunDisplay{
    val native by MonitorService.verifiedVehicleSpeed.collectAsState()
    val gps by MonitorService.gpsReference.collectAsState()
    val wallRevision=rememberWallClockRevision()
    var clock by remember(binding?.generation,read,native,gps,d.batteryAt,cloudCharge,wallRevision){mutableLongStateOf(0L)}
    // Local, bounded expiry only: no network work or always-on poll.
    LaunchedEffect(binding?.generation,read,native,gps,d.batteryAt,cloudCharge,wallRevision){
        val elapsed=SystemClock.elapsedRealtime();val wall=System.currentTimeMillis()
        val deadlines=listOfNotNull(native?.at?.plus(3000),native?.at?.plus(30001),gps?.at?.plus(3000),
            d.batteryAt.takeIf{it>0}?.plus(3000),read?.reportAt?.let{elapsed+(it+30001-wall)},cloudCharge?.vehicleReportedAt?.let{elapsed+(it+HomeCloudChargePolicy.FRESH_MS+1-wall)})
            .filter{it>elapsed}.distinct().sorted()
        for(deadline in deadlines){delay((deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0L));clock=deadline}
    }
    val now=SystemClock.elapsedRealtime().coerceAtLeast(clock)
    val scoped=binding!=null&&read?.cloudVehicle==binding.cloudVehicle
    val pack=d.pack
    val ride=d.active&&pack!=null&&(d.recording||d.tripLive?.let{it.pack==pack&&it.kind==SessionKind.RIDE}==true)
    val charge=d.active&&pack!=null&&d.session?.let{it.pack==pack&&it.kind==SessionKind.CHARGE&&it.qualified&&it.evidence?.chargeProof?.open==true}==true
    val newer=read?.takeIf{receipt==null||(it.reportAt?:0L)>=receipt.at}
    return VehicleRunPolicy.decide(VehicleRunEvidence(now,System.currentTimeMillis(),native?.kmh,native?.at,gps?.kmh,gps?.at,
        ride||evidence?.rideActive==true,charge||evidence?.chargeActive==true,d.battery?.current?.takeIf{d.active},d.batteryAt,newer,cached,scoped,receipt?.unresolved==true,
        cloudChargeAllowed,cloudCharge?.vehicleReportedAt,evidence?.rideActive==true&&evidence.motion==SmartHomeMotion.MOVING,cloudCharge?.queriedAt))
}

@Composable internal fun rememberHomeRunDisplay(data:HomeData,evidence:SmartHomeEvidence?):VehicleRunDisplay{
    val b=rememberNiuCloudBinding(data.cloudScope)
    val states by NiuCloudRuntime.states.collectAsState()
    val current=b?.let{states[it.generation]}
    val receipt=b?.let{rememberControlLocal(it)}?.receipt
    val target by MonitorService.hasConnectionTarget.collectAsState()
    val localConflict=data.d.aaConnected||data.d.recording||evidence?.rideActive==true||evidence?.chargeActive==true||
        evidence?.chargeAwaitingObservation==true||evidence?.chargePaused==true||evidence?.motion in setOf(SmartHomeMotion.MOVING,SmartHomeMotion.POSSIBLE_MOVING)
    val wall=currentPhoneWallTime()
    val cloudChargeAllowed=current?.authPaused!=true&&HomeCloudChargePolicy.eligible(data.cloudCharge,data.cloudScope,wall,
        NiuCloudPolicy.blocks(data.d,data.battery!=null,target)||evidence?.bmsLive==true||evidence?.bmsConnected==true,localConflict)
    return rememberVehicleRunDisplay(b,current?.read,current?.vehicleEvidenceUncertain!=false,receipt,data.d,evidence,data.cloudCharge,cloudChargeAllowed)
}
