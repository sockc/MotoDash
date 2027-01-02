package com.sockc.motodash

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

private tailrec fun Context.vehicleDashboardActivity():Activity?=when(this){
    is Activity->this
    is ContextWrapper->if(baseContext===this)null else baseContext.vehicleDashboardActivity()
    else->null
}
@Composable private fun rememberVehicleForeground(activity:Activity?):Boolean{
    val lifecycle=(activity as? LifecycleOwner)?.lifecycle
    var resumed by remember(lifecycle){mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true)}
    DisposableEffect(lifecycle){
        val observer=LifecycleEventObserver{_,_->resumed=lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true}
        lifecycle?.addObserver(observer)
        onDispose{lifecycle?.removeObserver(observer)}
    }
    return resumed
}
@Composable internal fun VehicleFullscreenDialog(data:HomeData,evidence:SmartHomeEvidence,scene:SmartHomeScene,onExit:()->Unit){
    val activity=LocalContext.current.vehicleDashboardActivity()
    val priorOrientation=rememberSaveable{activity?.requestedOrientation?:ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED}
    fun exit(){
        onExit()
        activity?.requestedOrientation=priorOrientation
    }
    DisposableEffect(activity){
        activity?.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose{
            if(activity?.isChangingConfigurations==false)activity.requestedOrientation=priorOrientation
        }
    }
    val foreground=rememberVehicleForeground(activity)
    Dialog(onDismissRequest=::exit,properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnClickOutside=false,decorFitsSystemWindows=false)){
        val view=LocalView.current
        val window=(view.parent as? DialogWindowProvider)?.window
        DisposableEffect(window){
            val controller=window?.let{WindowCompat.getInsetsController(it,it.decorView)}
            window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT)
            controller?.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose{window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
        }
        VehicleFullscreenContent(data,evidence,scene,foreground,::exit)
    }
}

private fun number(v:Double?,digits:Int,unit:String="")=
    if(v==null||!v.isFinite())"—" else homeNum(v,digits)+if(unit.isEmpty())"" else " "+unit
private data class FullscreenMetric(val label:String,val value:String,val unit:String="",val historical:Boolean=false,val tag:String?=null)
internal data class VehicleFullscreenPresentation(
    val mode:FullscreenArtMode,val status:String,val motionSpeed:Double,val chargeLayout:Boolean,val liveFlow:Boolean,
    val record:SessionRecord?,val eta:ChargeEta?,val speed:Double?,val speedLabel:String,val regen:Boolean,val temporaryStop:Boolean=false
)
/** The UI uses the already-admitted session, current observation and run presentation.
 * It never admits/ends a session and does not treat history, ACC or an unknown speed as moving. */
