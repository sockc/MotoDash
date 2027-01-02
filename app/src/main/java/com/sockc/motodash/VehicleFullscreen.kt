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
    val record:SessionRecord?,val eta:ChargeEta?,val speed:Double?,val speedLabel:String,val regen:Boolean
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
    val status=when{
        conflict->"状态待确认"
        completed!=null->"已充满"
        paused->"充电暂停"
        chargePending->"充电状态待确认"
        cloudCharge->"云端充电"
        mode==FullscreenArtMode.STANDBY->"待骑行"
        mode==FullscreenArtMode.RIDE&&e.motion==SmartHomeMotion.STATIONARY->"临时停车"
        scene==SmartHomeScene.OFFLINE&&run.state==VehicleRunState.UNKNOWN->"离线待机"
        else->run.state.title
    }
    val measured=data.speed?.takeIf{it.isFinite()&&it in 0.0..216.0&&e.speedFresh&&!data.speedEstimated}
    val estimated=data.speed?.takeIf{it.isFinite()&&it in 0.0..216.0&&data.speedEstimated}
    val motionSpeed=FullscreenKinematics.liveSpeed(measured,data.speedEstimated,e.speedFresh,run.motionConfirmed,mode)
    val eta=if(confirmedCharge)ChargeEtaProjection.project(data.d,data.pack,e.motion,e.now,wall)else null
    return VehicleFullscreenPresentation(mode,status,motionSpeed,confirmedCharge||cloudCharge||chargePending||completed!=null,
        confirmedCharge,if(completed!=null)completed else active.takeIf{!conflict&&(confirmedCharge||chargePending)},eta,
        measured?:estimated,if(estimated!=null)"预估时速" else if(measured!=null)data.d.speedSource?.label?:"时速" else "时速",
        mode==FullscreenArtMode.RIDE&&b?.current?.let{it<-.1}==true)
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
    else listOf(FullscreenMetric("本次里程",number(data.trip?.takeIf{it.pack==data.pack}?.km,2),"km"),
        FullscreenMetric("电芯压差",number(b?.takeIf{it.cells.isNotEmpty()}?.delta?.toDouble(),0),"mV"))
    val hasAlert=b!=null&&(b.hasProtection||data.d.reminders.isNotEmpty())
    Surface(color=if(light)Color(0xffecf2f6)else Color(0xff0b1119),modifier=Modifier.fillMaxSize().testTag("vehicle-fullscreen")){
        // Compact bands are height-bounded independently of the artwork. The central
        // group is centered as a unit, not pinned against the glass edges.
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
