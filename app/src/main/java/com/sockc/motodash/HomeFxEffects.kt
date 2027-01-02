package com.sockc.motodash

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import kotlinx.coroutines.delay
import kotlin.math.*

internal enum class HomeFxMode(val title:String){STANDBY("待骑行"),RIDE("骑行"),CHARGE("充电")}
internal enum class HomeFxTheme(val title:String){OFF("静态"),HALO("呼吸光环"),ARC("能量环"),PULSE("流光")}

/** Pure UI admission. No collector, remote command, wake, session or AA mutation. */
internal enum class PhoneChargeVisual { NONE, SESSION, DETECTING }

/** This projection never admits a charge, changes a record, or authorizes control.
 * A fresh scoped capacity detector can corroborate the input before the ordinary
 * charge tracker publishes its qualified record. Unknown motion is not zero speed. */
internal object HomeFxPolicy{
    /** A late observation from another selected battery must not animate or color either phone HUD. */
    fun scopedLive(data:HomeData,e:SmartHomeEvidence?):Battery?=data.battery?.takeIf{
        data.pack!=null&&data.d.pack==data.pack&&data.d.active&&(e==null||e.bmsLive&&e.monitorActive)
    }
    fun conflictingCharge(e:SmartHomeEvidence?)=e!=null&&(e.chargeActive||e.chargePaused||e.chargeAwaitingObservation)&&
        (e.rideActive||SurfaceAnimationPolicy.motionConflicts(e.motion))
    fun standbyReady(e:SmartHomeEvidence?)=e!=null&&e.monitorActive&&e.bmsLive&&e.vehicleConnected&&e.vehicleRx&&
        e.motion==SmartHomeMotion.STATIONARY&&!e.rideActive&&!e.chargeActive&&!e.chargePaused&&!e.chargeAwaitingObservation
    fun cloudChargeConflict(e:SmartHomeEvidence?)=e!=null&&(e.rideActive||e.chargeActive||e.chargePaused||
        e.chargeAwaitingObservation||SurfaceAnimationPolicy.motionConflicts(e.motion))
    fun localCharge(e:SmartHomeEvidence?,current:Double?,power:Double?,detectorFresh:Boolean):PhoneChargeVisual{
        if(e==null||!e.monitorActive||!e.bmsLive||e.rideActive||e.chargePaused||e.chargeAwaitingObservation||
            SurfaceAnimationPolicy.motionConflicts(e.motion))return PhoneChargeVisual.NONE
        if(current==null||power==null||!SurfaceAnimationPolicy.chargeFlow(current,power))return PhoneChargeVisual.NONE
        if(e.chargeActive&&SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,e.bmsLive,true,e.motion,e.rideActive,true)==SurfaceAnimationScene.CHARGING)return PhoneChargeVisual.SESSION
        // A strong input with a live detector or a measured stationary vehicle
        // is a visual detection only, never an admitted external-charge session.
        return if(current< -1&&power< -100&&(detectorFresh||e.motion==SmartHomeMotion.STATIONARY&&e.speedFresh))
            PhoneChargeVisual.DETECTING else PhoneChargeVisual.NONE
    }
    fun detectorFresh(run:CapacityRun?,wall:Long):Boolean=run!=null&&run.charge&&!run.finished&&
        run.start>0L&&run.end>=run.start&&wall-run.end in 0L..5000L&&run.totals.inAh.isFinite()&&run.totals.inAh>0
    fun permitsVisual(run:VehicleRunDisplay)=run.confidence!="冲突"&&run.state !in setOf(VehicleRunState.RIDING,VehicleRunState.CONTROL_PENDING)

    /** Only already-admitted run or charge presentation can animate; no cloud motion. */
    fun selectForRun(admitted:HomeFxMode?,state:VehicleRunState,visual:PhoneChargeVisual,cloudCharging:Boolean,
        motionConfirmed:Boolean,blocked:Boolean):HomeFxMode?=when{
        blocked->null
        visual!=PhoneChargeVisual.NONE->admitted?.takeIf{it==HomeFxMode.CHARGE}
        state==VehicleRunState.RIDING->admitted?.takeIf{it==HomeFxMode.RIDE&&motionConfirmed}
        state==VehicleRunState.CHARGING->admitted?.takeIf{it==HomeFxMode.CHARGE}?:HomeFxMode.CHARGE.takeIf{cloudCharging}
        state==VehicleRunState.ON->admitted?.takeIf{it==HomeFxMode.STANDBY}
        else->null
    }
    const val FRAME_DELAY_MS=100L
    fun mode(scene:SmartHomeScene,e:SmartHomeEvidence?,current:Double?,aa:Boolean,visual:PhoneChargeVisual=PhoneChargeVisual.NONE):HomeFxMode?{
        if(e==null||aa||e.aaConnected||!e.bmsLive||!e.monitorActive)return null
        if(e.chargeAwaitingObservation||e.chargePaused||e.chargeActive&&e.rideActive)return null
        if((visual!=PhoneChargeVisual.NONE||scene==SmartHomeScene.CHARGING&&e.chargeActive)&&!e.rideActive&&
            e.motion !in setOf(SmartHomeMotion.MOVING,SmartHomeMotion.POSSIBLE_MOVING)&&current?.let{it.isFinite()&&it < -.1}==true)return HomeFxMode.CHARGE
        if(scene==SmartHomeScene.RIDING&&e.rideActive&&e.motion==SmartHomeMotion.MOVING&&!e.chargeActive)return HomeFxMode.RIDE
        if(scene in setOf(SmartHomeScene.PARKED,SmartHomeScene.PREPARING,SmartHomeScene.UNKNOWN)&&
            standbyReady(e))return HomeFxMode.STANDBY
        return null
    }
    /** Constant-current approximation from raw BMS only. No synthetic zero, no Dash capacity. */
    fun remainingMinutes(capacity:Double,remaining:Double,current:Double):Long?{
        if(!capacity.isFinite()||capacity<=0||!remaining.isFinite()||remaining<0||remaining>=capacity||
            !current.isFinite()||current >= -0.5)return null
        val minutes=ceil((capacity-remaining)/-current*60)
        return minutes.takeIf{it.isFinite()&&it in 1.0..10080.0}?.toLong()
    }
}