internal fun vehicleFullscreenPresentation(data:HomeData,e:SmartHomeEvidence,scene:SmartHomeScene,run:VehicleRunDisplay,wall:Long):VehicleFullscreenPresentation{
    val b=data.battery.takeIf{e.bmsLive}
    val flow=b!=null&&b.current<-.1&&b.power< -10
    val conflict=e.rideActive&&(e.chargeActive||e.chargeAwaitingObservation)||
        ((e.chargeActive||e.chargeAwaitingObservation)&&e.motion in setOf(SmartHomeMotion.MOVING,SmartHomeMotion.POSSIBLE_MOVING))||
        run.confidence=="冲突"
    val active=SmartHomeEvidence.chargeRecord(data)
    val latest=if(active==null&&!e.rideActive&&!conflict&&e.motion==SmartHomeMotion.STATIONARY&&b?.soc==100&&!flow)
        data.rows.asSequence().filter{it.pack==data.pack&&it.qualified}.maxWithOrNull(compareBy<SessionRecord>{it.end}.thenBy{it.start})
        else null
    // Same recent completed-session evidence as the AA renderer, only when BMS
    // confirms 100%, no flow, and there is no admitted ride or newer active session.
    val completed=latest?.takeIf{active==null&&!e.rideActive&&!conflict&&e.motion==SmartHomeMotion.STATIONARY&&b!=null&&
        b.soc==100&&!flow&&it.kind==SessionKind.CHARGE&&it.endSoc>=100&&it.evidence?.chargeProof?.phase==ChargePhase.COMPLETE&&wall-it.end in 0..60_000L}
    val cloudCharge=run.state==VehicleRunState.CHARGING&&run.source=="云端"&&!e.bmsLive&&!e.bmsConnected&&
        !e.rideActive&&!e.chargeActive&&!e.chargeAwaitingObservation&&!conflict
    val chargeScene=SurfaceAnimationPolicy.chargeScene(active?.evidence?.chargeProof?.phase,e.bmsLive,flow,e.motion,e.rideActive,true)
    val confirmedCharge=run.state==VehicleRunState.CHARGING&&chargeScene==SurfaceAnimationScene.CHARGING&&!conflict
    val chargePending=!conflict&&(e.chargeActive||e.chargeAwaitingObservation)&&!confirmedCharge
    val paused=chargePending&&chargeScene==SurfaceAnimationScene.PAUSED
    val mode=when{
        conflict->FullscreenArtMode.UNKNOWN
        confirmedCharge||cloudCharge->FullscreenArtMode.CHARGING
        completed!=null->FullscreenArtMode.FULL
        chargePending->FullscreenArtMode.PAUSED
        run.state==VehicleRunState.RIDING->FullscreenArtMode.RIDE
        run.state==VehicleRunState.ON->FullscreenArtMode.STANDBY
        run.state in setOf(VehicleRunState.OFF,VehicleRunState.HISTORICAL_OFF,VehicleRunState.HISTORICAL_ON)||scene==SmartHomeScene.OFFLINE->FullscreenArtMode.OFFLINE
        else->FullscreenArtMode.UNKNOWN
    }
    val measured=data.speed?.takeIf{it.isFinite()&&it in 0.0..216.0&&e.speedFresh&&!data.speedEstimated}
    val estimated=data.speed?.takeIf{it.isFinite()&&it in 0.0..216.0&&data.speedEstimated}
    val motionSpeed=FullscreenKinematics.liveSpeed(measured,data.speedEstimated,e.speedFresh,run.motionConfirmed,mode)
    // A stale or estimated zero is not a stop, and an unobserved negative
    // current is not regenerative braking. Both are visual states only.
    val temporaryStop=mode==FullscreenArtMode.RIDE&&e.motion==SmartHomeMotion.STATIONARY&&measured==0.0
    val regen=mode==FullscreenArtMode.RIDE&&motionSpeed>0.0&&e.motion==SmartHomeMotion.MOVING&&b?.current?.let{it<-.1}==true
    val status=when{
        conflict->"状态待确认"
        completed!=null->"已充满"
        paused->"充电暂停"
        chargePending->"充电状态待确认"
        cloudCharge->"云端充电"
        mode==FullscreenArtMode.STANDBY->"待骑行"
        temporaryStop->"临时停车"
        regen->"动能回收"
        mode==FullscreenArtMode.RIDE&&measured==null->"骑行中 · 车速待确认"
        scene==SmartHomeScene.OFFLINE&&run.state==VehicleRunState.UNKNOWN->"离线待机"
        else->run.state.title
    }
    val eta=if(confirmedCharge)ChargeEtaProjection.project(data.d,data.pack,e.motion,e.now,wall)else null
    return VehicleFullscreenPresentation(mode,status,motionSpeed,confirmedCharge||cloudCharge||chargePending||completed!=null,
        confirmedCharge,if(completed!=null)completed else active.takeIf{!conflict&&(confirmedCharge||chargePending)},eta,
        measured?:estimated,if(estimated!=null)"预估时速" else if(measured!=null)data.d.speedSource?.label?:"时速" else "时速",
        regen,temporaryStop)
}

