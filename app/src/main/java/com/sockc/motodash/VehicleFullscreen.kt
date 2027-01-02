package com.sockc.motodash

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.PowerManager
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Visual-only kinematics. Never infer motion from cloud, stale speed, estimated speed
 * or a recording flag alone. The circumference is artwork pacing, not vehicle calibration. */
internal object VehicleFullscreenMotion {
    fun speed(kmh:Double?,estimated:Boolean,confirmed:Boolean,riding:Boolean,aa:Boolean):Double =
        kmh?.takeIf{!estimated&&confirmed&&riding&&!aa&&it.isFinite()&&it in 2.0..216.0}?:0.0
    fun advance(angle:Double,kmh:Double,elapsedMs:Long):Double {
        if(!angle.isFinite()||!kmh.isFinite()||kmh !in 0.0..216.0||elapsedMs<=0L)return angle.takeIf{it.isFinite()}?:0.0
        return (angle+kmh/3.6/1.5*360.0*elapsedMs.coerceAtMost(100L)/1000.0)%360.0
    }
    fun intensity(kmh:Double)=if(kmh.isFinite())(kmh/80.0).coerceIn(0.0,1.0).toFloat() else 0f
}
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
    DisposableEffect(activity){
        activity?.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose{
            // Keep the request through a normal recreation; the saved original value is
            // restored when the user actually exits (including Back).
            if(activity?.isChangingConfigurations==false)activity.requestedOrientation=priorOrientation
        }
    }
    val foreground=rememberVehicleForeground(activity)
    Dialog(onDismissRequest=onExit,properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnClickOutside=false,decorFitsSystemWindows=false)){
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
        VehicleFullscreenContent(data,evidence,scene,foreground,onExit)
    }
}

private val ink=Color(0xffe6eff8)
private val muted=Color(0xff9db0bf)
private val mint=Color(0xff40dbb0)
private val amber=Color(0xffffc580)
private fun number(v:Double?,digits:Int,unit:String="")=
    if(v==null||!v.isFinite())"—" else homeNum(v,digits)+if(unit.isEmpty())"" else " "+unit

