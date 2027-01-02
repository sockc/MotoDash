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
internal fun vehicleFullscreenPresentation(data:HomeData,e:SmartHomeEvidence,scene:SmartHomeScene,run:VehicleRunDisplay,wall:Long,visual:PhoneChargeVisual=PhoneChargeVisual.NONE,cloudChargeAllowed:Boolean=false):VehicleFullscreenPresentation{
    val b=HomeFxPolicy.scopedLive(data,e)
    val flow=SurfaceAnimationPolicy.chargeFlow(b?.current,b?.power?.toDouble())
    val conflict=HomeFxPolicy.conflictingCharge(e)||run.confidence=="冲突"||run.state==VehicleRunState.CONTROL_PENDING
    val active=SmartHomeEvidence.chargeRecord(data)
    val latest=if(active==null&&!e.chargeActive&&!e.chargePaused&&!e.chargeAwaitingObservation&&!e.rideActive&&!conflict&&e.motion==SmartHomeMotion.STATIONARY&&b?.soc==100&&!flow)
        data.rows.asSequence().filter{it.pack==data.pack&&it.qualified}.maxWithOrNull(compareBy<SessionRecord>{it.end}.thenBy{it.start})
        else null
    // Same recent completed-session evidence as the AA renderer, only when BMS
    // confirms 100%, no flow, and there is no admitted ride or newer active session.
    val completed=latest?.takeIf{active==null&&!e.rideActive&&!conflict&&e.motion==SmartHomeMotion.STATIONARY&&b!=null&&
        b.soc==100&&!flow&&it.kind==SessionKind.CHARGE&&it.endSoc>=100&&it.evidence?.chargeProof?.phase==ChargePhase.COMPLETE&&wall-it.end in 0..60_000L}
    val cloudCharge=cloudChargeAllowed&&run.state==VehicleRunState.CHARGING&&run.source=="云端"&&!e.bmsLive&&!e.bmsConnected&&
        !HomeFxPolicy.cloudChargeConflict(e)&&!conflict
    val chargeScene=SurfaceAnimationPolicy.chargeScene(active?.evidence?.chargeProof?.phase,b!=null,flow,e.motion,e.rideActive,true)
    val confirmedCharge=run.state==VehicleRunState.CHARGING&&chargeScene==SurfaceAnimationScene.CHARGING&&!conflict&&e.chargeActive&&!e.chargePaused&&!e.chargeAwaitingObservation
    val observed=visual!=PhoneChargeVisual.NONE&&HomeFxPolicy.permitsVisual(run)&&!conflict&&flow&&
        HomeFxPolicy.localCharge(e,b?.current,b?.power?.toDouble(),visual==PhoneChargeVisual.DETECTING)!=PhoneChargeVisual.NONE
    val chargePending=!conflict&&(e.chargeActive||e.chargeAwaitingObservation)&&!confirmedCharge&&!observed
    val paused=chargePending&&chargeScene==SurfaceAnimationScene.PAUSED
    val mode=when{
        conflict->FullscreenArtMode.UNKNOWN
        confirmedCharge||observed||cloudCharge->FullscreenArtMode.CHARGING
        completed!=null->FullscreenArtMode.FULL
        chargePending->FullscreenArtMode.PAUSED
        run.state==VehicleRunState.RIDING->FullscreenArtMode.RIDE
        run.state==VehicleRunState.ON&&b!=null&&HomeFxPolicy.standbyReady(e)->FullscreenArtMode.STANDBY
        run.state in setOf(VehicleRunState.OFF,VehicleRunState.HISTORICAL_OFF,VehicleRunState.HISTORICAL_ON)||scene==SmartHomeScene.OFFLINE->FullscreenArtMode.OFFLINE
        else->FullscreenArtMode.UNKNOWN
    }
    val measured=data.speed?.takeIf{it.isFinite()&&it in 0.0..216.0&&e.speedFresh&&!data.speedEstimated}
    val estimated=data.speed?.takeIf{it.isFinite()&&it in 0.0..216.0&&data.speedEstimated}
    val motionSpeed=FullscreenKinematics.liveSpeed(measured,data.speedEstimated,e.speedFresh,run.motionConfirmed,mode)
    // A stale or estimated zero is not a stop, and an unobserved negative
    // current is not regenerative braking. Both are visual states only.
    val temporaryStop=mode==FullscreenArtMode.RIDE&&e.motion==SmartHomeMotion.STATIONARY&&measured==0.0
    val regen=mode==FullscreenArtMode.RIDE&&motionSpeed>0.0&&e.motion==SmartHomeMotion.MOVING&&SurfaceAnimationPolicy.chargeFlow(b?.current,b?.power?.toDouble())
    val status=when{
        conflict->"状态待确认"
        completed!=null->"已充满"
        paused->"充电暂停"
        chargePending->"充电状态待确认"
        cloudCharge->"云端充电"
        observed&&!confirmedCharge->if(visual==PhoneChargeVisual.DETECTING)"充电检测中" else "充电中"
        mode==FullscreenArtMode.STANDBY->"待骑行"
        run.state==VehicleRunState.CHARGING&&mode!=FullscreenArtMode.CHARGING->"充电状态待确认"
        run.state==VehicleRunState.ON->"开机 · 状态待确认"
        temporaryStop->"临时停车"
        regen->"动能回收"
        mode==FullscreenArtMode.RIDE&&measured==null->"骑行中 · 车速待确认"
        scene==SmartHomeScene.OFFLINE&&run.state==VehicleRunState.UNKNOWN->"离线待机"
        else->run.state.title
    }
    val eta=if(confirmedCharge)ChargeEtaProjection.project(data.d,data.pack,e.motion,e.now,wall)else null
    return VehicleFullscreenPresentation(mode,status,motionSpeed,confirmedCharge||observed||cloudCharge||chargePending||completed!=null,
        confirmedCharge||observed,if(completed!=null)completed else active.takeIf{!conflict&&(confirmedCharge||chargePending)},eta,
        measured?:estimated,if(estimated!=null)"预估时速" else if(measured!=null)data.d.speedSource?.label?:"时速" else "时速",
        regen,temporaryStop)
}