@Composable internal fun rememberPhoneChargeVisual(data:HomeData,e:SmartHomeEvidence?):PhoneChargeVisual{
    val states by AdvancedStore.state.collectAsState()
    val pack=data.pack
    // Both the battery endpoint and capacity detector must belong to the same
    // currently selected storage scope; never use an offline/cache battery.

    val live=HomeFxPolicy.scopedLive(data,e)?.takeIf{e?.bmsLive==true&&!data.d.recording}
    val detector=pack?.let{states[it]}?.takeIf{it.error==null}?.run
    // Expire even if the detector publisher stops while the last BMS sample is displayed.
    // A single cancellable UI deadline, not a polling loop or a new sampler.
    var expired by remember(pack,detector?.start,detector?.end){mutableStateOf(false)}
    val fresh=live!=null&&!expired&&HomeFxPolicy.detectorFresh(detector,System.currentTimeMillis())
    LaunchedEffect(pack,detector?.start,detector?.end,fresh){
        if(fresh&&detector!=null){
            delay((5001L-(System.currentTimeMillis()-detector.end)).coerceIn(1L,5001L))
            expired=true
        }
    }
    return HomeFxPolicy.localCharge(e,live?.current,live?.power?.toDouble(),fresh)
}

internal object HomeFxSettings{
    private fun key(mode:HomeFxMode)="home_fx_theme_"+mode.name.lowercase()+"_v1"
    private fun default(mode:HomeFxMode)=when(mode){HomeFxMode.STANDBY->HomeFxTheme.HALO;HomeFxMode.RIDE->HomeFxTheme.PULSE;HomeFxMode.CHARGE->HomeFxTheme.ARC}
    fun read(p:SharedPreferences,mode:HomeFxMode)=HomeFxTheme.entries.firstOrNull{it.name==p.all[key(mode)]}?:default(mode)
    fun write(p:SharedPreferences,mode:HomeFxMode,theme:HomeFxTheme){p.edit().putString(key(mode),theme.name).apply()}
    fun matches(changed:String?)=changed==null||HomeFxMode.entries.any{changed==key(it)}
}
@Composable internal fun rememberHomeFxThemes():Map<HomeFxMode,HomeFxTheme>{
    val c=LocalContext.current
    val p=remember(c){SmartHomeLayoutStore.preferences(c)}
    fun read()=HomeFxMode.entries.associateWith{HomeFxSettings.read(p,it)}
    var themes by remember(p){mutableStateOf(read())}
    DisposableEffect(p){
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,key->if(HomeFxSettings.matches(key))themes=read()}
        p.registerOnSharedPreferenceChangeListener(listener)
        themes=read()
        onDispose{p.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return themes
}
@Composable internal fun HomeFxThemeSettings(){
    val c=LocalContext.current
    val p=remember(c){SmartHomeLayoutStore.preferences(c)}
    val themes=rememberHomeFxThemes()
    Text("车辆光效",style=MaterialTheme.typography.titleMedium)
    HomeFxMode.entries.forEach{mode->
        Text(mode.title,style=MaterialTheme.typography.bodyMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            HomeFxTheme.entries.forEach{theme->
                FilterChip(themes[mode]==theme,{HomeFxSettings.write(p,mode,theme)},label={Text(theme.title)},modifier=Modifier.testTag("home-fx-"+mode.name+"-"+theme.name))
            }
        }
    }
    Text("仅手机首页可见时运行；车机连接、离线、充电暂停、退后台时自动停止。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Single low-rate draw-only clock. Static image is a separate composable.
 * No animation frame subscription when hidden or in the background. */
@Composable internal fun HomeFxRing(tone:Color,mode:HomeFxMode?,theme:HomeFxTheme,modifier:Modifier=Modifier,appearance:HomeVehicleAppearance=HomeVehicleAppearance(),steadyGlow:Boolean=false){
    val view=LocalView.current
    val c=LocalContext.current
    val owner=remember(view){view.findViewTreeLifecycleOwner()}
    var resumed by remember(owner){mutableStateOf(owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true)}
    DisposableEffect(owner){
        val lifecycle=owner?.lifecycle
        val observer=LifecycleEventObserver{_,_->resumed=lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true}
        lifecycle?.addObserver(observer)
        onDispose{lifecycle?.removeObserver(observer)}
    }
    var visible by remember{mutableStateOf(false)}
    val allowed=remember(c,resumed){runCatching{Settings.Global.getFloat(c.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0f}.getOrDefault(false)}
    val phoneVisible by MonitorService.phoneVisible.collectAsState()
    val interactive=rememberFullscreenInteractive()
    val running=mode!=null&&theme!=HomeFxTheme.OFF&&resumed&&visible&&allowed&&phoneVisible&&interactive
    val phase=remember{mutableFloatStateOf(0f)}
    LaunchedEffect(running,mode,theme,appearance.speed){
        phase.floatValue=0f
        if(running){
            val start=SystemClock.elapsedRealtime()
            while(true){
                phase.floatValue=(((SystemClock.elapsedRealtime()-start)*appearance.speed/100L)%4000L)/4000f
                delay(HomeFxPolicy.FRAME_DELAY_MS)
            }
        }
    }
    Canvas(modifier.onGloballyPositioned{coordinates->
        val rect=coordinates.boundsInWindow()
        visible=coordinates.isAttached&&rect.width>0f&&rect.height>0f&&rect.height>=coordinates.size.height*.35f
    }.testTag(if(running)"home-fx-running" else "home-fx-static")){
        val light=appearance.brightness/100f
        val thickness=appearance.thickness/100f
        val r=size.minDimension*.44f
        val center=Offset(size.width*.54f,size.height*.48f)
        drawCircle(Brush.radialGradient(listOf(tone.copy(alpha=.21f*light),tone.copy(alpha=0f)),center,r*1.18f),r*1.18f,center)
        drawCircle(tone.copy(alpha=.12f*light),r,center,style=Stroke(width=(12f*thickness).dp.toPx()))
        drawCircle(tone.copy(alpha=.35f*light),r*1.08f,center,style=Stroke(width=1.dp.toPx()))
        drawOval(tone.copy(alpha=.09f*light),Offset(size.width*.10f,size.height*.89f),Size(size.width*.82f,size.height*.075f))
        if(steadyGlow&&!running){
            drawCircle(tone.copy(alpha=.30f*light),r*.99f,center,style=Stroke(width=(6f*thickness).dp.toPx()))
            drawCircle(tone.copy(alpha=.50f*light),r*1.09f,center,style=Stroke(width=1.5.dp.toPx()))
        }
        if(running){
            val t=phase.floatValue
            val wave=(.5+.5*sin(t*2*PI)).toFloat()
            val rr=r*1.01f
            val origin=Offset(center.x-rr,center.y-rr)
            val extent=Size(rr*2,rr*2)
            // The charge layer surrounds the real car, not only the SOC
            // gauge. Keep it behind the vehicle image and theme-specific.
            if(mode==HomeFxMode.CHARGE){
                drawCircle(tone.copy(alpha=(.14f+wave*.16f)*light),r*1.035f,center,style=Stroke(width=(16f*thickness).dp.toPx()))
                repeat(10){i->
                    val a=(t+i*.618034f)%1f
                    val side=if(i%2==0)-1f else 1f
                    val x=center.x+side*r*(.76f+.10f*(i%3))
                    val y=center.y+r*(.86f-1.72f*a)
                    val fade=sin(a*PI).toFloat()
                    drawCircle(tone.copy(alpha=(fade*.8f*light).coerceIn(0f,1f)),((2f+2f*(1f-a))*thickness).dp.toPx(),Offset(x,y))
                }
            }
            when(theme){
                HomeFxTheme.HALO->{
                    drawCircle(tone.copy(alpha=(.16f+wave*.32f)*light),r*(.98f+wave*.07f),center,style=Stroke(width=((5f+wave*3f)*thickness).dp.toPx()))
                    drawCircle(tone.copy(alpha=(.18f+wave*.26f)*light),r*1.09f,center,style=Stroke(width=1.5.dp.toPx()))
                }
                HomeFxTheme.ARC->{
                    drawArc(tone.copy(alpha=.22f*light),-90f,360f,false,origin,extent,style=Stroke((7f*thickness).dp.toPx()))
                    repeat(3){i->drawArc(tone.copy(alpha=(.94f-i*.18f)*light),t*360f+i*120f-90f,if(mode==HomeFxMode.CHARGE)80f else 54f,false,origin,extent,style=Stroke(((if(mode==HomeFxMode.CHARGE)9f else 6f)*thickness).dp.toPx(),cap=StrokeCap.Round))}
                }
                HomeFxTheme.PULSE->{
                    repeat(8){i->
                        val a=(t+i/8f)*2*PI
                        val pos=Offset(center.x+rr*cos(a).toFloat(),center.y+rr*sin(a).toFloat())
                        drawCircle(tone.copy(alpha=(.34f+(i%3)*.18f)*light),((1.8f+(i%3)*.8f)*thickness).dp.toPx(),pos)
                    }
                }
                HomeFxTheme.OFF->Unit
            }
        }
    }
}