@Composable internal fun VehicleFullscreenContent(data:HomeData,evidence:SmartHomeEvidence,scene:SmartHomeScene,foreground:Boolean,onExit:()->Unit){
    val appearance=rememberHomeAppearance(data.vehicleId)
    val run=rememberHomeRunDisplay(data,evidence)
    val context=LocalContext.current
    val target by MonitorService.hasConnectionTarget.collectAsState()
    val soc=HomeHudSocPolicy.select(data.battery?.soc,NiuCloudPolicy.blocks(data.d,data.battery!=null,target),
        data.vehicleId,data.batteryId,data.cloudSoc,data.snapshot?.battery?.soc,data.snapshot?.capturedAt,currentPhoneWallTime(),data.cloudLegacyWitness)
    val stale=rememberHudSocStale(soc)
    val b=data.battery
    val charging=run.state==VehicleRunState.CHARGING&&evidence.chargeActive&&!evidence.chargePaused&&!evidence.rideActive
    val cloudCharging=run.state==VehicleRunState.CHARGING&&!charging&&run.source=="云端"
    val projection by AutoWake.diagnostics.collectAsState()
    val aa=data.d.aaConnected||projection.carConnected
    val chargeVisual=charging||cloudCharging
    val speed=VehicleFullscreenMotion.speed(data.speed,data.speedEstimated,run.motionConfirmed,run.state==VehicleRunState.RIDING,aa)
    val allow=foreground&&!aa
    val power=remember(context){context.getSystemService(PowerManager::class.java)}
    val lock=remember(context){context.getSystemService(KeyguardManager::class.java)}
    val phase=remember(data.assetKey){mutableDoubleStateOf(0.0)}
    val intensity=VehicleFullscreenMotion.intensity(speed)
    // Frame state is read only by canvases, not by text/layout. No independent data collectors.
    LaunchedEffect(data.assetKey,allow,speed,charging,cloudCharging){
        if(!allow||(speed==0.0&&!charging&&!cloudCharging))return@LaunchedEffect
        var previous=0L
        while(true){
            if(power?.isInteractive!=true||lock?.isKeyguardLocked==true){previous=0;delay(250);continue}
            withFrameNanos{now->
                if(previous>0L)phase.doubleValue=VehicleFullscreenMotion.advance(phase.doubleValue,
                    if(speed>0.0)speed else 2.0,(now-previous)/1_000_000L)
                previous=now
            }
            delay(33L)
        }
    }
    val socColor=when{stale->muted;soc.source==HomeHudSocSource.BMS->mint;soc.source==HomeHudSocSource.CLOUD->Color(0xff53b6ef);else->muted}
    val socSource=when(soc.source){HomeHudSocSource.BMS->"BMS 实时";HomeHudSocSource.CLOUD->"云端";HomeHudSocSource.HISTORY->"历史";HomeHudSocSource.NONE->"暂无"}
    val tone=if(charging||cloudCharging)mint else Color(0xff72bbef)
    val hasAlert=data.d.reminders.isNotEmpty()||b?.protection?.let{it!=0L}==true
    Surface(color=Color(0xff0b1119),modifier=Modifier.fillMaxSize().testTag("vehicle-fullscreen")){
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=12.dp,vertical=4.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(data.vehicleTitle,fontWeight=FontWeight.SemiBold,color=ink,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                Text(if(aa)"车机连接 · 静态" else if(scene==SmartHomeScene.CHARGE_PAUSED)"充电暂停" else run.state.title,color=if(charging||cloudCharging)mint else muted,fontSize=12.sp,maxLines=1)
                TextButton(onClick=onExit,modifier=Modifier.testTag("vehicle-fullscreen-exit")){Text("退出",color=ink)}
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center){
                val artWidth=minOf(maxWidth*.54f,maxHeight*1.04f)
                val artHeight=artWidth*(1219f/1290f)
                val compact=maxHeight<230.dp||maxWidth<540.dp
                Canvas(Modifier.matchParentSize()){
                    val p=phase.doubleValue.toFloat()/360f
                    val y=size.height*.83f
                    if(intensity>0f&&allow){
                        for(i in 0..14){
                            val x=((i*.147f+p*1.45f)%1f)*size.width
                            val dy=(i%5)*size.height*.045f
                            drawLine(tone.copy(alpha=.08f+intensity*.18f),Offset(x,y+dy),
                                Offset((x+size.width*(.05f+intensity*.18f)).coerceAtMost(size.width),y+dy),1.4.dp.toPx(),StrokeCap.Round)
                        }
                    }
                    if(charging||cloudCharging){
                        val r=minOf(size.width*.25f,size.height*.45f)
                        drawCircle(tone.copy(alpha=.13f),r,style=Stroke(11.dp.toPx()))
                        drawArc(tone.copy(alpha=.55f),if(allow)p*360f else -90f,100f,false,Offset(center.x-r,center.y-r),Size(r*2,r*2),style=Stroke(4.dp.toPx(),cap=StrokeCap.Round))
                    }
                }
                Box(Modifier.size(artWidth,artHeight).align(Alignment.Center)){
                    HomeVehicleArt(data.vehicleId,appearance,artWidth,Modifier.fillMaxSize())
                    if(!appearance.custom&&speed>0&&allow)Canvas(Modifier.matchParentSize().testTag("vehicle-fullscreen-wheel-motion")){
                        // Calibrated to the stock 1290x1219 artwork. Keep the fork, fender
                        // and rear suspension outside the projected rim highlight mask.
                        val angle=phase.doubleValue.toFloat()
                        fun rim(cx:Float,cy:Float,rx:Float,ry:Float,visible:Path){
                            clipPath(visible){
                                val top=Offset((cx-rx)*size.width,(cy-ry)*size.height)
                                val extent=Size(rx*2*size.width,ry*2*size.height)
                                for(i in 0..5)drawArc(Color(0xffccd5de).copy(alpha=.25f+intensity*.24f),angle+i*60f,16f,false,top,extent,style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
                            }
                        }
                        fun mask(vararg xy:Pair<Float,Float>)=Path().apply{
                            moveTo(xy.first().first*size.width,xy.first().second*size.height)
                            xy.drop(1).forEach{lineTo(it.first*size.width,it.second*size.height)};close()
                        }
                        rim(.184f,.827f,.077f,.115f,mask(.093f to .70f,.195f to .70f,.205f to .77f,.18f to .84f,.28f to .85f,.27f to .96f,.10f to .96f))
                        rim(.817f,.829f,.068f,.09f,mask(.85f to .78f,.90f to .75f,.92f to .89f,.85f to .93f,.76f to .91f,.73f to .86f))
                    }
                }
                val side=Modifier.width(maxWidth*.23f)
                Column(side.align(Alignment.CenterStart),verticalArrangement=Arrangement.spacedBy(if(compact)3.dp else 10.dp)){
                    if(chargeVisual){
                        FullVehicleValue("充电功率",number(b?.power?.div(1000.0)?.let{abs(it)},2),"kW",tone,if(compact)26 else 34,"vehicle-fullscreen-charge")
                        FullVehicleValue("充电电流",number(b?.current?.let{abs(it)},1),"A",ink,if(compact)19 else 25)
                    }else{
                        FullVehicleValue(if(data.speedEstimated)"预估时速" else data.d.speedSource?.label?:"时速",
                            number(data.speed,0), "km/h",ink,if(compact)30 else 44,"vehicle-fullscreen-speed")
                        FullVehicleValue("功率",number(b?.power?.div(1000.0),2),"kW",tone,if(compact)19 else 25)
                    }
                    FullVehicleValue("总电压",number(b?.voltage,1),"V",ink,17)
                }
                Column(side.align(Alignment.CenterEnd),horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.spacedBy(if(compact)3.dp else 10.dp)){
                    FullVehicleValue(socSource+if(stale&&soc.percent!=null)" · 历史/过期" else "",
                        soc.percent?.toString()?:"—","%",socColor,if(compact)28 else 40,"vehicle-fullscreen-soc",true)
                    FullVehicleValue("估算续航",number(data.range.takeIf{b!=null||data.snapshot!=null},0),"km",if(b==null)muted else ink,if(compact)19 else 24,end=true)
                    FullVehicleValue("剩余容量",number((b?:data.snapshot?.battery)?.remaining,1),"Ah",if(b==null)muted else ink,17,end=true)
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                if(chargeVisual){
                    val now=System.currentTimeMillis()
                    val record=SmartHomeEvidence.chargeRecord(data).takeIf{charging}
                    val eta=if(charging)ChargeEtaProjection.project(data.d,data.pack,evidence.motion,evidence.now,now)else null
                    FullVehicleSmall("开始充电",SurfaceAnimationText.time(record?.start?.takeIf{it in 1L..now},now))
                    FullVehicleSmall("预计剩余",eta?.let{SurfaceAnimationFrame.duration(it.minutes)}?:"—")
                    FullVehicleSmall("预计充满",SurfaceAnimationText.time(eta?.finishWall,now))
                    FullVehicleSmall("电池温度",number(b?.maxTemperature?.toDouble(),0,"°C"))
                }else{
                    FullVehicleSmall("电流",number(b?.current,1,"A"))
                    FullVehicleSmall("压差",number(b?.delta?.toDouble(),0,"mV"))
                    FullVehicleSmall("电池温度",number(b?.maxTemperature?.toDouble(),0,"°C"))
                    FullVehicleSmall("本次里程",number(data.trip?.km,2,"km"))
                }
            }
            if(hasAlert)Text("电池告警 · 请安全停车后核对",color=amber,fontSize=12.sp,maxLines=1)
        }
    }
}
@Composable private fun FullVehicleValue(label:String,value:String,unit:String,tone:Color,size:Int,tag:String?=null,end:Boolean=false){
    Column(if(tag!=null)Modifier.testTag(tag)else Modifier,horizontalAlignment=if(end)Alignment.End else Alignment.Start){
        Text(label,color=muted,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        Row(verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(3.dp)){
            Text(value,fontSize=size.sp,fontWeight=FontWeight.Bold,color=tone,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
            Text(unit,fontSize=10.sp,color=muted,maxLines=1,modifier=Modifier.padding(bottom=3.dp))
        }
    }
}
@Composable private fun FullVehicleSmall(label:String,value:String){
    Column(Modifier.padding(horizontal=2.dp)){
        Text(label,color=muted,fontSize=10.sp,maxLines=1)
        Text(value,color=ink,fontSize=14.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
    }
}