@Composable internal fun VehicleFullscreenContent(data:HomeData,evidence:SmartHomeEvidence,scene:SmartHomeScene,foreground:Boolean,onExit:()->Unit){
    val appearance=rememberHomeAppearance(data.vehicleId)
    val run=rememberHomeRunDisplay(data,evidence)
    val target by MonitorService.hasConnectionTarget.collectAsState()
    val projection by AutoWake.diagnostics.collectAsState()
    val now=currentPhoneWallTime()
    val live=data.battery.takeIf{evidence.bmsLive}
    val soc=HomeHudSocPolicy.select(live?.soc,NiuCloudPolicy.blocks(data.d,live!=null,target),
        data.vehicleId,data.batteryId,data.cloudSoc,data.snapshot?.battery?.soc,data.snapshot?.capturedAt,now,data.cloudLegacyWitness)
    VehicleFullscreenDashboard(data,evidence,vehicleFullscreenPresentation(data,evidence,scene,run,now),
        appearance,soc,foreground,data.d.aaConnected||projection.carConnected,now,onExit)
}

/** Fullscreen riding geometry in logical pixels (dp at the call site). The stock
 * silhouette envelope is measured from the original 1290x1219 asset, alpha > 8.
 * It is deliberately conservative within each 100 px band. Custom art never
 * borrows stock wheel coordinates or the stock transparent margin. */
internal data class RideHudRect(val x:Float,val y:Float,val width:Float,val height:Float){
    val right get()=x+width
    val bottom get()=y+height
}
internal data class RideHudGeometry(
    val art:RideHudRect,val visibleArt:RideHudRect,val title:RideHudRect,val status:RideHudRect,
    val left:List<RideHudRect>,val right:List<RideHudRect>
){
    companion object {
        private const val ASPECT=1290f/1219f
        private val silhouette=listOf(
            748 to 839,285 to 847,309 to 773,312 to 814,261 to 603,
            213 to 1156,185 to 1183,171 to 1221,103 to 1239,78 to 1225,
            78 to 1176,100 to 1130,1290 to 0
        )
        fun solve(width:Float,height:Float,fontScale:Float,stock:Boolean):RideHudGeometry{
            val w=width.coerceAtLeast(2f)
            val h=height.coerceAtLeast(1f)
            val fs=fontScale.coerceIn(1f,2f)
            val gap=(h*.02f).coerceIn(3f,8f)
            // Height-first stock art. On a narrow screen reserve space for readable
            // peripheral data rather than stretching/cutting the vehicle.
            val minimumSide=minOf(w*.26f, (66f+12f*(fs-1f)).coerceAtLeast(h*.24f))
            val widthCap=((w-2*(minimumSide+gap)).coerceAtLeast(1f))/(if(stock).94f else 1f)
            val aw=minOf(h*.96f*ASPECT,widthCap)
            val ah=aw/ASPECT
            val art=RideHudRect((w-aw)/2f,(h-ah)/2f,aw,ah)
            val visible=if(stock)RideHudRect(art.x+78f/1290f*aw,art.y+86f/1219f*ah,1162f/1290f*aw,1111f/1219f*ah)else art
            // Band envelope only intersects the vertical span occupied by a data slot.
            // A few dp of separation also absorb image filter/rotation edge sampling.
            fun limits(y:Float,bottom:Float):Pair<Float,Float>{
                if(bottom<=art.y||y>=art.bottom)return w*.5f to w*.5f
                if(!stock)return art.x to art.right
                val lo=((y-art.y)/ah*1219f/100f).toInt().coerceIn(0,silhouette.lastIndex)
                val hi=((bottom-art.y)/ah*1219f/100f).toInt().coerceIn(lo,silhouette.lastIndex)
                val bands=silhouette.subList(lo,hi+1).filter{it.first<=it.second}
                if(bands.isEmpty())return w*.5f to w*.5f
                val left=art.x+aw*(bands.minOf{it.first}/1290f)
                val right=art.x+aw*((bands.maxOf{it.second}+1)/1290f)
                return minOf(w*.5f,left) to maxOf(w*.5f,right)
            }
            fun leftSlot(y:Float,bottom:Float,wanted:Float):RideHudRect{
                val edge=(limits(y,bottom).first-gap).coerceIn(1f,w*.5f)
                val mw=minOf(wanted,edge).coerceAtLeast(1f)
                return RideHudRect(edge-mw,y,mw,(bottom-y).coerceAtLeast(1f))
            }
            fun rightSlot(y:Float,bottom:Float,wanted:Float):RideHudRect{
                val edge=(limits(y,bottom).second+gap).coerceIn(w*.5f,w-1f)
                return RideHudRect(edge,y,minOf(wanted,w-edge).coerceAtLeast(1f),(bottom-y).coerceAtLeast(1f))
            }
            val headerH=minOf(36f,h*.125f)
            val floor=h-3f
            val content= (floor-headerH).coerceAtLeast(1f)
            fun from(a:Float)=headerH+content*a
            val space=minOf(4f,h*.012f)
            val metricW=(h*.36f*minOf(fs,1.2f)).coerceIn(88f,150f)
            val speed=leftSlot(from(.00f),from(.27f)-space,(h*.52f).coerceIn(112f,208f))
            val power=leftSlot(from(.27f),from(.45f)-space,metricW)
            val voltage=leftSlot(from(.45f),from(.63f)-space,metricW)
            val current=leftSlot(from(.63f),from(.81f)-space,metricW)
            val mileage=leftSlot(from(.81f),floor,metricW)
            // Upper SOC follows the narrow mirror/handlebar silhouette. The lower
            // readings share the same aligned column, outside the widest body band.
            val ring=rightSlot(from(.00f),from(.40f)-space,(h*.39f).coerceIn(84f,146f))
            val lowerStart=from(.40f)
            val lower=rightSlot(lowerStart,floor,metricW)
            fun lowerMetric(a:Float,b:Float)=RideHudRect(lower.x,from(a),lower.width,from(b)-from(a)-space)
            val range=lowerMetric(.40f,.55f)
            val remaining=lowerMetric(.55f,.70f)
            val temperature=lowerMetric(.70f,.85f)
            val delta=lowerMetric(.85f,1f)
            val t=leftSlot(0f,headerH,w*.48f)
            val st=rightSlot(0f,headerH,w*.49f)
            // The header remains compact but metadata is not placed across the FX mirror.
            return RideHudGeometry(art,visible,RideHudRect(0f,0f,t.right,headerH),RideHudRect(st.x,0f,w-st.x,headerH),
                listOf(speed,power,voltage,current,mileage),listOf(ring,range,remaining,temperature,delta))
        }
    }
}
private fun Modifier.rideHudSlot(r:RideHudRect)=offset(r.x.dp,r.y.dp).size(r.width.dp,r.height.dp)

