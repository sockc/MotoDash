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
internal object HomeFxPolicy{
    const val FRAME_DELAY_MS=100L
    fun mode(scene:SmartHomeScene,e:SmartHomeEvidence?,current:Double?,aa:Boolean):HomeFxMode?{
        if(e==null||aa||e.aaConnected||!e.bmsLive||!e.monitorActive)return null
        if(e.chargeAwaitingObservation||e.chargePaused||e.chargeActive&&e.rideActive)return null
        if(scene==SmartHomeScene.CHARGING&&e.chargeActive&&e.motion==SmartHomeMotion.STATIONARY&&current?.let{it.isFinite()&&it < -0.5}==true)return HomeFxMode.CHARGE
        if(scene==SmartHomeScene.RIDING&&e.rideActive&&e.motion==SmartHomeMotion.MOVING&&!e.chargeActive)return HomeFxMode.RIDE
        if(scene in setOf(SmartHomeScene.PARKED,SmartHomeScene.PREPARING,SmartHomeScene.UNKNOWN)&&
            e.vehicleConnected&&e.vehicleRx&&e.motion==SmartHomeMotion.STATIONARY&&!e.rideActive&&!e.chargeActive)return HomeFxMode.STANDBY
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
    val allowed=remember(c){runCatching{Settings.Global.getFloat(c.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)>0f}.getOrDefault(false)}
    val phoneVisible by MonitorService.phoneVisible.collectAsState()
    val running=mode!=null&&theme!=HomeFxTheme.OFF&&resumed&&visible&&allowed&&phoneVisible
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
            when(theme){
                HomeFxTheme.HALO->{
                    drawCircle(tone.copy(alpha=(.16f+wave*.32f)*light),r*(.98f+wave*.07f),center,style=Stroke(width=((5f+wave*3f)*thickness).dp.toPx()))
                    drawCircle(tone.copy(alpha=(.18f+wave*.26f)*light),r*1.09f,center,style=Stroke(width=1.5.dp.toPx()))
                }
                HomeFxTheme.ARC->{
                    drawArc(tone.copy(alpha=.22f*light),-90f,360f,false,origin,extent,style=Stroke((7f*thickness).dp.toPx()))
                    repeat(3){i->drawArc(tone.copy(alpha=(.76f-i*.18f)*light),t*360f+i*120f-90f,54f,false,origin,extent,style=Stroke((6f*thickness).dp.toPx(),cap=StrokeCap.Round))}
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