@Composable internal fun VehicleFullscreenContent(data:HomeData,evidence:SmartHomeEvidence,scene:SmartHomeScene,foreground:Boolean,onExit:()->Unit){
    val appearance=rememberHomeAppearance(data.vehicleId)
    val run=rememberHomeRunDisplay(data,evidence)
    val target by MonitorService.hasConnectionTarget.collectAsState()
    val projection by AutoWake.diagnostics.collectAsState()
    val now=currentPhoneWallTime()
    val live=HomeFxPolicy.scopedLive(data,evidence)
    val soc=HomeHudSocPolicy.select(live?.soc,NiuCloudPolicy.blocks(data.d,live!=null,target),
        data.vehicleId,data.batteryId,data.cloudSoc,data.snapshot?.battery?.soc,data.snapshot?.capturedAt,now,data.cloudLegacyWitness)
    val visual=rememberPhoneChargeVisual(data,evidence)
    val reported=data.cloudCharge
    val expired=rememberCloudTimestampStale(reported?.vehicleReportedAt,HomeCloudChargePolicy.FRESH_MS,reported?.cached!=false,reported?.queriedAt)
    val cloudAllowed=!expired&&HomeCloudChargePolicy.eligible(reported,data.cloudScope,now,
        NiuCloudPolicy.blocks(data.d,live!=null,target)||evidence.bmsLive||evidence.bmsConnected,
        data.d.aaConnected||data.d.recording||HomeFxPolicy.cloudChargeConflict(evidence))
    val wall=System.currentTimeMillis()
    VehicleFullscreenDashboard(data,evidence,vehicleFullscreenPresentation(data,evidence,scene,run,wall,visual,cloudAllowed),
        appearance,soc,foreground,data.d.aaConnected||projection.carConnected,wall,onExit)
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
        fun solve(width:Float,height:Float,fontScale:Float,stock:Boolean,charge:Boolean=false):RideHudGeometry{
            val w=width.coerceAtLeast(2f)
            val h=height.coerceAtLeast(1f)
            val fs=fontScale.coerceIn(1f,2f)
            val gap=(h*.02f).coerceIn(3f,8f)
            // Height-first stock art. On a narrow screen reserve space for readable
            // peripheral data rather than stretching/cutting the vehicle.
            val minimumSide=minOf(w*.26f, (66f+12f*(fs-1f)).coerceAtLeast(h*.24f))
            val widthCap=((w-2*(minimumSide+gap)).coerceAtLeast(1f))/(if(stock).94f else 1f)
            val aw=minOf(h*.99f*ASPECT,widthCap)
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
            val leftFields=if(charge){
                listOf(leftSlot(from(0f),from(.24f)-space,(h*.48f).coerceIn(112f,190f)))+
                    (0..4).map{i->leftSlot(from(.24f+.76f*i/5f),from(.24f+.76f*(i+1)/5f)-space,metricW)}
            }else listOf(speed,power,voltage,current,mileage)
            val rightFields=if(charge){
                val chargeRing=rightSlot(from(0f),from(.32f)-space,(h*.34f).coerceIn(80f,132f))
                val column=rightSlot(from(.32f),floor,metricW)
                listOf(chargeRing)+(0..4).map{i->
                    RideHudRect(column.x,from(.32f+.68f*i/5f),column.width,from(.32f+.68f*(i+1)/5f)-from(.32f+.68f*i/5f)-space)
                }
            }else listOf(ring,range,remaining,temperature,delta)
            return RideHudGeometry(art,visible,RideHudRect(0f,0f,t.right,headerH),RideHudRect(st.x,0f,w-st.x,headerH),
                leftFields,rightFields)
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
    BoxWithConstraints(Modifier.fillMaxSize().testTag(if(p.chargeLayout)"vehicle-fullscreen-charge-layout" else "vehicle-fullscreen-ride-layout")){
        val fs=LocalDensity.current.fontScale.coerceAtLeast(1f)
        val g=remember(maxWidth,maxHeight,fs,appearance.custom,p.chargeLayout){RideHudGeometry.solve(maxWidth.value,maxHeight.value,fs,!appearance.custom,p.chargeLayout)}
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
            Text(p.status,color=if(p.mode==FullscreenArtMode.RIDE||p.mode==FullscreenArtMode.STANDBY||p.mode==FullscreenArtMode.CHARGING)mint else muted,
                fontSize=(12*headerScale).sp,maxLines=1,overflow=TextOverflow.Ellipsis,
                modifier=Modifier.weight(1f).testTag("vehicle-fullscreen-state"))
            if(aa)Text(if(g.status.width>=230f)" · 车机已连接" else " · AA",color=muted,fontSize=(10*headerScale).sp,maxLines=1,
                modifier=Modifier.testTag("vehicle-fullscreen-aa").semantics{contentDescription="车机已连接"})
            TextButton(onClick=onExit,modifier=Modifier.testTag("vehicle-fullscreen-exit"),
                contentPadding=PaddingValues(horizontal=6.dp,vertical=1.dp)){Text("退出",color=ink,fontSize=(13*headerScale).sp,maxLines=1)}
        }
        val leftAll=listOf(primary)+left+(if(p.chargeLayout)periphery.take(2) else periphery.take(1))
        val rightAll=right+(if(p.chargeLayout)periphery.drop(2) else periphery.takeLast(1))
        fun scaleFor(slot:RideHudRect,size:Int,isPrimary:Boolean):Float{
            // Unit and label stay in the same reserved slot. Large-font and
            // short-height adjustments are driven by its real available space.
            val f=if(isPrimary)(slot.width/130f).coerceAtMost(1f)else(slot.width/98f).coerceAtMost(1f)
            val vertical=(slot.height/(size*1.06f+14f)).coerceAtMost(1f)
            return minOf(1f, f/fs, vertical/fs).coerceAtLeast(.32f)
        }
        leftAll.forEachIndexed{index,field->
            val slot=g.left[index]
            val size=if(p.chargeLayout){if(index==0)48 else if(index>=4)20 else 25}else if(index==0)66 else if(index==4)22 else 27
            Box(Modifier.rideHudSlot(slot).testTag("vehicle-fullscreen-left-slot-$index"),contentAlignment=Alignment.CenterEnd){
                FullVehicleValue(field,ink,muted,if(p.chargeLayout&&index==0)mint else ink,size,scaleFor(slot,size,index==0),end=true)
            }
        }
        val ringSlot=g.right.first()
        val ringDiameter=minOf(ringSlot.width,ringSlot.height,126f).coerceAtLeast(1f).dp
        Box(Modifier.rideHudSlot(ringSlot).testTag("vehicle-fullscreen-right-slot-0"),contentAlignment=Alignment.CenterStart){
            FullscreenSocRing(soc,socColor,ringDiameter,minOf(1f,1.1f/fs),stale)
        }
        rightAll.forEachIndexed{index,field->
            val slot=g.right[index+1]
            val size=if(p.chargeLayout){if(index>=3)20 else 25}else if(index==3)22 else 27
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
    val b=HomeFxPolicy.scopedLive(data,evidence)
    val p=presentation
    val record=p.record
    val charge=p.chargeLayout
    val totals=ChargeDisplayTotals.from(record,data.pack,wall)
    val chargePower=b?.power?.takeIf{p.liveFlow&&it<0}?.let{-it/1000.0}
    val chargeCurrent=b?.current?.takeIf{p.liveFlow&&it<0}?.let{-it}
    val primary=if(charge)FullscreenMetric("充电功率",number(chargePower,2),"kW",tag="vehicle-fullscreen-charge")
        else FullscreenMetric(p.speedLabel,number(p.speed,0),"km/h",tag="vehicle-fullscreen-speed")
    val left=if(charge)listOf(
        FullscreenMetric("充电电流",number(chargeCurrent,1),"A"),
        FullscreenMetric("总电压",number(b?.voltage,1),"V"),
        FullscreenMetric("实测充入",number(totals.ah,2),"Ah",b==null))
    else listOf(
        FullscreenMetric("功率",number(b?.power?.div(1000.0),2),"kW"),
        FullscreenMetric("总电压",number(b?.voltage,1),"V"),
        FullscreenMetric("电流",number(b?.current,1),"A"))
    val right=if(charge)listOf(
        FullscreenMetric("剩余容量",number((b?:data.snapshot?.battery)?.remaining,1),"Ah",b==null),
        FullscreenMetric("实测充入电能",number(totals.wh?.div(1000),3),"kWh",b==null),
        FullscreenMetric("电池温度",number(b?.maxTemperature?.toDouble(),0),"°C"))
    else listOf(
        FullscreenMetric("估算续航",number(data.range.takeIf{b!=null||data.snapshot!=null},0),"km",b==null),
        FullscreenMetric("剩余容量",number((b?:data.snapshot?.battery)?.remaining,1),"Ah",b==null),
        FullscreenMetric("电池温度",number(b?.maxTemperature?.toDouble(),0),"°C"))
    val bottom=if(charge)listOf(
        FullscreenMetric("开始充电",SurfaceAnimationText.time(totals.start,wall),historical=b==null),
        FullscreenMetric("有效充电",SurfaceAnimationText.elapsed(totals.effectiveSeconds),historical=b==null),
        FullscreenMetric("预计剩余",p.eta?.let{SurfaceAnimationFrame.duration(it.minutes)}?:"—",tag="vehicle-fullscreen-eta"),
        FullscreenMetric("预计充满",SurfaceAnimationText.time(p.eta?.finishWall,wall)))
    else listOf(FullscreenMetric("本次里程",number(data.trip?.takeIf{it.pack==data.pack}?.km,2),"km",tag="vehicle-fullscreen-trip"),
        FullscreenMetric("电芯压差",number(b?.takeIf{it.cells.isNotEmpty()}?.delta?.toDouble(),0),"mV",tag="vehicle-fullscreen-delta"))
    val hasAlert=b!=null&&(b.hasProtection||data.d.reminders.isNotEmpty())
    Surface(color=if(light)Color(0xffecf2f6)else Color(0xff0b1119),modifier=Modifier.fillMaxSize().testTag("vehicle-fullscreen")){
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
    }
}
@Composable private fun FullVehicleValue(metric:FullscreenMetric,ink:Color,muted:Color,accent:Color,size:Int,scale:Float,end:Boolean=false,center:Boolean=false){
    val tone=if(metric.historical||metric.value=="—")muted else accent
    Column((metric.tag?.let{Modifier.testTag(it)}?:Modifier),horizontalAlignment=when{center->Alignment.CenterHorizontally;end->Alignment.End;else->Alignment.Start}){
        Text(metric.label,color=muted,fontSize=(11*scale).sp,lineHeight=(12*scale).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Row(verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(2.dp)){
            Text(metric.value,fontSize=(size*scale).sp,lineHeight=(size*1.02f*scale).sp,fontWeight=FontWeight.SemiBold,color=tone,
                maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
            if(metric.unit.isNotEmpty())Text(metric.unit,fontSize=(10*scale).sp,color=if(metric.historical)muted else ink,maxLines=1,modifier=Modifier.padding(bottom=2.dp))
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