@Composable private fun VehicleRideHud(
    data:HomeData,p:VehicleFullscreenPresentation,appearance:HomeAppearanceState,soc:HomeHudSoc,
    foreground:Boolean,aa:Boolean,stale:Boolean,light:Boolean,ink:Color,muted:Color,mint:Color,socColor:Color,
    primary:FullscreenMetric,left:List<FullscreenMetric>,right:List<FullscreenMetric>,periphery:List<FullscreenMetric>,
    onExit:()->Unit
){
    val options=appearance.config.fullscreen
    BoxWithConstraints(Modifier.fillMaxSize().testTag("vehicle-fullscreen-ride-layout")){
        val fs=LocalDensity.current.fontScale.coerceAtLeast(1f)
        val g=remember(maxWidth,maxHeight,fs,appearance.custom){RideHudGeometry.solve(maxWidth.value,maxHeight.value,fs,!appearance.custom)}
        VehicleFullscreenArt(data.vehicleId,appearance,g.art.width.dp,p.motionSpeed,p.mode,foreground,options,
            regen=p.regen,modifier=Modifier.matchParentSize().testTag("vehicle-fullscreen-art"),light=light,
            socPercent=soc.percent?.takeIf{!stale&&(soc.source==HomeHudSocSource.BMS||soc.source==HomeHudSocSource.CLOUD)},
            temporaryStop=p.temporaryStop)
        // Geometry tags are measurement-only, never visible overlays or click targets.
        Box(Modifier.rideHudSlot(g.visibleArt).testTag("vehicle-fullscreen-visible-vehicle"))
        Box(Modifier.rideHudSlot(g.title),contentAlignment=Alignment.CenterStart){
            Text(data.vehicleTitle,color=ink,fontSize=(14f*minOf(1f,1.2f/fs)).sp,fontWeight=FontWeight.SemiBold,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Row(Modifier.rideHudSlot(g.status),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.End){
            val headerScale=minOf(1f,1.2f/fs, (g.status.width/146f).coerceAtLeast(.72f))
            Text(p.status,color=if(p.mode==FullscreenArtMode.RIDE||p.mode==FullscreenArtMode.STANDBY)mint else muted,
                fontSize=(12*headerScale).sp,maxLines=1,overflow=TextOverflow.Ellipsis,
                modifier=Modifier.weight(1f).testTag("vehicle-fullscreen-state"))
            if(aa)Text(if(g.status.width>=230f)" · 车机已连接" else " · AA",color=muted,fontSize=(10*headerScale).sp,maxLines=1,
                modifier=Modifier.testTag("vehicle-fullscreen-aa").semantics{contentDescription="车机已连接"})
            TextButton(onClick=onExit,modifier=Modifier.testTag("vehicle-fullscreen-exit"),
                contentPadding=PaddingValues(horizontal=6.dp,vertical=1.dp)){Text("退出",color=ink,fontSize=(13*headerScale).sp,maxLines=1)}
        }
        val leftAll=listOf(primary)+left+periphery.first()
        val rightAll=right+periphery.last()
        fun scaleFor(slot:RideHudRect,size:Int,isPrimary:Boolean):Float{
            // Unit and label stay in the same reserved slot. Large-font and
            // short-height adjustments are driven by its real available space.
            val f=if(isPrimary)(slot.width/130f).coerceAtMost(1f)else(slot.width/98f).coerceAtMost(1f)
            val vertical=(slot.height/(size*1.06f+14f)).coerceAtMost(1f)
            return minOf(1f, f/fs, vertical/fs).coerceAtLeast(.32f)
        }
        leftAll.forEachIndexed{index,field->
            val slot=g.left[index]
            val size=if(index==0)66 else if(index==4)22 else 27
            Box(Modifier.rideHudSlot(slot).testTag("vehicle-fullscreen-left-slot-$index"),contentAlignment=Alignment.CenterEnd){
                FullVehicleValue(field,ink,muted,ink,size,scaleFor(slot,size,index==0),end=true)
            }
        }
        val ringSlot=g.right.first()
        val ringDiameter=minOf(ringSlot.width,ringSlot.height,126f).coerceAtLeast(1f).dp
        Box(Modifier.rideHudSlot(ringSlot).testTag("vehicle-fullscreen-right-slot-0"),contentAlignment=Alignment.CenterStart){
            FullscreenSocRing(soc,socColor,ringDiameter,minOf(1f,1.1f/fs),stale)
        }
        rightAll.forEachIndexed{index,field->
            val slot=g.right[index+1]
            val size=if(index==3)22 else 27
            Box(Modifier.rideHudSlot(slot).testTag("vehicle-fullscreen-right-slot-${index+1}"),contentAlignment=Alignment.CenterStart){
                FullVehicleValue(field,ink,muted,ink,size,scaleFor(slot,size,false))
            }
        }
    }
}

@Composable internal fun VehicleFullscreenDashboard(
    data:HomeData,evidence:SmartHomeEvidence,presentation:VehicleFullscreenPresentation,appearance:HomeAppearanceState,
    soc:HomeHudSoc,foreground:Boolean,aa:Boolean,wall:Long,onExit:()->Unit
){
    val options=appearance.config.fullscreen
    val light=when(options.theme){
        FullscreenDisplayTheme.DARK->false
        FullscreenDisplayTheme.LIGHT->true
        FullscreenDisplayTheme.FOLLOW->MaterialTheme.colorScheme.background.red>.5f
    }
    val ink=if(light)Color(0xff182535)else Color(0xffe6eff8)
    val muted=if(light)Color(0xff596f80)else Color(0xff98adbd)
    val mint=if(light)Color(0xff087d5e)else Color(0xff40dbb0)
    val blue=if(light)Color(0xff176da5)else Color(0xff53b6ef)
    val amber=if(light)Color(0xff915311)else Color(0xffffc580)
    val stale=rememberHudSocStale(soc)
    val socColor=when{stale->muted;soc.source==HomeHudSocSource.BMS->mint;soc.source==HomeHudSocSource.CLOUD->blue;else->muted}
    val b=data.battery.takeIf{evidence.bmsLive}
    val p=presentation
    val record=p.record
    val charge=p.chargeLayout
    val measuredRecord=record?.seconds?.let{it.isFinite()&&it>0}==true
    val chargePower=b?.power?.takeIf{p.liveFlow&&it<0}?.let{-it/1000.0}
    val chargeCurrent=b?.current?.takeIf{p.liveFlow&&it<0}?.let{-it}
    val primary=if(charge)FullscreenMetric("充电功率",number(chargePower,2),"kW",tag="vehicle-fullscreen-charge")
        else FullscreenMetric(p.speedLabel,number(p.speed,0),"km/h",tag="vehicle-fullscreen-speed")
    val left=if(charge)listOf(
        FullscreenMetric("充电电流",number(chargeCurrent,1),"A"),
        FullscreenMetric("总电压",number(b?.voltage,1),"V"),
        FullscreenMetric("实测充入",number(record?.chargeAh?.takeIf{measuredRecord},2),"Ah",b==null))
    else listOf(
        FullscreenMetric("功率",number(b?.power?.div(1000.0),2),"kW"),
        FullscreenMetric("总电压",number(b?.voltage,1),"V"),
        FullscreenMetric("电流",number(b?.current,1),"A"))
    val right=if(charge)listOf(
        FullscreenMetric("剩余容量",number((b?:data.snapshot?.battery)?.remaining,1),"Ah",b==null),
        FullscreenMetric("实测充入电能",number(record?.chargeWh?.takeIf{measuredRecord}?.div(1000),3),"kWh",b==null),
        FullscreenMetric("电池温度",number(b?.maxTemperature?.toDouble(),0),"°C"))
    else listOf(
        FullscreenMetric("估算续航",number(data.range.takeIf{b!=null||data.snapshot!=null},0),"km",b==null),
        FullscreenMetric("剩余容量",number((b?:data.snapshot?.battery)?.remaining,1),"Ah",b==null),
        FullscreenMetric("电池温度",number(b?.maxTemperature?.toDouble(),0),"°C"))
    val bottom=if(charge)listOf(
        FullscreenMetric("开始充电",SurfaceAnimationText.time(record?.start?.takeIf{it in 1L..wall},wall),historical=b==null),
        FullscreenMetric("有效充电",SurfaceAnimationFrame.duration(record?.seconds?.takeIf{measuredRecord}?.div(60)?.toInt()),historical=b==null),
        FullscreenMetric("预计剩余",p.eta?.let{SurfaceAnimationFrame.duration(it.minutes)}?:"—",tag="vehicle-fullscreen-eta"),
        FullscreenMetric("预计充满",SurfaceAnimationText.time(p.eta?.finishWall,wall)))
    else listOf(FullscreenMetric("本次里程",number(data.trip?.takeIf{it.pack==data.pack}?.km,2),"km",tag="vehicle-fullscreen-trip"),
        FullscreenMetric("电芯压差",number(b?.takeIf{it.cells.isNotEmpty()}?.delta?.toDouble(),0),"mV",tag="vehicle-fullscreen-delta"))
    val hasAlert=b!=null&&(b.hasProtection||data.d.reminders.isNotEmpty())
    Surface(color=if(light)Color(0xffecf2f6)else Color(0xff0b1119),modifier=Modifier.fillMaxSize().testTag("vehicle-fullscreen")){
        if(!charge){
            Column(Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.waterfall))
                .padding(horizontal=10.dp,vertical=2.dp)){
                if(hasAlert)Text("电池告警 · 请安全停车后核对",color=amber,fontSize=10.sp,maxLines=1,
                    modifier=Modifier.padding(horizontal=2.dp,vertical=2.dp))
                Box(Modifier.fillMaxWidth().weight(1f)){
                    VehicleRideHud(data,p,appearance,soc,foreground,aa,stale,light,ink,muted,mint,socColor,
                        primary,left,right,bottom,onExit)
                }
            }
        }else{
        // Existing charging fields and time strip remain independent of the riding layout.
        Column(Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.waterfall))
            .padding(horizontal=12.dp,vertical=3.dp)){
            val headerTone=if(p.mode==FullscreenArtMode.CHARGING||p.mode==FullscreenArtMode.RIDE||p.mode==FullscreenArtMode.STANDBY)mint else muted
            Row(Modifier.fillMaxWidth().height(36.dp),verticalAlignment=Alignment.CenterVertically){
                Text(data.vehicleTitle,fontWeight=FontWeight.SemiBold,color=ink,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                Text(p.status,color=headerTone,fontSize=12.sp,maxLines=1,modifier=Modifier.testTag("vehicle-fullscreen-state"))
                if(aa)Text(" · 车机已连接",color=muted,fontSize=10.sp,maxLines=1,modifier=Modifier.testTag("vehicle-fullscreen-aa"))
                TextButton(onClick=onExit,modifier=Modifier.testTag("vehicle-fullscreen-exit"),contentPadding=PaddingValues(horizontal=10.dp,vertical=2.dp)){Text("退出",color=ink,maxLines=1)}
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center){
                val fs=LocalDensity.current.fontScale.coerceAtLeast(1f)
                val compact=maxHeight<220.dp||maxWidth<520.dp
                // Reserve columns only as wide as needed (and adjust for font scale);
                // remaining width is available to art. Never overlay text over a wheel.
                val side=minOf(maxWidth*.265f,(if(compact)100 else 128).dp*fs.coerceAtMost(1.32f))
                val gap=if(compact)2.dp else 8.dp
                val artWidth=minOf((maxWidth-side*2-gap*2).coerceAtLeast(1.dp),maxHeight*(1290f/1219f))
                val groupWidth=artWidth+side*2+gap*2
                val layoutScale=minOf(1f,(maxHeight.value/235f).coerceAtLeast(.48f),(side.value/117f).coerceAtLeast(.55f))
                // Respect larger font preferences where space allows, but cap effective
                // scale in the very short landscape viewport to keep all readings visible.
                val textScale=layoutScale*minOf(1f,1.25f/fs)
                val ringSize=minOf(side-4.dp,maxHeight*.39f,112.dp)
                VehicleFullscreenArt(data.vehicleId,appearance,artWidth,p.motionSpeed,p.mode,foreground,options,
                    regen=p.regen,modifier=Modifier.matchParentSize().testTag("vehicle-fullscreen-art"),light=light,
                    socPercent=soc.percent?.takeIf{!stale&&(soc.source==HomeHudSocSource.BMS||soc.source==HomeHudSocSource.CLOUD)})
                Row(Modifier.width(groupWidth).fillMaxHeight(),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.width(side).fillMaxHeight().padding(vertical=2.dp),
                        verticalArrangement=Arrangement.SpaceEvenly){
                        FullVehicleValue(primary,ink,muted,if(charge)mint else ink,if(compact)35 else 48,textScale)
                        left.forEach{FullVehicleValue(it,ink,muted,ink,if(compact)21 else 26,textScale)}
                    }
                    Spacer(Modifier.width(artWidth+gap*2))
                    Column(Modifier.width(side).fillMaxHeight().padding(vertical=2.dp),
                        horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.SpaceEvenly){
                        FullscreenSocRing(soc,socColor,ringSize,textScale,stale)
                        right.forEach{FullVehicleValue(it,ink,muted,ink,if(compact)19 else 24,textScale,end=true)}
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
                val fs=LocalDensity.current.fontScale.coerceAtLeast(1f)
                val textScale=minOf(1f,1.2f/fs)
                val footerWidth=minOf(maxWidth,(if(charge)568 else 300).dp*fs.coerceAtMost(1.2f))
                Row(Modifier.width(footerWidth).padding(top=2.dp,bottom=3.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    bottom.forEach{field->Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally){
                        FullVehicleValue(field,ink,muted,ink,14,textScale,end=false,center=true)
                    }}
                }
            }
            if(hasAlert)Text("电池告警 · 请安全停车后核对",color=amber,fontSize=10.sp,maxLines=1)
        }
        }
    }
}
@Composable private fun FullVehicleValue(metric:FullscreenMetric,ink:Color,muted:Color,accent:Color,size:Int,scale:Float,end:Boolean=false,center:Boolean=false){
    val tone=if(metric.historical||metric.value=="—")muted else accent
    Column((metric.tag?.let{Modifier.testTag(it)}?:Modifier),horizontalAlignment=when{center->Alignment.CenterHorizontally;end->Alignment.End;else->Alignment.Start}){
        Text(metric.label,color=muted,fontSize=(11*scale).sp,lineHeight=(12*scale).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Row(verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(2.dp)){
            Text(metric.value,fontSize=(size*scale).sp,lineHeight=(size*1.02f*scale).sp,fontWeight=FontWeight.SemiBold,color=tone,
                maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
            if(metric.value!="—"&&metric.unit.isNotEmpty())Text(metric.unit,fontSize=(10*scale).sp,color=if(metric.historical)muted else ink,maxLines=1,modifier=Modifier.padding(bottom=2.dp))
        }
    }
}

@Composable private fun FullscreenSocRing(soc:HomeHudSoc,tone:Color,diameter:Dp,scale:Float,stale:Boolean){
    val pct=soc.percent
    val label=when(soc.source){
        HomeHudSocSource.CLOUD->"云端电量"
        HomeHudSocSource.BMS->"BMS 实时"
        HomeHudSocSource.HISTORY->"历史电量"
        HomeHudSocSource.NONE->"暂无电量"
    }+if(stale&&pct!=null)" · 历史或过期"else ""
    Box(Modifier.size(diameter).testTag("vehicle-fullscreen-soc").semantics{contentDescription=label},contentAlignment=Alignment.Center){
        Canvas(Modifier.fillMaxSize()){
            val stroke=(4.dp.toPx()).coerceAtMost(size.width*.08f)
            val origin=Offset(stroke,stroke);val extent=Size(size.width-stroke*2,size.height-stroke*2)
            drawArc(tone.copy(alpha=.17f),0f,360f,false,origin,extent,style=Stroke(stroke))
            if(pct!=null)drawArc(tone,-90f,pct*3.6f,false,origin,extent,style=Stroke(stroke,cap=StrokeCap.Round))
        }
        Column(horizontalAlignment=Alignment.CenterHorizontally){
            Text(pct?.let{"$it%"}?:"—",fontSize=(minOf(diameter.value*.30f,35f)*scale.coerceAtLeast(.75f)).sp,
                color=tone,fontWeight=FontWeight.Bold,maxLines=1)
            if(soc.source==HomeHudSocSource.CLOUD)Canvas(Modifier.size(17.dp,11.dp).testTag("vehicle-fullscreen-cloud")){
                val x=size.width;val y=size.height
                val cloud=Path().apply{moveTo(.24f*x,.88f*y);cubicTo(.02f*x,.88f*y,.02f*x,.42f*y,.28f*x,.39f*y)
                    cubicTo(.33f*x,.05f*y,.68f*x,.02f*y,.76f*x,.42f*y);cubicTo(1.03f*x,.41f*y,1.02f*x,.88f*y,.78f*x,.88f*y);close()}
                drawPath(cloud,tone,style=Stroke(width=1.4.dp.toPx(),cap=StrokeCap.Round))
            }
        }
    }
}
