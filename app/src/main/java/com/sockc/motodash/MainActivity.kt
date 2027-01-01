package com.sockc.motodash

import android.content.Context

import kotlinx.coroutines.flow.update
import android.Manifest
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.os.PersistableBundle
import android.widget.Toast
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

private data class DashPalette(val mint:Color,val blue:Color,val bg:Color,val panel:Color,val muted:Color,val amber:Color,val ink:Color)
private val nightPalette=DashPalette(Color(0xff39d5a0),Color(0xff64a8ff),Color(0xff101419),Color(0xff1b242d),Color(0xffa2b0bc),Color(0xffffb95c),Color.White)
private val dayPalette=DashPalette(Color(0xff00694e),Color(0xff1b5e9c),Color(0xffe9edf0),Color(0xfffafbfc),Color(0xff4f5e68),Color(0xff985000),Color(0xff182027))
private val LocalPalette=staticCompositionLocalOf{nightPalette}
private val mint:Color @Composable get()=LocalPalette.current.mint
private val blue:Color @Composable get()=LocalPalette.current.blue
private val bg:Color @Composable get()=LocalPalette.current.bg
private val panel:Color @Composable get()=LocalPalette.current.panel
private val muted:Color @Composable get()=LocalPalette.current.muted
private val amber:Color @Composable get()=LocalPalette.current.amber
private val ink:Color @Composable get()=LocalPalette.current.ink
private val LocalDynamicMetricColors=staticCompositionLocalOf{true}
@Composable internal fun metricToneColor(t:MetricTone):Color=when(t){
    MetricTone.NORMAL->ink;MetricTone.GREEN->mint;MetricTone.BLUE->blue;MetricTone.ORANGE->amber
    MetricTone.YELLOW->if(LocalPalette.current==dayPalette)Color(0xff7d5e00)else Color(0xffedda57)
    MetricTone.RED->if(LocalPalette.current==dayPalette)Color(0xffae1820)else Color(0xffff767c)
    MetricTone.MUTED->muted
}
@Composable internal fun dynamicMetricColors():Boolean=LocalDynamicMetricColors.current
@Composable internal fun DashTheme(prefs:RidePreferences,content:@Composable ()->Unit){
    val p=if(prefs.day)dayPalette else nightPalette
    val c=LocalContext.current
    val metricPrefs=remember(c){c.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    var dynamic by remember(metricPrefs){mutableStateOf(metricPrefs.getBoolean("aa_dynamic_colors",true))}
    DisposableEffect(metricPrefs){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->if(k=="aa_dynamic_colors")dynamic=metricPrefs.getBoolean(k,true)}
        metricPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{metricPrefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val container=if(prefs.day)Color(0xffc7eadc) else Color(0xff174a3e)
    val onContainer=if(prefs.day)Color(0xff00382a) else Color(0xffb5f2db)
    val accentInk=if(prefs.day)Color.White else Color(0xff00382a)
    val base=if(prefs.day)lightColorScheme() else darkColorScheme()
    val colors=base.copy(primary=p.mint,onPrimary=accentInk,primaryContainer=container,onPrimaryContainer=onContainer,
        secondary=p.mint,onSecondary=accentInk,secondaryContainer=container,onSecondaryContainer=onContainer,
        tertiary=p.blue,onTertiary=if(prefs.day)Color.White else Color(0xff10263d),tertiaryContainer=container,onTertiaryContainer=onContainer,
        background=p.bg,surface=p.panel,onSurface=p.ink,onBackground=p.ink,surfaceVariant=p.bg,onSurfaceVariant=p.muted,
        outline=p.muted,outlineVariant=p.muted.copy(alpha=.28f),surfaceTint=p.mint,
        surfaceContainer=p.panel,surfaceContainerLow=p.panel,surfaceContainerHigh=p.bg,surfaceContainerHighest=p.bg,surfaceContainerLowest=p.panel)
    CompositionLocalProvider(LocalPalette provides p,LocalDynamicMetricColors provides dynamic){MaterialTheme(colorScheme=colors,shapes=Shapes(
        extraSmall=RoundedCornerShape(6.dp),small=RoundedCornerShape(9.dp),medium=RoundedCornerShape(12.dp),
        large=RoundedCornerShape(16.dp),extraLarge=RoundedCornerShape(20.dp)),content=content)}
}

// Presentation-only components. No live sample, connection or history mutation.
@Composable internal fun DetailDisclosure(title:String="说明",content:@Composable ()->Unit){
    var open by rememberSaveable{mutableStateOf(false)}
    Column(Modifier.fillMaxWidth()){
        Row(Modifier.fillMaxWidth().clickable{open=!open}.heightIn(min=40.dp).padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
            Text(title,Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
            Text(if(open)"−" else "+",fontSize=16.sp,color=MaterialTheme.colorScheme.primary)
        }
        if(open)Column(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=3.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){content()}
    }
}
@Composable internal fun UiHelp(message:String,title:String="说明")=DetailDisclosure(title){Text(message,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
@Composable private fun StatusLabel(label:String,good:Boolean=false){
    Surface(color=(if(good)mint else amber).copy(alpha=.13f),shape=RoundedCornerShape(7.dp)){
        Text(label,Modifier.padding(horizontal=7.dp,vertical=3.dp),fontSize=11.sp,color=if(good)mint else amber,maxLines=2)
    }
}
@Composable private fun Tabs(labels:List<String>,selected:Int,onSelect:(Int)->Unit){
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
        labels.forEachIndexed{i,label->FilterChip(selected==i,{onSelect(i)},label={Text(label,fontSize=12.sp)})}
    }
}
@Composable private fun NavGlyph(index:Int,selected:Boolean){
    val c=if(selected)MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(23.dp)){
        val u=size.width/24f
        fun pt(x:Float,y:Float)=Offset(x*u,y*u)
        fun line(x:Float,y:Float,a:Float,b:Float)=drawLine(c,pt(x,y),pt(a,b),1.8f*u,StrokeCap.Round)
        fun rect(x:Float,y:Float,w:Float,h:Float)=drawRoundRect(c,pt(x,y),Size(w*u,h*u),androidx.compose.ui.geometry.CornerRadius(2*u),style=Stroke(1.7f*u))
        when(index){
            0->{line(3f,10f,12f,3f);line(12f,3f,21f,10f);line(5f,9f,5f,21f);line(19f,9f,19f,21f);line(5f,21f,19f,21f);line(10f,21f,10f,15f);line(14f,21f,14f,15f);line(10f,15f,14f,15f)}
            1->{rect(3f,6f,17f,12f);line(22f,10f,22f,14f);line(7f,9f,7f,15f);line(10f,9f,10f,15f);line(13f,9f,13f,15f)}
            2->{line(4f,19f,20f,19f);line(6f,16f,6f,11f);line(12f,16f,12f,7f);line(18f,16f,18f,3f)}
            3->{line(12f,3f,12f,21f);line(12f,3f,19f,9f);line(19f,9f,5f,18f);line(5f,6f,19f,15f);line(19f,15f,12f,21f)}
            else->{drawCircle(c,7*u,pt(12f,12f),style=Stroke(1.8f*u));drawCircle(c,2.6f*u,pt(12f,12f),style=Stroke(1.8f*u));repeat(8){i->val a=i*Math.PI/4;val x=kotlin.math.cos(a).toFloat();val y=kotlin.math.sin(a).toFloat();line(12+7*x,12+7*y,12+10*x,12+10*y)}}
        }
    }
}
@Composable private fun DateField(label:String,value:String,modifier:Modifier=Modifier,change:(String)->Unit){
    val context=LocalContext.current
    OutlinedButton(modifier=modifier,onClick={
        val d=runCatching{java.time.LocalDate.parse(value)}.getOrDefault(java.time.LocalDate.now())
        android.app.DatePickerDialog(context,{_,y,m,day->change(java.time.LocalDate.of(y,m+1,day).toString())},d.year,d.monthValue-1,d.dayOfMonth).show()
    }){Column{Text(label,fontSize=10.sp);Text(value,fontSize=12.sp)}}
}
class MainActivity:ComponentActivity(){
    private var pendingAction:String?=null
    private var pendingAddress:String?=null
    private var pendingChannel:AntChannel?=null
    private var pendingFamily:BmsFamily?=null
    private var pendingJkVariant:String?=null
    private val prefs get()=getSharedPreferences("motodash",MODE_PRIVATE)
    private fun requiredBluetooth()=if(Build.VERSION.SDK_INT>=31)
        listOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun bluetoothGranted()=requiredBluetooth().all{checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED}
    private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val a=pendingAction; val addr=pendingAddress;val channel=pendingChannel;val family=pendingFamily;val variant=pendingJkVariant;pendingAction=null;pendingAddress=null;pendingChannel=null;pendingFamily=null;pendingJkVariant=null
        if(a!=null&&bluetoothGranted())send(a,addr,channel,family,variant)
    }
    private fun start(action:String,address:String?=null,channel:AntChannel?=null,family:BmsFamily?=null,jkVariant:String?=null){
        if(AssetControlledMigration.connectionBlocked(this)){Toast.makeText(this,"资产迁移验收中，采集暂停",Toast.LENGTH_SHORT).show();return}
        val required=mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        if(Build.VERSION.SDK_INT>=31)required+=requiredBluetooth()
        if(Build.VERSION.SDK_INT>=33)required+=Manifest.permission.POST_NOTIFICATIONS
        if(required.any{checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}){
            pendingAction=action;pendingAddress=address;pendingChannel=channel;pendingFamily=family;pendingJkVariant=jkVariant;permissions.launch(required.toTypedArray())
        }else send(action,address,channel,family,jkVariant)
    }
    private fun send(action:String,address:String?=null,channel:AntChannel?=null,family:BmsFamily?=null,jkVariant:String?=null){
        if(AssetControlledMigration.connectionBlocked(this)&&action !in listOf(MonitorService.STOP,VehicleProbeService.STOP)){Toast.makeText(this,"资产迁移验收中，采集暂停",Toast.LENGTH_SHORT).show();return}
        if(LocalBackup.state.value.busy||ConfigBackup.state.value.busy){Toast.makeText(this,"备份恢复中，请稍候",Toast.LENGTH_SHORT).show();return}
        val vehicle=action.startsWith("vehicle.")
        val target=if(vehicle)VehicleProbeService::class.java else MonitorService::class.java
        val i=Intent(this,target).setAction(action).putExtra("address",address).putExtra("characteristic",address).putExtra("ant_channel",channel?.name).putExtra("bms_family",family?.name).putExtra("bms_jk_variant",jkVariant)
        val needsForeground=if(vehicle)action==VehicleProbeService.SCAN||action==VehicleProbeService.CONNECT||action==VehicleProbeService.CONNECT_SAVED
            else action !in listOf(MonitorService.STOP,MonitorService.RESET,MonitorService.LOG_READ,MonitorService.LOG_STOP,MonitorService.OVERLAY_ON,MonitorService.OVERLAY_OFF)
        if(needsForeground)startForegroundService(i) else startService(i)
    }
    private fun toggleOverlay(opened:Boolean){
        if(opened){send(MonitorService.OVERLAY_OFF);return}
        if(!MonitorService.data.value.active)return
        if(!Settings.canDrawOverlays(this)){
            runCatching{startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+packageName)))}.onFailure{Toast.makeText(this,"请手动打开系统悬浮窗权限",Toast.LENGTH_SHORT).show()}
            Toast.makeText(this,"授权后返回并再次点击开启悬浮窗",Toast.LENGTH_LONG).show()
            return
        }
        send(MonitorService.OVERLAY_ON)
    }
    private fun loadSettings()=DashboardSettings.restore(prefs.getString("metric_order",null),prefs.getString("metric_hidden",null),prefs.getBoolean("auto_connect",true),prefs.getBoolean("stay_awake",true))
    private fun saveSettings(s:DashboardSettings){
        if(AssetControlledMigration.connectionBlocked(this))return
        prefs.edit().putString("metric_order",s.order.joinToString(","){it.name}).putString("metric_hidden",s.hidden.joinToString(","){it.name}).putBoolean("auto_connect",s.autoConnect).putBoolean("stay_awake",s.keepAwake).apply()
        if(s.keepAwake)window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        SessionStore.load(this)
        NoticeCenter.load(this)
        NoticePublisher.prepare(this)
        NoticeRouter.accept(intent)
        val initial=loadSettings()
        if(!AssetControlledMigration.connectionBlocked(this))saveSettings(initial)
        AssetControlledMigration.refresh(this)
        val savedAddress=prefs.getString("address",null)
        MonitorService.data.update{d->if(d.active)d else d.copy(chosen=savedAddress,antChannel=AntChannel.parse(savedAddress?.let{prefs.getString("ant_channel_"+SessionStore.pack(it),null)}),bmsFamily=BmsDeviceProfile.saved(this,savedAddress),bmsJkVariant=BmsDeviceProfile.savedVariant(this,savedAddress)?.name,bmsLink=if(d.bmsLink==BmsLinkState.SLEEPING||d.bmsLink==BmsLinkState.BLOCKED)d.bmsLink else BmsLinkState.IDLE,bmsRuntime=BmsRuntimeCounts()).withSavedJkIdentity(this,savedAddress)}
        setContent {
            var settings by remember{mutableStateOf(initial)}
            val d by MonitorService.data.collectAsState()
            val assetRevision by AssetCatalogService.revision.collectAsState()
            LaunchedEffect(assetRevision){if(AssetCaptureRuntime.ENABLED)settings=loadSettings()}
            val profile=remember(d.chosen,d.pack,assetRevision){if(AssetCaptureRuntime.ENABLED)AssetProjectionCache.engineKey(UnifiedEnergy.pack(d))else d.chosen?.let(SessionStore::pack)}
            var ridePrefs by remember(profile){mutableStateOf(if(AssetCaptureRuntime.ENABLED)AssetBatteryPreferences.read(this,UnifiedEnergy.pack(d))else RidePreferences.read(this,profile))}
            var phoneTheme by remember{mutableStateOf(prefs.getString("phone_theme",null)?:if(!prefs.contains("day_theme"))"auto" else if(ridePrefs.day)"day" else "night")}
            val day=when(phoneTheme){"day"->true;"night"->false;else->!isSystemInDarkTheme()}
            SideEffect{WindowCompat.getInsetsController(window,window.decorView).apply{isAppearanceLightStatusBars=day;isAppearanceLightNavigationBars=day}}
            val migration by AssetControlledMigration.state.collectAsState()
            DashTheme(ridePrefs.copy(day=day)){
                if(migration.running||migration.held||AssetControlledMigration.connectionBlocked(this)){
                    AssetControlledMaintenanceScreen(migration)
                }else{
                val vehicle by VehicleProbeService.state.collectAsState()
                val sessions by SessionStore.state.collectAsState()
                DashboardScreen(d,vehicle,sessions,settings,{settings=it;saveSettings(it)},ridePrefs,{ridePrefs=it;it.save(this,profile)},phoneTheme,{phoneTheme=it;prefs.edit().putString("phone_theme",it).apply()},
                    {startActivity(Intent(this,DemoActivity::class.java).putExtra("profile",profile))},
                    {toggleOverlay(d.overlay)},
                    {start(MonitorService.SCAN)},{addr,channel,family,variant->start(MonitorService.CONNECT,addr,channel,family,variant)},
                    {send(MonitorService.STOP)},{send(MonitorService.RESET)},
                    {index,count->send(MonitorService.LOG_READ,index.toString()+":"+count)},{send(MonitorService.LOG_STOP)},
                    {action,arg->if(action==VehicleProbeService.SCAN||action==VehicleProbeService.CONNECT||action==VehicleProbeService.CONNECT_SAVED)start(action,arg) else send(action,arg)},
                    {runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/sockc/MotoDash/releases/latest")))}})
                }
            }
        }
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent);setIntent(intent);NoticeRouter.accept(intent)
        if(intent.getBooleanExtra("wake_retry",false)&&MonitorService.phoneVisible.value){
            intent.removeExtra("wake_retry");AutoWake.request(this,WakeSource.PHONE,true)
        }
    }
    override fun onStart(){super.onStart();MonitorService.phoneVisible.value=true;AutoWake.request(this,WakeSource.PHONE,intent.getBooleanExtra("wake_retry",false));intent.removeExtra("wake_retry")}
    override fun onStop(){MonitorService.phoneVisible.value=false;AutoWake.phoneClosed();super.onStop()}
}
private fun fmt(v:Double?,digits:Int=1)=v?.let{String.format(Locale.US,"%."+digits+"f",it)}?:"—"
private fun formatBatteryTime(at:Long,pattern:String="MM-dd HH:mm:ss")=java.time.format.DateTimeFormatter.ofPattern(pattern).withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(at))
private fun batteryMode(b:Battery?)=when {
    b==null -> "未连接"
    b.power< -20 -> "充电"
    b.power>20 -> "放电"
    else -> "待机"
}
private data class Metrics(val b:Battery?,val speed:Double?,val d:Dashboard,val consumption:Double?,val prefs:RidePreferences=RidePreferences(),val demo:Boolean=false,val trip:SessionRecord?=null,val speedEstimated:Boolean=false,val batteryDisplay:BatteryDisplay?=null){
    val range=if(batteryDisplay!=null)batteryDisplay.range(consumption,prefs)else SessionStats.range(b?.remaining,consumption,prefs.nominalV,prefs.reserve,prefs.ratedAh)
    fun display(metric:DashMetric)=when(metric){
        DashMetric.RANGE -> fmt(range,0)+" km"
        DashMetric.DELTA -> (b?.delta?.toString()?:"—")+" mV"
        DashMetric.MOS -> b?.mosTemperature?.bmsTemperatureText()?:"—"
        DashMetric.VOLTAGE -> fmt(b?.voltage,2)+" V"
        DashMetric.CURRENT -> fmt(b?.current)+" A"
        DashMetric.CONSUMPTION -> fmt(consumption,0)+" Wh/km"
        DashMetric.DISTANCE -> fmt(d.km,2)+" km"
        DashMetric.ENERGY -> fmt(d.wh/1000,2)+" kWh"
    }
}
@Composable private fun Metric(name:String,value:String,modifier:Modifier=Modifier,color:Color=Color.Unspecified){
    Card(modifier=modifier,colors=CardDefaults.cardColors(containerColor=panel)){
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=7.dp)){
            val scale=LocalDensity.current.fontScale
            val numberSize=(maxWidth.value/(value.length.coerceAtLeast(1)*.61f*scale)).coerceIn(11f,19f)
            Column(Modifier.fillMaxWidth().heightIn(min=43.dp),verticalArrangement=Arrangement.Center){
                Text(name,fontSize=11.sp,color=muted,maxLines=2)
                Spacer(Modifier.height(2.dp))
                Text(value,fontSize=numberSize.sp,fontWeight=FontWeight.SemiBold,color=if(color==Color.Unspecified)ink else color,softWrap=true)
            }
        }
    }
}
@Composable private fun Gauge(title:String,value:String,unit:String,ratio:Float?,color:Color,modifier:Modifier=Modifier,compact:Boolean=false){
    val progress by animateFloatAsState(targetValue=ratio?.coerceIn(0f,1f)?:0f,label="gauge")
    val track=if(LocalPalette.current==dayPalette)Color(0xffd6e1e6) else Color(0xff34434d)
    Card(modifier=modifier,colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(horizontal=7.dp,vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Box(Modifier.fillMaxWidth().height(if(compact)92.dp else 120.dp),contentAlignment=Alignment.Center){
                Canvas(Modifier.fillMaxSize()){
                    val radius=(minOf(size.width,size.height)/2-5.dp.toPx()).coerceAtLeast(1f)
                    val center=Offset(size.width/2,size.height/2)
                    val origin=Offset(center.x-radius,center.y-radius)
                    val extent=Size(radius*2,radius*2)
                    val stroke=Stroke(5.dp.toPx(),cap=StrokeCap.Round)
                    drawArc(track,135f,270f,false,origin,extent,style=stroke)
                    if(ratio!=null&&progress>0f)drawArc(color,135f,270f*progress,false,origin,extent,style=stroke)
                    repeat(11){i->
                        val angle=Math.toRadians(135.0+27*i)
                        val dx=kotlin.math.cos(angle).toFloat();val dy=kotlin.math.sin(angle).toFloat()
                        drawLine(track,center+Offset(dx*radius*.79f,dy*radius*.79f),center+Offset(dx*radius*.87f,dy*radius*.87f),1.4.dp.toPx(),StrokeCap.Round)
                    }
                }
                Column(horizontalAlignment=Alignment.CenterHorizontally){
                    Text(value,fontSize=if(compact)24.sp else 29.sp,fontWeight=FontWeight.Bold,color=color,maxLines=1)
                    Text(unit,fontSize=11.sp,color=muted,maxLines=1)
                }
            }
            Text(title,color=muted,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}
@Composable private fun phoneMetricTone(m:Metrics,metric:DashMetric):Color{
    val enabled=dynamicMetricColors()
    val b=m.b
    val soc=m.batteryDisplay?.soc?:b?.soc?.toDouble()
    val t=when(metric){
        DashMetric.RANGE->if(m.range==null)MetricTone.MUTED else MetricColorEngine.soc(soc,b?.soc?.toDouble(),b==null,b?.protection?.let{it!=0L}==true,enabled)
        DashMetric.DELTA->MetricColorEngine.threshold(b?.delta?.toDouble(),m.prefs.deltaMv.toDouble(),Reminder.DELTA in m.d.reminders,enabled)
        DashMetric.MOS->MetricColorEngine.threshold(b?.mosTemperature?.toDouble(),m.prefs.temperatureC.toDouble(),Reminder.TEMP in m.d.reminders,enabled)
        DashMetric.CURRENT->MetricColorEngine.power(b?.power?.div(1000.0),10.0,enabled)
        DashMetric.VOLTAGE->if(b==null)MetricTone.MUTED else if(b.protection!=0L)MetricTone.RED else MetricTone.NORMAL
        else->MetricTone.NORMAL
    }
    return metricToneColor(t)
}
@Composable private fun GaugePair(m:Metrics,compact:Boolean){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Gauge(if(m.demo)"模拟速度" else if(m.speedEstimated)"预估时速" else (m.d.speedSource?.label?:"等待定位")+" 时速",fmt(m.speed,0),"km/h",m.speed?.div(120.0)?.toFloat(),Color(MetricColorEngine.speedArgb(m.speed,m.speedEstimated,dynamicMetricColors(),LocalPalette.current==dayPalette)),Modifier.weight(1f),compact)
        Gauge("电池功率 · "+batteryMode(m.b),fmt(m.b?.power?.div(1000.0),2),"kW",m.b?.let{abs(it.power)/10000f},metricToneColor(MetricColorEngine.power(m.b?.power?.div(1000.0),10.0,dynamicMetricColors())),Modifier.weight(1f),compact)
    }
}
@Composable private fun BatteryStrip(b:Battery?,selected:BatteryDisplay?=null,live:Boolean=b!=null,detailed:Boolean=false){
    val soc=if(selected!=null)selected.soc else b?.soc?.toDouble()
    val remaining=if(selected!=null)selected.remaining else b?.remaining
    val capacity=if(selected!=null)selected.capacity else b?.capacity
    val socTone=metricToneColor(MetricColorEngine.soc(soc,b?.soc?.toDouble(),!live||selected?.offline==true,b?.protection?.let{it!=0L}==true,dynamicMetricColors()))
    Card(colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                Text((if(selected?.estimated==true&&soc!=null)"≈" else "")+fmt(soc,if(selected?.estimated==true)1 else 0)+"%",fontSize=26.sp,fontWeight=FontWeight.Bold,color=socTone)
                if(detailed)Column(horizontalAlignment=Alignment.End){
                    Text(if(b?.family==BmsFamily.JK)if(selected?.estimated==true)"剩余 / 估算总容量" else "剩余 / BMS 满充容量" else "剩余容量 / 总容量",fontSize=11.sp,color=muted)
                    Text(fmt(remaining,1)+" / "+fmt(capacity,1)+" Ah",fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=socTone)
                }else Text(fmt(remaining)+" / "+fmt(capacity)+" Ah",fontSize=14.sp,color=socTone)
            }
            if(soc!=null)LinearProgressIndicator(progress={(soc/100).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),color=socTone,trackColor=bg)
            else Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0xff34434d)))
            if(selected!=null)Text(selected.source+" · "+selected.confidence.label+(if(selected.offline)" · 离线 "+(selected.at?.let{formatBatteryTime(it)}?:"—")else ""),fontSize=11.sp,color=muted)
            if(selected?.estimated==true&&b!=null&&(b.soc<=20||b.protection!=0L))Text("BMS 原始 "+b.soc+"% · 请以保护板安全状态为准",fontSize=11.sp,color=amber)
        }
    }
}
@Composable private fun MetricGrid(m:Metrics,settings:DashboardSettings,columns:Int){
    settings.visible.chunked(columns).forEach { metrics ->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            metrics.forEach{v->Metric(v.title,m.display(v),Modifier.weight(1f),phoneMetricTone(m,v))}
            repeat(columns-metrics.size){Spacer(Modifier.weight(1f))}
        }
    }
}
@Composable private fun DashboardPanel(m:Metrics,settings:DashboardSettings,wide:Boolean,onConnect:()->Unit){
    val b=m.b
    if(wide){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                GaugePair(m,true);BatteryStrip(b,m.batteryDisplay)
                if(!m.d.active)Button(onClick=onConnect,modifier=Modifier.fillMaxWidth()){Text("连接保护板")}
            }
            Column(Modifier.weight(1.08f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                MetricGrid(m,settings,3)
            }
        }
    }else{
        GaugePair(m,false);BatteryStrip(b,m.batteryDisplay);MetricGrid(m,settings,3)
        if(!m.d.active)Button(onClick=onConnect,modifier=Modifier.fillMaxWidth()){Text("连接保护板")}
    }
    m.d.reminders.forEach{Text(it.label+" · 请停车后核对 BMS",color=amber,fontSize=13.sp)}
    if(b!=null && b.protection!=0L)Text("BMS 报告保护状态，请停车核对原始设备信息",color=amber,fontSize=13.sp)
    UiHelp(if(m.range==null)"同一电池需累计至少 3 km 有效骑行数据才能估算续航。" else "历史电耗估算 · "+fmt(m.prefs.nominalV,0)+"V 标称 · 预留 "+m.prefs.reserve+"% · 仅供参考",if(m.range==null)"续航学习中" else "续航 · 估算")
}
@Composable private fun BatteryPanel(b:Battery?,wide:Boolean,live:Boolean=true,speed:Double?=null,prefs:RidePreferences=RidePreferences(),selected:BatteryDisplay?=null){
    if(b==null){Text("暂无电池数据，请连接保护板。",color=muted);return}
    Text("实时概览",fontWeight=FontWeight.Bold)
    BatteryStrip(b,selected,live,detailed=true)
    if(selected!=null)Text("可用能量 "+fmt(selected.usableWh(prefs)?.div(1000),2)+" kWh · 配置额定 "+fmt(prefs.ratedAh,1)+" Ah",fontSize=12.sp,color=muted)
    val enabled=dynamicMetricColors()
    fun alert(n:Double,metric:SurfaceMetric)=if(!live)MetricTone.MUTED else MetricColorEngine.batteryAlert(n,b.antWarning,b.antProtection,metric,prefs.deltaMv.toDouble(),prefs.temperatureC.toDouble(),false,enabled)
    val voltageTone=metricToneColor(if(live)MetricColorEngine.voltage(b.voltage,b.antWarning,b.antProtection)else MetricTone.MUTED)
    val loadTone=metricToneColor(MetricColorEngine.power(b.power.div(1000.0).takeIf{live},10.0,enabled))
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Metric("总电压",fmt(b.voltage,2)+" V",Modifier.weight(1f),voltageTone)
        Metric(if(b.current<0)"充入电流" else "放电电流",fmt(b.current,2)+" A",Modifier.weight(1f),loadTone)
        Metric(if(b.power<0)"充入功率" else "放电功率",fmt(b.power/1000.0,2)+" kW",Modifier.weight(1f),loadTone)
    }
    if(live){
        val charging=ChargingEstimate.compute(b,speed,selected)
        val discharge=if(b.current>0.5) (if(selected!=null)selected.remaining else b.remaining)?.div(b.current)?.times(60)?.takeIf{it.isFinite()&&it>=0} else null
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
            Metric(if(speed==null)"充入剩余（来源未知）" else "预计充电剩余",charging?.constantCurrentMinutes?.let{"${it/60}h ${it%60}min"}?:"—",Modifier.weight(1f))
            Metric("预计放电剩余",discharge?.let{fmt(it/60,1)+" h"}?:"—",Modifier.weight(1f))
        }
        Text("按当前电流估算，非保证时长",color=muted,fontSize=11.sp)
    }
    HorizontalDivider()
    Text("电芯",fontWeight=FontWeight.Bold)
    val min=b.cells.minOrNull();val max=b.cells.maxOrNull()
    fun ids(v:Int?)=if(min==max)"全部" else b.cells.mapIndexedNotNull{i,mv->if(mv==v)i+1 else null}.joinToString("/")
    if(b.cells.isNotEmpty()){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Metric("最低 "+(if(min==max)"" else "#")+ids(min),fmt(min?.div(1000.0),3)+" V",Modifier.weight(1f),if(min!=max)amber else ink)
            Metric("最高 "+(if(min==max)"" else "#")+ids(max),fmt(max?.div(1000.0),3)+" V",Modifier.weight(1f),if(min!=max)mint else ink)
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Metric("平均单体",fmt(b.cells.average()/1000,3)+" V",Modifier.weight(1f))
            Metric("电芯压差",b.delta.toString()+" mV",Modifier.weight(1f),metricToneColor(alert(b.delta.toDouble(),SurfaceMetric.DELTA)))
        }
        var sorted by rememberSaveable{mutableStateOf(false)}
        var picked by rememberSaveable{mutableIntStateOf(-1)}
        Row(verticalAlignment=Alignment.CenterVertically){Text("电芯 · ${b.cells.size} 串",fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
            FilterChip(!sorted,{sorted=false},label={Text("编号")});Spacer(Modifier.width(4.dp));FilterChip(sorted,{sorted=true},label={Text("电压")})}
        val cells=b.cells.withIndex().let{if(sorted)it.sortedWith(compareBy<IndexedValue<Int>>{it.value}.thenBy{it.index}) else it.toList()}
        CellVoltageChart(cells,picked){picked=it}
        BoxWithConstraints(Modifier.fillMaxWidth()){
            val cols=if(maxWidth.value/LocalDensity.current.fontScale>=390)5 else if(maxWidth.value/LocalDensity.current.fontScale>=300)4 else 3
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                cells.chunked(cols).forEach{row->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    row.forEach{cell->val color=if(min==max)ink else if(cell.value==min)amber else if(cell.value==max)mint else ink
                        Surface(Modifier.weight(1f).clickable{picked=cell.index},shape=RoundedCornerShape(8.dp),color=if(picked==cell.index)color.copy(alpha=.15f) else panel){
                            Column(Modifier.padding(6.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Text("#${cell.index+1}"+(if(min!=max&&cell.value==min)" 低" else if(min!=max&&cell.value==max)" 高" else ""),fontSize=11.sp,color=muted)
                                Text(fmt(cell.value/1000.0,3)+" V",fontSize=14.sp,color=color,fontWeight=FontWeight.SemiBold)
                                Text((if(cell.value>=b.cells.average())"+" else "")+fmt(cell.value-b.cells.average(),1)+" mV",fontSize=10.sp,color=muted)
                            }
                        }
                    };repeat(cols-row.size){Spacer(Modifier.weight(1f))}
                }}
            }
        }
        if(picked in b.cells.indices)Text("电芯 #${picked+1} · "+fmt(b.cells[picked]/1000.0,3)+" V · 相对平均 "+fmt(b.cells[picked]-b.cells.average(),1)+" mV",fontSize=12.sp,color=muted)
    }
    Text("温度",fontWeight=FontWeight.Bold)
    val temperatures=b.temperatures.mapIndexed{i,v->"T${i+1}" to v}+listOfNotNull(b.mosTemperature?.let{"MOS" to it},b.balanceTemperature?.let{"均衡" to it})
    temperatures.chunked(3).forEach{row->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        row.forEach{(label,value)->Metric(label,"$value °C",Modifier.weight(1f),metricToneColor(alert(value.toDouble(),if(label=="MOS")SurfaceMetric.MOS else SurfaceMetric.TEMP)))};repeat(3-row.size){Spacer(Modifier.weight(1f))}
    }}
    Text(if(b.family==BmsFamily.JK&&b.jk?.temperatureDataComplete!=true)"部分温度未知 · 最高温度 —" else "最高温度 "+(b.maxTemperature?.bmsTemperatureText()?:"—"),fontSize=12.sp,color=muted)
    HorizontalDivider()
    Text("运行状态",fontWeight=FontWeight.Bold)
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Metric("充电 MOS",mosLabel(b.chargeMos),Modifier.weight(1f))
        Metric("放电 MOS",mosLabel(b.dischargeMos),Modifier.weight(1f))
    }
    if(b.family==BmsFamily.ANT){
    Text("充电器类型报告 · "+BmsFlags.labels(b.warning).filter{it.endsWith("充电器")}.joinToString(" / ").ifEmpty{"无报告"},fontSize=12.sp)
    Text("均衡状态 · "+(if(BmsFlags.labels(b.warning).contains("均衡"))"BMS报告均衡" else "未报告均衡")+" · 原始状态 "+(b.extra.balanceState?:"未知"),fontSize=12.sp)
    }else if(b.family==BmsFamily.JK){
        Text("均衡状态 · "+(b.jk?.balanceLabel?:"未知")+" · 电流 "+fmt(b.jk?.balanceCurrent,3)+" A",fontSize=12.sp)
        b.jk?.ordinaryStatus?.takeIf{it.isNotEmpty()}?.let{Text("运行状态 · "+it.joinToString(" · "),fontSize=12.sp,color=muted)}
    }else Text("均衡状态 · "+(b.jbd?.balanceLabel?:"未知"),fontSize=12.sp)
    val observed=UnifiedBatteryStatus.reported(b)
    val alarms=observed.filter{it.startsWith("告警·")}
    val protections=observed.filter{it.startsWith("保护·")}
    if(b.family==BmsFamily.ANT){
        val running=BmsFlags.labels(b.antWarning and BmsFlags.alarmMask.inv())
        Text("运行状态 · "+running.joinToString(" · ").ifEmpty{"无报告"},fontSize=12.sp,color=muted)
    }
    Text(if(b.family!=BmsFamily.ANT)"独立告警位 · 未提供" else "告警 · "+alarms.joinToString(" · "){it.substringAfter("·")}.ifEmpty{"未观测"},fontSize=12.sp,color=if(alarms.isNotEmpty())amber else muted)
    Text("保护 · "+if(b.protectionKnown)protections.joinToString(" · "){it.substringAfter("·")}.ifEmpty{"未观测"} else "未知",fontSize=12.sp,color=if(protections.isNotEmpty())amber else muted)
    if(live&&observed.isNotEmpty())Text("请停车核对保护板告警或保护状态。",color=amber,fontSize=12.sp)
    HorizontalDivider()
    if(b.family==BmsFamily.JK){
        Text("循环次数 · "+(b.jk?.cycleCount?.toString()?:"—"),fontSize=12.sp)
        Text("厂商循环容量（参考） · "+fmt(b.jk?.cycleCapacity,3)+" Ah",fontSize=12.sp)
        Text("累计充放电计数暂不可用",fontSize=12.sp,color=muted)
    }else if(b.family==BmsFamily.JBD){Text("循环次数 · "+(b.jbd?.cycleCount?.toString()?:"—"),fontSize=12.sp);Text("累计充放电计数暂不可用",fontSize=12.sp,color=muted)}else{
        Text("累计数据",fontWeight=FontWeight.Bold)
        BatteryCumulative(b)
    }
    HorizontalDivider()
    Text("设备信息",fontWeight=FontWeight.Bold)
    Text("型号 / 硬件 / 固件：未验证",fontSize=12.sp,color=muted)
    Text("电芯串数 ${b.cells.size} · "+(when(b.family){BmsFamily.JK->"极空 JK · "+(b.jk?.variant?:"协议未知")+" · 实验性支持";BmsFamily.JBD->"嘉佰达 JBD · 实验性支持";BmsFamily.ANT->"电池类型 ID "+(b.extra.batteryType?:"未知")+" · BMS 类型 ID "+(b.extra.bmsType?:"未知")}),fontSize=12.sp)
    AdvancedBatteryDetails(b)
    DetailDisclosure("保护参数（只读）"){
        Text("保护阈值未验证；告警不是阈值配置。",fontSize=12.sp,color=muted)
    }
}
private fun mosLabel(v:Int)=when(v){0->"关闭";1->"开启";else->"未知"}
@Composable private fun CellVoltageChart(cells:List<IndexedValue<Int>>,picked:Int,onPick:(Int)->Unit){
    if(cells.isEmpty())return
    val low=cells.minOf{it.value};val high=cells.maxOf{it.value}
    val floor=(low-5).coerceAtLeast(0);val ceil=high+5
    val normal=blue;val minColor=amber;val maxColor=mint;val gridColor=muted.copy(alpha=.26f)
    Card(colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(8.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                Column(Modifier.height(94.dp),verticalArrangement=Arrangement.SpaceBetween){
                    Text(fmt(ceil/1000.0,3),fontSize=10.sp,color=muted)
                    Text(fmt((ceil+floor)/2000.0,3),fontSize=10.sp,color=muted)
                    Text(fmt(floor/1000.0,3),fontSize=10.sp,color=muted)
                }
                Canvas(Modifier.weight(1f).height(94.dp).pointerInput(cells){detectTapGestures{pt->
                    onPick(cells[(pt.x/size.width.coerceAtLeast(1)*cells.size).toInt().coerceIn(cells.indices)].index)
                }}){
                    val width=size.width/cells.size;val scale=(ceil-floor).coerceAtLeast(1)
                    repeat(3){i->val y=size.height*i/2;drawLine(gridColor,Offset(0f,y),Offset(size.width,y),1.dp.toPx())}
                    cells.forEachIndexed{i,cell->
                        val h=(size.height*(cell.value-floor)/scale).coerceIn(1f,size.height)
                        val color=if(low==high)normal else if(cell.value==low)minColor else if(cell.value==high)maxColor else normal
                        drawRect(color,Offset(i*width+width*.14f,size.height-h),Size(width*.72f,h))
                        if(picked==cell.index)drawRect(maxColor,Offset(i*width+width*.09f,0f),Size(width*.82f,size.height),style=Stroke(1.dp.toPx()))
                    }
                }
            }
            Text("V · 非零基线 · 点选查看",fontSize=10.sp,color=muted)
        }
    }
}
@Composable private fun TrendChart(title:String,unit:String,points:List<LivePoint>,value:(LivePoint)->Double?,color:Color,now:Long){
    val start=(now-LiveHistory.WINDOW_MS).coerceAtLeast(0)
    val trace=remember(points,start,now,title){
        var previous:Long?=null
        var missing=false
        var gaps=0
        val dots=points.filter{it.at in start..now}.mapNotNull{p->
            val v=value(p)?.takeIf{it.isFinite()}
            if(v==null){missing=true;null}else{
                val gap=previous?.let{p.at-it>2500L||missing}==true
                if(gap)gaps++
                previous=p.at;missing=false
                HistoryDot(p.at,v,gap)
            }
        }
        HistoryTrace(dots,dots.size,gaps)
    }
    var selected by remember{mutableStateOf<Long?>(null)}
    HistoryChart(title,unit,2,trace,HistoryWindow(start,now.coerceAtLeast(start+1)),selected,{selected=it},maxSnapMs=2500L,relativeTime=true)
}
@Composable private fun Trends(d:Dashboard,now:Long,wide:Boolean,retainedPause:MutableState<List<LiveDetailPoint>?>?=null){
    var windowMinutes by rememberSaveable{mutableIntStateOf(2)}
    var first by rememberSaveable{mutableStateOf(LiveMetric.SPEED.name)}
    var second by rememberSaveable{mutableStateOf(LiveMetric.POWER.name)}
    val localPause=remember{mutableStateOf<List<LiveDetailPoint>?>(null)}
    var paused by (retainedPause?:localPause)
    var full by rememberSaveable{mutableStateOf(false)}
    var selected by rememberSaveable{mutableStateOf<Long?>(null)}
    val data=paused?:d.extendedHistory
    val metrics=listOf(LiveMetric.valueOf(first))+listOfNotNull(LiveMetric.entries.firstOrNull{it.name==second&&it.name!=first})
    val end=data.lastOrNull()?.wall?:System.currentTimeMillis()
    val window=HistoryWindow(end-windowMinutes*60000L,end.coerceAtLeast(1L))
    val content:@Composable ()->Unit={
        Text(if(paused!=null)"已暂停查看" else "最近 $windowMinutes 分钟 · 实时数据，断开留空",fontSize=12.sp,color=muted)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            listOf(2,5,10,15).forEach{m->FilterChip(selected=m==windowMinutes,onClick={windowMinutes=m;selected=null},label={Text("$m 分钟")})}
            TextButton(onClick={paused=if(paused==null)d.extendedHistory.toList()else null;selected=null}){Text(if(paused==null)"暂停" else "继续")}
            TextButton(onClick={full=!full}){Text(if(full)"退出全屏" else "全屏")}
        }
        Text("主指标",fontSize=11.sp,color=muted)
        Row(Modifier.horizontalScroll(rememberScrollState())){LiveMetric.entries.forEach{m->FilterChip(selected=first==m.name,onClick={first=m.name},label={Text(m.label)})}}
        Text("对比指标",fontSize=11.sp,color=muted)
        Row(Modifier.horizontalScroll(rememberScrollState())){FilterChip(selected=second.isEmpty(),onClick={second=""},label={Text("关闭")});LiveMetric.entries.filter{it.name!=first}.forEach{m->FilterChip(selected=second==m.name,onClick={second=m.name},label={Text(m.label)})}}
        metrics.forEach{m->
            val trace=remember(data,m){
                val dots=mutableListOf<HistoryDot>();var previous:LiveDetailPoint?=null;var missing=false;var gaps=0
                data.forEach{p->val v=m.value(p);if(v==null||!v.isFinite())missing=true else {
                    val gap=previous?.let{p.at-it.at>2500||missing}==true
                    if(gap)gaps++;dots+=HistoryDot(p.wall,v,gap);previous=p;missing=false
                }}
                HistoryTrace(dots,dots.size,gaps)
            }
            HistoryChart(m.label,m.unit,m.digits,trace,window,selected,{selected=it},full,2500L)
        }
    }
    if(full)androidx.compose.ui.window.Dialog(onDismissRequest={full=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){content()}}
    }else content()
}
@Composable private fun SettingsPanel(s:DashboardSettings,update:(DashboardSettings)->Unit,prefs:RidePreferences,updatePrefs:(RidePreferences)->Unit,pack:String?,stopped:Boolean,demo:()->Unit,openRelease:()->Unit,page:String,navigate:(String)->Unit,phoneTheme:String,updateTheme:(String)->Unit,canReset:Boolean,onReset:()->Unit,rawBattery:Battery?,batteryDisplay:BatteryDisplay,liveBattery:Boolean){
    val groups=listOf("常规" to listOf("外观与屏幕","首页布局","手机仪表","Android Auto"),
        "监控" to listOf("定位与行程记录","通知与提醒"),
        "系统" to listOf("数据管理与备份","高级显示与演示","关于与更新"))
    if(page.isEmpty()){
        groups.forEach{(label,items)->
            Text(label,fontSize=12.sp,color=muted,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(start=4.dp,top=3.dp))
            Card(colors=CardDefaults.cardColors(containerColor=panel)){
                Column{
                    items.forEachIndexed{i,item->
                        if(i>0)HorizontalDivider(Modifier.padding(horizontal=10.dp),color=bg)
                        Row(Modifier.fillMaxWidth().clickable{navigate(item)}.heightIn(min=46.dp).padding(horizontal=11.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(item,fontSize=14.sp,modifier=Modifier.weight(1f))
                            val detail=when(item){"外观与屏幕"->when(phoneTheme){"day"->"浅色";"night"->"深色";else->"自动"};"电池参数"->fmt(prefs.nominalV,0)+"V · "+fmt(prefs.ratedAh,0)+"Ah";"关于与更新"->"V"+BuildConfig.VERSION_NAME;else->""}
                            if(detail.isNotEmpty())Text(detail,fontSize=11.sp,color=muted)
                            Text(" ›",fontSize=20.sp,color=muted)
                        }
                    }
                }
            }
        }
        return
    }
    if(page=="首页布局"){SmartHomeLayoutSettings{navigate("")};return}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        TextButton(onClick={navigate("")},contentPadding=PaddingValues(horizontal=4.dp,vertical=0.dp)){Text("‹ 返回",fontSize=13.sp)}
        Text(if(page=="仪表配置"||page=="动画配置")"Android Auto" else page,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
    }
    when(page){
        "外观与屏幕"->{
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                listOf("auto" to "自动","day" to "浅色","night" to "深色").forEach{(mode,label)->FilterChip(selected=phoneTheme==mode,onClick={updateTheme(mode)},label={Text(label)})}
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("屏幕常亮",Modifier.weight(1f),fontSize=14.sp);Switch(s.keepAwake,{update(s.copy(keepAwake=it))})}
        }
        "手机仪表"->PhoneMetricSettings(s,update)
        "Android Auto","仪表配置","动画配置"->{
            var animation by rememberSaveable{mutableStateOf(page=="动画配置")}
            val holder=rememberSaveableStateHolder()
            AaConfigurationMenu(animation){animation=it}
            holder.SaveableStateProvider(if(animation)"animation" else "instrument"){
                if(animation)SurfaceAnimationSettings()else{
                    DeviceDisclosure("车机连接与显示",AaMode.summary(LocalContext.current),"aa-display-options"){SurfaceProbePanel()}
                    // Keep all original instrument settings reachable within the same page.
                    DeviceDisclosure("独立电池计算",batteryDisplay.source,"aa-battery-engine"){
                        BatteryEnginePanel(pack,rawBattery,batteryDisplay,liveBattery,prefs)
                    }
                    Rc4SurfaceSettings()
                }
            }
        }
        "数据管理与备份"->RideSettings(prefs,updatePrefs,pack,stopped,demo,"backup")
        "通知与提醒"->{
            NoticeSettingsPanel(pack)
            DetailDisclosure("电池提醒阈值 · 当前电池"){RideSettings(prefs,updatePrefs,pack,stopped,demo,"alerts")}
        }
        "定位与行程记录"->{
            Rc4RideSettings()
            DetailDisclosure("仪表统计维护"){
                var confirmReset by rememberSaveable{mutableStateOf(false)}
                OutlinedButton(onClick={confirmReset=true},enabled=canReset,modifier=Modifier.fillMaxWidth()){Text("清空仪表统计")}
                Text("清空仪表统计不删除历史记录。",fontSize=11.sp,color=muted)
                if(confirmReset)AlertDialog(onDismissRequest={confirmReset=false},title={Text("清空仪表统计？")},
                    text={Text("仅清空当前仪表统计，不删除已保存历史。")},
                    confirmButton={TextButton(onClick={confirmReset=false;onReset()},enabled=canReset){Text("确认清空")}},
                    dismissButton={TextButton(onClick={confirmReset=false}){Text("取消")}})
            }
        }
        "高级显示与演示"->{DetailDisclosure("网页仪表"){WebDashboardPanel()};RideSettings(prefs,updatePrefs,pack,stopped,demo,"demo")}
        "关于与更新"->{Text("MotoDash V"+BuildConfig.VERSION_NAME,fontSize=20.sp,fontWeight=FontWeight.Bold);ReleasePanel(openRelease)}
    }
}
@Composable private fun PhoneMetricSettings(s:DashboardSettings,update:(DashboardSettings)->Unit){
    Text("仪表显示项目",fontWeight=FontWeight.Bold)
    Text("速度 / 功率 / 电量固定；其余可排序",fontSize=12.sp,color=muted)
    val latest by rememberUpdatedState(s)
    val commit by rememberUpdatedState(update)
    val step=with(LocalDensity.current){48.dp.toPx()}
    Text("长按右侧手柄拖动排序",fontSize=11.sp,color=muted)
    s.order.forEachIndexed{i,metric->key(metric){
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
            Checkbox(metric !in s.hidden,{update(s.toggle(metric))})
            Text(metric.title,Modifier.weight(1f),fontSize=14.sp)
            Canvas(Modifier.size(48.dp).pointerInput(metric,step){
                var distance=0f
                detectDragGesturesAfterLongPress(onDragStart={distance=0f},onDragEnd={distance=0f},onDragCancel={distance=0f}){change,drag->
                    change.consume();distance+=drag.y
                    if(kotlin.math.abs(distance)>=step){
                        val direction=if(distance>0)1 else -1
                        val next=latest.move(metric,direction)
                        if(next!=latest)commit(next)
                        distance-=direction*step
                    }
                }
            }){
                repeat(3){i->drawLine(Color.Gray,Offset(size.width*.32f,size.height*(.38f+i*.12f)),Offset(size.width*.68f,size.height*(.38f+i*.12f)),2.dp.toPx(),StrokeCap.Round)}
            }
        }
        HorizontalDivider(color=bg)
    }}
    OutlinedButton({update(s.copy(order=DashMetric.entries.toList(),hidden=emptySet()))},modifier=Modifier.fillMaxWidth()){Text("恢复默认仪表布局")}
 }
@Composable internal fun ClassicCarSettings(){
    Text("经典布局",fontWeight=FontWeight.Medium)
    val aaContext=LocalContext.current
    val aaPrefs=remember(aaContext){aaContext.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE)}
    var aaGrid by remember{mutableStateOf(aaPrefs.getBoolean("aa_grid",true))}
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FilterChip(selected=aaGrid,onClick={aaGrid=true;aaPrefs.edit().putBoolean("aa_grid",true).apply()},label={Text("六宫格")})
        FilterChip(selected=!aaGrid,onClick={aaGrid=false;aaPrefs.edit().putBoolean("aa_grid",false).apply()},label={Text("经典列表")})
    }
    UiHelp("停车后修改，断开并重连 Android Auto 后生效。车机字体、分屏及音乐由主机管理，兼容性因车机而异。")
 }
@Composable private fun ConnectionPanel(d:Dashboard,live:Boolean,onScan:()->Unit,onConnect:(String,AntChannel,BmsFamily?,String?)->Unit,onStop:()->Unit,
    detail:Boolean=true,onDetails:()->Unit={}){
    var selected by rememberSaveable{mutableStateOf(d.antChannel.name)}
    LaunchedEffect(d.chosen,d.antChannel){selected=d.antChannel.name}
    val channel=AntChannel.parse(selected)
    val badge=DevicePresentation.bms(d,live)
    val canStop=DevicePresentation.bmsCanStop(d)
    val transportConnected=DevicePresentation.bmsTransportConnected(d,live)
    val scanning=if(d.bmsLink==BmsLinkState.UNSPECIFIED)d.status.contains("扫描中") else d.bmsLink==BmsLinkState.SCANNING
    val savedName=d.devices.firstOrNull{it.address==d.chosen}?.name
    val deviceSummary=(if(d.chosen!=null)(savedName?:"已保存保护板") else "尚未选择保护板")+" · "+if(d.bmsFamily==BmsFamily.ANT)channel.title else d.bmsFamily.title
    var candidate by remember{mutableStateOf<Device?>(null)}
    var choice by remember{mutableStateOf<BmsFamily?>(null)}
    var jkChoice by remember{mutableStateOf<JkVariant?>(null)}
    DeviceCard("bms",if(d.chosen==null)"BMS 保护板" else if(d.bmsFamily==BmsFamily.ANT)"蚂蚁 BMS" else d.bmsFamily.title,badge,if(detail)deviceSummary else "",
        compactHeader=!detail,headerAction={
            when{
                canStop->DeviceQuickAction("bms",if(transportConnected)"断开" else "停止",if(transportConnected)"断开监控" else "停止监控",false,onStop)
                d.chosen!=null->DeviceQuickAction("bms","连接","连接上次设备",true){onConnect(d.chosen,channel,null,null)}
                else->DeviceQuickAction("bms","扫描","进入保护板设置扫描设备",true,onDetails)
            }
        }){
        if(detail)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            if(canStop)OutlinedButton(onClick=onStop,modifier=Modifier.weight(1f)){Text(if(transportConnected)"断开监控" else "停止监控",fontSize=13.sp)}
            else if(d.chosen!=null)Button(onClick={onConnect(d.chosen,channel,null,null)},modifier=Modifier.weight(1f)){Text("连接上次设备",fontSize=13.sp)}
            if(!canStop&&d.chosen==null)Button(onClick=onScan,modifier=Modifier.weight(1f)){Text("扫描设备",fontSize=13.sp)}
            else OutlinedButton(onClick=onScan,enabled=!scanning,modifier=Modifier.weight(1f)){Text(if(scanning)"扫描中…" else "扫描设备",fontSize=13.sp)}
        }
        if(!detail)DeviceDetailLink(deviceSummary,"BMS 设置","device-bms-settings",onDetails)
        if(detail&&DevicePresentation.bmsScanResults(d)){
            d.devices.forEach{device->
                OutlinedButton(onClick={candidate=device;choice=null;jkChoice=null},modifier=Modifier.fillMaxWidth()){
                    Text(device.name+" · "+(device.familyHint?.title?:"品牌待确认")+" · "+device.rssi+" dBm",fontSize=12.sp)}
            }
        }
        if(badge.tone==DeviceTone.WARNING)Text(d.status,fontSize=11.sp,color=amber)
        if(detail)Column(Modifier.fillMaxWidth().testTag("bms-channel"),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text("连接通道与详情",fontSize=14.sp,fontWeight=FontWeight.Medium)
            if(d.bmsFamily!=BmsFamily.ANT){
                Text(d.bmsFamily.title+" · "+if(d.bmsFamilyVerified)"协议响应已核验" else "等待协议核验",fontSize=12.sp,color=muted)
                d.bmsHardwareVersion?.let{Text((if(d.bmsJkIdentityHistorical)"历史硬件版本 " else "硬件版本 ")+it,fontSize=12.sp,color=muted)}
                if(d.bmsFamily==BmsFamily.JK){
                    Text("只读协议 · "+BmsDeviceProfile.variantTitle(BmsDeviceProfile.variant(d.bmsJkVariant)),fontSize=12.sp,color=muted)
                    d.bmsModel?.let{Text((if(d.bmsJkIdentityHistorical)"历史型号 " else "型号 ")+it,fontSize=12.sp,color=muted)}
                    d.bmsSoftwareVersion?.let{Text((if(d.bmsJkIdentityHistorical)"历史固件 " else "固件 ")+it,fontSize=12.sp,color=muted)}
                    d.bmsJkRefusal?.let{Text(it+" · 手动确认设备后可重试",fontSize=11.sp,color=amber)}
                    Text("JK02 24S/32S 实验性支持 · 固件与响应必须核验；JK04 未支持。",fontSize=11.sp,color=muted)
                }else Text("仅支持已核实的 JBD 只读协议；未完成实物验收。",fontSize=11.sp,color=muted)
            }else{
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilterChip(selected=channel==AntChannel.STANDARD,onClick={selected=AntChannel.STANDARD.name},label={Text("默认 FFE1")})
                FilterChip(selected=channel==AntChannel.A,onClick={selected=AntChannel.A.name},label={Text("备用 A")})
            }
            if(channel==AntChannel.A)Text("停车且未使用蓝牙屏时选 A；可能影响蓝牙屏，不用于升级。",fontSize=11.sp,color=amber)
            UiHelp("A：FFF3 发送 / FFF4 接收。通道按电池记忆，备用 B 不使用，以免影响充电器通信。","通道说明")
            if(d.active)Text("当前监控通道："+d.antChannel.title,fontSize=12.sp,color=muted)
            if(canStop&&d.chosen!=null&&(!live||channel!=d.antChannel))OutlinedButton(onClick={onConnect(d.chosen,channel,null,null)},modifier=Modifier.fillMaxWidth()){Text("按所选通道重新连接")}
            Text("只读采集；首次连接请退出蚂蚁 App。",fontSize=11.sp,color=muted)
            }
        }
    }
    candidate?.let{device->
        AlertDialog(onDismissRequest={candidate=null},title={Text("选择保护板品牌")},text={
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(device.name,fontSize=13.sp)
                Row(verticalAlignment=Alignment.CenterVertically){
                    RadioButton(choice==null,{choice=null},enabled=device.familyHint!=null,modifier=Modifier.testTag("bms-brand-auto"))
                    Text("自动识别 · "+(device.familyHint?.title?:"无品牌线索"))
                }
                listOf(BmsFamily.ANT,BmsFamily.JBD,BmsFamily.JK).forEach{f->Row(verticalAlignment=Alignment.CenterVertically){
                    RadioButton(choice==f,{choice=f},modifier=Modifier.testTag("bms-brand-"+f.name));Text(f.title)
                }}
                if((choice?:device.familyHint)==BmsFamily.JK){
                    Text("JK02 协议版本",fontSize=12.sp)
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        FilterChip(jkChoice==null,{jkChoice=null},label={Text("自动",fontSize=11.sp)},modifier=Modifier.testTag("jk-variant-auto"))
                        JkVariant.entries.forEach{v->FilterChip(jkChoice==v,{jkChoice=v},label={Text(if(v==JkVariant.JK02_24S)"24S" else "32S",fontSize=11.sp)},modifier=Modifier.testTag("jk-variant-"+v.name))}
                    }
                    Text("手选版本仍需匹配已核实固件，不支持未知或 JK04 协议。",fontSize=11.sp,color=muted)
                }
                Text("请确认是本机保护板。蓝牙服务与有效协议响应核验后才接收数据。",fontSize=11.sp,color=muted)
            }
        },confirmButton={TextButton(onClick={
            val f=choice?:device.familyHint
            if(f!=null){candidate=null;onConnect(device.address,channel,f,if(f==BmsFamily.JK)jkChoice?.name?:"AUTO" else null)}
        },enabled=choice!=null||device.familyHint!=null,modifier=Modifier.testTag("bms-brand-connect")){Text("连接")}},dismissButton={TextButton({candidate=null}){Text("取消")}})
    }
}
@Composable private fun AntDiagnosticPanel(d:Dashboard,now:Long){
    val q=d.diagnostics
    val context=LocalContext.current
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
        val age=(now-d.batteryAt).takeIf{d.batteryAt>0&&it>=0}
        val gpsFresh=d.active&&LiveHistory.fresh(now,q.gpsSampleAt)
        Text("连接尝试 ${q.attempts} · 失败 ${q.failures} · 读请求 ${q.requests}",fontSize=12.sp)
        Text("接收通知 ${q.notifications} · 有效实时帧 ${q.valid} · 实时载荷解析拒绝 ${q.rejected}",fontSize=12.sp)
        Text("阶段 ${q.stage} · MTU ${q.mtu?:"—"} · "+(when(d.bmsFamily){BmsFamily.ANT->"FFE1";BmsFamily.JBD->"JBD 特征";BmsFamily.JK->"JK FFE1 实例"})+" 属性 ${q.properties}",fontSize=12.sp)
        Text("通信通道 ${q.profile} · 订阅 ${q.subscription} · 候选 ${q.candidateCount} · 当前连接 RX ${q.linkNotifications} / 写回调 ${q.linkWriteCallbacks}",fontSize=12.sp)
        if(q.events.isNotEmpty())Text(q.events.takeLast(4).joinToString("\n"),fontSize=11.sp,color=muted)
        Text("实时帧年龄 "+(age?.let{fmt(it/1000.0)+" 秒"}?:"—")+"；超过 3 秒不显示实时值",fontSize=12.sp)
        Text("GPS 定位精度 "+fmt(q.gpsAccuracy?.toDouble()?.takeIf{gpsFresh})+" m · 速度精度 ±"+fmt(q.gpsSpeedAccuracy?.toDouble()?.takeIf{gpsFresh})+" km/h",fontSize=12.sp)
        if(q.lastFailure.isNotBlank())Text("最近失败："+q.lastFailure,fontSize=12.sp,color=muted)
        if(d.bmsFamily==BmsFamily.JK){
            Text("JK 原始接收帧不进入诊断；仅记录状态与计数。",fontSize=11.sp,color=muted)
        }else{
            Row(verticalAlignment=Alignment.CenterVertically){Text("本机原始收发捕获",Modifier.weight(1f));Switch(q.capture,{enabled->MonitorService.data.update{it.copy(diagnostics=it.diagnostics.copy(capture=enabled&&it.active))}},enabled=d.active)}
            Text("停车开启 · 最近64条/每条256字节 · 本机保存；含隐私，停止监控即关闭。",fontSize=11.sp,color=muted)
            Text("已捕获 ${q.trace.size} 条",fontSize=12.sp)
        }
        OutlinedButton({
            val clip=ClipData.newPlainText("MotoDash BMS 诊断",UnifiedConnectionDiagnostics.bms(d))
            if(Build.VERSION.SDK_INT>=33)clip.description.extras=PersistableBundle().apply{putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true)}
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            Toast.makeText(context,"已复制，请检查隐私信息",Toast.LENGTH_SHORT).show()
        },modifier=Modifier.fillMaxWidth()){Text("复制 BMS 诊断报告")}
        TextButton({MonitorService.data.update{it.copy(diagnostics=it.diagnostics.copy(trace=emptyList()))}}){Text("清空捕获")}
    }
}
@Composable private fun VehicleCandidatePanel(v:VehicleState){
    var now by remember{mutableLongStateOf(SystemClock.elapsedRealtime())}
    LaunchedEffect(Unit){while(true){now=SystemClock.elapsedRealtime();delay(300)}}
    val d by MonitorService.data.collectAsState()
    val ss=v.candidate
    val live=ss.fresh(now).takeIf{v.connected&&v.subscriptions.isNotEmpty()}
    val gpsRef by MonitorService.gpsReference.collectAsState()
    val gps=gpsRef?.takeIf{it.fresh(now)}?.kmh
    Card(colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text("小牛车速 · 实车验证",fontWeight=FontWeight.Bold,color=amber)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Column(Modifier.weight(1f)){Text("原车 km/h",fontSize=12.sp,color=muted);Text(live?.toString()?:"—",fontSize=36.sp,fontWeight=FontWeight.Bold)}
                Column(Modifier.weight(1f)){Text("手机 GPS km/h",fontSize=12.sp,color=muted);Text(fmt(gps,1),fontSize=36.sp,fontWeight=FontWeight.Bold)}
            }
            Text("有效 "+ss.valid+" · 归零 "+ss.zero+" · 校验拒绝 "+ss.rejected+" · 其他 "+ss.other,fontSize=12.sp)
            Text("对比 "+ss.pairs+" 帧 · 平均绝对差 "+fmt(ss.mae,2)+" km/h",fontSize=12.sp)
            Text("平均通知间隔 "+fmt(ss.meanInterval,0)+" ms · GPS 样本年龄 "+(ss.latestReferenceAge?.toString()?:"—")+" ms",fontSize=12.sp)
            Text("FX 低速已验证，高速待验证；双源可对照 GPS。停车操作。",fontSize=11.sp,color=muted)
        }
    }
}

@Composable private fun VehiclePanel(v:VehicleState,action:(String,String?)->Unit,detail:Boolean=true,onDetails:()->Unit={}){
    val context=LocalContext.current
    val prefs=remember(context){context.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    val badge=DevicePresentation.vehicle(v)
    val scanning=v.status.contains("扫描小牛蓝牙")
    val savedAddress=prefs.getString(VehicleProbeService.SAVED_ADDRESS,null)
    val deviceSummary=v.selectedName?:prefs.getString(VehicleProbeService.SAVED_NAME,null)?:"未选择车辆"
    DeviceCard("vehicle","原车车辆",badge,if(detail)deviceSummary else "",
        compactHeader=!detail,headerAction={
            when{
                v.active->DeviceQuickAction("vehicle",if(v.connected)"断开" else "停止","断开小牛",false){action(VehicleProbeService.STOP,null)}
                savedAddress!=null->DeviceQuickAction("vehicle","连接","连接上次车辆",true){action(VehicleProbeService.CONNECT_SAVED,null)}
                else->DeviceQuickAction("vehicle","扫描","进入原车设置扫描车辆",true,onDetails)
            }
        }){
        if(detail)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            if(v.active)OutlinedButton(onClick={action(VehicleProbeService.STOP,null)},modifier=Modifier.weight(1f)){Text("断开小牛",fontSize=13.sp)}
            else if(savedAddress!=null)Button(onClick={action(VehicleProbeService.CONNECT_SAVED,null)},modifier=Modifier.weight(1f)){Text("连接上次车辆",fontSize=13.sp)}
            if(!v.active&&savedAddress==null)Button(onClick={action(VehicleProbeService.SCAN,null)},modifier=Modifier.weight(1f)){Text("扫描并连接",fontSize=13.sp)}
            else OutlinedButton(onClick={action(VehicleProbeService.SCAN,null)},enabled=!scanning,modifier=Modifier.weight(1f)){Text(if(scanning)"扫描中…" else "扫描小牛车辆",fontSize=13.sp)}
        }
        if(!detail)DeviceDetailLink(deviceSummary,"原车设置","device-vehicle-settings",onDetails)
        if(detail&&v.active&&!v.connected&&!v.discovering&&!scanning&&savedAddress!=null&&!DevicePresentation.vehicleScanResults(v.status))TextButton(onClick={action(VehicleProbeService.CONNECT_SAVED,null)}){Text("重连已保存车辆")}
        if(detail&&DevicePresentation.vehicleScanResults(v.status))v.devices.forEach{d->
            OutlinedButton(onClick={action(VehicleProbeService.CONNECT,d.address)},enabled=!v.discovering,modifier=Modifier.fillMaxWidth()){
                Text(d.name+" · "+d.rssi+" dBm"+if(d.address==v.selectedAddress)" · 当前选择" else "",fontSize=12.sp)
            }
        }
        if(badge.tone==DeviceTone.WARNING)Text(v.status,fontSize=11.sp,color=amber)
        if(detail)NiuSmartInitPanel(v,action)
    }
}

@Composable private fun VehicleAdvancedPanel(v:VehicleState,action:(String,String?)->Unit){
    val context=LocalContext.current
    var expanded by rememberSaveable{mutableStateOf(false)}
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
    VehicleCandidatePanel(v)
    if(v.characteristics.isNotEmpty()){
        Text("发现 "+v.characteristics.size+" 个特征 · 原车速度已接入",color=muted,fontSize=12.sp)
        TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起 GATT 详情" else "查看全部 GATT 特征")}
        val rows=if(expanded)v.characteristics else v.characteristics.filter{it.notify||it.indicate}
        rows.forEach{c->
            Card(colors=CardDefaults.cardColors(containerColor=panel)){
                Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Text(c.uuid,fontSize=11.sp,fontWeight=FontWeight.Medium)
                    Text("服务 "+c.service,fontSize=10.sp,color=muted)
                    Text(c.label,fontSize=11.sp,color=muted)
                    v.channels[c.key]?.let{rx->Text("系统回调 新 ${rx.modern} / 旧 ${rx.legacy} · 保留 ${rx.accepted}",fontSize=11.sp,color=muted)}
                    if(v.connected&&(c.notify||c.indicate)){
                        if(c.key in v.subscriptions)OutlinedButton(onClick={action(VehicleProbeService.UNSUBSCRIBE,c.key)},enabled=!v.pending){Text("停止监听")}
                        else OutlinedButton(onClick={action(VehicleProbeService.SUBSCRIBE,c.key)},enabled=VehicleDiagnostics.canSubscribe(c.key,v.subscriptions)&&!v.pending){Text("被动监听")}
                    }
                }
            }
        }
        if(rows.isEmpty())Text("未发现监听特征，查看 GATT 详情。",color=muted,fontSize=12.sp)
        Text("已接收 "+v.received+" 帧 · 保留最近 "+v.frames.size+" 帧",fontSize=13.sp)
        v.frames.takeLast(4).asReversed().forEach{f->
            Text("+"+f.elapsedMs+"ms · "+f.length+" B · GPS "+fmt(f.gpsKmh,1)+" · 候选 "+(f.candidateKmh?:"—")+" km/h",fontSize=11.sp,color=muted)
            Text(f.hex.take(96)+if(f.hex.length>96)"…" else "",fontSize=12.sp)
        }
        OutlinedButton(onClick={action(VehicleProbeService.CLEAR,null)},modifier=Modifier.fillMaxWidth()){Text("清空监听数据")}
    }
    OutlinedButton(onClick={copyDeviceReport(context,"MotoDash 本地车辆诊断",UnifiedConnectionDiagnostics.vehicle(v))},modifier=Modifier.fillMaxWidth()){Text("复制诊断报告")}
    Text("只订阅通知，不发送车辆写指令。原始数据仅在本机查看，复制报告不包含原始报文。",color=muted,fontSize=11.sp)
    }
}

/** The overview is intentionally compact; detailed configuration is routed
 * inside the existing Device tab. Navigation has no service side effects. */
@Composable internal fun DeviceOverview(d:Dashboard,vehicle:VehicleState,live:Boolean,settings:DashboardSettings,update:(DashboardSettings)->Unit,
    onScan:()->Unit,onConnect:(String,AntChannel,BmsFamily?,String?)->Unit,onStop:()->Unit,onVehicle:(String,String?)->Unit,now:Long,openAa:()->Unit,onViewBattery:()->Unit={},focus:String?=null,onFocused:()->Unit={},
    parentScroll:ScrollState?=null){
    val context=LocalContext.current
    val assets=rememberAssetCatalog()
    var page by rememberSaveable{mutableStateOf("")}
    var initialVehicle by remember{mutableStateOf<AssetId?>(null)}
    var overviewOffset by rememberSaveable{mutableIntStateOf(0)}
    fun open(kind:String){
        if(page.isEmpty())overviewOffset=parentScroll?.value?:0
        if(kind=="aa"){page="";openAa()}
        else if(kind.startsWith("asset-detail:")){initialVehicle=runCatching{AssetId.parse(kind.substringAfter(':'))}.getOrNull();page="assets"}
        else if(kind in setOf("vehicle","bms","wake","presence","diagnostics","assets","cloud")){initialVehicle=null;page=kind}
    }
    LaunchedEffect(focus){if(focus!=null){onFocused();open(focus)}}
    LaunchedEffect(page){parentScroll?.scrollTo(if(page.isEmpty())overviewOffset else 0)}
    BackHandler(page.isNotEmpty()){page=""}
    val title=when(page){
        "vehicle"->"原车设置";"bms"->"BMS 设置";"wake"->"连接权限"
        "presence"->"智能唤醒";"diagnostics"->"高级诊断";"assets"->"资产管理";"cloud"->"云端车辆"
        else->"设备"
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            if(page.isNotEmpty())TextButton({page=""},modifier=Modifier.testTag("device-detail-back"),contentPadding=PaddingValues(horizontal=4.dp)){Text("‹ 返回")}
            Text(title,Modifier.weight(1f),fontSize=if(page.isEmpty())20.sp else 16.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            DeviceStatusIcons(d,vehicle,live,::open,"device-connection")
        }
        when(page){
            "vehicle"->VehiclePanel(vehicle,onVehicle)
            "bms"->{
                ConnectionPanel(d,live,onScan,onConnect,onStop)
                BmsPhoneConnectionSettings(settings,update,d.chosen)
            }
            "wake"->DeviceAutoWakePanel()
            "presence"->SmartPresencePanel()
            "diagnostics"->DeviceDiagnosticsDetail(d,vehicle,onVehicle,now)
            "cloud"->{val pack=if(AssetCaptureRuntime.ENABLED)UnifiedEnergy.pack(d)else d.pack?:d.chosen?.let(SessionStore::pack)
                NiuCloudDetails(NiuCloudScope.resolve(context,assets,pack),NiuCloudPolicy.blocks(d,live),live)}
            "assets"->if(assets!=null){
                AssetManagementLive(assets,vehicleEditorIdle(d,vehicle),onViewBattery,
                    d.devices.map{AssetDiscoveredDevice(HardwareKind.BMS,it.name,it.address,it.familyHint)}+vehicle.devices.map{AssetDiscoveredDevice(HardwareKind.VEHICLE_BLE,it.name,it.address)},initialVehicle)
            }else{
                AssetControlledMigrationPanel(!d.active&&!vehicle.active&&!d.aaConnected&&!AutoWake.carVisible.value)
            }
            else->{
                VehiclePanel(vehicle,onVehicle,detail=false,onDetails={open("vehicle")})
                ConnectionPanel(d,live,onScan,onConnect,onStop,detail=false,onDetails={open("bms")})
                DeviceCard("aa","Android Auto",DevicePresentation.aa(d.aaConnected)){
                    DeviceDetailLink(AaMode.summary(context),"车机显示设置","device-aa-settings",openAa)
                }
                DeviceWakeQuickRows(settings,update,{open("wake")},{open("presence")})
                Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=panel),shape=RoundedCornerShape(14.dp)){
                    Column(Modifier.fillMaxWidth().padding(horizontal=11.dp,vertical=3.dp)){
                        DeviceLink("云端车辆","只读电量 / 车况",tag="device-cloud"){open("cloud")}
                        DeviceLink("资产管理",if(assets!=null)"车辆 / 电池 / 硬件" else "启用多资产管理",tag="device-assets"){open("assets")}
                        DeviceLink("高级诊断","连接 / 资产恢复",tag="device-diagnostics"){open("diagnostics")}
                    }
                }
            }
        }
    }
}
@Composable private fun BmsPhoneConnectionSettings(settings:DashboardSettings,update:(DashboardSettings)->Unit,chosen:String?){
    val c=LocalContext.current
    val bms=AutoWake.saved(c)
    val vehicle=AutoWake.vehicle(c)
    var mode by remember(bms,chosen,vehicle){mutableStateOf(AutoWake.phoneMode(c,bms))}
    Card(Modifier.fillMaxWidth().testTag("bms-phone-mode"),colors=CardDefaults.cardColors(containerColor=panel),shape=RoundedCornerShape(14.dp)){
        Column(Modifier.fillMaxWidth().padding(horizontal=11.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text("自动连接设置",fontSize=14.sp,fontWeight=FontWeight.SemiBold)
            DeviceSwitch("手机自动连接",settings.autoConnect,{update(settings.copy(autoConnect=it));AutoWake.phoneConfigChanged()},tag="bms-phone-auto")
            if(bms==null)Text("请先保存保护板",fontSize=11.sp,color=muted)
            else if(vehicle==null)Text("未绑定车辆 · 使用直接连接",fontSize=12.sp,color=muted)
            else{
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    BmsPhoneMode.entries.forEach{item->
                        FilterChip(selected=mode==item,enabled=settings.autoConnect,onClick={AutoWake.setPhoneMode(c,bms,item);mode=AutoWake.phoneMode(c,bms)},
                            label={Text(item.title,fontSize=12.sp)},modifier=Modifier.testTag("bms-phone-mode-"+item.name))
                    }
                }
                Text(mode.description,fontSize=11.sp,color=muted)
                Text("仅影响手机打开 Dash；后台智能唤醒和 AA 保持独立。",fontSize=11.sp,color=muted)
            }
        }
    }
}
@Composable private fun DeviceWakeQuickRows(settings:DashboardSettings,update:(DashboardSettings)->Unit,openWake:()->Unit,openPresence:()->Unit){
    Card(Modifier.fillMaxWidth().testTag("device-auto-wake"),colors=CardDefaults.cardColors(containerColor=panel),shape=RoundedCornerShape(14.dp)){
        Column(Modifier.fillMaxWidth().padding(horizontal=11.dp,vertical=5.dp)){
            Text("自动连接与唤醒",fontSize=14.sp,fontWeight=FontWeight.SemiBold)
            DeviceSwitch("手机启动自动连接",settings.autoConnect,{update(settings.copy(autoConnect=it))},tag="wake-phone")
            DeviceCarWakeSwitch()
            HorizontalDivider(color=MaterialTheme.colorScheme.onSurface.copy(alpha=.08f))
            SmartPresenceQuickSwitch(openPresence)
            DeviceLink("后台权限与定位",tag="device-wake-permissions",onClick=openWake)
        }
    }
}
@Composable private fun DeviceDiagnosticsDetail(d:Dashboard,vehicle:VehicleState,onVehicle:(String,String?)->Unit,now:Long){
    val context=LocalContext.current
    Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=panel),shape=RoundedCornerShape(14.dp)){
        Column(Modifier.fillMaxWidth().padding(horizontal=11.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            LaunchedEffect(context){SurfaceProbeDiagnostics.load(context)}
            Text("脱敏状态快照 · 不包含原始报文和凭据",fontSize=11.sp,color=muted)
            OutlinedButton(onClick={
                copyDeviceReport(context,"MotoDash 全部诊断",UnifiedConnectionDiagnostics.report(context))
            },modifier=Modifier.fillMaxWidth()){Text("复制全部诊断",fontSize=13.sp)}
            DeviceDisclosure("BMS 高级诊断",tag="diag-bms"){AntDiagnosticPanel(d,now)}
            DeviceDisclosure("原车高级诊断",tag="diag-vehicle"){VehicleAdvancedPanel(vehicle,onVehicle)}
            DeviceDisclosure("Smart BLE 初始化诊断",tag="diag-smart"){NiuInitializationDiagnostics(vehicle)}
            DeviceDisclosure("Android Auto 车机诊断",tag="diag-aa"){SurfaceDiagnosticsPanel()}
            DeviceDisclosure("自动唤醒诊断",tag="diag-wake"){DeviceWakeDiagnostics()}
            DeviceDisclosure("资产迁移预检",tag="diag-asset-preflight"){AssetPreflightPanel(!d.active&&!vehicle.active)}
            if(AssetRuntimeCutover.usesAssetPaths)DeviceDisclosure("资产采集与恢复",tag="diag-asset-cutover"){AssetControlledMigrationPanel(!d.active&&!vehicle.active&&!d.aaConnected)}
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun DashboardScreen(d:Dashboard,vehicle:VehicleState,sessions:SessionHistory,settings:DashboardSettings,update:(DashboardSettings)->Unit,prefs:RidePreferences,updatePrefs:(RidePreferences)->Unit,phoneTheme:String,updateTheme:(String)->Unit,onDemo:()->Unit,onOverlay:()->Unit,onScan:()->Unit,onConnect:(String,AntChannel,BmsFamily?,String?)->Unit,onStop:()->Unit,onReset:()->Unit,onReadLogs:(Int,Int)->Unit,onStopLogs:()->Unit,onVehicle:(String,String?)->Unit,openRelease:()->Unit){
    var now by remember{mutableLongStateOf(SystemClock.elapsedRealtime())}
    LaunchedEffect(Unit){while(true){now=SystemClock.elapsedRealtime();delay(500)}}
    var tab by rememberSaveable{mutableIntStateOf(0)}
    val displayNow=maxOf(now,SystemClock.elapsedRealtime())
    val b=UnifiedEnergy.live(d,UnifiedEnergy.pack(d),displayNow)
    val speed=DisplaySpeed.value(d,displayNow)
    val speedEstimated=DisplaySpeed.estimated(d,displayNow)!=null
    val combined=remember(sessions.rows,d.session){SessionStats.combined(sessions.rows,d.session)}
    val chosenPack=remember(d.chosen){d.chosen?.let(SessionStore::pack)}
    val pack=if(AssetCaptureRuntime.ENABLED)UnifiedEnergy.pack(d)else d.pack?:chosenPack
    val context=LocalContext.current
    val assetCatalog=rememberAssetCatalog()
    val assetHistory=rememberAssetHistory(assetCatalog,sessions)
    if(AssetCaptureRuntime.ENABLED&&assetCatalog==null){Text("正在核验资产身份…");return}
    val offline by produceState<Pair<String?,OfflineBattery?>?>(null,pack,b!=null,d.bmsFamily){value=pack to if(b==null)withContext(Dispatchers.IO){BatterySnapshotStore.read(context,pack,d.bmsFamily)}else null}
    val cachedBattery=offline?.takeIf{b==null&&it.first==pack}?.second?.takeIf{it.battery.family==d.bmsFamily}
    val learning by RangeLearningStore.state.collectAsState()
    val rangeKey=AssetProjectionCache.rangeKey(pack)
    val rangeProfile=remember(learning,rangeKey){RangeLearningStore.prediction(context,rangeKey,System.currentTimeMillis())}
    val consumption=UnifiedEnergy.overall(rangeProfile,sessions.rows,d.session,pack).consumption
    val trip=d.tripLive?.takeIf{it.pack==pack}
    val engineStates by BatteryEngineStore.state.collectAsState()
    val engineMode by BatteryEngineStore.modeRevision.collectAsState()
    val enginePack=AssetProjectionCache.engineKey(pack)
    LaunchedEffect(enginePack){BatteryEngineStore.load(context,enginePack)}
    val rawAt=if(b!=null)System.currentTimeMillis()-(displayNow-d.batteryAt).coerceAtLeast(0L)else cachedBattery?.capturedAt
    val selectedBattery=remember(engineStates,engineMode,b,cachedBattery,enginePack,rawAt){BatteryEngineStore.display(context,enginePack,b?:cachedBattery?.battery,rawAt,b!=null)}
    val m=Metrics(b,speed,d,consumption,prefs,trip=trip,speedEstimated=speedEstimated,batteryDisplay=selectedBattery)
    var full by rememberSaveable{mutableStateOf(false)}
    val conf=LocalConfiguration.current
    val wide=conf.screenWidthDp>conf.screenHeightDp&&conf.screenWidthDp>=480
    val labels=listOf("首页","电池","统计","设备","设置")
    var homeMonitor by key("home-monitor-page-v2"){rememberSaveable{mutableStateOf(HomeMonitorPage.OVERVIEW)}}
    val liveCurveState=rememberSaveableStateHolder()
    // Pause snapshots are actual samples, held only in memory and cleared when the pack changes.
    val liveCurvePause=remember(pack){mutableStateOf<List<LiveDetailPoint>?>(null)}
    BackHandler(tab==0&&homeMonitor!=HomeMonitorPage.OVERVIEW){homeMonitor=HomeMonitorPage.OVERVIEW}
    val vehicleName=assetCatalog?.let{a->a.selection.vehicle?.let{a.name(AssetRef(AssetKind.VEHICLE,it))}?:"未选择车辆"}
        ?:vehicle.selectedName?:context.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_NAME,null)?:"我的车辆"
    val multiVehicle=(assetCatalog?.vehicles?.count{it.archivedAt==null}?:0)>1
    var deviceFocus by remember{mutableStateOf<String?>(null)}
    fun openDevice(kind:String){deviceFocus=kind;tab=3}
    var batteryTab by rememberSaveable{mutableIntStateOf(0)}
    val pageControls=remember(tab,batteryTab,pack){PanelControls()}
    val rideHistoryFilter=rememberSaveable(saver=HistoryFilterState.Saver){HistoryFilterState(HistoryDateSelection.day(java.time.LocalDate.now()))}
    val chargeHistoryFilter=rememberSaveable(saver=HistoryFilterState.Saver){HistoryFilterState(HistoryDateSelection.day(java.time.LocalDate.now()))}
    var statsAssetVehicle by rememberSaveable{mutableStateOf<String?>(null)}
    var statsAssetBattery by rememberSaveable{mutableStateOf<String?>(null)}
    val currentAssetVehicle=assetCatalog?.selection?.vehicle?.value
    var lastStatsSelection by rememberSaveable{mutableStateOf<String?>(null)}
    LaunchedEffect(currentAssetVehicle){
        if(currentAssetVehicle!=null&&currentAssetVehicle!=lastStatsSelection){lastStatsSelection=currentAssetVehicle;statsAssetVehicle=currentAssetVehicle;statsAssetBattery=null;rideHistoryFilter.resetPage()}
    }
    var statsTab by rememberSaveable{mutableIntStateOf(0)}
    val statsScrolls=List(4){rememberScrollState()}
    var statsSettings by remember(tab){mutableStateOf(false)}
    var logTab by rememberSaveable(pack){mutableIntStateOf(0)}
    var healthTab by rememberSaveable(pack){mutableIntStateOf(0)}
    val mainScrolls=key(pack){List(3){rememberScrollState()}}
    val healthScrolls=key(pack,"health"){List(4){rememberScrollState()}}
    val logScrolls=key(pack,"logs"){List(3){rememberScrollState()}}
    val batteryScrolls=mainScrolls+healthScrolls[healthTab.coerceIn(0,3)]+logScrolls[logTab.coerceIn(0,2)]
    val bills by ChargeBills.state.collectAsState()
    val links by ChargeGrouping.state.collectAsState()
    LaunchedEffect(Unit){ChargeBills.load(context);ChargeGrouping.load(context)}
    val liveCharge=remember(combined,d.session,links,bills){
        d.session?.takeIf{it.kind==SessionKind.CHARGE}?.let{active->
            ChargeContinuity.group(combined,links,bills.keys).firstOrNull{active.id in ChargeContinuity.rawIds(it)}?:active
        }
    }
    var settingsPage by rememberSaveable{mutableStateOf("")}
    var settingsFromDevice by rememberSaveable{mutableStateOf(false)}
    var settingsFromNotice by rememberSaveable{mutableStateOf(false)}
    var noticeOpen by rememberSaveable{mutableStateOf(false)}
    var noticeDetail by remember{mutableStateOf<NoticeEntry?>(null)}
    var noticeSessionOnly by remember{mutableStateOf(false)}
    val noticeState by NoticeCenter.state.collectAsState()
    val noticeRequest by NoticeRouter.requested.collectAsState()
    fun openNotice(n:NoticeEntry){NoticeCenter.read(context,n.id);noticeSessionOnly=false;noticeDetail=n}
    LaunchedEffect(noticeRequest){
        val id=noticeRequest
        if(id!=null){
            NoticeCenter.load(context);full=false;homeMonitor=HomeMonitorPage.OVERVIEW;tab=0;noticeOpen=true;noticeDetail=null
            NoticeCenter.resolveNotice(id)?.let{openNotice(it)}
            NoticeRouter.requested.value=null
        }
    }
    fun closeSettings(){
        settingsPage=""
        if(settingsFromDevice){settingsFromDevice=false;tab=3}
        else if(settingsFromNotice){settingsFromNotice=false;tab=0;noticeOpen=true}
    }
    BackHandler(tab==4&&settingsPage.isNotEmpty()){closeSettings()}
    val scroll=rememberScrollState()
    LaunchedEffect(tab,settingsPage,homeMonitor){scroll.scrollTo(0)}
    if(noticeOpen){
        LaunchedEffect(Unit){withContext(Dispatchers.IO){NoticeCenter.reconcileHistorical(context)}}
        NoticeInbox(noticeState,pack.takeIf{b!=null},{noticeOpen=false;noticeDetail=null},{openNotice(it)},
            {NoticeCenter.allRead(context)},{noticeOpen=false;noticeDetail=null;batteryTab=4;logTab=1;tab=1},
            {noticeOpen=false;noticeDetail=null;settingsFromNotice=true;settingsPage="通知与提醒";tab=4},assetCatalog,assetHistory,{ids->NoticeCenter.readRows(context,ids)})
        noticeDetail?.let{n->
            val focus=n.focus
            if(n.kind.category==NoticeCategory.CAPACITY&&!noticeSessionOnly)CapacityPromptDialog(n,pack,b!=null,{noticeDetail=null},{noticeSessionOnly=true},
                if(n.pack==pack&&assetCatalog==null){{noticeDetail=null;noticeOpen=false;batteryTab=3;healthTab=2;tab=1}}else null)
            else if(NoticeRules.isCounterCompensation(n)&&n.sessionId==null)CounterCompensationDetailDialog(n,assetCatalog,assetHistory,pack,onBatteryOpened={noticeDetail=null;noticeOpen=false;batteryTab=2;tab=1}){noticeDetail=null}
            else if(focus!=null)EventInspectorDialog(n.pack,focus,n.sessionId,noticeText=n.detail){noticeDetail=null}
            else if(n.sessionId!=null)NoticeSessionDialog(n,combined,bills,links){noticeDetail=null}
            else AlertDialog(onDismissRequest={noticeDetail=null},title={Text(n.title)},text={Text(n.detail+"\n"+homeTime(n.at))},
                confirmButton={TextButton(onClick={noticeDetail=null}){Text("关闭")}},
                dismissButton={if(n.kind.category==NoticeCategory.DEVICE)TextButton(onClick={noticeDetail=null;noticeOpen=false;tab=3}){Text("设备页")}})
        }
        return
    }
    if(full){RideFullscreen(m){full=false};return}
    Scaffold(containerColor=bg,bottomBar={if(!wide)NavigationBar(containerColor=panel){
        labels.forEachIndexed{i,label->NavigationBarItem(selected=tab==i,onClick={if(i==0){homeMonitor=HomeMonitorPage.OVERVIEW};if(i!=tab){settingsFromDevice=false;settingsFromNotice=false;tab=i}},icon={NavGlyph(i,tab==i)},label={Text(label,fontSize=11.sp)})}
    }}){inset->
        Row(Modifier.fillMaxSize().padding(inset)){
            if(wide)NavigationRail(containerColor=panel){labels.forEachIndexed{i,label->NavigationRailItem(selected=tab==i,onClick={if(i==0){homeMonitor=HomeMonitorPage.OVERVIEW};if(i!=tab){settingsFromDevice=false;settingsFromNotice=false;tab=i}},icon={NavGlyph(i,tab==i)},label={Text(label,fontSize=10.sp)})}}
            if(tab==1){
                val activePack=pack
                val activeB=b
                val activeSpeed=speed
                val originalCached=cachedBattery
                val originalDisplay=selectedBattery
                val currentDashboard=d
                val viewing=assetCatalog?.selection?.let{it.viewedBattery?:it.monitoredBattery}
                val sources=if(viewing!=null&&assetHistory!=null)assetHistory.index.sourceKeys(viewing)else emptyList()
                var pickedSource by rememberSaveable(viewing?.value){mutableStateOf<String?>(null)}
                val viewPack=if(assetCatalog!=null)pickedSource?.takeIf{it in sources}?:activePack?.takeIf{it in sources}?:sources.firstOrNull()else activePack
                val viewLive=activeB!=null&&viewPack==activePack&&(assetCatalog==null||viewing==assetCatalog.selection.monitoredBattery)
                val b=activeB.takeIf{viewLive}
                val speed=if(assetCatalog==null)activeSpeed else activeSpeed.takeIf{viewLive}
                val pack=viewPack
                val offlineView by produceState<OfflineBattery?>(null,viewPack,viewLive,currentDashboard.bmsFamily){
                    value=if(assetCatalog!=null&&!viewLive&&viewPack!=null)withContext(Dispatchers.IO){BatterySnapshotStore.read(context,viewPack,currentDashboard.bmsFamily.takeIf{viewPack==activePack})}else null
                }
                val cachedBattery=if(assetCatalog==null)originalCached else offlineView?.takeIf{viewPack!=activePack||it.battery.family==currentDashboard.bmsFamily}
                val viewEngine=if(assetCatalog!=null)viewing?.let(AssetModelKeys::engine)else pack
                val historicalLegacy=viewPack!=null&&assetHistory?.index?.legacy?.containsKey(viewPack)==true
                val shownEngine=if(historicalLegacy)viewPack else viewEngine
                val displayRawAt=if(viewLive)rawAt else cachedBattery?.capturedAt
                val selectedBattery=if(assetCatalog==null)originalDisplay else if(historicalLegacy)BatteryEngineStore.display(context,shownEngine,cachedBattery?.battery,displayRawAt,false) else if(viewPack!=sources.firstOrNull()&&!viewLive)BatteryEngine.display(null,cachedBattery?.battery,displayRawAt,BatterySource.BMS,false)
                    else BatteryEngineStore.display(context,viewEngine,b?:cachedBattery?.battery,displayRawAt,viewLive)
                val legacyPrefs=prefs
                var assetPrefs by remember(viewEngine){mutableStateOf(if(assetCatalog==null)legacyPrefs else AssetBatteryPreferences.forBattery(context,viewing,assetCatalog))}
                val prefs=if(assetCatalog==null)legacyPrefs else assetPrefs
                val onPrefs:(RidePreferences)->Unit=if(assetCatalog==null)updatePrefs else {p->assetPrefs=p;p.save(context,viewEngine)}
                val foreignBoard=(b?:cachedBattery?.battery)?.family?.let{it!=BmsFamily.ANT}==true||(viewPack==activePack&&currentDashboard.bmsFamily!=BmsFamily.ANT)
                LaunchedEffect(foreignBoard){if(foreignBoard&&logTab==0)logTab=2}
                val d=if(assetCatalog==null||viewLive)currentDashboard else currentDashboard.copy(battery=null,batteryAt=0,session=null,tripLive=null,logs=AntLogPage(),pack=pack)
                val charge=liveCharge.takeIf{viewLive}
                val localLogScrolls=if(assetCatalog!=null)key(pack,"assetlogs"){List(3){rememberScrollState()}}else logScrolls
                val localHealthScrolls=if(assetCatalog!=null)key(pack,"assethealth"){List(4){rememberScrollState()}}else healthScrolls
                val localScrolls=if(assetCatalog!=null)key(pack,"assetpages"){List(3){rememberScrollState()}}+localHealthScrolls[healthTab.coerceIn(0,3)]+localLogScrolls[logTab.coerceIn(0,2)]else batteryScrolls
                var batterySettings by remember(pack,batteryTab){mutableStateOf<String?>(null)}
                val batteryControls=remember(pageControls,viewPack){PanelControls()}
                val batteryChargeFilter=rememberSaveable(viewPack,saver=HistoryFilterState.Saver){HistoryFilterState(HistoryDateSelection.all())}
                var batteryRawSourceOpen by remember(viewing){mutableStateOf(false)}
                val batteryMenu=when(batteryTab){
                    0->listOf(PanelMenuItem("电池参数"){batterySettings="battery"},PanelMenuItem("电池提醒"){batterySettings="alerts"})
                    1->listOf(PanelMenuItem("电价设置"){batterySettings="price"})+historyMenu(batteryControls,true)
                    2->listOf(PanelMenuItem("续航与电池参数"){batterySettings="battery"},PanelMenuItem("独立计算设置"){batterySettings="engine"},PanelMenuItem("刷新采样分析",viewPack!=null){batteryControls.command="energy-refresh"},PanelMenuItem("复制电池能量诊断",viewPack!=null){batteryControls.command="energy-diagnostic"})
                    3->listOf(PanelMenuItem("电池提醒阈值"){batterySettings="alerts"}) + when(healthTab){0->listOf(PanelMenuItem("生成电池检测报告",batteryControls.reportAvailable){batteryControls.command="battery-report"});2->listOf(PanelMenuItem("导出容量检测报告 CSV",batteryControls.capacityAvailable){batteryControls.command="capacity-report-csv"});else->emptyList()}
                    else->emptyList()
                }+if(assetCatalog!=null&&sources.size>1)listOf(PanelMenuItem("原始历史来源"){batteryRawSourceOpen=true})else emptyList()
                if(batteryRawSourceOpen&&assetCatalog!=null&&sources.size>1)AssetBatterySourceDialog(sources,pack,{pickedSource=it},{batteryRawSourceOpen=false})
                batterySettings?.let{section->AlertDialog(onDismissRequest={batterySettings=null},title={Text(when(section){"battery"->"电池参数";"alerts"->"电池提醒";"engine"->"独立电池计算";else->"电价设置"})},text={
                    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){
                        when(section){
                            "price"->ElectricityPriceSettings()
                            "engine"->BatteryEnginePanel(shownEngine,b?:cachedBattery?.battery,selectedBattery,b!=null,prefs,readOnly=historicalLegacy)
                            else->RideSettings(prefs,onPrefs,viewEngine,!d.active&&!vehicle.active,onDemo,section)
                        }
                    }
                },confirmButton={TextButton(onClick={batterySettings=null}){Text("关闭")}})}
                Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal=10.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            if(assetCatalog!=null)AssetBatteryPicker(assetCatalog,compact=true,showLabel=false)
                            else Text("电池 "+(pack?.takeLast(8)?:"未选择"),fontSize=19.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                        Box(Modifier.widthIn(max=100.dp)){StatusLabel(if(b!=null)"BMS 在线" else if(cachedBattery!=null)"历史快照" else "BMS 离线",b!=null)}
                        PanelTools(batteryMenu)
                    }
                    val stamp=if(b!=null)System.currentTimeMillis()-(displayNow-d.batteryAt).coerceAtLeast(0L) else cachedBattery?.capturedAt
                    BatteryHeaderMetadata(assetCatalog?.let(::assetBatteryViewLabel),stamp?.let{"更新 "+formatBatteryTime(it)}?:"尚无读取记录",muted)
                    if(assetCatalog!=null){
                        // The recovery card already disappears after a verified confirmation; unresolved users retain it.
                        AssetLegacyRecoveryCard(assetCatalog,!currentDashboard.active&&!vehicle.active&&!currentDashboard.aaConnected)
                    }
                    BatteryPages(Modifier.weight(1f),pack,batteryTab,localScrolls,bg,{batteryTab=it},subHeader={p->
                        if(p==3)StatsSectionTabs(listOf("概览","电芯","容量","修正"),healthTab,"battery-health"){healthTab=it}
                        if(p==4)if(foreignBoard)BatterySectionTabs(listOf("报警历史","采样/事件"),(logTab-1).coerceIn(0,1),"battery-log",bg,{logTab=it+1})else BatterySectionTabs(listOf("BMS日志","报警历史","采样/事件"),logTab,"battery-log",bg,{logTab=it})
                    }){selectedPage->
                        when(selectedPage){
                            0->{BatteryPanel(b?:cachedBattery?.battery,wide,b!=null,speed,prefs,selectedBattery)
                                DetailDisclosure("独立计算与 BMS 对照"){BatteryEnginePanel(shownEngine,b?:cachedBattery?.battery,selectedBattery,b!=null,prefs,readOnly=historicalLegacy)}
                            }
                            1->{ChargingPanel(b,speed,session=charge,selected=selectedBattery)
                                val counterBattery=b?:cachedBattery?.battery
                                counterBattery?.counters?.chargeAh?.let{value->
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Text("BMS 累计充入 · "+(if(b!=null)"实时" else "历史"),Modifier.weight(1f),fontSize=12.sp,color=muted)
                                        Text(fmt(value,2)+" Ah",fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=if(b!=null)mint else muted)
                                    }
                                    Text("保护板累计值含可能的回充，不等于外部充电总量。",fontSize=11.sp,color=muted)
                                }
                                if(assetCatalog==null)SessionPanel(sessions,combined,d.session,pack,true,controls=batteryControls,dateFilter=batteryChargeFilter,batteryCharge=true)
                                else if(assetHistory!=null&&viewing!=null)SessionPanel(sessions,assetHistory.records,d.session,null,true,assetHistory,AssetHistoryFilter(battery=viewing),batteryControls,batteryChargeFilter,batteryCharge=true)
                            }
                            2->{BatteryEnergyPanel(pack,b?:cachedBattery?.battery,b!=null,displayRawAt,combined,d.tripLive,d.session,sessions.loaded,bills,links,batteryControls,assetCatalog!=null,assetHistory,viewing)
                                if(assetCatalog==null)Rc4RangePanel(d,prefs,pack,cachedBattery);CapacityPanel(b,pack,sessions,d.session,prefs,selectedBattery)
                            }
                            3->key(pack,healthTab){when(healthTab){
                                0->{BatteryHealthOverview(b?:cachedBattery?.battery,prefs.ratedAh){healthTab=it}
                                    if(assetHistory!=null&&viewing!=null)AssetBatteryAggregate(assetHistory,viewing)
                                    BatteryReportPanel(pack,b?:cachedBattery?.battery,b!=null,cachedBattery?.capturedAt,prefs,batteryControls)}
                                1->BatteryHealthPanel(b,pack)
                                2->if(pack!=null)IndependentCapacityPanel(b,pack,prefs.ratedAh,batteryControls)else Text("请先选择电池",color=muted)
                                3->if(pack!=null)CorrectionStatsPanel(pack)else Text("请先选择电池",color=muted)
                            }}
                            4->{
                                key(logTab){when(logTab){
                                    0->if(foreignBoard)Text("此保护板不支持 BMS 内部历史日志。采样与事件仍可查看。",color=muted,fontSize=12.sp)else AntLogPanel(d.logs,b!=null,pack,onReadLogs,onStopLogs)
                                    1->AlarmHistoryPanel(pack,b)
                                    2->{BatteryEngineEvents(shownEngine);BatteryTelemetryPanel(pack,scroll=localLogScrolls[2])}
                                }}
                            }
                        }
                    }
                }
            }else Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal=10.dp,vertical=6.dp).then(if(tab==2||(tab==0&&homeMonitor==HomeMonitorPage.OVERVIEW))Modifier else Modifier.verticalScroll(scroll)),verticalArrangement=Arrangement.spacedBy(6.dp)){
                if(tab==0&&homeMonitor!=HomeMonitorPage.OVERVIEW)
                    HomeMonitorHeader(homeMonitor,DevicePresentation.bms(d,b!=null),{homeMonitor=HomeMonitorPage.OVERVIEW},{homeMonitor=it})
                else if(tab!=0&&tab!=3&&(tab!=4||settingsPage.isEmpty()))Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                    Text(if(tab==4)"设置" else labels[tab],fontSize=20.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    if(tab==2){
                        HistoryDateNavigator(rideHistoryFilter.selection,pageControls.filterReady,{pageControls.filterOpen=true},rideHistoryFilter::select,Modifier.weight(1.8f))
                        PanelTools(listOf(PanelMenuItem("定位与行程记录"){statsSettings=true})+historyMenu(pageControls,false))
                    }else if(tab!=4)Box(Modifier.widthIn(max=130.dp)){StatusLabel(if(b!=null)"BMS 在线 · "+batteryMode(b) else d.status,b!=null)}
                }
                when(tab){
                    0->when(homeMonitor){
                        HomeMonitorPage.INSTRUMENT->{
                        DashboardPanel(m,settings,wide,{tab=3})
                        
                        TripSummary(m.trip,m.d.tripLive?.id==m.trip?.id&&m.trip!=null)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Button(onClick={full=true},modifier=Modifier.weight(1f)){Text("全屏仪表")}
                            OutlinedButton(onClick=onOverlay,enabled=d.active||d.overlay,modifier=Modifier.weight(1f)){Text(if(d.overlay)"关闭悬浮窗" else "开启悬浮窗")}
                        }
                        if(d.overlayStatus.isNotEmpty())Text(d.overlayStatus,fontSize=11.sp,color=muted)
                        ChargingPanel(b,speed,session=liveCharge,onOpen={batteryTab=1;tab=1},selected=selectedBattery)
                        }
                        HomeMonitorPage.CURVES->liveCurveState.SaveableStateProvider("home-curves"){
                            Column(Modifier.fillMaxWidth().testTag("home-live-curves-content"),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                Trends(d,displayNow,wide,liveCurvePause)
                            }
                        }
                        HomeMonitorPage.OVERVIEW->{
                        val scopeVehicle=assetCatalog?.selection?.vehicle
                        val scopeBattery=assetCatalog?.selection?.monitoredBattery
                        val assetScoped=AssetCaptureRuntime.ENABLED&&scopeVehicle!=null&&scopeBattery!=null&&assetHistory!=null
                        val all=remember(combined,trip,assetHistory,scopeVehicle,scopeBattery,assetScoped){
                            val raw=(listOfNotNull(trip)+combined).distinctBy{it.id}
                            if(!AssetCaptureRuntime.ENABLED)raw else if(assetScoped)
                                assetHistory!!.index.rows(raw).filter{it.owner.confirmed&&it.owner.vehicle==scopeVehicle&&it.owner.battery==scopeBattery}.map{it.record}
                            else emptyList()
                        }
                        val batteryTitle=scopeBattery?.let{assetCatalog?.name(AssetRef(AssetKind.BATTERY,it))}?.takeIf{AssetCaptureRuntime.ENABLED}
                        val assetKey=if(AssetCaptureRuntime.ENABLED)listOf(scopeVehicle?.value,scopeBattery?.value,pack).joinToString(":") else pack
                        val cloudScope=NiuCloudScope.resolve(context,assetCatalog,pack)
                        val cloudPresentation=rememberNiuCloudHome(cloudScope,NiuCloudPolicy.blocks(d,b!=null))
                        HomeOverview(HomeData(d,vehicle,vehicleName,pack,b,cachedBattery,selectedBattery,m.range,speed,speedEstimated,prefs,trip,liveCharge,sessions,all,bills,links,noticeState.unread,noticeState.rows,multiVehicle,
                            batteryTitle=batteryTitle,assetScoped=assetScoped,assetKey=assetKey,observationAt=displayNow,vehicleId=scopeVehicle,batteryId=scopeBattery,cloudSoc=cloudPresentation?.soc,cloudLegacyWitness=cloudScope?.witness?.takeIf{cloudScope?.vehicle==null},cloudScope=cloudScope,cloudCharge=cloudPresentation?.charge,catalog=assetCatalog),
                            onDevices={tab=3},onBattery={batteryTab=0;tab=1},onEnergy={batteryTab=2;tab=1},
                            onCharge={batteryTab=1;tab=1},onRide={statsTab=0;tab=2},
                            onAlarms={batteryTab=4;logTab=1;tab=1},onInstrument={homeMonitor=HomeMonitorPage.INSTRUMENT},onOverlay=onOverlay,onNotices={noticeOpen=true},onDeviceFocus=::openDevice,onCurves={homeMonitor=HomeMonitorPage.CURVES},
                            onCapacity={batteryTab=3;healthTab=2;tab=1})
                        }
                    }
                    2->Column(Modifier.fillMaxWidth().weight(1f).testTag("statistics-history-content"),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        if(statsSettings)AlertDialog(onDismissRequest={statsSettings=false},title={Text("定位与行程记录")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){Rc4RideSettings()}},confirmButton={TextButton({statsSettings=false}){Text("关闭")}})
                        StatsSectionTabs(listOf("概览","行程","能耗","趋势"),statsTab,"stats"){statsTab=it}
                        if(assetCatalog==null)Column(Modifier.weight(1f).verticalScroll(statsScrolls[statsTab]),verticalArrangement=Arrangement.spacedBy(6.dp)){SessionPanel(sessions,combined,d.session,pack,controls=pageControls,dateFilter=rideHistoryFilter,rideTab=statsTab,onRideTab={statsTab=it})}
                        else if(assetHistory!=null){
                            val filter=AssetHistoryFilter(assetCatalog.vehicles.firstOrNull{it.id.value==statsAssetVehicle}?.id,assetCatalog.batteries.firstOrNull{it.id.value==statsAssetBattery}?.id)
                            AssetHistoryFilters(assetCatalog,filter){next->statsAssetVehicle=next.vehicle?.value;statsAssetBattery=next.battery?.value;rideHistoryFilter.resetPage()}
                            Column(Modifier.weight(1f).verticalScroll(statsScrolls[statsTab]),verticalArrangement=Arrangement.spacedBy(6.dp)){SessionPanel(sessions,assetHistory.records,d.session,null,false,assetHistory,filter,pageControls,rideHistoryFilter,statsTab,{statsTab=it})}
                        }
                        else Text("正在读取资产历史…")
                    }
                    3->DeviceOverview(d,vehicle,b!=null,settings,update,onScan,onConnect,onStop,onVehicle,displayNow,openAa={
                        settingsFromDevice=true;settingsPage="Android Auto";tab=4
                    },onViewBattery={batteryTab=0;tab=1},focus=deviceFocus,onFocused={deviceFocus=null},parentScroll=scroll)
                    4->SettingsPanel(settings,update,prefs,updatePrefs,pack,!d.active&&!vehicle.active,onDemo,openRelease,settingsPage,{if(it.isEmpty())closeSettings() else settingsPage=it},phoneTheme,updateTheme,d.active,onReset,b?:cachedBattery?.battery,selectedBattery,b!=null)
                }
            }
        }
    }
}

@Composable private fun AntLogPanel(page:AntLogPage,online:Boolean,pack:String?,read:(Int,Int)->Unit,stop:()->Unit){
    val context=LocalContext.current
    var showArchive by rememberSaveable{mutableStateOf(false)}
    var count by rememberSaveable{mutableIntStateOf(20)}
    val storage by BmsArchiveStore.state.collectAsState()
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FilterChip(selected=!showArchive,onClick={showArchive=false},label={Text("板内同步")})
        FilterChip(selected=showArchive,onClick={showArchive=true},label={Text("本地归档")})
    }
    storage.error?.let{Text(it,color=amber,fontSize=12.sp)}
    val contextPack=pack
    val summary by produceState<Pair<Int,Long?>?>(null,contextPack,storage.revision){
        value=if(contextPack==null)null else withContext(Dispatchers.IO){runCatching{BmsArchiveStore.logs(context,contextPack,0).total to BmsArchiveStore.latestLogTime(context,contextPack)}.getOrNull()}
    }
    Text("归档 "+(summary?.first?.toString()?:"—")+" 条 · 上次同步 "+(summary?.second?.let{formatBatteryTime(it)}?:"—"),fontSize=12.sp,color=muted)
    if(showArchive){ArchivePanel(pack,storage.revision);return}
    var indexText by rememberSaveable{mutableStateOf("1")}
    val index=indexText.toIntOrNull()?.takeIf{it in 1..65535}
    val lastArchived by produceState<Int?>(null,pack,storage.revision){
        value=if(pack==null)null else withContext(Dispatchers.IO){runCatching{BmsArchiveStore.logs(context,pack,0).rows.firstOrNull()?.log?.index}.getOrNull()}
    }

    if(!online)Text("BMS 离线 · 仅查看已读取资料",color=amber,fontSize=12.sp)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        if(page.running)OutlinedButton(onClick=stop,modifier=Modifier.weight(1f)){Text("停止")}
        else Button(onClick={index?.let{read(it,count)}},enabled=online&&index!=null,modifier=Modifier.weight(1f)){Text("读取")}
        OutlinedButton(onClick={indexText=page.next.toString();read(page.next,count)},enabled=online&&!page.running&&page.rows.isNotEmpty()&&page.next<=65535,modifier=Modifier.weight(1f)){Text("继续读取")}
    }
    if(!page.running&&lastArchived!=null){
        TextButton(onClick={lastArchived?.let{indexText=it.toString();read(it,count)}},enabled=online){
            Text("从归档 #${lastArchived} 重叠续读")
        }
        UiHelp("序号可能循环或重置；重叠读取不覆盖不同内容，必要时从1重新读取。","重叠读取说明")
    }
    DetailDisclosure("高级读取选项"){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            FilterChip(selected=count==20,onClick={count=20},enabled=!page.running,label={Text("20 条")})
            FilterChip(selected=count==100,onClick={count=100},enabled=!page.running,label={Text("100 条")})
        }
        OutlinedTextField(value=indexText,onValueChange={if(it.length<=5&&it.all{c->c.isDigit()})indexText=it},label={Text("起始序号")},singleLine=true,enabled=!page.running,modifier=Modifier.fillMaxWidth())
        OutlinedButton(onClick={val n=(page.start-page.batchSize).coerceAtLeast(1);indexText=n.toString();read(n,count)},enabled=online&&!page.running&&page.start>1){Text("上一批")}
    }
    Text(page.status+" · 已读取 "+page.rows.size+" / "+(page.limit-page.start+1),fontSize=12.sp,color=if(page.running)mint else muted)
    if(page.rows.isNotEmpty()){
        OutlinedButton(onClick={
            val clip=ClipData.newPlainText("MotoDash BMS 历史",page.rows.joinToString("\n\n"){it.report()})
            if(Build.VERSION.SDK_INT>=33)clip.description.extras=PersistableBundle().apply{putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true)}
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            Toast.makeText(context,"已复制本批日志",Toast.LENGTH_SHORT).show()
        },modifier=Modifier.fillMaxWidth()){Text("复制本页日志")}
    }
    if(page.rows.size>20)Text("最近20条 · 全部见归档",fontSize=11.sp,color=muted)
    page.rows.takeLast(20).forEach{log->
        key(log.index,log.runtime,log.event){
            BmsLogRecord("#"+log.index+"  "+log.title,"运行 "+log.runtime+" · 事件 "+log.event,log.values.map{it.label to it.display()})
        }
    }
    UiHelp("有效日志逐条归档至本机，不上传、不清除保护板记录；无响应停止，不推断全部记录已读完，固件兼容性待核对。","同步说明")
}


// Presentation-only toolbar controls. Commands are consumed by the mounted page;
// export launchers remain mounted after the overflow menu closes.
internal class PanelControls{
    var filterReady by mutableStateOf(false)
    var filterOpen by mutableStateOf(false)
    var command by mutableStateOf<String?>(null)
    var hasRows by mutableStateOf(false)
    var reportAvailable by mutableStateOf(false)
    var capacityAvailable by mutableStateOf(false)
}
internal data class PanelMenuItem(val label:String,val enabled:Boolean=true,val action:()->Unit)
@Composable internal fun PanelTools(items:List<PanelMenuItem>){
    var open by remember{mutableStateOf(false)}
    Row(verticalAlignment=Alignment.CenterVertically){
        if(items.isNotEmpty())Box{
            IconButton(onClick={open=true},modifier=Modifier.size(40.dp).testTag("page-menu").semantics{contentDescription="页面操作"}){
                val tint=MaterialTheme.colorScheme.onSurface
                Canvas(Modifier.size(22.dp)){listOf(6f,12f,18f).forEach{y->drawCircle(tint,1.8f*size.width/24,Offset(size.width/2,y*size.height/24))}}
            }
            DropdownMenu(expanded=open,onDismissRequest={open=false}){
                items.forEach{item->DropdownMenuItem(text={Text(item.label)},enabled=item.enabled,onClick={open=false;item.action()})}
            }
        }
    }
}
private fun historyMenu(controls:PanelControls,charge:Boolean):List<PanelMenuItem>{
    val items=mutableListOf(PanelMenuItem("导出当前筛选 CSV",controls.hasRows){controls.command="history-csv"})
    if(charge){
        items.add(PanelMenuItem("导出充电会话及费用 CSV",controls.hasRows){controls.command="charge-session-csv"})
        items.add(PanelMenuItem("导出原始充电分段 CSV",controls.hasRows){controls.command="charge-raw-csv"})
        items.add(PanelMenuItem("导出充电费用明细",controls.hasRows){controls.command="charge-cost-csv"})
    }
    items.add(PanelMenuItem("导出当前筛选统计报告",controls.hasRows){controls.command="report-csv"})
    items.add(PanelMenuItem("分享当前筛选报告",controls.hasRows){controls.command="share-report"})
    return items
}
@Composable private fun StatsMetric(name:String,value:String,modifier:Modifier=Modifier,color:Color=Color.Unspecified){
    Card(modifier=modifier,colors=CardDefaults.cardColors(containerColor=panel)){
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=7.dp,vertical=4.dp)){
            val scale=LocalDensity.current.fontScale
            val numberSize=(maxWidth.value/(value.length.coerceAtLeast(1)*.61f*scale)).coerceIn(11f,17f)
            Column(Modifier.fillMaxWidth().heightIn(min=34.dp),verticalArrangement=Arrangement.Center){
                Text(name,fontSize=11.sp,color=muted,maxLines=2)
                Text(value,fontSize=numberSize.sp,fontWeight=FontWeight.SemiBold,color=if(color==Color.Unspecified)ink else color,softWrap=true)
            }
        }
    }
}

@Composable internal fun StatsSectionTabs(labels:List<String>,selected:Int,tag:String,onSelect:(Int)->Unit){
    val selectedIndex=selected
    Row(Modifier.fillMaxWidth().testTag("$tag-tabs").background(panel,RoundedCornerShape(10.dp)).padding(3.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)){
        labels.forEachIndexed{i,label->
            Box(Modifier.weight(1f).heightIn(min=40.dp).background(if(i==selected)mint.copy(alpha=.15f)else Color.Transparent,RoundedCornerShape(8.dp))
                .testTag("$tag-tab-$i").semantics{this.selected=i==selectedIndex}.clickable{onSelect(i)},contentAlignment=Alignment.Center){
                Text(label,fontSize=13.sp,fontWeight=if(i==selected)FontWeight.SemiBold else FontWeight.Normal,color=if(i==selected)mint else muted)
            }
        }
    }
}
@Composable private fun CompactMetricGroup(content:@Composable RowScope.()->Unit){
    Surface(color=panel,shape=RoundedCornerShape(10.dp),modifier=Modifier.fillMaxWidth()){
        Row(Modifier.padding(horizontal=9.dp,vertical=7.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),content=content)
    }
}
@Composable private fun CompactMetric(name:String,value:String,modifier:Modifier=Modifier,color:Color=Color.Unspecified){
    Column(modifier,verticalArrangement=Arrangement.spacedBy(2.dp)){
        Text(name,fontSize=11.sp,color=muted)
        Text(value,fontSize=15.sp,fontWeight=FontWeight.SemiBold,color=if(color==Color.Unspecified)ink else color)
    }
}

// Shared read-only presentation. No data source or calculation logic.
internal data class RecordSummary(val title:String,val fields:List<Pair<String,String>>,val note:String?)
internal fun summarizeRecord(raw:String):RecordSummary{
    val pieces=raw.split(" · ",limit=2)
    val title=pieces.first()
    val pair=Regex("""充入\s*([+-]?\d+(?:\.\d+)?)\s*Ah\s*/\s*放出\s*([+-]?\d+(?:\.\d+)?)\s*Ah""").find(raw)
    val fields=pair?.let{listOf("充入" to (it.groupValues[1]+" Ah"),"放出" to (it.groupValues[2]+" Ah"))}.orEmpty()
    val note=if(pair!=null)listOfNotNull(
        "来源待核对".takeIf{raw.contains(it)},
        "无新鲜读数".takeIf{raw.contains(it)},
        "仅归档时间".takeIf{raw.contains(it)}
    ).joinToString(" · ").ifBlank{null} else pieces.getOrNull(1)
    return RecordSummary(title,fields,note)
}
@Composable internal fun DataFields(fields:List<Pair<String,String>>,title:String?=null){
    Surface(color=panel,shape=RoundedCornerShape(10.dp),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            title?.let{Text(it,fontSize=13.sp,fontWeight=FontWeight.SemiBold)}
            fields.chunked(2).forEach{pair->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    pair.forEach{(label,value)->CompactMetric(label,value,Modifier.weight(1f))}
                    if(pair.size==1)Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
@Composable internal fun DataRecord(title:String,meta:String,tone:MetricTone=MetricTone.NORMAL,onOpen:()->Unit,modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit={}){
    Surface(color=panel,shape=RoundedCornerShape(12.dp),modifier=modifier.fillMaxWidth().clickable(onClick=onOpen)){
        Column(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Text(title,Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=metricToneColor(tone))
                Text("›",fontSize=20.sp,color=mint)
            }
            if(meta.isNotBlank())Text(meta,fontSize=11.sp,color=muted)
            content()
        }
    }
}
@Composable private fun RecordPreview(raw:String){
    val summary=remember(raw){summarizeRecord(raw)}
    if(summary.fields.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        summary.fields.forEach{(label,value)->CompactMetric(label,value,Modifier.weight(1f))}
    }
    summary.note?.let{Text(it,fontSize=11.sp,color=muted,maxLines=2,overflow=TextOverflow.Ellipsis)}
}
@Composable private fun SampleFields(r:BatteryLogPoint){
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        CompactMetric("SOC",r.soc.toString()+"%",Modifier.weight(1f))
        CompactMetric("余量",fmt(r.remaining,3)+" Ah",Modifier.weight(1f))
        CompactMetric("总压",fmt(r.voltage,2)+" V",Modifier.weight(1f))
        CompactMetric("电流",fmt(r.current,2)+" A",Modifier.weight(1f))
    }
}
@Composable private fun RecordDetail(title:String,close:()->Unit,content:@Composable ColumnScope.()->Unit){
    androidx.compose.ui.window.Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize(),color=bg){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(title,Modifier.weight(1f),fontSize=19.sp,fontWeight=FontWeight.Bold)
                    TextButton(onClick=close){Text("返回列表")}
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp),content=content)
            }
        }
    }
}
@Composable private fun BmsLogRecord(title:String,meta:String,values:List<Pair<String,String>>){
    var open by remember(title,meta){mutableStateOf(false)}
    DataRecord(title,meta,onOpen={open=true}){
        if(values.isNotEmpty())Text("事件数值 · "+values.size+" 项",fontSize=11.sp,color=muted)
    }
    if(open)RecordDetail("BMS 日志详情",{open=false}){
        Text(title,fontWeight=FontWeight.Bold)
        Text(meta,fontSize=12.sp,color=muted)
        DataFields(values,"完整事件数值")
    }
}

@Composable private fun ParkingCapacityPanel(record:SessionRecord){
    val context=LocalContext.current
    val live by MonitorService.data.collectAsState()
    val active=live.session?.id==record.id||live.tripLive?.id==record.id
    var value by remember(record.id,record.end,active){mutableStateOf<Result<ParkingObservation?>?>(null)}
    LaunchedEffect(record.id,record.end,active){
        if(!active)value=withContext(Dispatchers.IO){runCatching{
            val others=SessionStore.all(context)+listOfNotNull(MonitorService.data.value.session,MonitorService.data.value.tripLive)
            val limit=ParkingObservation.limit(record,others)
            if(limit<=record.end)null else {
                val samples=mutableListOf<CanonicalLogSample>()
                BmsArchiveStore.visitCanonicalTelemetry(context,record.pack,HistoryWindow(record.end,limit)){samples+=it}
                ParkingObservation.find(record.end,limit,samples)
            }
        }}
    }
    Text("停车后余量观察",fontWeight=FontWeight.SemiBold)
    val observed=value?.getOrNull()
    when{
        active->Text("骑行记录中 · 结束后查看",fontSize=11.sp,color=muted)
        value==null->Text("读取已有采样…",fontSize=11.sp,color=muted)
        value?.isFailure==true->Text("停车采样读取失败",fontSize=11.sp,color=amber)
        observed==null->Text("没有持续静止的有效采样，不补算。",fontSize=11.sp,color=muted)
        else->{
            CompactMetricGroup{
                CompactMetric("低电流起点",fmt(observed.first.remaining,3)+" Ah",Modifier.weight(1f))
                CompactMetric("静置后观测",fmt(observed.last.remaining,3)+" Ah",Modifier.weight(1f))
                CompactMetric("区间余量变化",fmt(observed.last.remaining-observed.first.remaining,3)+" Ah",Modifier.weight(1f))
            }
            Text("SOC ${observed.first.soc}% → ${observed.last.soc}% · "+fmt(observed.first.voltage,2)+" → "+fmt(observed.last.voltage,2)+" V",fontSize=12.sp)
            Text(formatBatteryTime(observed.first.at)+" → "+formatBatteryTime(observed.last.at)+" · "+observed.samples+" 个采样",fontSize=11.sp,color=muted)
            record.evidence?.lastAh?.let{endAh->Text("相对骑行结束 BMS 余量 "+fmt(observed.last.remaining-endAh,3)+" Ah（跨时段差值，非实际耗电）",fontSize=11.sp,color=muted)}
        }
    }
    Text("仅回看骑行结束后 5 分钟、同电池已保存的低电流与零速样本；不主动延长采集，不计入耗电。",fontSize=11.sp,color=muted)
}
@Composable private fun RideTimeBar(moving:Double?,stationary:Double?,unpaired:Double?){
    val parts=listOf(moving to mint,stationary to muted,unpaired to amber)
        .mapNotNull{(v,c)->v?.takeIf{it.isFinite()&&it>0.0}?.let{it to c}}
    val total=parts.sumOf{it.first}
    if(total>0&&moving!=null&&stationary!=null&&unpaired!=null){
        Row(Modifier.fillMaxWidth().height(6.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)){
            parts.forEach{(v,c)->Box(Modifier.weight((v/total).toFloat().coerceAtLeast(.0001f)).fillMaxHeight().background(c,RoundedCornerShape(3.dp)))}
        }
    }
}
@Composable private fun BatteryHealthOverview(b:Battery?,rated:Double,onSection:(Int)->Unit){
    Text("健康快照",fontWeight=FontWeight.Bold)
    CompactMetricGroup{
        CompactMetric("BMS 报告 SOH",b?.counters?.soh?.let{"$it%"}?:"—",Modifier.weight(1f),mint)
        CompactMetric("配置额定",fmt(rated,1)+" Ah",Modifier.weight(1f))
        CompactMetric(if(b?.family==BmsFamily.JK)"BMS 满充容量" else "BMS 报告容量",fmt(b?.capacity,1)+" Ah",Modifier.weight(1f))
    }
    CompactMetricGroup{
        CompactMetric("剩余容量",fmt(b?.remaining,2)+" Ah",Modifier.weight(1f))
        CompactMetric("当前压差",b?.let{"${it.delta} mV"}?:"—",Modifier.weight(1f))
        CompactMetric("最高温度",b?.let{(if(it.family==BmsFamily.ANT)it.temperatures.maxOrNull()?:it.mos else it.maxTemperature)?.bmsTemperatureText()}?:"—",Modifier.weight(1f))
    }
    Text("SOH 为 BMS 报告值，并非 Dash 实测健康结论。",fontSize=11.sp,color=muted)
    listOf("电芯一致性与趋势" to 1,"独立容量检测与报告" to 2,"容量修正统计与证据" to 3).forEach{(label,idx)->
        Surface(color=panel,shape=RoundedCornerShape(10.dp),modifier=Modifier.fillMaxWidth().clickable{onSection(idx)}){
            Row(Modifier.heightIn(min=48.dp).padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                Text(label,Modifier.weight(1f),fontWeight=FontWeight.Medium,fontSize=13.sp)
                Text("›",color=mint,fontSize=20.sp)
            }
        }
    }
}
@Composable internal fun CompactRideCard(r:SessionRecord,onOpen:()->Unit){
    Surface(color=panel,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().testTag("ride-card-${r.id}").clickable(onClick=onOpen)){
        Column(Modifier.padding(horizontal=10.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Row(verticalAlignment=Alignment.CenterVertically){
                Text(formatBatteryTime(r.start),fontSize=12.sp,color=muted,modifier=Modifier.weight(1f))
                Text("骑行 · "+fmt(r.seconds/60,1)+" min 实测",fontSize=11.sp,color=muted)
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                CompactMetric("里程",fmt(r.km,2)+" km",Modifier.weight(1f),mint)
                CompactMetric("净电耗",fmt(r.consumption,1)+" Wh/km",Modifier.weight(1f))
                CompactMetric("实测净耗",fmt(r.netAh,2)+" Ah",Modifier.weight(1f))
                Text("›",color=mint,fontSize=20.sp)
            }
            Text("SOC ${r.startSoc}% → ${r.endSoc}% · 电池 "+r.pack.takeLast(8),fontSize=11.sp,color=muted)
            Text("放电 "+fmt(r.dischargeWh/1000,3)+" kWh · 充入 "+fmt(r.chargeAh,2)+" Ah · 电效 "+fmt(r.kmPerAh,2)+" km/Ah",fontSize=11.sp,color=muted)
            r.samplingLabel?.let{Text(it,fontSize=11.sp,color=amber)}
        }
    }
}
@Composable internal fun RideDetailsDialog(record:SessionRecord,raw:List<SessionRecord>,close:()->Unit){
    var section by rememberSaveable(record.id){mutableIntStateOf(0)}
    val scrolls=List(4){rememberScrollState()}
    androidx.compose.ui.window.Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize().testTag("ride-detail"),color=bg){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(close,modifier=Modifier.testTag("ride-detail-back")){Text("‹ 返回")}
                    Text("骑行详情",fontSize=18.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                }
                StatsSectionTabs(listOf("概况","能耗","曲线","事件"),section,"ride-detail"){section=it}
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scrolls[section]).testTag("ride-detail-scroll"),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    if(section==0){
                        Text(formatBatteryTime(record.start)+" → "+formatBatteryTime(record.end),fontSize=11.sp,color=muted)
                        Text("电池 "+record.pack.takeLast(8),fontSize=11.sp,color=muted)
                        record.samplingLabel?.let{Text(it,fontSize=11.sp,color=amber)}
                        CompactMetricGroup{
                            CompactMetric("骑行里程",fmt(record.km,2)+" km",Modifier.weight(1f),mint)
                            CompactMetric("净电耗",fmt(record.consumption,1)+" Wh/km",Modifier.weight(1f))
                            CompactMetric("实测净耗",fmt(record.netAh,2)+" Ah",Modifier.weight(1f))
                        }

                        val t=RideStatistics.time(record)
                        CompactMetricGroup{
                            CompactMetric("平均车速",fmt(record.averageKmh,1)+" km/h",Modifier.weight(1f))
                            CompactMetric("最高车速",fmt(record.maxSpeed,1)+" km/h",Modifier.weight(1f))
                            CompactMetric("记录跨度",fmt(t.wall?.div(60),1)+" min",Modifier.weight(1f))
                        }
                        Text("行程时间",fontWeight=FontWeight.SemiBold)
                        RideTimeBar(t.moving,t.stationary,t.unpaired)
                        CompactMetricGroup{
                            CompactMetric("配对移动",fmt(t.moving?.div(60),1)+" min",Modifier.weight(1f))
                            CompactMetric("配对静止",fmt(t.stationary?.div(60),1)+" min",Modifier.weight(1f))
                        }
                        CompactMetricGroup{
                            CompactMetric("速度未配对",fmt(t.unpaired?.div(60),1)+" min",Modifier.weight(1f))
                            CompactMetric("BMS 未观测",fmt(t.bmsMissing?.div(60),1)+" min",Modifier.weight(1f))
                        }
                        Text("起止电池余量 · BMS 报告",fontWeight=FontWeight.SemiBold)
                        CompactMetricGroup{
                            CompactMetric("开始",record.startSoc.toString()+"% · "+fmt(record.evidence?.firstAh,2)+" Ah",Modifier.weight(1f))
                            CompactMetric("结束",record.endSoc.toString()+"% · "+fmt(record.evidence?.lastAh,2)+" Ah",Modifier.weight(1f))
                        }
                        record.evidence?.let{ev->Text("BMS 余量变化 "+fmt(if(ev.firstAh!=null&&ev.lastAh!=null)ev.lastAh-ev.firstAh else null,3)+" Ah · 非实测净耗",fontSize=11.sp,color=muted)}
                        ParkingCapacityPanel(record)
                        CompactMetricGroup{
                            CompactMetric("最大压差",record.maxDelta.toString()+" mV",Modifier.weight(1f))
                            CompactMetric("最高温度",record.maxTemp.bmsTemperatureText(),Modifier.weight(1f))
                            CompactMetric("最低总压",fmt(record.evidence?.minV,2)+" V",Modifier.weight(1f))
                        }
                        record.evidence?.let{e->
                            Text("实时采集峰值",fontWeight=FontWeight.SemiBold)
                            CompactMetricGroup{
                                CompactMetric("放电功率",fmt(e.outW,0)+" W",Modifier.weight(1f))
                                CompactMetric("放电电流",fmt(e.outA,2)+" A",Modifier.weight(1f))
                            }
                            CompactMetricGroup{
                                CompactMetric("充入功率",fmt(e.inW,0)+" W",Modifier.weight(1f))
                                CompactMetric("充入电流",fmt(e.inA,2)+" A",Modifier.weight(1f))
                            }
                        }
                        Text("配对覆盖 "+fmt(record.speedCoverage?.times(100),1)+"% · BMS 覆盖 "+fmt(record.bmsCoverage?.times(100),1)+"%",fontSize=12.sp,color=muted)
                    }else if(section==1){
                        CompactMetricGroup{
                            CompactMetric("放电",fmt(record.dischargeWh/1000,3)+" kWh",Modifier.weight(1f))
                            CompactMetric("充入",fmt(record.chargeWh/1000,3)+" kWh",Modifier.weight(1f))
                            CompactMetric("净耗",fmt(record.netWh/1000,3)+" kWh",Modifier.weight(1f))
                        }
                        CompactMetricGroup{
                            CompactMetric("放电容量",fmt(record.dischargeAh,2)+" Ah",Modifier.weight(1f))
                            CompactMetric("充入容量",fmt(record.chargeAh,2)+" Ah",Modifier.weight(1f))
                            CompactMetric("净耗容量",fmt(record.netAh,2)+" Ah",Modifier.weight(1f))
                        }
                        CompactMetricGroup{
                            CompactMetric("电效",fmt(record.kmPerAh,2)+" km/Ah",Modifier.weight(1f))
                            CompactMetric("每公里",fmt(record.ahPerKm,3)+" Ah/km",Modifier.weight(1f))
                        }
                        if(record.dischargeAh==null)Text("旧记录未采集放电容量，不计算历史电效。",fontSize=11.sp,color=muted)
                        SessionDetail(record,raw,1)
                    }else SessionDetail(record,raw,section)
                }
            }
        }
    }
}

@Composable internal fun SessionPanel(history:SessionHistory,all:List<SessionRecord>,active:SessionRecord?,pack:String?,chargeOnly:Boolean=false,assetHistory:AssetHistorySnapshot?=null,assetFilter:AssetHistoryFilter=AssetHistoryFilter(),controls:PanelControls,dateFilter:HistoryFilterState,rideTab:Int=0,onRideTab:(Int)->Unit={},batteryCharge:Boolean=false){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var page by dateFilter::page
    var selected by dateFilter::selectedId
    var csv by remember{mutableStateOf<String?>(null)}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){uri->
        val content=csv;csv=null
        if(uri!=null){
            scope.launch{
                val ok=withContext(Dispatchers.IO){runCatching{
                    checkNotNull(content)
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use{it.write(content)}?:error("No output")
                }.isSuccess}
                Toast.makeText(context,if(ok)"历史 CSV 已导出" else "导出失败，请重试",Toast.LENGTH_SHORT).show()
            }
        }
    }
    var fullRows by remember{mutableStateOf<List<SessionRecord>?>(null)}
    var loadError by remember{mutableStateOf(false)}
    var refresh by remember{mutableIntStateOf(0)}
    LaunchedEffect(history.loaded,refresh,assetHistory){val result=withContext(Dispatchers.IO){runCatching{assetHistory?.records?:SessionStore.all(context)}};fullRows=result.getOrNull();loadError=result.isFailure}
    if(fullRows==null){SideEffect{controls.hasRows=false;controls.filterReady=false;controls.filterOpen=false};Text(if(loadError)"完整历史读取失败" else "正在读取完整历史…",color=muted);TextButton({refresh++}){Text("重试")};return}
    val nowDate=java.time.LocalDate.now()
    val bills by ChargeBills.state.collectAsState()
    val links by ChargeGrouping.state.collectAsState()
    LaunchedEffect(Unit){ChargeBills.load(context);ChargeGrouping.load(context)}
    val original=remember(fullRows,all,assetHistory,active){((if(assetHistory!=null)listOfNotNull(active)else emptyList())+all+fullRows.orEmpty()).distinctBy{it.id}}
    val assetSummary=remember(assetHistory,assetFilter,original,links,bills){assetHistory?.index?.summarize(original,assetFilter,bills,links)}
    val raw=assetSummary?.raw?.map{it.record}?:original
    val grouped=remember(assetSummary,raw,links,bills){assetSummary?.logical?:ChargeContinuity.group(raw,links,bills.keys)}
    val packRows=if(batteryCharge&&assetHistory==null)grouped.filter{pack!=null&&it.pack==pack} else if(dateFilter.showAll||pack==null)grouped else grouped.filter{it.pack==pack}
    val selection=if(batteryCharge)HistoryDateSelection.all() else dateFilter.selection
    val periodRows=packRows.filter{selection.contains(HistoryCalendarTotals.day(it.start))}
    val rows=periodRows.filter{it.kind==(if(chargeOnly)SessionKind.CHARGE else SessionKind.RIDE)}
    val cycles=remember(packRows,bills){ChargeAccounting.cycles(packRows,bills)}
    val totals=SessionStats.totals(rows)
    val historyQuery=if(batteryCharge)"" else dateFilter.query
    val historySort=if(batteryCharge)0 else dateFilter.sort.coerceIn(0,if(chargeOnly)1 else 3)
    val filteredHistory=remember(rows,historyQuery,historySort){
        val q=historyQuery.trim().lowercase()
        val matched=rows.filter{q.isEmpty()||it.pack.takeLast(8).lowercase().contains(q)||StatsReports.day(it).toString().contains(q)||it.id.lowercase().contains(q)||
            (if(it.kind==SessionKind.RIDE)"骑行" else "充电充入").contains(q)}
        when(historySort){1->matched.sortedBy{it.start};2->matched.filter{it.kind==SessionKind.RIDE}.sortedByDescending{it.km}
            3->matched.filter{it.learningConsumption?.let{v->v in 5.0..300.0}==true&&it.km>=1}.sortedBy{it.learningConsumption};else->matched.sortedByDescending{it.start}}
    }
    val pages=((filteredHistory.size+29)/30).coerceAtLeast(1)
    val currentPage=page.coerceIn(0,pages-1)
    if(!batteryCharge)Text(if(chargeOnly)"充电统计" else "出行与能耗统计",fontWeight=FontWeight.Bold)
    assetSummary?.takeIf{it.unconfirmedRows>0}?.let{Text("归属待确认 "+it.unconfirmedRows+" 条（仅在全部资产中显示）",fontSize=11.sp,color=muted)}
    if(!batteryCharge||history.error!=null)Text(if(!history.loaded)"正在读取数据库" else history.error?:"自动记录 · 仅统计实际收到的数据",color=if(history.error!=null)amber else muted,fontSize=12.sp)
    if(!batteryCharge)active?.takeIf{it.kind==(if(chargeOnly)SessionKind.CHARGE else SessionKind.RIDE)}?.let{Text("● "+if(it.kind==SessionKind.RIDE)"骑行记录中" else if(it.evidence?.chargeProof?.phase==ChargePhase.PAUSED)"充电暂停 · 等待确认" else "充电/回充记录中",color=mint,fontSize=12.sp)}
    val sortLabels=if(chargeOnly)listOf("最新","最早")else listOf("最新","最早","最长骑行","最省电（可信）")
    SideEffect{controls.hasRows=rows.isNotEmpty();controls.filterReady=!batteryCharge;if(batteryCharge)controls.filterOpen=false}
    if(!batteryCharge)Text(listOfNotNull(if(pack!=null)if(dateFilter.showAll)"全部电池"else "当前电池 · "+pack.takeLast(8) else null,
        sortLabels.getOrNull(historySort),historyQuery.takeIf{it.isNotBlank()}?.let{"搜索："+it},"记录 "+filteredHistory.size+" 条").joinToString(" · "),fontSize=11.sp,color=muted)
    if(!batteryCharge&&controls.filterOpen){
        val calendarValues=remember(packRows,bills,chargeOnly){HistoryCalendarTotals.daily(packRows,chargeOnly,bills.keys)}
        HistoryCalendarDialog(dateFilter,calendarValues,chargeOnly,pack,nowDate){controls.filterOpen=false}
    }
    // Export launchers stay mounted at page scope while menu/dialog is dismissed.
    val sessionCsv=rememberCsvExportAction("MotoDash-charge-sessions.csv"){w->w.write(ChargeAccounting.csv(rows,raw,bills){r->runCatching{BmsArchiveStore.chargePauseEvidence(context,r.pack,raw.filter{it.id in ChargeContinuity.rawIds(r)})}.getOrNull()})}
    val rawCsv=rememberCsvExportAction("MotoDash-charge-raw-segments.csv"){w->val ids=rows.flatMap{ChargeContinuity.rawIds(it)}.toSet();w.write(SessionStats.csv(raw.filter{it.id in ids}))}
    val costsCsv=rememberCsvExportAction("MotoDash-charge-cost-"+nowDate+".csv"){w->writeChargeCosts(w,periodRows,bills,cycles)}
    val statsCsv=rememberCsvExportAction("MotoDash-report-"+nowDate+".csv"){w->w.write(StatsReports.csv(rows,if(chargeOnly)bills else emptyMap()))}
    LaunchedEffect(controls.command){
        val action=controls.command
        if(action in setOf("history-csv","charge-session-csv","charge-raw-csv","charge-cost-csv","report-csv","share-report")){
            controls.command=null
            if(rows.isNotEmpty())when(action){
                "history-csv"->{csv=SessionStats.csv(rows);export.launch("MotoDash-history-"+nowDate+".csv")}
                "charge-session-csv"->if(chargeOnly)sessionCsv.launch()
                "charge-raw-csv"->if(chargeOnly)rawCsv.launch()
                "charge-cost-csv"->if(chargeOnly)costsCsv.launch()
                "report-csv"->statsCsv.launch()
                "share-report"->shareStatsReport(context,rows,if(chargeOnly)bills else emptyMap(),chargeOnly,nowDate)
                else->Unit
            }
        }
    }
    if(!chargeOnly&&rideTab==0){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("骑行里程",fmt(totals.km,2)+" km",Modifier.weight(1f))
            StatsMetric("高可信净电耗",fmt(totals.whPerKm,1)+" Wh/km",Modifier.weight(1f))
            StatsMetric("百公里净耗",fmt(totals.whPerKm?.div(10),2)+" kWh",Modifier.weight(1f))
        }
        AdvancedStatsPanel(rows,if(dateFilter.showAll)null else pack,bills,overview=true)
        UiHelp("骑行里程由有效原车或定位速度积分估算；放电量不扣回充，净电耗扣除骑行期间充入（来源可能未知）。跨日记录按开始日期归类。","统计口径")
    }else if(chargeOnly&&!batteryCharge){
        ChargeTotals(rows,bills)
        val liveGroup=grouped.firstOrNull{r->r.kind==SessionKind.CHARGE&&active?.id?.let{it in ChargeContinuity.rawIds(r)}==true}
        liveGroup?.let{r->Text("本次会话（含恢复段） · 实测 "+chargeDuration(r.seconds)+" · "+fmt(r.chargeAh,3)+" Ah · "+fmt(r.chargeWh/1000,3)+" kWh",color=mint,fontSize=12.sp)}
        DetailDisclosure("充电趋势与统计报告"){ChargeTrends(rows,bills);CalendarReportPanel(packRows.filter{it.kind==SessionKind.CHARGE},rows,bills,true)}
    }
    if(chargeOnly&&!batteryCharge)ChargeLedgerSummary(periodRows,bills,cycles)
    else if(!chargeOnly&&rideTab==2){
        AdvancedStatsPanel(rows,if(dateFilter.showAll)null else pack,bills,overview=false)
        DetailDisclosure("骑行实际成本 · 已对账周期"){
        val dateSet=periodRows.filter{it.kind==SessionKind.CHARGE}.map{it.id}.toSet()
        val costCycles=cycles.filter{it.endingId in dateSet&&it.actualCostPer100!=null}
        if(costCycles.isEmpty())Text("暂无合格已结束充电周期",color=muted,fontSize=12.sp)
        costCycles.forEach{c->Text(formatBatteryTime(c.end)+" · "+fmt(c.km,2)+" km · "+fmt(c.actualCostPer100,2)+" 元/100km",fontSize=12.sp)}
        Text("费用来源：电池页充电账单",fontSize=11.sp,color=muted)
        }
    }
    if(!chargeOnly&&rideTab==3){
        CalendarReportPanel(packRows.filter{it.kind==SessionKind.RIDE},rows,emptyMap())
    }
    if(chargeOnly||rideTab<=1){
    if(!chargeOnly&&rideTab==0)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("最近行程",Modifier.weight(1f),fontWeight=FontWeight.SemiBold);TextButton({onRideTab(1)}){Text("全部行程")}}
    if((if(!chargeOnly&&rideTab==0)rows else filteredHistory).isEmpty())Text("暂无记录 · 骑行或充电后自动生成",fontSize=12.sp,color=muted)
    val dateFormat=remember{java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(java.time.ZoneId.systemDefault())}
    // Recent and history use the same logical grouping as the statistics page.
    val recent=if(batteryCharge)filteredHistory.firstOrNull{r->active?.id?.let{it in ChargeContinuity.rawIds(r)}==true}?:filteredHistory.firstOrNull() else null
    var chargeHistoryOpen by rememberSaveable(pack,assetFilter.battery?.value){mutableStateOf(false)}
    val older=if(batteryCharge)filteredHistory.filter{it.id!=recent?.id}else emptyList()
    val shown=if(batteryCharge)listOfNotNull(recent)+(if(chargeHistoryOpen)older.take((currentPage+1)*30)else emptyList())
        else if(!chargeOnly&&rideTab==0)rows.sortedByDescending{it.start}.take(2) else filteredHistory.drop(currentPage*30).take(30)
    shown.forEachIndexed{index,r->
        if(batteryCharge&&index==0)Text(if(active?.id?.let{it in ChargeContinuity.rawIds(r)}==true)"当前充电 / 回充" else "最近充电",fontWeight=FontWeight.Bold)
        if(batteryCharge&&index==1)TextButton({chargeHistoryOpen=false;if(selected!=recent?.id)selected=null},modifier=Modifier.fillMaxWidth().testTag("battery-charge-history-toggle")){
            Text("收起历史充电 · ${older.size} 条")
        }
        if(!chargeOnly&&r.kind==SessionKind.RIDE)CompactRideCard(r){selected=r.id} else Card(colors=CardDefaults.cardColors(containerColor=panel)){
            Column(Modifier.fillMaxWidth().padding(horizontal=9.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text(if(r.kind==SessionKind.RIDE)"骑行" else if(r.id in bills&&r.segments.size>1)"外部充电 · 分组推定" else if(r.id in bills)"外部充电（已确认）" else if(r.segments.size>1)"连续充入（推定）" else "充入（来源未确认）",fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    if(r.kind!=SessionKind.CHARGE)Text(dateFormat.format(java.time.Instant.ofEpochMilli(r.start)),fontSize=12.sp,color=muted)
                    else Text(remember(r,raw){chargeRecordSource(r,raw)},fontSize=11.sp,color=muted)
                }
                if(r.kind==SessionKind.CHARGE)Text(formatBatteryTime(r.start,"yyyy-MM-dd HH:mm")+" → "+formatBatteryTime(r.end,"yyyy-MM-dd HH:mm"),fontSize=11.sp,color=muted)
                Text(if(r.kind==SessionKind.RIDE)fmt(r.km,2)+" km · "+fmt(r.dischargeWh/1000,3)+" kWh 放电 · "+fmt(r.consumption,1)+" Wh/km" else r.startSoc.toString()+"% → "+r.endSoc+"% · "+energyAmount(r.chargeAh,"Ah")+" · "+energyAmount(r.chargeWh/1000,"kWh"),fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                if(r.kind==SessionKind.RIDE)Text("净耗 "+fmt(r.netAh,2)+" Ah · 电效 "+fmt(r.kmPerAh,2)+" km/Ah · 充入 "+fmt(r.chargeAh,2)+" Ah",fontSize=12.sp,color=if(r.estimatedMetrics)amber else muted)
                if(r.kind==SessionKind.RIDE)Text(fmt(r.seconds/60,1)+" min 实测 · SOC "+r.startSoc+"% → "+r.endSoc+"% · 电池 "+r.pack.takeLast(8),fontSize=11.sp,color=muted)
                else if(!batteryCharge)Text("电池 "+r.pack.takeLast(8),fontSize=11.sp,color=muted)
                r.samplingLabel?.let{StatusLabel(it)}
                if(r.kind==SessionKind.CHARGE){
                    val bill=bills[r.id]
                    Text("实测 "+chargeDuration(r.seconds)+" · 总历时 "+chargeDuration((r.end-r.start)/1000.0)+" · 实付 "+fmt(bill?.actualPaid,2)+" 元",fontSize=12.sp)
                    if(batteryCharge){
                        val proof=remember(r,raw){ChargeContinuity.breakdown(r,raw)}
                        proof.recoveredAh?.takeIf{it>0}?.let{Text("BMS 计数恢复 "+fmt(it,3)+" Ah（独立于实测）",fontSize=12.sp,color=mint)}
                        if((proof.referenceAh?:0.0)>0||proof.unknownGaps>0)Text("待核对计数 "+fmt(proof.referenceAh,3)+" Ah · 未确认缺口 "+proof.unknownGaps,fontSize=11.sp,color=amber)
                    }
                    if(r.gapEnd||r.segments.size>1)StatusLabel("含断连 / 推定")
                }
                if(r.segments.size>1)Text("合并 "+r.segments.size+" 段 · 未计入实测 "+chargeDuration(((r.end-r.start)/1000.0-r.seconds).coerceAtLeast(0.0)),fontSize=12.sp,color=amber)
                TextButton(onClick={selected=if(selected==r.id)null else r.id}){Text(if(selected==r.id)"收起详情" else if(r.kind==SessionKind.CHARGE)"充电详情 / 曲线" else "行程详情 / 曲线")}
                if(chargeOnly&&selected==r.id){Text("最大压差 "+r.maxDelta+" mV · 最高温度 "+r.maxTemp.bmsTemperatureText(),fontSize=12.sp,color=muted);if(r.kind==SessionKind.RIDE){
                    Text("放电 "+fmt(r.dischargeAh,2)+" Ah · 净耗 "+fmt(r.netWh/1000,3)+" kWh · 每公里 "+fmt(r.ahPerKm,3)+" Ah · 平均 "+fmt(r.averageKmh,1)+" km/h",fontSize=12.sp,color=muted)
                    if(r.dischargeAh==null)Text("旧记录未采集放电容量，不计算历史电效。",fontSize=11.sp,color=muted)
                };if(r.kind==SessionKind.CHARGE){ChargeSessionEvidence(r,raw,r.id in bills,active?.id?.let{it in ChargeContinuity.rawIds(r)}==true);ChargeCounterPanel(r);if(active?.id?.let{it in ChargeContinuity.rawIds(r)}!=true){ChargeBillEditor(r,bills[r.id],cycles.firstOrNull{it.endingId==r.id});ChargeGroupEditor(r,raw,grouped,bills,links,active?.id)}};SessionDetail(r,raw)}
            }
        }
    }
    if(batteryCharge&&older.isNotEmpty()){
        if(chargeHistoryOpen&&filteredHistory.size>shown.size)TextButton({page=currentPage+1}){Text("加载更多历史")}
        if(!chargeHistoryOpen)TextButton({chargeHistoryOpen=true},modifier=Modifier.fillMaxWidth().testTag("battery-charge-history-toggle")){
            Text("历史充电 · ${older.size} 条 ›")
        }
    }
    if(!batteryCharge&&(chargeOnly||rideTab==1)&&pages>1)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
        TextButton(onClick={page=currentPage-1},enabled=currentPage>0){Text("上一页")}
        Text("${currentPage+1} / $pages",fontSize=12.sp)
        TextButton(onClick={page=currentPage+1},enabled=currentPage+1<pages){Text("下一页")}
    }
    }
    if(!chargeOnly)rows.firstOrNull{it.id==selected}?.let{RideDetailsDialog(it,raw){selected=null}}
    if(chargeOnly)UiHelp("同电池断连后有连续计数证据才推定合并，最长6小时；支持手动合并和拆分。原始分段及曲线不删除。缺失时长、计数增量与实测独立；未确认来源不计为外部充电次数。","数据说明")
}
@Composable private fun NoticeSessionDialog(n:NoticeEntry,activeRows:List<SessionRecord>,bills:Map<String,ChargeBill>,links:Map<String,ChargeLink>,close:()->Unit){
    val c=LocalContext.current
    var fullRows by remember(n.id){mutableStateOf<List<SessionRecord>?>(null)}
    var failed by remember(n.id){mutableStateOf(false)}
    LaunchedEffect(n.id){
        val result=withContext(Dispatchers.IO){runCatching{SessionStore.all(c)}}
        fullRows=result.getOrNull();failed=result.isFailure
    }
    val raw=remember(fullRows,activeRows,n.pack){(activeRows+fullRows.orEmpty()).distinctBy{it.id}.filter{it.pack==n.pack}}
    val record=remember(raw,bills,links,n.sessionId){ChargeContinuity.group(raw,links,bills.keys).firstOrNull{r->n.sessionId?.let{it in ChargeContinuity.rawIds(r)}==true}}
    androidx.compose.ui.window.Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize(),color=bg){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    TextButton(onClick=close){Text("‹ 通知中心")}
                    Text("对应会话详情",fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(n.title,fontSize=16.sp,fontWeight=FontWeight.Bold);Text(n.detail,fontSize=12.sp);Text("事件 "+formatBatteryTime(n.at),fontSize=11.sp,color=muted)
                    if(record==null)Text(if(failed)"会话读取失败" else if(fullRows==null)"读取原始会话…" else "对应会话已不可用；不跳转到其他记录。",color=muted)
                    else{
                        Text(formatBatteryTime(record.start)+" → "+formatBatteryTime(record.end),fontSize=12.sp)
                        if(record.kind==SessionKind.CHARGE)ChargeSessionEvidence(record,raw,record.id in bills,MonitorService.data.value.session?.id?.let{it in ChargeContinuity.rawIds(record)}==true)
                        SessionDetail(record,raw)
                    }
                }
            }
        }
    }
}
@Composable private fun SessionDetail(record:SessionRecord,raw:List<SessionRecord>,detailSection:Int?=null){
    val context=LocalContext.current
    val time=RideStatistics.time(record)
    if(detailSection==null){
    Text(formatBatteryTime(record.start)+" → "+formatBatteryTime(record.end),fontSize=12.sp,color=muted)
    Text("记录跨度 "+fmt(time.wall?.div(60),1)+" min · BMS 未观测 "+fmt(time.bmsMissing?.div(60),1)+" min",fontSize=12.sp,color=muted)
    if(record.kind==SessionKind.RIDE){
        Text("配对移动 "+fmt(time.moving?.div(60),1)+" min · 静止 "+fmt(time.stationary?.div(60),1)+" min · 速度未配对 "+fmt(time.unpaired?.div(60),1)+" min",fontSize=12.sp,color=muted)
    }else{
        Text("平均充入电流 "+fmt(if(record.seconds>0)record.chargeAh*3600/record.seconds else null,2)+" A · 平均充入功率 "+fmt(if(record.seconds>0)record.chargeWh*3600/record.seconds else null,0)+" W",fontSize=12.sp,color=muted)
    }
    }
    if(record.kind==SessionKind.RIDE&&(detailSection==null||detailSection==1)){
        val net=RideStatistics.counterNet(record)
        Text("计数净耗 "+fmt(net,3)+" Ah · 与积分差 "+fmt(net?.let{n->record.netAh?.let{n-it}},3)+" Ah",fontSize=12.sp,color=muted)
    }
    if(detailSection==null)record.evidence?.let{e->
        Text("实时采集峰值",fontWeight=FontWeight.Bold,fontSize=12.sp)
        Text("放电 "+fmt(e.outW,0)+" W / "+fmt(e.outA,2)+" A · 回充/充入 "+fmt(e.inW,0)+" W / "+fmt(e.inA,2)+" A",fontSize=12.sp)
        Text("最低总压 "+fmt(e.minV,2)+" V · 起止余量 "+fmt(e.firstAh,2)+" → "+fmt(e.lastAh,2)+" Ah",fontSize=12.sp)
        Text("速度来源 "+e.sources.joinToString("/").ifEmpty{"—"}+" · 切换 "+e.sourceSwitches+" 次 · 连续采样 SOC 跳变 (>2百分点) "+e.socJumps+" 次",fontSize=11.sp,color=muted)
        if(record.kind==SessionKind.RIDE)DetailDisclosure("本次速度区间"){SpeedBinPanel(listOf(record))}
    }
    if(record.kind==SessionKind.RIDE&&(detailSection==null||detailSection==1)){
        if(detailSection==1){Text("本次速度区间",fontWeight=FontWeight.SemiBold);SpeedBinPanel(listOf(record))}
        val moving=SharedEvidence.movingReturnWh(record)
        Text("移动时观测充入 "+fmt(moving?.div(1000),3)+" kWh · 其余未确认来源 "+fmt((record.chargeWh-(moving?:0.0)).coerceAtLeast(0.0)/1000,3)+" kWh",fontSize=12.sp,color=muted)
    }
    if(record.kind==SessionKind.RIDE&&(detailSection==null||detailSection==2))RoutePanel(record)
    if(detailSection==null||detailSection==3){
    if(detailSection==3)record.evidence?.let{e->Text("速度来源 "+e.sources.joinToString("/").ifEmpty{"—"}+" · 切换 "+e.sourceSwitches+" 次 · SOC 跳变 (>2百分点) "+e.socJumps+" 次",fontSize=12.sp,color=muted)}
    if(record.start>=0&&record.end>record.start){
        val gaps=remember(record.id,record.segments,record.end,raw){LogEvidenceWindows.charge(record,raw)}
        LogEvidenceDisclosure(record.pack,record.start,record.end,gaps,record.kind==SessionKind.RIDE)
    }
    var relatedEvents by remember(record.id,record.end){mutableStateOf<List<BatteryAnomaly>?>(null)}
    LaunchedEffect(record.id,record.end){
        relatedEvents=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.anomalies(context,record.pack,HistoryWindow(record.start,record.end))}.getOrNull()}
    }
    if(!relatedEvents.isNullOrEmpty())DetailDisclosure("关联原始事件（"+relatedEvents.orEmpty().size+" 组）"){
        relatedEvents.orEmpty().forEach{a->Text(formatBatteryTime(a.end)+" · "+a.point.event+" · "+SharedEvidence.ids(record.pack,a).joinToString(" / "),fontSize=11.sp)}
    }
    }
    if(detailSection!=null&&detailSection!=2)return
    var points by remember(record.id){mutableStateOf<List<SessionPoint>?>(null)}
    var failed by remember(record.id){mutableStateOf(false)}
    LaunchedEffect(record.id,record.segments,(record.end-record.start)/15000){
        val result=withContext(Dispatchers.IO){runCatching{record.segments.ifEmpty{listOf(record.id)}.flatMap{SessionStore.points(context,it)}.map{p->if(p.at!=null)p.copy(second=(p.at-record.start)/1000)else p}.sortedBy{it.second}}}
        points=result.getOrNull();failed=result.isFailure
    }
    when{
        failed->Text("历史曲线读取失败",color=amber,fontSize=12.sp)
        points==null->Text("正在读取曲线",color=muted,fontSize=12.sp)
        else->{
            val p=points.orEmpty()
            val peaks=remember(p){RideStatistics.checkpoints(p)}
            Text("检查点极值（非真实峰值）",fontSize=12.sp,fontWeight=FontWeight.Bold)
            Text("放电 "+fmt(peaks.outW,0)+" W / "+fmt(peaks.outA,2)+" A · 充入 "+fmt(peaks.inW,0)+" W / "+fmt(peaks.inA,2)+" A",fontSize=12.sp,color=muted)
            Text("最低总压 "+fmt(peaks.minV,2)+" V · 首末检查点余量 "+fmt(peaks.firstAh,2)+" → "+fmt(peaks.lastAh,2)+" Ah",fontSize=12.sp,color=muted)
            if(p.isNotEmpty()&&p.all{it.at!=null})SessionDualCharts(p,record)else{
            val charts=if(record.kind==SessionKind.CHARGE)listOf("总电压","电流","功率","SOC","剩余容量","电芯压差","最高温度") else listOf("时速","功率","电流","总电压","SOC","剩余容量","电芯压差","最高温度")
            var chart by rememberSaveable(record.id){mutableIntStateOf(0)}
            Tabs(charts,chart){chart=it}
            when(charts[chart.coerceIn(charts.indices)]){
                "电芯压差"->SessionOptionalChart("电芯压差","mV",p,{it.delta.toDouble()},mint)
                "最高温度"->SessionOptionalChart("最高温度","°C",p,{it.temp.knownBmsTemperature()?.toDouble()},amber)
                "总电压"->SessionOptionalChart("总电压","V",p,{it.voltage},blue)
                "电流"->SessionOptionalChart("电流","A",p,{it.current},mint)
                "功率"->SessionOptionalChart("功率","W",p,{it.power},amber)
                "时速"->SessionOptionalChart("时速","km/h",p,{it.speed},blue)
                "SOC"->SessionOptionalChart("SOC","%",p,{it.soc?.toDouble()},mint)
                else->SessionOptionalChart("剩余容量","Ah",p,{it.remaining},mint)
            }
            }
            UiHelp("约 15 秒一个检查点；缺失不连线，旧历史可能没有新增字段。","曲线说明")
        }
    }
}
@Composable private fun SessionDualCharts(points:List<SessionPoint>,record:SessionRecord){
    val metrics=listOf("时速","功率","电流","总电压","SOC","剩余容量","电芯压差","最高温度")
    val units=listOf("km/h","W","A","V","%","Ah","mV","°C")
    val start=if(record.kind==SessionKind.RIDE)0 else 3
    var first by rememberSaveable(record.id){mutableIntStateOf(start)}
    var second by rememberSaveable(record.id){mutableIntStateOf(-1)}
    var selected by rememberSaveable(record.id){mutableStateOf<Long?>(null)}
    var enlarged by rememberSaveable(record.id){mutableStateOf(false)}
    val ordered=remember(points){points.sortedBy{it.at}}
    val window=HistoryWindow(record.start,record.end.coerceAtLeast(record.start+1))
    Text("主指标",fontSize=11.sp,color=muted)
    Row(Modifier.horizontalScroll(rememberScrollState())){metrics.forEachIndexed{i,m->FilterChip(selected=first==i,onClick={first=i},label={Text(m)})}}
    Text("对比指标",fontSize=11.sp,color=muted)
    Row(Modifier.horizontalScroll(rememberScrollState())){FilterChip(selected=second==-1,onClick={second=-1},label={Text("关闭")});metrics.forEachIndexed{i,m->if(i!=first)FilterChip(selected=second==i,onClick={second=i},label={Text(m)})}}
    TextButton(onClick={enlarged=!enlarged}){Text(if(enlarged)"恢复高度" else "加高")}
    listOf(first,second).filter{it in metrics.indices}.distinct().forEach{i->
        val trace=remember(ordered,i){
            val dots=mutableListOf<HistoryDot>();var previous:Long?=null;var previousId:String?=null;var missing=false;var gaps=0
            ordered.forEach{p->
                val v=when(i){0->p.speed;1->p.power;2->p.current;3->p.voltage;4->p.soc?.toDouble();5->p.remaining;6->p.delta.toDouble();else->p.temp.knownBmsTemperature()?.toDouble()}
                if(v==null||!v.isFinite())missing=true else{val at=p.at!!;val gap=previous?.let{at-it>35000||missing||previousId!=p.id}==true
                    if(gap)gaps++;dots+=HistoryDot(at,v,gap);previous=at;previousId=p.id;missing=false}
            };HistoryTrace(dots,dots.size,gaps)
        }
        HistoryChart(metrics[i],units[i],if(i>=4&&i!=5)0 else 2,trace,window,selected,{selected=it},enlarged,35000L)
    }
}
@Composable private fun RoutePanel(record:SessionRecord){
    val route=record.evidence?.route.orEmpty()
    DetailDisclosure("GPS 轨迹"){
        if(route.isEmpty())Text("无轨迹 · 请在行程设置开启；旧记录无法恢复",fontSize=12.sp,color=muted)
        else{
            val segments=route.zipWithNext().filter{(a,b)->!b.gap&&b.at-a.at<=30000}
            val loLat=route.minOf{it.latitude};val hiLat=route.maxOf{it.latitude}
            val loLon=route.minOf{it.longitude};val hiLon=route.maxOf{it.longitude}
            val mapColor=mint;val gapColor=muted;val high=amber;val grid=muted.copy(alpha=.2f)
            Canvas(Modifier.fillMaxWidth().height(220.dp).background(panel,RoundedCornerShape(8.dp))){
                val scaleLon=kotlin.math.cos(Math.toRadians((loLat+hiLat)/2)).coerceAtLeast(.01)
                val width=((hiLon-loLon)*scaleLon).coerceAtLeast(.000001);val height=(hiLat-loLat).coerceAtLeast(.000001)
                val scale=minOf(size.width*.85/width,size.height*.85/height)
                fun pos(p:RouteDot)=Offset((size.width/2+(p.longitude-(loLon+hiLon)/2)*scaleLon*scale).toFloat(),(size.height/2-(p.latitude-(loLat+hiLat)/2)*scale).toFloat())
                repeat(5){i->val x=size.width*i/4;val y=size.height*i/4;drawLine(grid,Offset(x,0f),Offset(x,size.height));drawLine(grid,Offset(0f,y),Offset(size.width,y))}
                segments.forEach{(a,b)->val km=b.km-a.km;val wh=b.netWh-a.netWh;val color=if(km<=.01)gapColor else if(wh/km>60)high else mapColor;drawLine(color,pos(a),pos(b),3.dp.toPx(),cap=StrokeCap.Round)}
                drawCircle(mapColor,5.dp.toPx(),pos(route.first()));drawCircle(high,5.dp.toPx(),pos(route.last()))
            }
            val coveredKm=segments.sumOf{(a,b)->(b.km-a.km).coerceAtLeast(0.0)}
            val coveredWh=segments.sumOf{(a,b)->b.netWh-a.netWh}
            Text("轨迹点 "+route.size+" · 可连线配对里程 "+fmt(coveredKm,2)+" km · 净耗 "+fmt(coveredWh,2)+" Wh",fontSize=12.sp)
            Text("路线示意（无底图）· 黄>60 Wh/km · 绿有效 · 灰缺数据 · 断点不连",fontSize=11.sp,color=muted)
            if(record.evidence?.routeTruncated==true)Text("轨迹已达1024点上限，后续未保存。",color=amber,fontSize=11.sp)
            CsvExportButton("MotoDash-route-"+record.id+".csv","导出轨迹 CSV（含坐标）"){w->
                w.write("time_iso,latitude,longitude,cumulative_km,paired_net_Wh,break_before\n")
                route.forEach{p->w.write(listOf(java.time.Instant.ofEpochMilli(p.at),p.latitude,p.longitude,p.km,p.netWh,p.gap).joinToString(",")+"\n")}
            }
        }
    }
}
@Composable private fun SessionChart(name:String,unit:String,points:List<SessionPoint>,value:(SessionPoint)->Double,color:Color){
    SessionOptionalChart(name,unit,points,value,color)
}

private data class CsvPageAction(val available:Boolean,val busy:Boolean,val launch:()->Unit)
@Composable private fun rememberCsvExportAction(filename:String,write:(java.io.Writer)->Unit):CsvPageAction{
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var busy by remember{mutableStateOf(false)}
    // Freeze the selected pack/range at the time the picker opens.
    var pending by remember{mutableStateOf<((java.io.Writer)->Unit)?>(null)}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")){uri->
        val job=pending;pending=null
        if(uri!=null&&job!=null)scope.launch{
            busy=true
            val result=withContext(Dispatchers.IO){runCatching{context.contentResolver.openOutputStream(uri,"wt")?.bufferedWriter(Charsets.UTF_8)?.use{job(it)}?:error("无法打开文件")}}
            busy=false;Toast.makeText(context,if(result.isSuccess)"导出完成" else "导出失败",Toast.LENGTH_SHORT).show()
        }
    }
    return CsvPageAction(!busy&&pending==null,busy){if(!busy&&pending==null){pending=write;launcher.launch(filename)}}
}
@Composable private fun CsvExportButton(filename:String,label:String="导出 CSV",write:(java.io.Writer)->Unit){
    val action=rememberCsvExportAction(filename,write)
    TextButton(onClick=action.launch,enabled=action.available){Text(if(action.busy)"导出中" else label)}
}
@Composable internal fun HistoryChart(title:String,unit:String,digits:Int,trace:HistoryTrace,window:HistoryWindow,selected:Long?,onSelect:(Long)->Unit,expanded:Boolean=false,maxSnapMs:Long?=null,markers:List<Long> =emptyList(),
    allowFullscreen:Boolean=true,plotHeight:androidx.compose.ui.unit.Dp=if(expanded)250.dp else 150.dp,
    relativeTime:Boolean=false,onTransform:((Float,Float,Float)->Unit)?=null){
    fun stamp(at:Long,short:Boolean=false)=if(relativeTime)"+${at/1000}s" else formatBatteryTime(at,if(short)"MM-dd HH:mm" else "MM-dd HH:mm:ss")
    var fullscreen by remember{mutableStateOf(false)}
    val currentTransform by rememberUpdatedState(onTransform)
    val c=blue;val grid=muted.copy(alpha=.28f);val accent=mint;val eventColor=amber
    val dots=remember(trace,window){trace.dots.filter{it.at in window.from..window.to}}
    val min=dots.minOfOrNull{it.value};val max=dots.maxOfOrNull{it.value}
    val point=selected?.let{at->dots.minByOrNull{kotlin.math.abs(it.at-at)}}?.takeIf{selected!=null&&kotlin.math.abs(it.at-selected)<=(maxSnapMs?:maxOf(45000L,(window.to-window.from)/100))}
    // Keep title/button, readout, plot and axis in their own layout. This also
    // makes a standalone chart safe in a dialog or directly as screen content.
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(title+" · "+if(min!=null&&max!=null)fmt(min,digits)+"–"+fmt(max,digits)+" "+unit else "暂无数据",Modifier.weight(1f),fontSize=13.sp,fontWeight=FontWeight.SemiBold)
            if(allowFullscreen)TextButton(onClick={fullscreen=true},enabled=trace.dots.isNotEmpty(),modifier=Modifier.testTag("chart-fullscreen")){Text("全屏")}
        }
        if(fullscreen)ChartZoomDialog(title,unit,digits,trace,window,selected,onSelect,maxSnapMs,markers,relativeTime){fullscreen=false}
        Text(point?.let{stamp(it.at)+" · "+fmt(it.value,digits)+" "+unit}?: if(selected!=null)"该时间无邻近有效采样" else "点选查看真实采样",fontSize=11.sp,color=muted)
        if((min==null||max==null)&&onTransform==null)return@Column
        val lower=min?:0.0
        val upper=max?:1.0
        val range=(upper-lower).coerceAtLeast(if(digits==0)1.0 else Math.pow(10.0,-digits.toDouble()))
        val span=(window.to-window.from).coerceAtLeast(1)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            Column(Modifier.height(plotHeight),verticalArrangement=Arrangement.SpaceBetween){
                Text(fmt(max,digits),fontSize=10.sp,color=muted);Text(fmt(if(min!=null&&max!=null)(max+min)/2 else null,digits),fontSize=10.sp,color=muted);Text(fmt(min,digits),fontSize=10.sp,color=muted)
            }
            Canvas(Modifier.weight(1f).height(plotHeight).testTag("chart-plot")
                .then(if(onTransform!=null)Modifier.pointerInput(Unit){detectTransformGestures{centroid,pan,zoom,_->currentTransform?.invoke((centroid.x/size.width.coerceAtLeast(1)).coerceIn(0f,1f),pan.x/size.width.coerceAtLeast(1),zoom)}}else Modifier)
                .pointerInput(window){detectTapGestures{pt->onSelect(window.from+(pt.x/size.width.coerceAtLeast(1)*span).toLong().coerceIn(0,span))}}
                .then(if(onTransform==null)Modifier.pointerInput(window){detectDragGesturesAfterLongPress{change,_->change.consume();onSelect(window.from+(change.position.x/size.width.coerceAtLeast(1)*span).toLong().coerceIn(0,span))}}else Modifier)){
                fun pos(p:HistoryDot)=Offset(((p.at-window.from).toDouble()/span*size.width).toFloat().coerceIn(0f,size.width),(size.height*(1-(p.value-lower)/range)).toFloat().coerceIn(0f,size.height))
                repeat(3){i->val y=size.height*i/2;drawLine(grid,Offset(0f,y),Offset(size.width,y),1.dp.toPx())}
                dots.zipWithNext().forEach{(a,b)->if(!b.breakBefore)drawLine(c,pos(a),pos(b),1.6.dp.toPx())}
                dots.forEachIndexed{i,p->if(i==0||p.breakBefore||i==dots.lastIndex)drawCircle(c,2.dp.toPx(),pos(p))}
                markers.asSequence().filter{it in window.from..window.to}.map{((it-window.from).toDouble()/span*size.width).toInt()}.distinct().forEach{pixel->val x=pixel.toFloat();drawLine(eventColor.copy(alpha=.65f),Offset(x,0f),Offset(x,size.height),1.dp.toPx())}
                selected?.takeIf{it in window.from..window.to}?.let{at->val x=((at-window.from).toDouble()/span*size.width).toFloat();drawLine(accent,Offset(x,0f),Offset(x,size.height),1.dp.toPx())}
                point?.let{drawCircle(accent,4.dp.toPx(),pos(it))}
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            Text(stamp(window.from,true),fontSize=10.sp,color=muted)
            Text(unit,fontSize=10.sp,color=muted)
            Text(stamp(window.to,true),fontSize=10.sp,color=muted)
        }
    }
}
@Composable private fun ChartZoomDialog(title:String,unit:String,digits:Int,trace:HistoryTrace,window:HistoryWindow,selected:Long?,onSelect:(Long)->Unit,maxSnapMs:Long?,markers:List<Long>,relativeTime:Boolean,dismiss:()->Unit){
    // Freeze the opening snapshot, including gaps, so live charts do not shift while zoomed.
    val snapshot=remember{trace}
    val full=remember{ChartZoomWindow(window.from,window.to.coerceAtLeast(window.from+1))}
    val marks=remember{markers}
    var view by remember{mutableStateOf(full)}
    var cursor by remember{mutableStateOf(selected)}
    fun choose(at:Long){cursor=at;onSelect(at)}
    fun zoom(factor:Float){view=view.transform(full,.5f,0f,factor)}
    androidx.compose.ui.window.Dialog(onDismissRequest=dismiss,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize().testTag("chart-zoom-dialog"),color=bg){
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(dismiss,modifier=Modifier.testTag("chart-zoom-close")){Text("‹ 返回")}
                    Text(title,Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.Bold)
                    TextButton({view=full},modifier=Modifier.testTag("chart-zoom-reset")){Text("复位")}
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp),verticalAlignment=Alignment.CenterVertically){
                    OutlinedButton({zoom(.5f)},enabled=view.span<full.span,modifier=Modifier.weight(1f).testTag("chart-zoom-out")){Text("缩小")}
                    OutlinedButton({zoom(2f)},enabled=view.span>(full.span/100).coerceAtLeast(1),modifier=Modifier.weight(1f).testTag("chart-zoom-in")){Text("放大")}
                    Text(fmt(full.span.toDouble()/view.span,1)+"×",fontSize=13.sp,modifier=Modifier.testTag("chart-zoom-scale"))
                }
                Text("双指缩放 · 横向拖动 · 点击采样点 · 打开时快照",fontSize=11.sp,color=muted)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
                    val height=(maxHeight-90.dp).coerceAtLeast(100.dp)
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                        HistoryChart(title,unit,digits,snapshot,HistoryWindow(view.from,view.to),cursor,::choose,
                            maxSnapMs=maxSnapMs,markers=marks,allowFullscreen=false,plotHeight=height,relativeTime=relativeTime,
                            onTransform={anchor,pan,factor->view=view.transform(full,anchor,pan,factor)})
                    }
                }
            }
        }
    }
}

private fun eventMatches(pack:String,at:Long,event:String,query:String)=query.isBlank()||event.contains(query,true)||formatBatteryTime(at,"yyyy-MM-dd HH:mm:ss").contains(query)||SharedEvidence.eventId(pack,at,event).contains(query,true)||pack.contains(query,true)
@Composable internal fun EventInspectorDialog(pack:String,focus:EventFocus,linkedSessionId:String?=null,groupedRows:List<BatteryLogPoint> = emptyList(),customAlarm:AlarmEvent?=null,noticeText:String?=null,close:()->Unit){
    val context=LocalContext.current
    var section by rememberSaveable(focus.id){mutableIntStateOf(0)}
    val sectionScrolls=listOf(rememberScrollState(),rememberScrollState(),rememberScrollState())
    var minutes by remember(focus){mutableIntStateOf(5)}
    var cursor by remember(focus){mutableLongStateOf(focus.at)}
    var first by remember(focus){mutableStateOf(focus.metric)}
    var second by remember(focus){mutableStateOf(focus.comparison)}
    val window=remember(focus,minutes){focus.window(minutes)}
    val metrics=listOf(first,second).distinct()
    var result by remember(pack,window,first,second){mutableStateOf<Pair<BatteryTraceResult,EventEvidence>?>(null)}
    var failed by remember(pack,window,first,second){mutableStateOf(false)}
    var associatedCorrection by remember(pack,focus){mutableStateOf<BatteryAnomaly?>(null)}
    var jumpFocus by remember(pack,focus){mutableStateOf<EventFocus?>(null)}
    var sessionOpen by remember(pack,focus){mutableStateOf(false)}
    val bills by ChargeBills.state.collectAsState()
    val links by ChargeGrouping.state.collectAsState()
    LaunchedEffect(pack,focus){
        associatedCorrection=withContext(Dispatchers.IO){runCatching{
            val area=HistoryWindow((focus.at-CapacityCorrection.GROUP_SPAN-2500).coerceAtLeast(0),focus.at+CapacityCorrection.GROUP_SPAN)
            BmsArchiveStore.anomalies(context,pack,area).firstOrNull{a->a.jumps.any{SharedEvidence.eventId(pack,it.after.at,it.after.event)==focus.id}}
        }.getOrNull()}
    }
    jumpFocus?.let{EventInspectorDialog(pack,it){jumpFocus=null}}
    val sessionId=linkedSessionId?:associatedCorrection?.context?.session?.id
    if(sessionOpen)sessionId?.let{id->
        NoticeSessionDialog(NoticeEntry.of(pack,focus.at,NoticeKind.JUMP,focus.label,"关联实际会话 · 仅供上下文核对",sessionId=id),SessionStore.state.value.rows,bills,links){sessionOpen=false}
    }
    LaunchedEffect(pack,window,first,second){
        val loaded=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.traces(context,pack,window,metrics) to BmsArchiveStore.eventEvidence(context,pack,focus,window)}}
        result=loaded.getOrNull();failed=loaded.isFailure
    }
    androidx.compose.ui.window.Dialog(onDismissRequest=close,properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize(),color=bg){
            Column(Modifier.fillMaxSize().padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("事件详情",fontSize=20.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TextButton(onClick=close){Text("返回列表")}
                }
                StatsSectionTabs(listOf("概况","曲线","原始记录"),section,"event-inspector"){section=it}
                Column(Modifier.weight(1f).verticalScroll(sectionScrolls[section]),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    val correction=associatedCorrection
                    if(section==0){
                    if(correction!=null){
                        Card(colors=CardDefaults.cardColors(containerColor=panel)){
                            Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                CorrectionGroupSummary(correction)
                                if(correction.context?.session!=null)TextButton(onClick={sessionOpen=true}){Text("查看关联会话")}
                            }
                        }
                    }else{
                        Text(focus.label,color=amber,fontWeight=FontWeight.Bold)
                        if(sessionId!=null)TextButton(onClick={sessionOpen=true}){Text("查看关联会话")}
                    }
                    Text("当前事件 "+formatBatteryTime(focus.at)+" · 电池 "+pack.takeLast(8),fontSize=12.sp)
                    Text("事件 ID "+focus.id,fontSize=10.sp,color=muted)
                    noticeText?.let{Text(it,fontSize=13.sp)}
                    customAlarm?.let{DataFields(listOf("触发值" to ("${it.measured} ${it.unit}"),"阈值" to ("${it.threshold} ${it.unit}")),"自定义提醒")}
                    groupedRows.firstOrNull()?.let{r->
                        DataFields(listOf("SOC" to ("${r.soc}%"),"余量" to (fmt(r.remaining,3)+" Ah"),"电压" to (fmt(r.voltage,2)+" V"),"电流" to (fmt(r.current,2)+" A")),"记录快照")
                        Text("${groupedRows.size} 次观察 · 原始记录可查",fontSize=11.sp,color=muted)
                    }
                    }
                    if(section==1){
                    Tabs(listOf("±1分钟","±5分钟","±15分钟","±30分钟"),listOf(1,5,15,30).indexOf(minutes)){minutes=listOf(1,5,15,30)[it];cursor=focus.at}
                    Tabs(BatteryHistoryMetric.entries.map{it.label},first.ordinal){first=BatteryHistoryMetric.entries[it]}
                    DetailDisclosure("对比指标"){
                        Tabs(BatteryHistoryMetric.entries.map{it.label},second.ordinal){second=BatteryHistoryMetric.entries[it]}
                    }
                    TextButton(onClick={cursor=focus.at}){Text("定位事件时间")}
                    Text("橙线：事件 · 绿线：选中时间",fontSize=11.sp,color=muted)
                    if(failed)Text("读取失败，请关闭后重试",color=amber)
                    else if(result==null)Text("读取真实采样…",color=muted)
                    result?.let{(trace,_)->
                        Text("${trace.sampleCount} 个有效采样 · 缺失及断线不连线",fontSize=11.sp,color=muted)
                        trace.traces.zip(metrics).forEach{(series,m)->HistoryChart(m.label,m.unit,m.digits,series,window,cursor,{cursor=it},maxSnapMs=2500,markers=listOf(focus.at))}
                    }
                    }
                    if(section==2){
                        if(correction!=null){
DetailDisclosure("原始跳变证据（"+correction.jumps.size+" 次）"){
                                    correction.jumps.forEach{j->
                                        Text(j.classification.label+" · "+j.context.state.label,fontWeight=FontWeight.Medium,fontSize=12.sp)
                                        Text("跳变前",fontSize=11.sp,color=muted)
                                        j.before?.let{AnomalyEvidence(it)}?:Text("无相邻有效前值",fontSize=11.sp,color=muted)
                                        Text("跳变点",fontSize=11.sp,color=muted);AnomalyEvidence(j.after)
                                        val target=EventFocus.of(pack,j.after.at,j.after.event)
                                        Text("事件 ID "+target.id,fontSize=10.sp,color=muted)
                                        if(target.id!=focus.id)TextButton({jumpFocus=target}){Text("定位此事件")}
                                        HorizontalDivider()
                                    }
                                }
                        }
                        groupedRows.forEach{raw->
                            AnomalyEvidence(raw)
                            val target=EventFocus.of(pack,raw.at,raw.event)
                            if(target.id!=focus.id)TextButton(onClick={jumpFocus=target}){Text("定位此事件")}
                            HorizontalDivider()
                        }
                        if(failed)Text("读取失败，请关闭后重试",color=amber)
                        else if(result==null)Text("读取真实采样…",color=muted)
                        result?.let{(_,evidence)->
                        Text("原始采样证据",fontWeight=FontWeight.Bold)
                        if(evidence.exact==null)Text("事件时点无采样 · 仅显示范围内实测",color=amber,fontSize=12.sp)
                        listOf("事件前" to evidence.before,"事件时" to evidence.exact,"事件后" to evidence.after).forEach{(label,p)->
                            Text(label+(p?.let{" · "+fmt((it.at-focus.at)/1000.0,1)+" s"}?:" · 缺失"),fontWeight=FontWeight.SemiBold,fontSize=13.sp)
                            if(p!=null)AnomalyEvidence(p)
                        }
                        val a=evidence.before;val z=evidence.exact
                        if(a!=null&&z!=null&&evidence.adjacent){
                            Text("SOC ${a.soc}% → ${z.soc}% · 剩余变化 "+fmt(z.remaining-a.remaining,3)+" Ah",fontSize=12.sp)
                            Text("累计计数差 充/放 "+fmt(evidence.counterIn,3)+" / "+fmt(evidence.counterOut,3)+" Ah · 积分 "+fmt(z.integratedAh,3)+" Ah",fontSize=12.sp)
                            Text("剩余变化与积分差 "+fmt(z.integratedAh?.let{z.remaining-a.remaining-it},3)+" Ah",fontSize=12.sp)
                        }else if(evidence.counterGap!=null&&focus.label.contains("计数")){
                            val g=evidence.counterGap!!
                            Text("跨间隔计数参考 充/放 "+fmt(g.input,3)+" / "+fmt(g.output,3)+" Ah · 非连续电流积分",fontSize=12.sp,color=muted)
                        }else Text("无连续相邻证据，不能推算事件变化量。",fontSize=12.sp,color=muted)
                    }
                    }
                }
            }
        }
    }
}
private data class AnomalyListItem(val anomaly:BatteryAnomaly?=null,val alarm:AlarmEvent?=null){
    val at:Long get()=anomaly?.end?:checkNotNull(alarm).at
    val category:Int get()=when(anomaly?.kind){
        BatteryAnomalyKind.CALIBRATION->1
        BatteryAnomalyKind.JUMP->2
        BatteryAnomalyKind.BMS->3
        BatteryAnomalyKind.COUNTER->6
        BatteryAnomalyKind.OTHER->8
        else->when(alarm?.kind){Reminder.DELTA->4;Reminder.TEMP->5;Reminder.SOC->7;else->0}
    }
}
@Composable private fun AnomalyEvidence(p:BatteryLogPoint){
    Text(formatBatteryTime(p.at)+" · "+p.event,fontSize=11.sp,color=muted)
    DataFields(listOf("SOC" to ("${p.soc}%"),"余量" to (fmt(p.remaining,3)+" Ah"),"总压" to (fmt(p.voltage,2)+" V"),"电流" to (fmt(p.current,2)+" A"),"累计充入" to (fmt(p.cumIn,3)+" Ah"),"累计放出" to (fmt(p.cumOut,3)+" Ah"),"积分" to (fmt(p.integratedAh,3)+" Ah"),"压差" to ("${p.delta} mV"),"温度" to p.temp.bmsTemperatureText(),"MOS" to p.mos.bmsTemperatureText()))
}
@Composable private fun AnomalyCard(pack:String,item:AnomalyListItem,onCurve:(EventFocus)->Unit){
    val a=item.anomaly
    val alarm=item.alarm
    val title=a?.title?:alarm?.kind?.label.orEmpty()
    val raw=a?.jumps?.lastOrNull()?.after?:a?.point
    val focus=EventFocus.of(pack,item.at,raw?.event?:alarm?.kind?.name.orEmpty(),title)
    DataRecord(summarizeRecord(title).title,formatBatteryTime(item.at)+(a?.context?.state?.label?.let{" · "+it}?:""),MetricTone.ORANGE,{onCurve(focus)}){
        if(a!=null&&a.jumps.isNotEmpty()){
            val before=a.jumps.first().before
            val after=a.jumps.last().after
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                CompactMetric("SOC",(before?.soc?.let{"$it%"}?:"—")+" → ${after.soc}%",Modifier.weight(1f))
                CompactMetric("剩余容量",fmt(before?.remaining,3)+" → "+fmt(after.remaining,3)+" Ah",Modifier.weight(2f))
            }
            Text("修正参考 "+fmt(a.correctionAh,3)+" Ah · "+a.jumps.size+" 个原始事件",fontSize=11.sp,color=muted)
        }else if(alarm!=null){
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                CompactMetric("观测", "${alarm.measured} ${alarm.unit}",Modifier.weight(1f))
                CompactMetric("阈值", "${alarm.threshold} ${alarm.unit}",Modifier.weight(1f))
            }
            Text("自定义提醒（记录时阈值）",fontSize=11.sp,color=muted)
        }else if(raw!=null){
            RecordPreview(title)
            SampleFields(raw)
            if(raw.event.startsWith("BMS 首次观察"))Text("首次观察，非确认新触发",fontSize=11.sp,color=muted)
        }
    }
}

@Composable private fun BatteryTelemetryPanel(pack:String?,scroll:androidx.compose.foundation.ScrollState?=null){
    val context=LocalContext.current
    if(pack==null){Text("请选择电池",color=muted);return}
    val today=java.time.LocalDate.now().toString()
    var mode by rememberSaveable{mutableIntStateOf(0)}
    var period by rememberSaveable{mutableIntStateOf(2)}
    var customStart by rememberSaveable{mutableStateOf(today)}
    var customEnd by rememberSaveable{mutableStateOf(today)}
    var anchor by rememberSaveable{mutableLongStateOf(System.currentTimeMillis())}
    var focus by rememberSaveable{mutableStateOf<Long?>(null)}
    var eventOnly by rememberSaveable{mutableStateOf(false)}
    var page by rememberSaveable{mutableIntStateOf(0)}
    var eventPage by rememberSaveable{mutableIntStateOf(0)}
    var category by rememberSaveable{mutableIntStateOf(0)}
    var returnPeriod by rememberSaveable{mutableIntStateOf(2)}
    var returnAnchor by rememberSaveable{mutableLongStateOf(anchor)}
    var first by rememberSaveable{mutableStateOf(BatteryHistoryMetric.VOLTAGE.name)}
    var second by rememberSaveable{mutableStateOf("")}
    val metric=BatteryHistoryMetric.valueOf(first)
    val metrics=listOfNotNull(metric,BatteryHistoryMetric.entries.firstOrNull{it.name==second&&it!=metric})
    var selected by rememberSaveable{mutableStateOf<Long?>(null)}
    var expanded by rememberSaveable{mutableStateOf(false)}
    val range=when(period){
        0->HistoryWindow(anchor-600000,anchor);1->HistoryWindow(anchor-3600000,anchor)
        2->HistoryWindow(anchor-86400000,anchor);3->HistoryWindow(anchor-7*86400000L,anchor)
        4->HistoryWindow.dates(customStart,customEnd)
        6->HistoryWindow.dates(today,today)
        7->HistoryWindow(anchor-30*86400000L,anchor)
        else->focus?.let{HistoryWindow(it-300000,it+300000)}
    }
    var inspector by remember(pack){mutableStateOf<EventFocus?>(null)}
    var inspectorAlarm by remember(pack){mutableStateOf<AlarmEvent?>(null)}
    inspector?.let{EventInspectorDialog(pack,it,customAlarm=inspectorAlarm){inspector=null}}
    LaunchedEffect(mode){scroll?.scrollTo(0)}
    var zoomStart by remember(range){mutableFloatStateOf(0f)}
    var zoomEnd by remember(range){mutableFloatStateOf(1f)}
    val window=range?.let{r->HistoryWindow(r.from+((r.to-r.from)*zoomStart).toLong(),r.from+((r.to-r.from)*zoomEnd).toLong())}
    var rows by remember(pack,range,page,eventOnly,anchor,mode){mutableStateOf<List<BatteryLogPoint>?>(null)}
    var trace by remember(pack,range,first,second,anchor,mode){mutableStateOf<BatteryTraceResult?>(null)}
    var anomalies by remember(pack,range,anchor){mutableStateOf<List<BatteryAnomaly>?>(null)}
    var error by remember(pack,range,anchor,mode,page,first,second,eventOnly){mutableStateOf(false)}
    var anomalyError by remember(pack,range,anchor){mutableStateOf(false)}
    val alarms by AlarmHistory.state.collectAsState()
    LaunchedEffect(Unit){AlarmHistory.load(context)}
    LaunchedEffect(pack,range,anchor,mode){
        if(range!=null&&mode!=2){val result=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.anomalies(context,pack,range)}};anomalies=result.getOrNull();anomalyError=result.isFailure}
    }
    LaunchedEffect(pack,range,page,eventOnly,anchor,mode){
        if(range!=null&&mode==2){val result=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.telemetry(context,pack,page,eventOnly,window=range)}};rows=result.getOrNull();error=result.isFailure}
    }
    LaunchedEffect(pack,range,first,second,anchor,mode){
        if(range!=null&&mode==1){val result=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.traces(context,pack,range,metrics)}};trace=result.getOrNull();error=result.isFailure}
    }
    Tabs(listOf("异常事件","采样曲线","原始明细"),mode){if(it==0&&mode==1&&period==5){period=returnPeriod;anchor=returnAnchor};mode=it}
    Tabs(listOf("10分钟","1小时","24小时","7天","自定义","事件附近","今日","30天"),period){period=it;page=0;eventPage=0;selected=null;anchor=System.currentTimeMillis();if(it==5)focus=focus?:anchor}
    if(period==4)Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        DateField("开始",customStart,Modifier.weight(1f)){customStart=it;page=0;eventPage=0}
        DateField("结束",customEnd,Modifier.weight(1f)){customEnd=it;page=0;eventPage=0}
    }
    val exportOnly=mode==2&&eventOnly
    Row(verticalAlignment=Alignment.CenterVertically){
        Text("时间范围内真实记录",Modifier.weight(1f),fontSize=12.sp,color=muted)
        TextButton(onClick={anchor=System.currentTimeMillis();page=0;eventPage=0}){Text("刷新")}
        if(range!=null)CsvExportButton("MotoDash-sampling.csv","原始 CSV"){BmsArchiveStore.exportTelemetry(context,pack,range,exportOnly,it)}
    }
    if(range==null||window==null){Text("请核对开始和结束日期",color=amber);return}
    val alarmRows=remember(alarms,pack,range){alarms.events.filter{it.pack==pack&&it.at in range.from..range.to}.distinct()}
    val items=remember(anomalies,alarmRows){(anomalies.orEmpty().map{AnomalyListItem(anomaly=it)}+alarmRows.map{AnomalyListItem(alarm=it)}).sortedByDescending{it.at}}
    if(mode==0){
        Tabs(listOf("全部","疑似容量修正","容量/SOC","BMS告警/保护","压差","温度","离线计数","低电量","充入停止"),category){category=it;eventPage=0}
        if(anomalyError||alarms.error!=null)Text("部分事件读取失败，请刷新",color=amber)
        if(anomalies==null&&!anomalyError)Text("读取异常事件…",color=muted)
        var query by rememberSaveable{mutableStateOf("")}
        OutlinedTextField(query,{query=it;eventPage=0},label={Text("搜索时间 / 事件 / ID")},singleLine=true,modifier=Modifier.fillMaxWidth())
        val filtered=items.filter{item->
            val match=category==0||item.category==category||(category==2&&item.category==1)
            val a=item.anomaly
            val raw=a?.jumps?.map{it.after}.orEmpty().ifEmpty{listOfNotNull(a?.point)}
            match&&(query.isBlank()||raw.any{eventMatches(pack,it.at,it.event,query)}||item.alarm?.let{eventMatches(pack,it.at,it.kind.name,query)||it.kind.label.contains(query,true)}==true)
        }
        if(anomalies!=null||items.isNotEmpty()){
            Text("事件 ${items.size} 组 · SOC/Ah 跳变 ${anomalies.orEmpty().sumOf{it.selectedJumps.size}} 次 · 疑似修正 ${items.count{it.category==1}} 组",fontSize=13.sp,fontWeight=FontWeight.SemiBold)
            if(filtered.isEmpty())Text("该时间和分类暂无已记录事件",color=muted)
            val pages=((filtered.size+19)/20).coerceAtLeast(1)
            val safePage=eventPage.coerceIn(0,pages-1)
            if(pages>1)Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={eventPage=safePage-1},enabled=safePage>0){Text("上一页")}
                Text("${safePage+1}/$pages · ${filtered.size} 组",fontSize=12.sp)
                TextButton(onClick={eventPage=safePage+1},enabled=safePage+1<pages){Text("下一页")}
            }
            filtered.drop(safePage*20).take(20).forEach{item->
                key(item){AnomalyCard(pack,item){inspectorAlarm=item.alarm;inspector=it}}
            }
        }
        UiHelp("仅显示已记录触发点；跳变前后采样不计为额外事件。仅合并同一状态、同向、计数及积分证据连续的修正；状态切换、断线或计数冲突必须分开。历史原始记录不修改。自定义提醒来自已保存的提醒历史。","事件说明")
    }
    if(mode==1){
        Tabs(BatteryHistoryMetric.entries.map{it.label},metric.ordinal){first=BatteryHistoryMetric.entries[it].name}
        DetailDisclosure("双指标对比"){
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                FilterChip(second.isEmpty(),{second=""},label={Text("单图")})
                BatteryHistoryMetric.entries.filter{it!=metric}.forEach{m->FilterChip(second==m.name,{second=m.name},label={Text(m.label)})}
            }
        }
        val result=trace
        if(error)Text("读取曲线失败，请刷新",color=amber)
        else if(result==null)Text("读取时间范围曲线…",color=muted) else{
            val markers=items.flatMap{item->item.anomaly?.jumps?.takeIf{it.isNotEmpty()}?.map{it.after.at}?:listOf(item.at)}
            Text("${result.sampleCount} 个采样 · 断线/缺失不连线",fontSize=11.sp,color=muted)
            if(markers.isNotEmpty())Text("橙色线：已记录异常事件",fontSize=11.sp,color=amber)
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={expanded=!expanded}){Text(if(expanded)"缩小图表" else "放大图表")}
                TextButton(onClick={zoomStart=0f;zoomEnd=1f},enabled=zoomStart>0f||zoomEnd<1f){Text("重置缩放")}
            }
            RangeSlider(value=zoomStart..zoomEnd,onValueChange={if(it.endInclusive-it.start>=.01f){zoomStart=it.start;zoomEnd=it.endInclusive}})
            result.traces.zip(metrics).forEach{(series,m)->
                HistoryChart(m.label,m.unit,m.digits,series,window,selected,{selected=it},expanded,markers=markers)
                Text("有效 ${series.samples} · 曲线断点 ${series.gaps}",fontSize=11.sp,color=muted)
            }
        }
    }
    if(mode==2){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
            FilterChip(!eventOnly,{eventOnly=false;page=0},label={Text("全部明细")})
            FilterChip(eventOnly,{eventOnly=true;page=0},label={Text("跳变证据")})
        }
        if(error)Text("读取失败，请刷新",color=amber)
        val data=rows.orEmpty()
        if(rows==null&&!error)Text("读取明细…",color=muted) else if(data.isEmpty())Text("暂无采样",color=muted)
        Row(verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick={page--},enabled=page>0){Text("上一页")}
            Text("第 "+(page+1)+" 页",fontSize=12.sp)
            TextButton(onClick={page++},enabled=data.size==100){Text("下一页")}
        }
        data.forEach{r->key(r.at,r.event){
            var sampleOpen by remember{mutableStateOf(false)}
            DataRecord(formatBatteryTime(r.at),r.event,onOpen={sampleOpen=true}){SampleFields(r)}
            if(sampleOpen)RecordDetail("采样详情",{sampleOpen=false}){
                AnomalyEvidence(r)
                DataFields(listOf("功率" to (r.power.toString()+" W"),"时速" to (fmt(r.speed,1)+" km/h"),"剩余变化" to (fmt(r.ahChange,3)+" Ah"),"电流积分" to (fmt(r.integratedAh,3)+" Ah")))
                Text("电芯原始值",fontWeight=FontWeight.SemiBold)
                Text(r.cells,fontSize=12.sp)
            }
        }}
    }
    UiHelp("常规采样保留约30天；事件证据保留。图表从时间范围读取，长范围保留真实极值，不补造缺失，CSV导出匹配的原始采样。","采样说明")
}
@Composable private fun ArchivePanel(pack:String?,revision:Long){
    val context=LocalContext.current
    if(pack==null){Text("请先连接或选择已保存的保护板。",color=muted);return}
    var page by rememberSaveable(pack){mutableIntStateOf(0)}
    var index by rememberSaveable(pack){mutableStateOf("")}
    var event by rememberSaveable(pack){mutableStateOf("")}
    val today=java.time.LocalDate.now().toString()
    var start by rememberSaveable(pack){mutableStateOf(today)}
    var end by rememberSaveable(pack){mutableStateOf(today)}
    var byDate by rememberSaveable(pack){mutableStateOf(false)}
    val window=if(byDate)HistoryWindow.dates(start,end) else null
    val idx=index.toIntOrNull();val code=event.toIntOrNull()
    val valid=(!byDate||window!=null)&&(index.isEmpty()||idx!=null)&&(event.isEmpty()||code!=null)
    var result by remember(pack,page,idx,code,window){mutableStateOf<ArchivePage?>(null)}
    var failed by remember(pack,page){mutableStateOf(false)}
    DetailDisclosure("筛选序号 / 事件 / 同步日期"){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedTextField(index,{if(it.length<=5&&it.all(Char::isDigit)){index=it;page=0}},label={Text("序号")},singleLine=true,modifier=Modifier.weight(1f))
            OutlinedTextField(event,{if(it.length<=5&&it.all(Char::isDigit)){event=it;page=0}},label={Text("事件编号")},singleLine=true,modifier=Modifier.weight(1f))
        }
        FilterChip(byDate,{byDate=!byDate;page=0},label={Text("同步日期范围")})
        if(byDate)Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            DateField("开始",start,Modifier.weight(1f)){start=it;page=0}
            DateField("结束",end,Modifier.weight(1f)){end=it;page=0}
        }
    }
    LaunchedEffect(pack,page,revision,idx,code,window,valid){
        if(valid){val r=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.logs(context,pack,page,idx,code,window)}};result=r.getOrNull();failed=r.isFailure}
    }
    if(!valid){Text("请核对筛选条件",color=amber);return}
    val data=result
    if(failed){Text("本地归档读取失败",color=amber);return}
    if(data==null){Text("正在读取本地归档",color=muted);return}
    Row(verticalAlignment=Alignment.CenterVertically){Text("匹配 "+data.total+" 条",Modifier.weight(1f),fontWeight=FontWeight.Bold)
        CsvExportButton("MotoDash-BMS-archive.csv"){BmsArchiveStore.exportLogs(context,pack,idx,code,window,it)}}
    if(data.rows.isEmpty())Text("暂无匹配归档",color=muted,fontSize=12.sp)
    data.rows.forEach{r->
        key(r.log.index,r.capturedAt,r.log.event){
            BmsLogRecord("#"+r.log.index+"  "+r.log.title,"事件 "+r.log.event+" · 板内运行 "+r.log.runtime+" · 手机同步 "+formatBatteryTime(r.capturedAt),r.log.values.map{it.label to it.display()})
        }
    }
    if(data.total>30)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
        TextButton(onClick={page--},enabled=page>0){Text("上一页")}
        Text("${page+1} / ${(data.total+29)/30}",fontSize=12.sp)
        TextButton(onClick={page++},enabled=(page+1)*30<data.total){Text("下一页")}
    }
    UiHelp("相同序号但内容不同仍分别归档。累计运行时间不等同真实发生日期，不推算板内事件时间。","归档说明")
}
@Composable private fun BatteryCumulative(b:Battery){
    val c=b.counters
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Metric("累计循环容量",fmt(c.cycleAh,2)+" Ah",Modifier.weight(1f))
        Metric("BMS运行原始值",b.extra.runtimeMs?.toString()?:"—",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Metric("累计充入",fmt(c.chargeAh,2)+" Ah",Modifier.weight(1f))
        Metric("累计放出",fmt(c.dischargeAh,2)+" Ah",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Metric("累计充电",fmt(c.chargeSeconds?.div(3600.0),1)+" h",Modifier.weight(1f))
        Metric("累计放电",fmt(c.dischargeSeconds?.div(3600.0),1)+" h",Modifier.weight(1f))
    }
    Text("循环 / 保护次数：未知 · 累计量非满容量",fontSize=11.sp,color=muted)
}
@Composable private fun BatteryHealthPanel(b:Battery?,pack:String?){
    val context=LocalContext.current
    val storage by BmsArchiveStore.state.collectAsState()
    Text("BMS 报告 SOH "+(b?.counters?.soh?.let{"$it%"}?:"—"),fontSize=13.sp,color=muted)
    HorizontalDivider()
    Text("低电流电芯一致性",fontWeight=FontWeight.Bold)
    storage.error?.let{Text(it,color=amber,fontSize=12.sp)}
    if(pack==null){Text("请先连接保护板。",color=muted);return}
    var duration by rememberSaveable(pack){mutableIntStateOf(0)}
    var customStart by rememberSaveable(pack){mutableStateOf("")}
    var customEnd by rememberSaveable(pack){mutableStateOf("")}
    var editRange by remember{mutableStateOf(false)}
    val today=java.time.LocalDate.now()
    val zone=java.time.ZoneId.systemDefault()
    val dates=remember(duration,customStart,customEnd,today){
        if(duration==3)runCatching{java.time.LocalDate.parse(customStart) to java.time.LocalDate.parse(customEnd)}.getOrNull()
        else today.minusDays(listOf(6L,29L,89L)[duration.coerceIn(0,2)]) to today
    }
    StatsSectionTabs(listOf("7天","30天","90天","自定义"),duration,"cell-window"){if(it==3)editRange=true else duration=it}
    if(editRange){
        var from by remember{mutableStateOf(customStart.ifEmpty{today.minusDays(6).toString()})}
        var to by remember{mutableStateOf(customEnd.ifEmpty{today.toString()})}
        val valid=runCatching{val a=java.time.LocalDate.parse(from);val z=java.time.LocalDate.parse(to);!z.isBefore(a)&&!z.isAfter(today)&&java.time.temporal.ChronoUnit.DAYS.between(a,z)<=89}.getOrDefault(false)
        AlertDialog(onDismissRequest={editRange=false},title={Text("电芯分析日期范围")},text={Column{
            OutlinedTextField(from,{from=it},label={Text("开始 YYYY-MM-DD")},singleLine=true)
            OutlinedTextField(to,{to=it},label={Text("结束 YYYY-MM-DD")},singleLine=true)
            if(!valid)Text("日期须有效且不超过90天",fontSize=12.sp,color=amber)
        }},confirmButton={TextButton({customStart=from;customEnd=to;duration=3;editRange=false},enabled=valid){Text("应用")}},dismissButton={TextButton({editRange=false}){Text("取消")}})
    }
    val range=dates?:return
    val window=remember(range){HistoryWindow(range.first.atStartOfDay(zone).toInstant().toEpochMilli(),range.second.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())}
    Text("原始来源 "+pack.takeLast(8)+" · "+range.first+" 至 "+range.second,fontSize=11.sp,color=muted)
    var result by remember(pack,window){mutableStateOf<CellWindowResult?>(null)}
    var failed by remember(pack,window){mutableStateOf(false)}
    LaunchedEffect(pack,window,storage.revision){
        val read=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.cellWindow(context,pack,window)}}
        result=read.getOrNull();failed=read.isFailure
    }
    val rows=result?.rows
    if(result?.truncated==true)Text("样本过多，仅分析最近保留的 20000 条；范围不完整",color=amber,fontSize=12.sp)
    val cellCount=b?.cells?.size?:rows?.firstOrNull()?.cells?.size?:0
    val defaultBand=b?.soc?.div(20)?.coerceAtMost(4)?:rows?.firstOrNull()?.band?:4
    var bandOverride by rememberSaveable(pack){mutableIntStateOf(-1)}
    val band=if(bandOverride in 0..4)bandOverride else defaultBand
    UiHelp("选择相近 SOC 区间比较；仅采集 |电流| ≤ 2 A 的实时电芯，约每分钟一次。","低电流样本")
    StatsSectionTabs((0..4).map{"${it*20}–${(it+1)*20}%"},band,"cell-soc"){bandOverride=it}
    if(failed){Text("电芯历史读取失败",color=amber);return}
    if(rows==null){Text("读取中…",color=muted);return}
    val analysis=remember(rows,cellCount,band){BatteryHealth.analyze(rows.orEmpty(),cellCount,band)}
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        StatsMetric("匹配样本",analysis.samples.toString(),Modifier.weight(1f))
        StatsMetric("最大压差",if(analysis.samples>0)analysis.maxDelta.toString()+" mV" else "—",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        StatsMetric("平均压差",fmt(analysis.meanDelta,1)+" mV",Modifier.weight(1f))
        StatsMetric("P95 压差",analysis.p95Delta?.let{"$it mV"}?:"—",Modifier.weight(1f))
    }
    DetailDisclosure("同温度 · 同电流 · 同SOC对比"){ComparableCellPanel(pack,cellCount,band,window)}
    if(analysis.samples<5){Text("样本不足 · 需5个同区间低电流样本",color=muted,fontSize=12.sp);return}
    val daily=remember(rows,cellCount,band){CapacityAnalysis.dailyCells(rows.orEmpty(),cellCount,band)}
    val matching=remember(rows,cellCount,band){rows.orEmpty().filter{it.cells.size==cellCount&&it.band==band&&kotlin.math.abs(it.current)<=2.0&&it.cells.all{v->v in 500..5000}}.sortedBy{it.at}}
    var selected by rememberSaveable(pack){mutableStateOf<Long?>(null)}
    var dailyMetric by rememberSaveable{mutableIntStateOf(0)}
    if(daily.isNotEmpty())Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text("每日压差趋势",fontWeight=FontWeight.Bold)
        val dayDots=daily.map{day->java.time.LocalDate.parse(day.day).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()}
        val span=HistoryWindow(dayDots.first(),(dayDots.last()+86400000L).coerceAtLeast(dayDots.first()+1))
        Tabs(listOf("每日中位压差","每日最大压差"),dailyMetric){dailyMetric=it}
        val dots=daily.mapIndexed{i,day->HistoryDot(dayDots[i],if(dailyMetric==0)day.medianMv else day.maxMv.toDouble(),i>0&&dayDots[i]-dayDots[i-1]>90000000L)}
        HistoryChart("每日压差","mV",1,HistoryTrace(dots,daily.size,0),span,selected,{selected=it})
        selected?.let{at->daily.minByOrNull{day->kotlin.math.abs(java.time.LocalDate.parse(day.day).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()-at)}?.let{day->Text(day.day+" · 中位 "+fmt(day.medianMv,1)+" mV · 最大 "+day.maxMv+" mV · "+day.samples+" 样本",fontSize=12.sp)}}
    }
    var mode by rememberSaveable{mutableIntStateOf(0)}
    var cell by rememberSaveable(pack){mutableIntStateOf(1)}
    var kind by rememberSaveable{mutableIntStateOf(0)}
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
    Text("电芯排行与单体曲线",fontWeight=FontWeight.Bold)
    Tabs(listOf("低压频率","高压频率","平均偏差","最大低压偏差"),mode){mode=it}
    val ranked=when(mode){
        1->analysis.ranks.sortedByDescending{it.highCount}
        2->analysis.ranks.sortedBy{it.meanOffset}
        3->analysis.ranks.sortedByDescending{it.maxBelowMean}
        else->analysis.ranks
    }
    val scale=ranked.maxOfOrNull{if(mode==2)kotlin.math.abs(it.meanOffset) else if(mode==3)it.maxBelowMean else analysis.samples.toDouble()}?.coerceAtLeast(.001)?:1.0
    var allRanks by rememberSaveable(pack){mutableStateOf(false)}
    (if(allRanks)ranked else ranked.take(5)).forEach{rank->
        val value=when(mode){1->rank.highCount.toDouble();2->rank.meanOffset;3->rank.maxBelowMean;else->rank.lowCount.toDouble()}
        Row(Modifier.fillMaxWidth().clickable{cell=rank.index}.padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Text("#"+rank.index,modifier=Modifier.width(38.dp),fontSize=13.sp,color=if(cell==rank.index)mint else ink)
            LinearProgressIndicator(progress={(kotlin.math.abs(value)/scale).toFloat().coerceIn(0f,1f)},modifier=Modifier.weight(1f),color=if(mode==1)mint else amber,trackColor=bg)
            Text(if(mode<2)"${value.toInt()} / ${analysis.samples}" else fmt(value,1)+" mV",fontSize=12.sp,modifier=Modifier.width(88.dp))
        }
    }
    if(ranked.size>5)TextButton({allRanks=!allRanks}){Text(if(allRanks)"收起排行" else "查看全部 ${ranked.size} 芯")}
    if(cell in 1..cellCount&&matching.isNotEmpty()){
        val window=HistoryWindow(matching.first().at,matching.last().at.coerceAtLeast(matching.first().at+1))
        Text("电芯 #$cell · 匹配区间历史",fontWeight=FontWeight.Bold)
        Tabs(listOf("电压","相对均值","低压出现"),kind){kind=it}
        val dots=remember(matching,kind,cell){matching.mapIndexed{i,row->HistoryDot(row.at,when(kind){1->row.cells[cell-1]-row.cells.average();2->if(row.delta>=5&&row.cells[cell-1]==row.cells.minOrNull())1.0 else 0.0;else->row.cells[cell-1]/1000.0},i>0&&row.at-matching[i-1].at>120000L)}}
        HistoryChart("电芯 #$cell",if(kind==0)"V" else if(kind==1)"mV" else "次",if(kind==0)3 else if(kind==1)1 else 0,HistoryTrace(dots,dots.size,0),window,selected,{selected=it})
        Text("平均电压分布（相同SOC、低电流）",fontSize=12.sp,fontWeight=FontWeight.SemiBold)
        val average=remember(analysis,matching){analysis.ranks.sortedBy{it.index}.map{IndexedValue(it.index-1,kotlin.math.round(matching.map{row->row.cells[it.index-1]}.average()).toInt())}}
        CellVoltageChart(average,cell-1){cell=it+1}
    }
    }
    UiHelp("只有整组压差 ≥5 mV 才计最高/最低出现次数；每日不少于5个样本。历史分组只使用同SOC及低电流真实样本，不根据排名判断电芯损坏。","分析口径")

}

@Composable private fun ComparableCellPanel(pack:String,count:Int,band:Int,window:HistoryWindow){
    val c=LocalContext.current
    val result by produceState<Result<List<ComparedCells>>?>(null,pack,count,band,window){
        value=null;value=withContext(Dispatchers.IO){runCatching{
            val builder=ComparableCells(count,band)
            BmsArchiveStore.visitCanonicalTelemetry(c,pack,window){builder.accept(it.point)}
            builder.result()
        }}
    }
    val groups=result?.getOrNull()
    if(groups==null){Text(if(result?.isFailure==true)"读取失败"else "读取匹配样本…",fontSize=12.sp);return}
    val valid=groups.filter{it.samples>=5}
    Text("所选范围内保留的遥测 · ≤1点/分钟 · 至少5点",fontSize=11.sp,color=muted)
    if(valid.isEmpty()){Text("暂无足量同条件样本",fontSize=12.sp,color=muted);return}
    var index by rememberSaveable(pack,count,band){mutableIntStateOf(0)}
    val selected=valid[index.coerceIn(0,valid.lastIndex)]
    Row(verticalAlignment=Alignment.CenterVertically){
        TextButton({index=(index-1).coerceAtLeast(0)},enabled=index>0){Text("上一组")}
        Text(selected.condition.label,modifier=Modifier.weight(1f),fontSize=12.sp)
        TextButton({index=(index+1).coerceAtMost(valid.lastIndex)},enabled=index<valid.lastIndex){Text("下一组")}
    }
    Text("匹配 "+selected.samples+" 样本 · 平均压差 "+fmt(selected.meanDelta,1)+" mV · "+(index.coerceIn(0,valid.lastIndex)+1)+"/"+valid.size,fontSize=12.sp)
    selected.meanOffsets.forEachIndexed{i,v->
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("#"+(i+1),modifier=Modifier.width(38.dp),fontSize=12.sp)
            LinearProgressIndicator(progress={(kotlin.math.abs(v)/(selected.meanOffsets.maxOf{kotlin.math.abs(it)}.coerceAtLeast(1.0))).toFloat()},modifier=Modifier.weight(1f),color=if(v<0)amber else mint)
            Text(fmt(v,1)+" mV",modifier=Modifier.width(80.dp),fontSize=12.sp)
        }
    }
    Text("相对电芯均值 · 仅长期对比，非故障判断",fontSize=11.sp,color=muted)
}

@Composable private fun CapacityPanel(b:Battery?,pack:String?,history:SessionHistory,active:SessionRecord?,p:RidePreferences,selected:BatteryDisplay?=null){
    Text("容量分析 · 当前电池",fontWeight=FontWeight.Bold)
    if(pack==null){Text("请先选择电池，避免混合不同电池的历史。",color=muted);return}
    if(!history.loaded){Text("正在读取历史…",color=muted);return}
    history.error?.let{Text(it,color=amber,fontSize=12.sp)}
    val summary=remember(history.rows,pack,active?.id){CapacityAnalysis.summarize(history.rows,pack,active?.id)}
    val range=remember(history.rows,pack,active?.id,b?.remaining,p,selected){CapacityAnalysis.range(history.rows,pack,active?.id,if(selected!=null)selected.remaining else b?.remaining,p,selected?.learnedCapacity)}
    val context=LocalContext.current
    val candidates=remember(history.rows,summary){history.rows.filter{r->summary.samples.any{it.id==r.id}}}
    var anomalies by remember(pack,candidates){mutableStateOf<Set<String>?>(null)}
    var evidenceFailed by remember(pack,candidates){mutableStateOf(false)}
    LaunchedEffect(pack,candidates){
        val result=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.capacityAnomalies(context,pack,candidates)}}
        anomalies=result.getOrNull();evidenceFailed=result.isFailure
    }
    val credible=summary.samples.filter{anomalies!=null&&it.id !in anomalies.orEmpty()}
    val trustedMedian=if(credible.size>=3)CapacityAnalysis.median(credible.map{it.estimatedAh}) else null
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        StatsMetric("配置额定容量",fmt(p.ratedAh)+" Ah",Modifier.weight(1f))
        StatsMetric(if(b?.family==BmsFamily.JK)"BMS 满充容量" else "BMS 报告容量",fmt(b?.capacity)+" Ah",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        StatsMetric("BMS 剩余容量",fmt(b?.remaining)+" Ah",Modifier.weight(1f))
        StatsMetric("SOC 充入外推",fmt(trustedMedian)+" Ah",Modifier.weight(1f))
    }
    Text("最近合格充电段 "+summary.samples.size+"/10 · 至少 3 段显示中位估计",fontSize=12.sp,color=muted)
    if(trustedMedian!=null)Text("未观察到跳变的样本范围 "+fmt(credible.minOf{it.estimatedAh})+"–"+fmt(credible.maxOf{it.estimatedAh})+" Ah",fontSize=13.sp)
    if(evidenceFailed)Text("跳变证据读取失败，暂不显示合成估计",color=amber,fontSize=12.sp) else if(anomalies==null&&summary.samples.isNotEmpty())Text("正在核对跳变证据…",fontSize=12.sp,color=muted)
    UiHelp("仅用 SOC 上升 ≥30 个百分点、连续记录 ≥15 分钟、无明显放电的已留存充电段。按充入 Ah / SOC 增量外推，不能作为独立实测容量、SOH 或衰减结论。","容量外推规则")
    val df=remember{java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(java.time.ZoneId.systemDefault())}
    if(summary.samples.isNotEmpty()){
        val ordered=summary.samples.sortedBy{it.end}
        val dots=ordered.map{HistoryDot(it.end,it.estimatedAh,true)}
        var picked by rememberSaveable(pack){mutableStateOf<Long?>(null)}
        HistoryChart("SOC外推样本趋势","Ah",2,HistoryTrace(dots,dots.size,0),HistoryWindow(ordered.first().end,ordered.last().end.coerceAtLeast(ordered.first().end+1)),picked,{picked=it})
    }
    summary.samples.forEach{r->
        val warning=anomalies?.contains(r.id)==true
        Text(df.format(java.time.Instant.ofEpochMilli(r.end))+" · "+r.startSoc+"%→"+r.endSoc+"% · 充入 "+fmt(r.chargedAh)+" Ah · 外推 "+fmt(r.estimatedAh)+" Ah"+if(warning)" · 跳变证据 / 可信度不足" else "",fontSize=12.sp,color=if(warning)amber else ink)
    }
    HorizontalDivider()
    Text("续航情景 · 历史电耗",fontWeight=FontWeight.Bold)
    Text("同电池 · "+range.rides+" 段有效骑行",fontSize=12.sp,color=muted)
        UiHelp("每段≥3 km，最多10段；至少3段。","样本要求")
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        StatsMetric("典型电耗",fmt(range.typicalWhKm)+" Wh/km",Modifier.weight(1f))
        StatsMetric("典型情景",fmt(range.typicalKm,0)+" km",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        StatsMetric("高电耗情景",fmt(range.shortKm,0)+" km",Modifier.weight(1f))
        StatsMetric("低电耗情景",fmt(range.longKm,0)+" km",Modifier.weight(1f))
    }
    UiHelp("按历史净电耗、实时剩余Ah、标称电压、预留比例估算。离线公里数留空，不保证实际距离。","情景说明")

}
@Composable private fun AlarmHistoryPanel(pack:String?,b:Battery?){
    val context=LocalContext.current
    val state by AlarmHistory.state.collectAsState()
    LaunchedEffect(Unit){AlarmHistory.load(context)}
    if(pack==null){Text("请先选择电池。",color=muted);return}
    var inspector by remember(pack){mutableStateOf<EventFocus?>(null)}
    var inspectorRows by remember(pack){mutableStateOf<List<BatteryLogPoint>>(emptyList())}
    var inspectorAlarm by remember(pack){mutableStateOf<AlarmEvent?>(null)}
    inspector?.let{EventInspectorDialog(pack,it,groupedRows=inspectorRows,customAlarm=inspectorAlarm){inspector=null}}
    val today=java.time.LocalDate.now()
    var start by rememberSaveable{mutableStateOf(today.minusDays(6).toString())}
    var end by rememberSaveable{mutableStateOf(today.toString())}
    var allDates by rememberSaveable{mutableStateOf(false)}
    val window=if(allDates)HistoryWindow(0,Long.MAX_VALUE) else HistoryWindow.dates(start,end)
    val todayWindow=HistoryWindow.dates(today.toString(),today.toString())!!
    var refresh by remember{mutableIntStateOf(0)}
    var filter by rememberSaveable{mutableIntStateOf(0)}
    var page by rememberSaveable{mutableIntStateOf(0)}
    var events by remember(pack,window){mutableStateOf<List<BatteryLogPoint>?>(null)}
    var corrections by remember(pack,window){mutableStateOf<List<BatteryAnomaly>?>(null)}
    var todayTriggers by remember(pack){mutableStateOf<Int?>(null)}
    var error by remember(pack){mutableStateOf(false)}
    LaunchedEffect(pack,window,refresh){
        if(window!=null){
            val result=withContext(Dispatchers.IO){runCatching{
                val list=mutableListOf<BatteryLogPoint>()
                BmsArchiveStore.visitTelemetry(context,pack,window,eventOnly=true){list+=it}
                var count=0
                BmsArchiveStore.visitTelemetry(context,pack,todayWindow,eventOnly=true){if(BatteryHistoryEvents.confirmed(it.event))count++}
                val projected=if(list.any{CapacityCorrection.jumpLabel(it)})runCatching{BmsArchiveStore.anomalies(context,pack,window).filter{it.jumps.isNotEmpty()}}.getOrNull()else emptyList()
                Triple(list.toList(),count,projected)
            }}
            events=result.getOrNull()?.first;todayTriggers=result.getOrNull()?.second;corrections=result.getOrNull()?.third;error=result.isFailure
        }
    }
    val observed=b?.let{UnifiedBatteryStatus.reported(it)}
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
        Metric("当前告警",observed?.takeIf{b?.family==BmsFamily.ANT}?.count{it.startsWith("告警·")}?.toString()?:"未知",Modifier.weight(1f))
        Metric("当前保护",observed?.takeIf{b?.protectionKnown==true}?.count{it.startsWith("保护·")}?.toString()?:"未知",Modifier.weight(1f))
        Metric("今日BMS触发",todayTriggers?.toString()?:"—",Modifier.weight(1f))
    }
    if(b==null)Text("BMS 离线 · 当前告警/保护未知",color=amber,fontSize=12.sp)
    observed?.takeIf{it.isNotEmpty()}?.let{Text(it.joinToString(" · "),color=amber,fontSize=12.sp)}
    val exportEvents=events.orEmpty();val exportCustom=state.events;val exportFilter=filter
    Row(verticalAlignment=Alignment.CenterVertically){FilterChip(allDates,{allDates=!allDates;page=0},label={Text("全部日期")})
        TextButton(onClick={refresh++}){Text("刷新")}
        if(window!=null&&events!=null)CsvExportButton("MotoDash-alarms.csv"){
            val writer=it
            writer.appendLine("time_iso,type,event,SOC,Ah,V,A,delta_mV,temp_C,custom_value,threshold,unit")
            val categories=listOf("全部","BMS告警","保护","自定义","SOC/Ah","离线计数","连接","其他")
            exportEvents.filter{exportFilter==0||categories[exportFilter]==BatteryHistoryEvents.type(it.event)}.forEach{r->
                writer.appendLine(listOf(java.time.Instant.ofEpochMilli(r.at),BatteryHistoryEvents.type(r.event),r.event,r.soc,r.remaining,r.voltage,r.current,r.delta,r.temp.knownBmsTemperature(),null,null,null).joinToString(","){v->csvCell(v)})
            }
            if(exportFilter==0||exportFilter==3)exportCustom.filter{r->r.pack==pack&&r.at in window.from..window.to}.forEach{r->
                writer.appendLine(listOf(java.time.Instant.ofEpochMilli(r.at),"自定义",r.kind.label,null,null,null,null,null,null,r.measured,r.threshold,r.unit).joinToString(","){v->csvCell(v)})
            }
        }
    }
    var query by rememberSaveable{mutableStateOf("")}
    val categories=listOf("全部","BMS告警","保护","自定义","SOC/Ah","离线计数","连接","其他")
    DetailDisclosure("筛选 / 搜索 · "+categories[filter]){
    if(!allDates)Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        DateField("开始",start,Modifier.weight(1f)){start=it;page=0}
        DateField("结束",end,Modifier.weight(1f)){end=it;page=0}
    }
    Tabs(categories.map{if(it=="SOC/Ah")"容量/SOC" else it},filter){filter=it;page=0}
    OutlinedTextField(query,{query=it;page=0},label={Text("搜索时间 / 事件 / ID")},singleLine=true,modifier=Modifier.fillMaxWidth())
    }
    if(window==null){Text("请核对日期范围",color=amber);return}
    if(error)Text("报警历史读取失败",color=amber)
    state.error?.let{Text(it,color=amber,fontSize=12.sp)}
    if(events==null){Text("读取历史…",color=muted);return}
    val groupedAt=remember(corrections){corrections.orEmpty().flatMap{a->a.jumps.map{it.after.at}}.toSet()}
    val groups=remember(events,filter,query,groupedAt){BatteryHistoryEvents.groups(events.orEmpty().filter{
        !(CapacityCorrection.jumpLabel(it)&&it.at in groupedAt)&&(filter==0||categories[filter]==BatteryHistoryEvents.type(it.event))&&eventMatches(pack,it.at,it.event,query)
    })}
    val projected=remember(corrections,filter,query){if(filter==0||filter==4)corrections.orEmpty().filter{a->
        query.isBlank()||a.title.contains(query,true)||a.context?.state?.label?.contains(query,true)==true||a.jumps.any{eventMatches(pack,it.after.at,it.after.event,query)}
    }else emptyList()}
    val custom=remember(state.events,pack,window,filter,query){if(filter==0||filter==3)state.events.filter{it.pack==pack&&it.at in window.from..window.to&&(eventMatches(pack,it.at,it.kind.name,query)||it.kind.label.contains(query,true))} else emptyList()}
    val items=remember(groups,custom,projected){
        val raw:List<Pair<Long,Triple<List<BatteryLogPoint>,AlarmEvent?,BatteryAnomaly?>>> = groups.map{it.first().at to Triple(it,null,null)}
        val configured:List<Pair<Long,Triple<List<BatteryLogPoint>,AlarmEvent?,BatteryAnomaly?>>> = custom.map{it.at to Triple(emptyList(),it,null)}
        val merged:List<Pair<Long,Triple<List<BatteryLogPoint>,AlarmEvent?,BatteryAnomaly?>>> = projected.map{it.end to Triple(emptyList(),null,it)}
        (raw+configured+merged).sortedByDescending{it.first}
    }
    val pages=((items.size+19)/20).coerceAtLeast(1);val current=page.coerceIn(0,pages-1)
    Text("${items.size} 组事件 · 首次观察不计新触发",fontSize=12.sp,color=muted)
    if(items.isEmpty())Text("暂无匹配报警记录",color=muted)
    items.drop(current*20).take(20).forEach{(_,entry)->
        val r=entry.first.firstOrNull();val customEvent=entry.second;val correction=entry.third
        if(correction!=null)AnomalyCard(pack,AnomalyListItem(anomaly=correction)){inspectorRows=emptyList();inspectorAlarm=null;inspector=it}
        else if(r!=null){
            val summary=remember(r.event){summarizeRecord(r.event)}
            val tone=when{
                BatteryHistoryEvents.confirmed(r.event)&&BatteryHistoryEvents.type(r.event)=="保护"->MetricTone.RED
                BatteryHistoryEvents.confirmed(r.event)->MetricTone.ORANGE
                BatteryHistoryEvents.type(r.event)=="离线计数"->MetricTone.ORANGE
                else->MetricTone.NORMAL
            }
            DataRecord(summary.title,formatBatteryTime(r.at)+(if(entry.first.size>1)" · ${entry.first.size} 次观察" else ""),tone,{
                inspectorRows=entry.first;inspectorAlarm=null;inspector=EventFocus.of(pack,r.at,r.event)
            }){
                RecordPreview(r.event)
                SampleFields(r)
                if(r.event.startsWith("BMS 首次观察"))Text("首次观察，非确认新触发",fontSize=11.sp,color=muted)
            }
        }else if(customEvent!=null){
            DataRecord(customEvent.kind.label,formatBatteryTime(customEvent.at)+" · 自定义提醒",MetricTone.ORANGE,{
                inspectorRows=emptyList();inspectorAlarm=customEvent;inspector=EventFocus.of(pack,customEvent.at,customEvent.kind.name,customEvent.kind.label)
            }){
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    CompactMetric("触发值","${customEvent.measured} ${customEvent.unit}",Modifier.weight(1f))
                    CompactMetric("阈值","${customEvent.threshold} ${customEvent.unit}",Modifier.weight(1f))
                }
            }
        }
    }
    if(pages>1)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
        TextButton({page=current-1},enabled=current>0){Text("上一页")};Text("${current+1} / $pages",fontSize=12.sp);TextButton({page=current+1},enabled=current<pages-1){Text("下一页")}
    }
    UiHelp("首次观察、确认触发、恢复独立记录。重连不计新报警；离线状态未知，保留原始事件与时间。","报警口径")
}
@Composable private fun RideSettings(p:RidePreferences,update:(RidePreferences)->Unit,pack:String?,stopped:Boolean,demo:()->Unit,section:String){
    val context=LocalContext.current
    val backup by LocalBackup.state.collectAsState()
    if(section=="battery"){
    Text(if(pack!=null)"当前电池配置 · "+pack.takeLast(8) else "未选择电池 · 默认配置",fontSize=12.sp,color=muted)
    var voltage by rememberSaveable(p.nominalV){mutableStateOf(fmt(p.nominalV,1))}
    var capacity by rememberSaveable(p.ratedAh){mutableStateOf(fmt(p.ratedAh,1))}
    var reserve by rememberSaveable(p.reserve){mutableStateOf(p.reserve.toString())}
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        OutlinedTextField(voltage,{voltage=it.take(8)},label={Text("标称 V")},singleLine=true,modifier=Modifier.weight(1f))
        OutlinedTextField(capacity,{capacity=it.take(8)},label={Text("额定 Ah")},singleLine=true,modifier=Modifier.weight(1f))
        OutlinedTextField(reserve,{reserve=it.take(3)},label={Text("整包预留 %")},singleLine=true,modifier=Modifier.weight(1f))
    }
    val v=voltage.toDoubleOrNull();val a=capacity.toDoubleOrNull();val r=reserve.toIntOrNull()
    Button(onClick={if(v!=null&&a!=null&&r!=null)update(p.copy(nominalV=v,ratedAh=a,reserve=r))},enabled=v!=null&&v in 12.0..150.0&&a!=null&&a in 1.0..1000.0&&r!=null&&r in 0..40,modifier=Modifier.fillMaxWidth()){Text("保存估算参数")}
    Text("按电池保存 · 仅估算 / 模拟，不覆盖 BMS 实测。",fontSize=11.sp,color=muted)
    }
    if(section=="alerts"){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text("电池自定义提醒",Modifier.weight(1f));Switch(p.alerts,{update(p.copy(alerts=it))})
    }
    var delta by rememberSaveable(p.deltaMv){mutableStateOf(p.deltaMv.toString())}
    var temp by rememberSaveable(p.temperatureC){mutableStateOf(p.temperatureC.toString())}
    var soc by rememberSaveable(p.lowSoc){mutableStateOf(p.lowSoc.toString())}
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        OutlinedTextField(delta,{delta=it.take(4)},label={Text("压差 mV")},singleLine=true,modifier=Modifier.weight(1f))
        OutlinedTextField(temp,{temp=it.take(3)},label={Text("温度 °C")},singleLine=true,modifier=Modifier.weight(1f))
        OutlinedTextField(soc,{soc=it.take(2)},label={Text("低电 %")},singleLine=true,modifier=Modifier.weight(1f))
    }
    val d=delta.toIntOrNull();val t=temp.toIntOrNull();val l=soc.toIntOrNull()
    Button(onClick={if(d!=null&&t!=null&&l!=null)update(p.copy(deltaMv=d,temperatureC=t,lowSoc=l))},enabled=d!=null&&d in 5..1000&&t!=null&&t in 20..100&&l!=null&&l in 1..50,modifier=Modifier.fillMaxWidth()){Text("保存提醒阈值")}
    Text("持续5秒 · 仅提醒，非保护设定 · 需通知授权",fontSize=11.sp,color=muted)
    }
    if(section=="demo"){
    Text("离线模拟",fontWeight=FontWeight.Bold)
    OutlinedButton(onClick=demo,enabled=stopped&&!backup.busy,modifier=Modifier.fillMaxWidth()){Text("进入模拟驾驶")}
    if(!stopped)Text("先停止 BMS 及小牛监控。",fontSize=11.sp,color=muted)
    }
    if(section=="backup"){
    val config by ConfigBackup.state.collectAsState()
    Text("本地历史备份",fontWeight=FontWeight.Bold)
    var pendingUri by remember{mutableStateOf<Uri?>(null)}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->if(uri!=null)LocalBackup.start(context,uri,false)}
    val restore=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->pendingUri=uri}
    OutlinedButton(onClick={export.launch("MotoDash-backup-"+java.time.LocalDate.now()+".mdbackup")},enabled=(!AssetCaptureRuntime.ENABLED||stopped)&&!backup.busy&&!config.busy,modifier=Modifier.fillMaxWidth()){Text("备份全部历史")}
    OutlinedButton(onClick={restore.launch(arrayOf("application/json","text/plain","application/octet-stream"))},enabled=stopped&&!backup.busy&&!config.busy,modifier=Modifier.fillMaxWidth()){Text("恢复备份（保留已有记录）")}
    if(pendingUri!=null)AlertDialog(onDismissRequest={pendingUri=null},title={Text("校验历史备份？")},text={Text("先校验文件并预览冲突，确认后仅导入缺失记录。两类数据库独立提交，失败可重新导入。文件需来自可信来源。")},confirmButton={TextButton(onClick={pendingUri?.let{LocalBackup.start(context,it,true)};pendingUri=null}){Text("确认恢复")}},dismissButton={TextButton(onClick={pendingUri=null}){Text("取消")}})
    backup.preview?.let{preview->AlertDialog(onDismissRequest={LocalBackup.confirm(false)},title={Text("历史恢复预览")},text={Text("新增会话 "+preview.newSessions+" 条 · 同ID已有 "+preview.existingSessions+" 条 · 模型差异 "+preview.modelConflicts+" 项。现有会话不覆盖，模型按原安全合并策略处理。")},confirmButton={TextButton({LocalBackup.confirm(true)}){Text("恢复")}},dismissButton={TextButton({LocalBackup.confirm(false)}){Text("取消")}})}
    if(backup.message.isNotEmpty())Text(backup.message,color=if(backup.busy)mint else muted,fontSize=12.sp)
    Text("监控中可备份；恢复前须停止 BMS 与原车监控。",fontSize=12.sp,color=muted)
    val configExport=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->if(uri!=null)ConfigBackup.start(context,uri,false)}
    val configRestore=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)ConfigBackup.start(context,uri,true)}
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        OutlinedButton(onClick={configExport.launch("MotoDash-config-"+java.time.LocalDate.now()+".json")},enabled=!backup.busy&&!config.busy,modifier=Modifier.weight(1f)){Text("备份配置")}
        OutlinedButton(onClick={configRestore.launch(arrayOf("application/json","text/plain","application/octet-stream"))},enabled=stopped&&!backup.busy&&!config.busy,modifier=Modifier.weight(1f)){Text("恢复配置")}
    }
    config.preview?.let{preview->AlertDialog(onDismissRequest={ConfigBackup.finish(context,null)},title={Text("配置恢复预览")},text={Text("新增 "+preview.added+" 项 · 冲突 "+preview.conflicts+" 项 · 相同 "+preview.same+" 项 · 壁纸 "+preview.wallpapers+" 张（已有不同壁纸 "+preview.wallpaperConflicts+" 张）。可仅补缺或明确覆盖；不修改历史、配对和密钥。")},
        confirmButton={TextButton({ConfigBackup.finish(context,false)}){Text("仅补缺")}},
        dismissButton={Row{TextButton({ConfigBackup.finish(context,null)}){Text("取消")};TextButton({ConfigBackup.finish(context,true)}){Text("覆盖配置")}}})}
    if(config.message.isNotEmpty())Text(config.message,fontSize=12.sp,color=muted)
    UiHelp("配置文件另存：自定义字段、主题、壁纸、速度/记录策略、电池配置、提醒、电价；不包含配对、设备地址和密钥。","配置范围")

    UiHelp("包含历史表、容量检测、速度区间、续航模型、自定义报警、已录入费用及已保存 GPS 轨迹；不含配对及密钥。新格式不设旧版 32 MiB / 25 万行上限。","备份范围")
    }
}
class DemoActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        setContent{
            val prefs=remember{RidePreferences.read(this,intent.getStringExtra("profile"))}
            var day by rememberSaveable{mutableStateOf(prefs.day)}
            DashTheme(prefs.copy(day=day)){
                var scene by rememberSaveable{mutableStateOf(DemoScene.CRUISE)}
                var seconds by remember(scene){mutableIntStateOf(0)}
                var points by remember(scene){mutableStateOf(emptyList<LivePoint>())}
                val now=SystemClock.elapsedRealtime()
                val sample=DemoEngine.sample(scene,seconds,prefs)
                val alertEngine=remember(scene){ReminderEngine()}
                var warnings by remember(scene){mutableStateOf(emptySet<Reminder>())}
                LaunchedEffect(scene){while(true){
                    val t=SystemClock.elapsedRealtime()
                    val s=DemoEngine.sample(scene,seconds,prefs)
                    points=LiveHistory.append(points,LivePoint(t,s.speed,s.battery.power/1000.0,s.battery.voltage))
                    warnings=alertEngine.step(t,s.battery,prefs.copy(alerts=true)).active
                    delay(1000);seconds++
                }}
                val fake=Dashboard(status="模拟",battery=sample.battery,speed=sample.speed,batteryAt=now,gpsAt=now,active=true,history=points,reminders=warnings)
                val m=Metrics(sample.battery,sample.speed,fake,sample.consumption,prefs,true)
                var tab by rememberSaveable{mutableIntStateOf(0)}
                var full by rememberSaveable{mutableStateOf(false)}
                val conf=LocalConfiguration.current
                val wide=conf.screenWidthDp>conf.screenHeightDp&&conf.screenWidthDp>=480
                if(full)RideFullscreen(m){full=false} else Surface(color=bg,modifier=Modifier.fillMaxSize()){
                    Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Text("模拟数据 · 不记录",fontWeight=FontWeight.Bold,color=amber,modifier=Modifier.weight(1f))
                            TextButton(onClick={day=!day}){Text(if(day)"夜间" else "日间")}
                            TextButton(onClick={finish()}){Text("退出")}
                        }
                        DemoScene.entries.chunked(2).forEach{group->Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            group.forEach{v->FilterChip(selected=scene==v,onClick={scene=v},label={Text(v.label)})}
                        }}
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            listOf("仪表","电池","曲线").forEachIndexed{i,v->FilterChip(selected=tab==i,onClick={tab=i},label={Text(v)})}
                        }
                        when(tab){0->{DashboardPanel(m,DashboardSettings(),wide,{});ChargingPanel(sample.battery,sample.speed)};1->BatteryPanel(sample.battery,wide);else->Trends(fake,now,wide)}
                        OutlinedButton(onClick={full=true},modifier=Modifier.fillMaxWidth()){Text("模拟全屏仪表")}
                        Text("仅模拟 · 不读设备、不保存行程、不发通知",fontSize=11.sp,color=muted)
                    }
                }
            }
        }
    }
}

@Composable private fun ChargingPanel(b:Battery?,speed:Double?,showSoc:Boolean=true,session:SessionRecord?=null,onOpen:(()->Unit)?=null,selected:BatteryDisplay?=null){
    val e=ChargingEstimate.compute(b,speed,selected)
    val paused=b!=null&&session?.evidence?.chargeProof?.phase==ChargePhase.PAUSED
    if(e==null&&!paused)return
    Card(modifier=if(onOpen!=null)Modifier.fillMaxWidth().clickable{onOpen()}else Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text(if(paused)"充电暂停 · 等待确认" else "充电 / 回充进度",fontWeight=FontWeight.Bold)
            if(showSoc)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text((if(selected?.estimated==true)"≈"else "")+fmt(if(selected!=null)selected.soc else b?.soc?.toDouble(),if(selected?.estimated==true)1 else 0)+"%",color=mint,fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                Text(fmt(b?.current?.let{kotlin.math.abs(it)},1)+" A · "+fmt(b?.power?.let{kotlin.math.abs(it)/1000.0},2)+" kW",fontSize=14.sp)
            }
            val soc=if(selected!=null)selected.soc else b?.soc?.toDouble()
            if(showSoc&&soc!=null)LinearProgressIndicator(progress={(soc/100).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),color=mint,trackColor=bg)
            if(selected!=null)Text(selected.source,fontSize=11.sp,color=muted)
            fun time(m:Int?):String=if(m==null)"—" else "${m/60}h ${m%60}min"
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                StatsMetric("BMS 报告剩余时间",time(e?.bmsMinutes.takeUnless{paused}),Modifier.weight(1f))
                StatsMetric("按当前电流估算",time(e?.constantCurrentMinutes.takeUnless{paused}),Modifier.weight(1f))
            }
            session?.let{Text("本次会话实测 "+chargeDuration(it.seconds)+" · 总历时 "+chargeDuration(((it.end-it.start)/1000.0).coerceAtLeast(it.seconds))+" · "+fmt(it.chargeAh,3)+" Ah",fontSize=12.sp)}
            if(onOpen!=null)Text("查看充电详情 ›",color=mint,fontSize=12.sp)
            Text("估计尚需 "+fmt(e?.missingAh.takeUnless{paused},2)+" Ah；电流后期可能下降，时间不保证。"+if(speed==null)" 无有效速度，无法确认是外部充电。" else "",fontSize=11.sp,color=muted)
        }
    }
}
@Composable private fun RideFullscreen(m:Metrics,exit:()->Unit){
    val context=LocalContext.current
    val activity=context as? ComponentActivity
    DisposableEffect(activity){
        val c=activity?.let{WindowCompat.getInsetsController(it.window,it.window.decorView)}
        val old=c?.systemBarsBehavior
        val awake=activity?.window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)!=0
        c?.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c?.hide(WindowInsetsCompat.Type.systemBars())
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose{c?.show(WindowInsetsCompat.Type.systemBars());if(old!=null)c?.systemBarsBehavior=old;if(!awake)activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
    }
    BackHandler(onBack=exit)
    val config=LocalConfiguration.current
    val landscape=config.screenWidthDp>config.screenHeightDp
    Surface(color=bg,modifier=Modifier.fillMaxSize()){
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=12.dp,vertical=6.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(if(m.demo)"模拟 · 全屏" else if(m.b!=null)"BMS 在线 · "+batteryMode(m.b) else "BMS 无实时数据",fontSize=14.sp,color=if(m.demo||m.b==null)amber else mint,modifier=Modifier.weight(1f))
                TextButton(onClick=exit){Text("退出全屏")}
            }
            if(landscape){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                    FullNumber(if(m.demo)"模拟速度" else if(m.speedEstimated)"预估时速" else "速度 · "+(m.d.speedSource?.label?:"等待定位"),fmt(m.speed,0),"km/h",Color(MetricColorEngine.speedArgb(m.speed,m.speedEstimated,dynamicMetricColors(),LocalPalette.current==dayPalette)),Modifier.weight(1f),true)
                    FullNumber("电池功率",fmt(m.b?.power?.div(1000.0),2),"kW",metricToneColor(MetricColorEngine.power(m.b?.power?.div(1000.0),10.0,dynamicMetricColors())),Modifier.weight(1f),true)
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        BatteryStrip(m.b,m.batteryDisplay)
                        Metric("预计续航",fmt(m.range,0)+" km",Modifier.fillMaxWidth(),phoneMetricTone(m,DashMetric.RANGE))
                    }
                }
            }else{
                FullNumber(if(m.demo)"模拟速度" else if(m.speedEstimated)"预估时速" else "速度 · "+(m.d.speedSource?.label?:"等待定位"),fmt(m.speed,0),"km/h",Color(MetricColorEngine.speedArgb(m.speed,m.speedEstimated,dynamicMetricColors(),LocalPalette.current==dayPalette)),Modifier.fillMaxWidth(),false)
                FullNumber("电池功率",fmt(m.b?.power?.div(1000.0),2),"kW",metricToneColor(MetricColorEngine.power(m.b?.power?.div(1000.0),10.0,dynamicMetricColors())),Modifier.fillMaxWidth(),false)
                BatteryStrip(m.b,m.batteryDisplay)
                Metric("预计续航",fmt(m.range,0)+" km",Modifier.fillMaxWidth(),phoneMetricTone(m,DashMetric.RANGE))
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Metric("压差",m.display(DashMetric.DELTA),Modifier.weight(1f),phoneMetricTone(m,DashMetric.DELTA))
                Metric("MOS",m.display(DashMetric.MOS),Modifier.weight(1f),phoneMetricTone(m,DashMetric.MOS))
                Metric("电压",m.display(DashMetric.VOLTAGE),Modifier.weight(1f),phoneMetricTone(m,DashMetric.VOLTAGE))
            }
            if(!m.demo)TripSummary(m.trip,m.d.tripLive?.id==m.trip?.id&&m.trip!=null)
            if(m.b?.protection?.let{it!=0L}==true)Text("BMS 保护状态 · 请停车核对",color=amber)
            m.d.reminders.forEach{Text(it.label,color=amber,fontSize=13.sp)}
            Text("手机读数仅供参考，勿在骑行中操作。",fontSize=11.sp,color=muted)
        }
    }
}
@Composable private fun TripSummary(r:SessionRecord?,live:Boolean){
    Text(if(live)"本次骑行 · 记录中" else if(r!=null)"最近一次骑行 · 已记录" else "本次骑行 · 等待记录",fontWeight=FontWeight.Bold)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Metric("行程里程",fmt(r?.km,2)+" km",Modifier.weight(1f))
        Metric("净耗容量",fmt(r?.netAh,2)+" Ah",Modifier.weight(1f))
        Metric("平均电效",fmt(r?.kmPerAh,2)+" km/Ah",Modifier.weight(1f),if(r?.estimatedMetrics==true)amber else mint)
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Metric("净耗电量",fmt(r?.netWh?.div(1000),3)+" kWh",Modifier.weight(1f))
        Metric("平均电耗",fmt(r?.consumption,1)+" Wh/km",Modifier.weight(1f),if(r?.estimatedMetrics==true)amber else ink)
        Metric("骑行充入容量",fmt(r?.chargeAh,2)+" Ah",Modifier.weight(1f))
    }
    r?.samplingLabel?.let{Text(it+" · 平均值仅供参考",fontSize=11.sp,color=amber)}
    if(r?.dischargeAh==null&&r!=null)Text("历史缺放电 Ah · 电效不回填",fontSize=11.sp,color=muted)
    else if(r!=null&&r.kmPerAh==null)UiHelp("电效需至少 0.1 km、净耗 0.05 Ah 及有效速度样本。","电效 · 样本不足")
}
@Composable private fun FullNumber(title:String,value:String,unit:String,color:Color,modifier:Modifier,compact:Boolean){
    Card(modifier=modifier,colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(12.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Text(title,color=muted,fontSize=13.sp)
            Text(value,fontSize=if(compact)52.sp else 72.sp,fontWeight=FontWeight.Bold,color=color,maxLines=1)
            Text(unit,fontSize=16.sp,color=muted)
        }
    }
}
@Composable private fun ReleasePanel(openLatest:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var checking by remember{mutableStateOf(false)}
    var result by remember{mutableStateOf<ReleaseResult?>(null)}
    var message by remember{mutableStateOf("")}
    OutlinedButton(onClick={
        checking=true;result=null;message=""
        scope.launch{
            val r=withContext(Dispatchers.IO){runCatching{ReleaseCheck.check(context.packageManager.getPackageInfo(context.packageName,0).versionName.orEmpty())}}
            checking=false;result=r.getOrNull();message=if(r.isFailure)"检查失败，请检查网络或使用 GitHub 入口" else if(result?.newer==true)"发现新版本 "+result?.tag else "当前已是最新正式版本"
        }
    },enabled=!checking,modifier=Modifier.fillMaxWidth()){Text(if(checking)"检查中…" else "检查新版本")}
    if(message.isNotEmpty())Text(message,fontSize=12.sp,color=muted)
    result?.takeIf{it.newer}?.let{r->Button(onClick={runCatching{context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(r.page)))}},modifier=Modifier.fillMaxWidth()){Text("打开 "+r.tag+" 下载页")}}
    OutlinedButton(openLatest,modifier=Modifier.fillMaxWidth()){Text("查看 GitHub 发布")}
}


@Composable private fun AdvancedBatteryDetails(b:Battery?){
    if(b==null)return
    if(b.family==BmsFamily.JK){
        DetailDisclosure("JK 原始状态"){
            Text("协议版式 "+(b.jk?.variant?:"未知")+" · 电芯掩码 "+(b.jk?.cellMask?.toString(16)?.let{"0x"+it}?:"未知"),fontSize=12.sp)
            Text("保护 / 状态位 "+(b.jk?.protectionMask?.toString(16)?.let{"0x"+it}?:"未知")+" · 未知位 "+(b.jk?.unknownStatusMask?.toString(16)?.let{"0x"+it}?:"未知"),fontSize=12.sp)
            Text("均衡原始状态 "+(b.jk?.balanceState?:"未知"),fontSize=12.sp)
            Text("温度采样 "+(if(b.jk?.temperatureDataComplete==true)"完整" else "不完整 / 未知"),fontSize=12.sp)
            if(b.jk?.temperatureDataComplete==false)b.jk?.observedTemperatures?.takeIf{it.isNotEmpty()}?.let{Text("部分传感器已报告 "+it.joinToString("/")+" °C，非完整温度列表",fontSize=12.sp)}
        };return
    }
    if(b.family==BmsFamily.JBD){
        DetailDisclosure("JBD 原始状态"){
            Text("保护位 "+(b.jbd?.protectionMask?.toString(16)?.let{"0x"+it}?:"未知")+" · 均衡位 "+(b.jbd?.balanceMask?.toString(16)?.let{"0x"+it}?:"未知"),fontSize=12.sp)
            Text("固件原始值 "+(b.jbd?.softwareVersionRaw?:"未知")+" · MOS 原始值 "+(b.jbd?.rawFetStatus?:"未知"),fontSize=12.sp)
            Text("温度采样 "+(if(b.jbd?.temperatureDataComplete==true)"完整" else "不完整 / 未知"),fontSize=12.sp)
            if(b.jbd?.temperatureDataComplete==false)b.jbd?.observedTemperatures?.takeIf{it.isNotEmpty()}?.let{Text("部分传感器已报告 "+it.joinToString("/")+" °C，非完整温度列表",fontSize=12.sp)}
        };return
    }
    val e=b.extra
    DetailDisclosure("扩展信息 / 原始状态"){
        Text("电池类型 ID "+(e.batteryType?:"—")+" · BMS 类型 ID "+(e.bmsType?:"—")+" · 运行 "+fmt(e.runtimeMs?.div(3600000.0),2)+" h",fontSize=12.sp)
        Text("DV "+fmt(e.dv,1)+" V · CV "+fmt(e.cv,1)+" V · DSV "+fmt(e.dsv,1)+" V",fontSize=12.sp)
        Text("均衡原始状态 "+(e.balanceState?:"—")+" · 位 "+(e.balanceBits?.toULong()?.toString(16)?:"—"),fontSize=12.sp)
        Text("告警位 0x"+b.warning.toULong().toString(16)+" · 保护位 0x"+b.protection.toULong().toString(16),fontSize=12.sp)
        Text("最近充电时长 "+fmt(b.counters.lastChargeSeconds?.div(60.0),1)+" min · 上次充电间隔 "+fmt(e.chargeIntervalSeconds?.div(3600.0),1)+" h",fontSize=12.sp)
        Text("预计放电剩余 "+(e.dischargeMinutes?:"—")+" min · 高速电流 "+fmt(e.fastCurrent,1)+" A",fontSize=12.sp)
        UiHelp("协议原始字段，类型 ID、均衡位及运行单位需实车核对，缺失不推算。","协议字段说明")
    }
}
@Composable private fun BatteryEnginePanel(pack:String?,raw:Battery?,selected:BatteryDisplay,live:Boolean,prefs:RidePreferences,readOnly:Boolean=false){
    val c=LocalContext.current
    val states by BatteryEngineStore.state.collectAsState()
    val rev by BatteryEngineStore.modeRevision.collectAsState()
    LaunchedEffect(pack){BatteryEngineStore.load(c,pack)}
    val s=pack?.let{states[it]}
    val mode=remember(pack,rev){BatteryEngineStore.mode(c,pack)}
    var anchor by remember(pack){mutableStateOf<Boolean?>(null)}
    var message by remember(pack){mutableStateOf("")}
    Text(if(readOnly)"旧来源独立计算 · 历史参考"else "独立电池计算",fontWeight=FontWeight.Bold)
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
        BatterySource.entries.forEach{v->FilterChip(selected=mode==v,enabled=pack!=null&&!readOnly,onClick={BatteryEngineStore.setMode(c,pack,v)},label={Text(when(v){BatterySource.BMS->"BMS";BatterySource.DASH->"Dash";BatterySource.FUSION->"融合"},fontSize=12.sp)},modifier=Modifier.weight(1f))}
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Metric("Dash 估算电量",fmt(s?.soc,1)+"%",Modifier.weight(1f))
        Metric("Dash 剩余估算",fmt(s?.remaining,3)+" Ah",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Metric("BMS 原始电量",fmt(raw?.soc?.toDouble(),0)+"%",Modifier.weight(1f))
        Metric("BMS 原始剩余",fmt(raw?.remaining,3)+" Ah",Modifier.weight(1f))
    }
    Text("当前仪表："+selected.source+" · "+selected.confidence.label+(if(!live)" · 离线快照"else ""),fontSize=12.sp,color=muted)
    if(s?.referenceOnly==true)
        Text("Dash 仅参考 · 未校准；融合安全优先。",fontSize=12.sp,color=amber)
    if(raw?.protection?.let{p->p!=0L}==true||raw?.soc?.let{v->v<=10}==true)
        Text("BMS 安全状态优先，不被估算替代",fontSize=12.sp,color=amber)
    s?.let{
        Text("Dash "+it.basis.label+" · "+it.confidence.label+" · 最后有效 "+formatBatteryTime(it.last.wall),fontSize=11.sp,color=muted)
        Text("满充基准 "+(if(it.anchoredEstimate)"有效" else "待重新确认")+" · 最近 "+(it.latestFull?.let{t->formatBatteryTime(t)}?:"—")+" · 固定预留 "+fmt(selected.reserveCapacity(prefs)?.times(prefs.reserve/100.0),2)+" Ah",fontSize=12.sp)
        val diff=if(raw!=null&&it.remaining!=null)it.remaining-raw.remaining else null
        DataFields(listOf("容量差（Dash − BMS）" to (fmt(diff,3)+" Ah"),"未知/参考缺口" to (it.unknownGaps.toString()+" 次")),"容量差与缺口")
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Metric("当前有效容量",fmt(it.capacity,2)+" Ah",Modifier.weight(1f))
            Metric("学习可用容量",fmt(it.learnedCapacity,2)+" Ah",Modifier.weight(1f))
        }
        Text("额定配置 "+fmt(it.rated,2)+" Ah · "+if(it.learnedCapacity==null)"未启用学习容量" else "已启用端点实测学习",fontSize=11.sp,color=muted)
        DataFields(listOf("疑似容量修正" to (it.correctionSteps.toString()+" 次"),"净修正" to (fmt(it.correctionNetAh,3)+" Ah")),"本版核验 · 不计入真实充放电")
        it.events.lastOrNull{e->e.jump!=null}?.jump?.let{e->
            DetailDisclosure("最近容量变化 · "+e.classification.label){
                Text(e.reason+" · "+e.confidence.label,fontSize=12.sp)
                Text("BMS "+fmt(e.before.remaining,3)+" → "+fmt(e.after.remaining,3)+" Ah；SOC "+e.before.soc+"% → "+e.after.soc+"%",fontSize=12.sp)
                Text("实际积分 "+fmt(e.integratedAh,3)+" Ah · 计数净变化 "+fmt(e.counterNet,3)+" Ah · 修正 "+fmt(e.correctionAh,3)+" Ah",fontSize=12.sp)
                Text("电压 "+fmt(e.before.voltage,2)+" → "+fmt(e.after.voltage,2)+" V · 电流 "+fmt(e.before.current,2)+" → "+fmt(e.after.current,2)+" A",fontSize=12.sp)
                Text("温度 "+(e.before.temp?:"—")+" → "+(e.after.temp?:"—")+" °C · 压差 "+(e.before.deltaMv?:"—")+" → "+(e.after.deltaMv?:"—")+" mV",fontSize=12.sp)
            }
        }
        DetailDisclosure("计数与模型详情"){
            it.witness?.let{w->
                val counter=CounterReconciliation.between(w.start.wall,it.last.wall,w.start.inAh,w.start.outAh,it.last.inAh,it.last.outAh)
                Text("当前计数对账差 充/放 "+fmt(counter?.input?.minus(w.totals.input),3)+" / "+fmt(counter?.output?.minus(w.totals.output),3)+" Ah",fontSize=12.sp)
            }
            DataFields(listOf("实测充入" to (fmt(it.measured.input,3)+" Ah"),"实测放出" to (fmt(it.measured.output,3)+" Ah"),"实测充入电能" to (fmt(it.measured.inWh/1000,3)+" kWh"),"实测放出电能" to (fmt(it.measured.outWh/1000,3)+" kWh"),"恢复充入" to (fmt(it.recovered.input,3)+" Ah"),"恢复放出" to (fmt(it.recovered.output,3)+" Ah"),"待验证充入" to (fmt(it.reference.input,3)+" Ah"),"待验证放出" to (fmt(it.reference.output,3)+" Ah")),"实测、恢复与参考")
            Text("当前计数校验（各缺口独立核验）：充 "+(if(it.verifiedIn)"通过"else "待足量样本")+" · 放 "+(if(it.verifiedOut)"通过"else "待足量样本"),fontSize=11.sp,color=muted)
            Text("静置模型 "+it.restEvidence.size+" 点（新核验 "+it.qualifiedRestCycles+" 个独立周期） · "+if(it.qualifiedRestCycles>=2)"需电压/温度匹配且多周期一致" else "样本积累中",fontSize=11.sp,color=muted)
        }
        DetailDisclosure("容量校准与学习"){
            Text("仅正常使用。独立满充／正常使用下限需由你依据电池厂家或充电器确认；不要求放到底，不改变任何保护参数。",fontSize=12.sp,color=amber)
            val rested=!readOnly&&live&&it.rest?.let{r->it.last.wall-r.since>=60000}==true
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedButton(enabled=rested,onClick={anchor=true},modifier=Modifier.weight(1f)){Text("确认满充",fontSize=12.sp)}
                OutlinedButton(enabled=rested&&it.cycle!=null,onClick={anchor=false},modifier=Modifier.weight(1f)){Text("确认使用下限",fontSize=12.sp)}
            }
            Text("静置低电流满60秒才开放确认；至少两次无缺口且相互一致的端点实测，才启用学习容量。计数恢复周期仅作参考。",fontSize=11.sp,color=muted)
            it.capacityEvidence.asReversed().take(10).forEach{e->Text(formatBatteryTime(e.end)+" · "+fmt(e.ah,2)+" Ah · "+(if(e.recoveredGaps==0)"端点实测"else "含计数恢复（参考）")+(if(e.detector!=null)" · 检测交叉核验"else ""),fontSize=12.sp)}
            if(message.isNotEmpty())Text(message,fontSize=12.sp,color=amber)
        }
    }
    anchor?.let{full->
        AlertDialog(onDismissRequest={anchor=null},title={Text(if(full)"确认正常满充"else "确认厂家规定的正常使用下限")},
            text={Text(if(full)"仅在你已独立确认正常充满且电池已停止充电时记录锚点。BMS显示100%本身不构成满充证据。"else "仅在正常使用已到厂家允许的使用下限、且你能独立确认时记录。不要为了学习容量继续放电或触发保护。")},
            confirmButton={TextButton(onClick={message=if(BatteryEngineStore.anchor(c,pack,full,SystemClock.elapsedRealtime()))"已记录校准证据"else "条件不足：需要实时低电流静置及有效端点周期";anchor=null}){Text("确认已核实")}},
            dismissButton={TextButton(onClick={anchor=null}){Text("取消")}})
    }
    UiHelp("融合采用有有效锚点且可信的 Dash；否则明确回退到 BMS。低电量或保护状态优先显示 BMS。仅连续积分及已核验计数恢复构成独立容量；待验证计数、静置模型及换源前估算只是参考。电压稳定不单独证明容量不变，且不用于覆盖有效估算。","计算说明")
    HorizontalDivider()
}

@Composable private fun BatteryEngineEvents(pack:String?){
    val c=LocalContext.current
    val states by BatteryEngineStore.state.collectAsState()
    LaunchedEffect(pack){BatteryEngineStore.load(c,pack)}
    val rows=pack?.let{states[it]}?.events.orEmpty()
    if(rows.isEmpty())return
    var expanded by rememberSaveable(pack){mutableStateOf(false)}
    Row(verticalAlignment=Alignment.CenterVertically){
        Text("容量计算事件 · "+rows.size,Modifier.weight(1f),fontWeight=FontWeight.Bold)
        CsvExportButton("MotoDash-battery-engine.csv"){w->
            w.appendLine("at,kind,reason,before_Ah,after_Ah,counter_in_Ah,counter_out_Ah,previous_at,jump_kind,classification,context,confidence,integral_Ah,counter_net_Ah,correction_Ah,before_V,after_V,before_A,after_A,before_C,after_C,before_delta_mV,after_delta_mV,before_SOC,after_SOC,dash_before_Ah,dash_after_Ah")
            rows.forEach{e->val j=e.jump;w.appendLine(listOf(e.at,e.kind,e.reason,e.before,e.after,e.input,e.output,e.previousAt,j?.kind?.name,j?.classification?.name,j?.context?.name,j?.confidence?.name,j?.integratedAh,j?.counterNet,j?.correctionAh,j?.before?.voltage,j?.after?.voltage,j?.before?.current,j?.after?.current,j?.before?.temp,j?.after?.temp,j?.before?.deltaMv,j?.after?.deltaMv,j?.before?.soc,j?.after?.soc,j?.independentBefore,j?.independentAfter).joinToString(","){csvCell(it)})}
        }
    }
    rows.asReversed().take(if(expanded)rows.size else 3).forEach{e->
        DetailDisclosure(formatBatteryTime(e.at)+" · "+e.kind){
            Text(e.reason,fontSize=12.sp);Text(fmt(e.before,3)+" → "+fmt(e.after,3)+" Ah",fontSize=12.sp)
            if(e.input!=null||e.output!=null)Text("计数增量 充/放 "+fmt(e.input,3)+" / "+fmt(e.output,3)+" Ah",fontSize=12.sp)
            e.previousAt?.let{Text("起点 "+formatBatteryTime(it),fontSize=11.sp,color=muted)}
            e.jump?.let{j->
                Text(j.kind.label+" · "+j.classification.label+" · "+j.context.label+" · "+j.confidence.label,fontSize=12.sp)
                Text("BMS SOC "+j.before.soc+"% → "+j.after.soc+"% · Dash "+fmt(j.independentBefore,3)+" → "+fmt(j.independentAfter,3)+" Ah",fontSize=12.sp)
                Text("积分净容量 "+fmt(j.integratedAh,3)+" Ah · 计数净容量 "+fmt(j.counterNet,3)+" Ah · 修正 "+fmt(j.correctionAh,3)+" Ah",fontSize=12.sp)
                Text("电压 "+fmt(j.before.voltage,2)+" → "+fmt(j.after.voltage,2)+" V · 电流 "+fmt(j.before.current,2)+" → "+fmt(j.after.current,2)+" A",fontSize=12.sp)
                Text("温度 "+(j.before.temp?:"—")+" → "+(j.after.temp?:"—")+" °C · 压差 "+(j.before.deltaMv?:"—")+" → "+(j.after.deltaMv?:"—")+" mV",fontSize=12.sp)
                Text("单体最低/最高 "+(j.before.minMv?:"—")+"/"+(j.before.maxMv?:"—")+" → "+(j.after.minMv?:"—")+"/"+(j.after.maxMv?:"—")+" mV",fontSize=11.sp,color=muted)
            }
        }
    }
    if(rows.size>3)TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起计算事件"else "查看全部计算事件")}
    HorizontalDivider()
}

@Composable private fun IndependentCapacityPanel(b:Battery?,pack:String,rated:Double,controls:PanelControls){
    val c=LocalContext.current
    val all by AdvancedStore.state.collectAsState()
    LaunchedEffect(pack){AdvancedStore.load(c,pack)}
    val s=all[pack]?:run{SideEffect{controls.capacityAvailable=false};return}
    var message by remember(pack){mutableStateOf("")}
    Text("独立容量检测",fontWeight=FontWeight.Bold)
    UiHelp("同一电池、连续无缺口、与独立计算已确认满充及正常使用下限的同一实测周期交叉核验，才关联学习证据。部分检测、未知缺口或计数恢复仅供参考，不重复累计、不直接修改剩余容量。","学习联动")
    s.error?.let{Text(it,color=amber)}
    if(s.run==null){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton(onClick={message=if(AdvancedStore.start(c,pack,false,rated))"" else "等待实时保护板数据"},enabled=b!=null&&s.error==null,modifier=Modifier.weight(1f)){Text("放电检测")}
            OutlinedButton(onClick={message=if(AdvancedStore.start(c,pack,true,rated))"" else "等待实时保护板数据"},enabled=b!=null&&s.error==null,modifier=Modifier.weight(1f)){Text("充电检测")}
        }
    }else{
        Text(if(s.dischargeHeld)"充电前放电检测已暂停 · 待结算" else if(s.run.charge)"充电检测中" else "放电检测中",color=if(s.dischargeHeld)amber else mint)
        if(s.dischargeHeld&&!s.dischargeHeldExact)Text("起止证据不足，仅保存已观测部分；不作为完整容量校准。",fontSize=12.sp,color=amber)
        CapacityResult(s.run)
        OutlinedButton(onClick={AdvancedStore.finish(c,pack)},modifier=Modifier.fillMaxWidth()){Text(if(s.dischargeHeld)"结算并保存已测部分" else "结束并保存检测")}
    }
    if(message.isNotEmpty())Text(message,color=amber,fontSize=12.sp)
    Text("正常使用，无需放空 · 非仪器实测",fontSize=11.sp,color=muted)
    UiHelp("仅实测连续样本，断连不积分；计数器独立核对。检测跨重启保留最近检查点。","检测规则")
    var page by rememberSaveable(pack){mutableIntStateOf(0)}
    val pages=((s.reports.size+9)/10).coerceAtLeast(1);val current=page.coerceIn(0,pages-1)
    Text("检测报告 · ${s.reports.size} 条",fontWeight=FontWeight.Bold)
    val capacityCsv=rememberCsvExportAction("MotoDash-capacity-reports.csv"){writer->
        writer.appendLine("start_iso,end_iso,direction,rated_Ah,net_Ah,start_SOC,end_SOC,out_Ah,in_Ah,out_Wh,in_Wh,observed_seconds,coverage,gaps,counter_out_Ah,counter_in_Ah,counters_valid,recovered_in_Ah,recovered_out_Ah,reference_in_Ah,reference_out_Ah,accounted_coverage,unresolved_gaps,corrected_net_Ah,end_unconfirmed")
        s.reports.forEach{r->writer.appendLine(listOf(java.time.Instant.ofEpochMilli(r.start),java.time.Instant.ofEpochMilli(r.end),if(r.charge)"charge" else "discharge",r.rated,r.netAh,r.startSoc,r.endSoc,r.totals.outAh,r.totals.inAh,r.totals.outWh,r.totals.inWh,r.totals.seconds,r.coverage,r.gaps,r.counterOut,r.counterIn,r.validCounters,r.recoveredIn.takeIf{r.trackingGaps},r.recoveredOut.takeIf{r.trackingGaps},r.referenceIn.takeIf{r.trackingGaps},r.referenceOut.takeIf{r.trackingGaps},r.accountedCoverage,r.unresolvedGaps,r.correctedNetAh,r.endUnconfirmed).joinToString(","){csvCell(it)})}
    }
    SideEffect{controls.capacityAvailable=s.reports.isNotEmpty()&&capacityCsv.available}
    LaunchedEffect(controls.command){if(controls.command=="capacity-report-csv"){controls.command=null;if(s.reports.isNotEmpty())capacityCsv.launch()}}
    if(s.reports.isNotEmpty())DetailDisclosure("容量检测趋势 · 同方向同SOC范围"){
        val comparable=remember(s.reports){s.reports.groupBy{Triple(it.charge,it.startSoc,it.endSoc)}.values.filter{it.size>=2}.sortedByDescending{it.size}}
        if(comparable.isEmpty())Text("暂无同方向、同SOC范围的重复检测",fontSize=12.sp,color=muted)
        comparable.take(5).forEach{group->
            val first=group.first()
            Text((if(first.charge)"充电 "else "放电 ")+first.startSoc+"→"+first.endSoc+"% · "+group.size+" 次",fontSize=12.sp)
            group.sortedByDescending{it.end}.take(20).forEach{r->Text(formatBatteryTime(r.end)+" · 实测 "+fmt(r.netAh,3)+" Ah · 对账 "+fmt(r.correctedNetAh,3)+" Ah · 覆盖 "+fmt(r.coverage*100,1)+"%",fontSize=11.sp)}
        }
        Text("同SOC范围参考 · 非满容量 / SOH",fontSize=11.sp,color=muted)
    }
    s.reports.drop(current*10).take(10).forEach{r->
        DetailDisclosure(formatBatteryTime(r.start)+" · "+(if(r.charge)"充电" else "放电")+" · "+fmt(r.netAh,2)+" Ah"){CapacityResult(r);CapacityReportHistory(pack,r)}
    }
    if(pages>1)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
        TextButton({page=current-1},enabled=current>0){Text("上一页")};Text("${current+1} / $pages",fontSize=12.sp);TextButton({page=current+1},enabled=current<pages-1){Text("下一页")}
    }
    HorizontalDivider()
}
@Composable private fun LogEvidenceDisclosure(pack:String,start:Long,end:Long,gaps:List<LogInterval>,ride:Boolean){
    if(start<0||end<=start)return
    DetailDisclosure("历史日志对账"){
        val c=LocalContext.current
        var refresh by remember{mutableIntStateOf(0)}
        val snapshot=remember(pack,start,refresh){LogInterval(start,end) to gaps}
        val result by produceState<Result<LogAudit>?>(null,pack,snapshot){
            value=null
            value=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.logEvidence(c,pack,snapshot.first,snapshot.second)}}
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(formatBatteryTime(snapshot.first.start)+" → "+formatBatteryTime(snapshot.first.end),Modifier.weight(1f),fontSize=11.sp,color=muted)
            TextButton({refresh++}){Text("刷新")}
        }
        val a=result?.getOrNull()
        if(a==null)Text(if(result?.isFailure==true)"日志读取失败" else "正在核对原始日志…",fontSize=12.sp,color=muted)
        else if(a.samples==0)Text("无日志样本 · 未连接或已过保留期",fontSize=12.sp,color=amber)
        else{
            val m=a.totals
            Text("有效时间点 "+a.samples+" · 同时刻重复行 "+a.duplicates+" · 冲突 "+a.conflicts+" 组",fontSize=12.sp)
            Text("首末采样 "+(a.firstAt?.let{formatBatteryTime(it)}?:"—")+" → "+(a.lastAt?.let{formatBatteryTime(it)}?:"—"),fontSize=11.sp,color=muted)
            LogAmountsRows(m)
            Text("无可积分日志 "+chargeDuration(a.unknownSeconds)+" · 计数未覆盖 "+chargeDuration((a.window.seconds-m.counterSeconds).coerceAtLeast(0.0)),fontSize=12.sp,color=amber)
            if(ride)Text("同源短间隔速度样本 "+fmt(m.pairedKm.takeIf{m.pairedSeconds>0},3)+" km · "+fmt(m.pairedWhKm,1)+" Wh/km（日志参考，非同步证明，不参与续航学习）",fontSize=12.sp)
            if(a.gaps.isNotEmpty()){
                Text("明确未覆盖区间 · "+a.gaps.size+" 段",fontWeight=FontWeight.Bold,fontSize=12.sp)
                var page by remember(snapshot){mutableIntStateOf(0)}
                val pages=(a.gaps.size+9)/10
                val current=page.coerceIn(0,pages-1)
                a.gaps.drop(current*10).take(10).forEach{g->
                    Text(formatBatteryTime(g.window.start)+" → "+formatBatteryTime(g.window.end),fontSize=11.sp,color=muted)
                    LogAmountsRows(g.amounts)
                    Text("无可积分 "+chargeDuration((g.window.seconds-g.amounts.dense.seconds-g.amounts.sparse.seconds).coerceAtLeast(0.0))+" · 计数未覆盖 "+chargeDuration((g.window.seconds-g.amounts.counterSeconds).coerceAtLeast(0.0)),fontSize=11.sp,color=amber)
                    HorizontalDivider()
                }
                if(pages>1)Row(verticalAlignment=Alignment.CenterVertically){TextButton({page=current-1},enabled=current>0){Text("上一页")};Text("${current+1}/$pages");TextButton({page=current+1},enabled=current+1<pages){Text("下一页")}}
            }
            UiHelp("短间隔日志积分与稀疏估算均为原始日志参考，非会话新增实测。累计计数只反映经过样本的充放增量，来源未知；不得将计数与积分相加。已有会话或已恢复容量不重复累计，SOC/Ah 跳变不计为电量。","日志口径")
        }
    }
}
@Composable private fun LogAmountsRows(m:LogAmounts){
    fun line(label:String,v:Measure)=label+" "+chargeDuration(v.seconds)+" · 充/放 "+fmt(v.inAh.takeIf{v.seconds>0},3)+" / "+fmt(v.outAh.takeIf{v.seconds>0},3)+" Ah · "+fmt(v.inWh.takeIf{v.seconds>0}?.div(1000),3)+" / "+fmt(v.outWh.takeIf{v.seconds>0}?.div(1000),3)+" kWh"
    Text(line("短间隔积分参考",m.dense),fontSize=12.sp)
    Text(line("稀疏估算参考",m.sparse),fontSize=12.sp)
    Text("累计计数参考 充/放 "+fmt(m.counterIn,3)+" / "+fmt(m.counterOut,3)+" Ah · "+chargeDuration(m.counterSeconds),fontSize=12.sp)
    if(m.gapCounterSeconds>0)Text("非短间隔的计数子集 "+fmt(m.gapCounterIn,3)+" / "+fmt(m.gapCounterOut,3)+" Ah（不另加）",fontSize=11.sp,color=muted)
}
@Composable private fun CapacityReportHistory(pack:String,r:CapacityRun){
    val c=LocalContext.current
    if(r.start>=0&&r.end>r.start){
        LogEvidenceDisclosure(pack,r.start,r.end,remember(r){LogEvidenceWindows.capacity(r)},false)
        DetailDisclosure("同期骑行 / 充电记录"){
            val records by produceState<Result<List<SessionRecord>>?>(null,pack,r.start,r.end){
                value=withContext(Dispatchers.IO){runCatching{SessionStore.all(c).filter{it.pack==pack&&it.start<r.end&&it.end>r.start}.distinctBy{it.id}.sortedBy{it.start}}}
            }
            val rows=records?.getOrNull()
            if(rows==null)Text(if(records?.isFailure==true)"记录读取失败" else "正在关联记录…",fontSize=12.sp)
            else if(rows.isEmpty())Text("暂无同期会话",fontSize=12.sp)
            else {
                var page by rememberSaveable(r.start){mutableIntStateOf(0)}
                val pages=(rows.size+9)/10;val current=page.coerceIn(0,pages-1)
                rows.drop(current*10).take(10).forEach{v->Text((if(v.kind==SessionKind.CHARGE)"充入会话 " else "骑行 ")+formatBatteryTime(v.start)+" → "+formatBatteryTime(v.end)+" · "+fmt(v.netAh,3)+" Ah 净耗",fontSize=12.sp)}
                if(pages>1)Row(verticalAlignment=Alignment.CenterVertically){TextButton({page=current-1},enabled=current>0){Text("上一页")};Text("${current+1}/$pages");TextButton({page=current+1},enabled=current+1<pages){Text("下一页")}}
                Text("仅关联重叠会话 · 不重复计入检测",fontSize=11.sp,color=muted)
            }
        }
    }
    val window=remember(r.start,r.end){HistoryWindow(r.start,r.end)}
    val metrics=listOf(BatteryHistoryMetric.VOLTAGE,BatteryHistoryMetric.CURRENT,BatteryHistoryMetric.POWER,BatteryHistoryMetric.SOC,BatteryHistoryMetric.REMAIN,BatteryHistoryMetric.TEMP,BatteryHistoryMetric.MOS,BatteryHistoryMetric.DELTA,BatteryHistoryMetric.IN,BatteryHistoryMetric.OUT)
    var metric by rememberSaveable(r.start){mutableIntStateOf(0)}
    val result by produceState<Result<Pair<BatteryTraceResult,List<BatteryAnomaly>>>?>(null,pack,window,metric){
        value=null;value=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.traces(c,pack,window,listOf(metrics[metric])) to BmsArchiveStore.anomalies(c,pack,window)}}
    }
    Tabs(metrics.map{it.label},metric){metric=it}
    val values=result?.getOrNull()
    var picked by rememberSaveable(r.start){mutableStateOf<Long?>(null)}
    if(values==null)Text(if(result?.isFailure==true)"历史读取失败"else "读取检测原始采样…",fontSize=12.sp)
    else{
        val m=metrics[metric];val trace=values.first.traces.first()
        if(trace.samples>0)HistoryChart(m.label,m.unit,m.digits,trace,window,picked,{picked=it},markers=values.second.map{it.end})
        else Text("此检测时段暂无原始曲线",fontSize=12.sp,color=muted)
        Text("保存采样 "+values.first.sampleCount+" · 曲线缺口 "+trace.gaps+" · 异常/事件组 "+values.second.size,fontSize=11.sp)
        if(values.second.isNotEmpty())DetailDisclosure("原始异常与事件"){
            var page by rememberSaveable(r.start){mutableIntStateOf(0)}
            val pages=(values.second.size+19)/20;val current=page.coerceIn(0,pages-1)
            values.second.sortedByDescending{it.end}.drop(current*20).take(20).forEach{event->
                Text(formatBatteryTime(event.end)+" · "+event.point.event+" · "+fmt(event.changeAh,3)+" Ah · "+SharedEvidence.ids(pack,event).joinToString(" / "),fontSize=12.sp,modifier=Modifier.clickable{picked=event.end})
            }
            Row(verticalAlignment=Alignment.CenterVertically){TextButton({page=current-1},enabled=current>0){Text("上一页")};Text("${current+1}/$pages");TextButton({page=current+1},enabled=current<pages-1){Text("下一页")}}
        }
        Text("采样可能过期 · 不补造曲线",fontSize=11.sp,color=muted)
    }
}
@Composable private fun CapacityResult(r:CapacityRun){
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("实测净容量",fmt(r.netAh,2)+" Ah",Modifier.weight(1f))
        StatsMetric("本次净容量 / 额定容量",fmt(r.netAh/r.rated*100,1)+"%",Modifier.weight(1f))
    }
    DataFields(listOf("起始 SOC" to (r.startSoc.toString()+"%"),"结束 SOC" to (r.endSoc.toString()+"%"),"起始余量" to (fmt(r.startAh,2)+" Ah"),"结束余量" to (fmt(r.endAh,2)+" Ah")),"起止电池")
    DataFields(listOf("实测放出" to (fmt(r.totals.outAh,2)+" Ah"),"实测充入" to (fmt(r.totals.inAh,2)+" Ah"),"放出电能" to (fmt(r.totals.outWh/1000,3)+" kWh"),"充入电能" to (fmt(r.totals.inWh/1000,3)+" kWh"),"计数放出" to (fmt(r.counterOut,2)+" Ah"),"计数充入" to (fmt(r.counterIn,2)+" Ah")),"充放电实测与累计计数差")
    if(!r.validCounters)Text("计数器来源或连续性未核验",fontSize=12.sp,color=amber)
    if(r.endUnconfirmed)Text("结束端点待核对 · 仅保留已测部分，不用于容量学习。",fontSize=12.sp,color=amber)
    DataFields(listOf("实测时间" to (fmt(r.totals.seconds/60,1)+" min"),"时间覆盖" to (fmt(r.coverage*100,1)+"%"),"缺口" to (r.gaps.toString()+" 次")),"采集质量")
    if(r.trackingGaps){
        DataFields(listOf("恢复充入" to (fmt(r.recoveredIn,3)+" Ah"),"恢复放出" to (fmt(r.recoveredOut,3)+" Ah"),"参考充入（未验证）" to (fmt(r.referenceIn,3)+" Ah"),"参考放出（未验证）" to (fmt(r.referenceOut,3)+" Ah"),"对账覆盖" to (fmt(r.accountedCoverage?.times(100),1)+"%"),"未确认缺口" to r.unresolvedGaps.toString(),"含恢复净容量" to (fmt(r.correctedNetAh,3)+" Ah")),"计数对账 · 非全程实测")
        Text(if(r.correctedNetAh!=null)"计数对账通过"else "证据不足",fontSize=12.sp,color=if(r.correctedNetAh==null)amber else muted)
        if(r.gapEvidence.isNotEmpty())DetailDisclosure("逐段缺口对账"){
            r.gapEvidence.forEach{g->
                Text(formatBatteryTime(g.start)+" → "+formatBatteryTime(g.end),fontSize=11.sp,color=muted)
                DataFields(listOf("充入" to (fmt(g.input,3)+" Ah"),"放出" to (fmt(g.output,3)+" Ah"),"状态" to if(g.verified)"计数恢复"else "未确认"))
            }
            if(r.omittedGaps>0)Text("另有 "+r.omittedGaps+" 个缺口未保留详情，不计入恢复值。",fontSize=11.sp,color=amber)
        }
    }else if(r.gaps>0)Text("旧报告缺逐段证据 · 不补缺口",fontSize=11.sp,color=muted)
}
@Composable private fun ElectricityPriceSettings(){
    val c=LocalContext.current
    val preferences=remember{c.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE)}
    var price by remember{mutableStateOf(preferences.getString("electricity_price","")?:"")}
    OutlinedTextField(price,{price=it.take(10);if(it.isEmpty()||it.toDoubleOrNull()?.let{v->v.isFinite()&&v in 0.0..1000.0}==true)preferences.edit().putString("electricity_price",it).apply()},label={Text("电价")},suffix={Text("元/kWh")},singleLine=true,modifier=Modifier.fillMaxWidth())
    Text("有效价格自动保存 · 电池侧估算",fontSize=12.sp,color=muted)
}
@Composable private fun AdvancedStatsPanel(rows:List<SessionRecord>,pack:String?,bills:Map<String,ChargeBill>,overview:Boolean){
    val c=LocalContext.current
    val all by AdvancedStore.state.collectAsState()
    LaunchedEffect(pack){pack?.let{AdvancedStore.load(c,it)}}
    val rides=rows.filter{it.kind==SessionKind.RIDE};val charges=rows.filter{it.kind==SessionKind.CHARGE}
    val preferences=remember{c.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE)}
    val price=preferences.getString("electricity_price","")?:""
    val rate=price.toDoubleOrNull()?.takeIf{it.isFinite()&&it>=0&&it<=1000}
    val s=remember(rows){RideStatistics.summarize(rows)}
    fun minutes(value:Double?)=fmt(value?.div(60),1)+" min"
    if(!overview){
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("累计净耗",fmt(s.netWh/1000,3)+" kWh",Modifier.weight(1f))
        StatsMetric("放电 / 充入",fmt(s.outWh/1000,3)+"/"+fmt(s.inWh/1000,3)+" kWh",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("放电 Ah",fmt(s.outAh,2),Modifier.weight(1f))
        StatsMetric("充入 Ah",fmt(s.inAh,2),Modifier.weight(1f))
        StatsMetric("净耗 Ah",fmt(s.netAh,2),Modifier.weight(1f))
    }
    Text("放电及净耗容量有记录 "+s.ahCount+"/"+s.count+" 次；不补算旧记录。",fontSize=11.sp,color=muted)
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("充入 / 放电比",fmt(if(s.outWh>0)s.inWh/s.outWh*100 else null,1)+"%",Modifier.weight(1f))
        StatsMetric("充入折合里程（估）",fmt(s.regenKm,2)+" km",Modifier.weight(1f))
    }
    }
    if(overview){
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("骑行次数",s.count.toString(),Modifier.weight(1f))
        StatsMetric("累计净耗",fmt(s.netWh/1000,3)+" kWh",Modifier.weight(1f))
        StatsMetric("净耗容量",fmt(s.netAh,2)+" Ah",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("平均单次",fmt(s.averageKm,2)+" km",Modifier.weight(1f))
        StatsMetric("最长单次",fmt(s.longestKm,2)+" km",Modifier.weight(1f))
        StatsMetric("骑行日日均",fmt(s.activeDayKm,2)+" km",Modifier.weight(1f))
    }
    Text("最高时速 "+fmt(rides.maxOfOrNull{it.maxSpeed},1)+" km/h",fontSize=12.sp,color=muted)
    Text("行程时间",fontWeight=FontWeight.SemiBold,fontSize=14.sp)
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("记录跨度",minutes(s.time.wall),Modifier.weight(1f))
            StatsMetric("BMS 实测",minutes(s.time.observed),Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("配对移动",minutes(s.time.moving),Modifier.weight(1f))
            StatsMetric("配对静止",minutes(s.time.stationary),Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("BMS 未观测",minutes(s.time.bmsMissing),Modifier.weight(1f))
            StatsMetric("速度未配对",minutes(s.time.unpaired),Modifier.weight(1f))
        }
        Text("时间拆分有完整证据 "+s.timeCount+"/"+s.count+" 次 · 短时估算 "+minutes(s.time.estimated)+"；未观测不等于停车。",fontSize=11.sp,color=muted)
    }
    }
    if(!overview){
    RideMetricGroup("高可信采样",s.high,false)
    if(s.partial.count>0)RideMetricGroup("部分采样（不参与续航学习）",s.partial)
    StatsMetric("骑行百公里成本（估）",fmt(SessionStats.totals(rides).whPerKm?.let{v->rate?.times(v/10)},2)+" 元",Modifier.fillMaxWidth())
    UiHelp("仅电池侧估算，未含充电损耗；电价在电池充电页维护。","费用说明")
    DetailDisclosure("速度区间 · 当前筛选"){
        SpeedBinPanel(rides)
        if(rides.map{it.pack}.distinct().size>1){
            DetailDisclosure("按电池对比"){
                rides.groupBy{it.pack}.toSortedMap().forEach{(key,rs)->
                    Text("电池 "+key.takeLast(8),fontWeight=FontWeight.Bold)
                    SpeedBinPanel(rs)
                }
            }
        }
        if(pack!=null)DetailDisclosure("旧版累计速度区间（不随日期筛选）"){
            val bins=all[pack]?.bins.orEmpty()
            bins.toSortedMap().forEach{(i,v)->Text("${i*10}–${i*10+10} km/h · "+fmt(v.whKm,1)+" Wh/km · "+fmt(v.km,2)+" km · "+v.count+" 段",fontSize=12.sp)}
        }
    }
    }
}
@Composable private fun CalendarReportPanel(allRows:List<SessionRecord>,rows:List<SessionRecord>,bills:Map<String,ChargeBill>,chargeOnly:Boolean=false){
    val today=java.time.LocalDate.now()
    var period by rememberSaveable{mutableIntStateOf(0)}
    var metric by rememberSaveable{mutableIntStateOf(0)}
    val names=if(chargeOnly)listOf("充入电能","实付费用") else listOf("里程","净耗 Ah","净耗 kWh","净电耗","电效","骑行实测时长")
    val units=if(chargeOnly)listOf("kWh","元")else listOf("km","Ah","kWh","Wh/km","km/Ah","min")
    val metricIndex=metric.coerceIn(units.indices)
    Tabs(listOf("日","周","月"),period){period=it}
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){names.forEachIndexed{i,n->FilterChip(selected=i==metric,onClick={metric=i},label={Text(n)})}}
    fun value(t:ReportTotals):Double?=if(chargeOnly){if(metricIndex==0)t.chargedWh/1000 else t.actualFee}else when(metricIndex){1->t.netAh;2->t.netWh/1000;3->t.whKm;4->t.kmAh;5->t.seconds/60;6->t.actualFee;else->t.km}
    val trends=remember(rows,bills,period){StatsReports.groups(rows,period).entries.toList().takeLast(31).map{it.key to StatsReports.totals(it.value,bills)}}
    var trendSelected by remember(period,metricIndex){mutableStateOf<Long?>(null)}
    val trendTrace=remember(trends,period,metricIndex){
        var prev:java.time.LocalDate?=null
        val dots=trends.mapNotNull{(date,total)->
            val v=value(total)?.takeIf{it.isFinite()}?:return@mapNotNull null
            val gap=prev?.let{when(period){1->it.plusWeeks(1);2->it.plusMonths(1);else->it.plusDays(1)}!=date}?:false
            prev=date
            HistoryDot(date.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),v,gap)
        }
        HistoryTrace(dots,dots.size,dots.count{it.breakBefore})
    }
    if(trendTrace.dots.isNotEmpty()){
        val from=trendTrace.dots.first().at
        val to=trendTrace.dots.last().at.coerceAtLeast(from+1)
        HistoryChart(names[metricIndex],units[metricIndex],2,trendTrace,HistoryWindow(from,to),trendSelected,{trendSelected=it},maxSnapMs=(to-from)/100)
    }
    DetailDisclosure("分期明细"){
    val max=trends.mapNotNull{value(it.second)?.let{v->kotlin.math.abs(v)}}.maxOrNull()?:1.0
    trends.forEach{(date,t)->
        val v=value(t)
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(date.toString(),fontSize=10.sp,modifier=Modifier.width(80.dp))
            Box(Modifier.weight(1f).height(7.dp).background(panel)){if(v!=null&&max>0)Box(Modifier.fillMaxWidth((kotlin.math.abs(v)/max).toFloat().coerceIn(0f,1f)).fillMaxHeight().background(if(v<0)amber else mint))}
            Text(fmt(v,2)+" "+units[metricIndex],fontSize=11.sp)
        }
    }
    }
    for(m in listOf(false,true)){
        val (cur,prev)=remember(allRows,bills,today,m){StatsReports.comparison(allRows,bills,today,m)}
        Text((if(m)"本月同期 / 上月同期" else "本周同期 / 上周同期")+" · "+fmt(value(cur),2)+" / "+fmt(value(prev),2)+" "+units[metricIndex],fontSize=12.sp)
    }
    Text(if(chargeOnly)"按充电开始日 · 费用仅实付" else "按骑行开始日 · 电耗仅可信样本",fontSize=11.sp,color=muted)
}
private fun shareStatsReport(c:Context,rows:List<SessionRecord>,bills:Map<String,ChargeBill>,chargeOnly:Boolean,today:java.time.LocalDate){
    val t=StatsReports.totals(rows,bills)
    val report="MotoDash "+(if(chargeOnly)"充电" else "骑行")+"统计报告 "+today+"\n电池："+rows.map{it.pack.takeLast(8)}.distinct().joinToString("、")+(
        if(chargeOnly)"\n充入 "+fmt(t.chargedWh/1000,3)+" kWh · 已确认外部 "+t.confirmed+" 段\n实付费用 "+fmt(t.actualFee,2)+" 元（"+t.feeCount+" 条）"
        else "\n骑行 "+t.rides+" 次 · "+fmt(t.km,2)+" km\n净耗 "+fmt(t.netWh/1000,3)+" kWh / "+fmt(t.netAh,2)+" Ah（"+t.ahCount+" 次有证据）\n可信电耗 "+fmt(t.whKm,2)+" Wh/km")
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,report),"分享统计"))
}
@Composable private fun SpeedBinPanel(rows:List<SessionRecord>){
    SpeedBinGroup(rows,true)
    if(rows.any{it.evidence?.let{e->!e.centeredBins&&e.bins.isNotEmpty()}==true})DetailDisclosure("旧版速度分档 · 独立保留"){SpeedBinGroup(rows,false)}
}
@Composable private fun SpeedBinGroup(rows:List<SessionRecord>,centered:Boolean){
    val bins=remember(rows,centered){SessionEvidence.bins(rows,centered)}
    fun label(i:Int)=if(centered)"${(i*10-5).coerceAtLeast(0)}–${i*10+5}"else "${i*10}–${i*10+10}"
    val km=bins.values.sumOf{it.km};val seconds=bins.values.sumOf{it.seconds}
    val best=bins.entries.filter{it.value.rankable}.minByOrNull{it.value.whKm!!}
    val maxWh=bins.values.mapNotNull{it.whKm}.maxOrNull()?:1.0
    Text((if(centered)"新版分档"else "旧版分档")+" · "+rows.count{it.evidence?.centeredBins==centered}+"/"+rows.size+" 次 · "+fmt(km,2)+" km · "+fmt(seconds/60,1)+" min",fontSize=11.sp,color=muted)
    Text("最省电区间 "+(best?.let{"${label(it.key)} km/h · "+fmt(it.value.whKm,1)+" Wh/km"}?:"样本不足"),fontSize=13.sp,color=mint)
    bins.forEach{(i,v)->
        Text("${label(i)} km/h · "+fmt(v.whKm,1)+" Wh/km · "+v.count+" 段",fontSize=12.sp,fontWeight=FontWeight.SemiBold)
        Row(verticalAlignment=Alignment.CenterVertically){Text("里程",fontSize=10.sp,modifier=Modifier.width(38.dp));Box(Modifier.weight(1f).height(7.dp).background(panel)){if(km>0)Box(Modifier.fillMaxWidth((v.km/km).toFloat().coerceIn(0f,1f)).fillMaxHeight().background(blue))};Text(fmt(if(km>0)v.km/km*100 else null,1)+"%",fontSize=10.sp)}
        Row(verticalAlignment=Alignment.CenterVertically){Text("电耗",fontSize=10.sp,modifier=Modifier.width(38.dp));Box(Modifier.weight(1f).height(7.dp).background(panel)){v.whKm?.let{Box(Modifier.fillMaxWidth((it/maxWh.coerceAtLeast(1.0)).toFloat().coerceIn(0f,1f)).fillMaxHeight().background(mint))}}}
        Text(fmt(v.km,2)+" km · "+fmt(v.seconds/60,1)+" min · 时间 "+fmt(if(seconds>0)v.seconds/seconds*100 else null,1)+"% · "+fmt(v.watts,0)+" W",fontSize=11.sp,color=muted)
        Text(fmt(v.kmAh,2)+" km/Ah · 充入 "+fmt(v.inWh,2)+" Wh / "+fmt(v.inAh,3)+" Ah",fontSize=11.sp,color=muted)
    }
    UiHelp("仅同一速度来源、连续配对的样本；新版按5/15/25…边界拆分加减速，旧档单独保留。不含断流补算。占比以入档样本为分母，每档至少1 km/60秒/30段才排名。旧行程不反推。","速度统计口径")
}
@Composable private fun RideMetricGroup(label:String,g:RideGroup,showConsumption:Boolean=true){
    Text(label+" · "+g.count+" 次",fontSize=12.sp,fontWeight=FontWeight.Bold)
    if(showConsumption){
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("净电耗",fmt(g.whKm.value,1)+" Wh/km",Modifier.weight(1f))
            StatsMetric("电效",fmt(g.kmAh.value,2)+" km/Ah",Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("每公里耗电",fmt(g.kmAh.value?.let{1/it},3)+" Ah/km",Modifier.weight(1f))
            StatsMetric("平均移动时速",fmt(g.kmh.value,1)+" km/h",Modifier.weight(1f))
        }
    }else Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("电效",fmt(g.kmAh.value,2)+" km/Ah",Modifier.weight(1f))
        StatsMetric("每公里耗电",fmt(g.kmAh.value?.let{1/it},3)+" Ah/km",Modifier.weight(1f))
        StatsMetric("平均移动时速",fmt(g.kmh.value,1)+" km/h",Modifier.weight(1f))
    }
    Text("有效行程：电耗 "+g.whKm.count+" · 电效 "+g.kmAh.count+" · 时速 "+g.kmh.count,fontSize=11.sp,color=muted)
}
private fun chargeDuration(sec:Double):String{
    val n=sec.coerceAtLeast(0.0).toLong()
    return "%02d:%02d:%02d".format(Locale.US,n/3600,n/60%60,n%60)
}
@Composable private fun ChargeSessionEvidence(r:SessionRecord,raw:List<SessionRecord>,confirmed:Boolean,live:Boolean){
    val c=LocalContext.current
    val parts=remember(r.segments,r.id,raw){val ids=ChargeContinuity.rawIds(r);raw.filter{it.id in ids}.sortedBy{it.start}}
    val d=remember(r,parts){ChargeContinuity.breakdown(r,parts)}
    var pause by remember(r.id,r.segments){mutableStateOf<PauseResult?>(null)}
    var events by remember(r.id,r.end){mutableStateOf<List<BatteryAnomaly>?>(null)}
    LaunchedEffect(r.id,r.end,r.segments){
        val pair=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.chargePauseEvidence(c,r.pack,parts) to BmsArchiveStore.anomalies(c,r.pack,HistoryWindow(r.start,minOf(r.end+300000,raw.filter{it.pack==r.pack&&it.start>r.end}.minOfOrNull{it.start}?:Long.MAX_VALUE)))}.getOrNull()}
        pause=pair?.first;events=pair?.second
    }
    Text("有效实测 "+chargeDuration(d.measuredSeconds)+" · 总历时 "+chargeDuration(d.wallSeconds),fontSize=12.sp)
    if(d.persistedPauseSeconds!=null){
        Text("会话 "+when(d.phase){ChargePhase.CHARGING->if(live)"进行中"else "待续接";ChargePhase.PAUSED->"暂停 / 等待确认";ChargePhase.COMPLETE->"结束";else->"连续性待确认"}+(if(d.inferred)" · 含推定续接"else "")+" · 暂停 "+chargeDuration(d.persistedPauseSeconds)+" · 离线 "+chargeDuration(d.persistedOfflineSeconds?:0.0),fontSize=12.sp,color=muted)
        Text("计数恢复 "+fmt(d.recoveredAh,3)+" Ah · 未验证参考 "+fmt(d.referenceAh,3)+" Ah · 未确认缺口 "+d.unknownGaps,fontSize=12.sp)
    }else Text("观测到暂停 "+(pause?.let{chargeDuration(it.pauseSeconds)}?:"—")+" · 其他已观察间隔 "+(pause?.let{chargeDuration((it.observedGapSeconds-it.pauseSeconds).coerceAtLeast(0.0))}?:"—")+" · 未覆盖 "+(pause?.let{chargeDuration((d.missingSeconds-it.observedGapSeconds).coerceAtLeast(0.0))}?:chargeDuration(d.missingSeconds))+" · 分段间隔 "+d.gapCount+" 个",fontSize=12.sp,color=muted)
    Text("BMS 累计充电时间差 "+(d.bmsChargeSeconds?.let{chargeDuration(it.toDouble())}?:"—")+" · 间隔计数 "+fmt(d.counterGapAh,3)+" Ah",fontSize=12.sp,color=muted)
    Text("实测净充入 "+fmt(r.netAh?.let{-it},3)+" Ah / "+fmt(-r.netWh/1000,3)+" kWh · 起止电压 "+fmt(r.evidence?.firstV,2)+" → "+fmt(r.evidence?.lastV,2)+" V",fontSize=12.sp)
    val reports by produceState<List<CapacityRun>>(emptyList(),r.pack,r.id,r.end){
        value=withContext(Dispatchers.IO){runCatching{SharedEvidence.chargeReports(r,AdvancedStore.load(c,r.pack).reports)}.getOrDefault(emptyList())}
    }
    if(reports.isNotEmpty())DetailDisclosure("同期充电容量检测（"+reports.size+" 条）"){
        reports.forEach{report->Text(formatBatteryTime(report.start)+" → "+formatBatteryTime(report.end)+" · 实测 "+fmt(report.netAh,3)+" Ah",fontSize=12.sp)}
        Text("同电池重叠记录 · 仅对账，不累加",fontSize=11.sp,color=muted)
    }
    val jumps=events?.filter{it.jumps.isNotEmpty()}
    val stops=events.orEmpty().filter{it.point.event.startsWith("BMS 充入停止")}
    if(stops.isNotEmpty())Text("低 SOC 充入停止观察 "+stops.size+" 次 · 原因未知（非故障判定）",fontSize=12.sp,color=amber)
    if(jumps!=null&&jumps.isNotEmpty())Text("SOC/Ah 跳变 "+jumps.sumOf{it.selectedJumps.size}+" 次（含结束后最多5分钟观察窗；不计入充入量）",color=amber,fontSize=12.sp)
    if(confirmed&&r.evidence?.chargeProof?.let{it.phase==ChargePhase.COMPLETE&&!it.inferred&&it.gaps==0}!=false&&r.endSoc-r.startSoc>=50&&d.missingSeconds<=d.wallSeconds*.02&&r.evidence?.firstV!=null&&jumps!=null&&jumps.isEmpty()&&r.evidence?.socJumps==0&&!r.gapEnd){
        val estimate=r.netAh?.let{-it}?.takeIf{it>0}?.times(100.0/(r.endSoc-r.startSoc))
        Text("SOC 外推容量（非实际满容量） "+fmt(estimate,2)+" Ah",fontSize=12.sp)
    }else Text("容量外推：证据不足 / 跳变 / 缺失 · 非实测",fontSize=11.sp,color=muted)
    if(jumps!=null&&jumps.isNotEmpty())DetailDisclosure("SOC/Ah 校准证据"){
        jumps.forEach{a->
            val steps=a.selectedJumps
            val sum=steps.mapNotNull{it.correctionAh}.takeIf{it.isNotEmpty()&&it.size==steps.size}?.sum()
            Text(formatBatteryTime(steps.lastOrNull()?.after?.at?:a.end)+" · "+a.title+" · 本范围疑似修正 "+fmt(sum,3)+" Ah · "+steps.joinToString(" / "){SharedEvidence.eventId(r.pack,it.after.at,it.after.event)},fontSize=12.sp)
        }
    }
    UiHelp("BMS 计数与积分独立展示；没有温度、计数或连接证据的间隔不补造电量/时长。未覆盖不等同于全程断线。","时间及计量说明")
}
@Composable private fun ChargeGroupEditor(r:SessionRecord,raw:List<SessionRecord>,groups:List<SessionRecord>,bills:Map<String,ChargeBill>,links:Map<String,ChargeLink>,activeId:String?){
    val c=LocalContext.current
    val ids=ChargeContinuity.rawIds(r)
    val packRows=remember(raw,r.pack){raw.filter{it.pack==r.pack}.sortedWith(compareBy<SessionRecord>{it.start}.thenBy{it.end}.thenBy{it.id})}
    val parts=ids.mapNotNull{id->packRows.firstOrNull{it.id==id}}
    var message by remember(r.id){mutableStateOf("")}
    var pending by remember(r.id){mutableStateOf<Triple<SessionRecord,SessionRecord,Boolean>?>(null)}
    if(parts.isEmpty())return
    val last=parts.last()
    val next=packRows.getOrNull(packRows.indexOf(last)+1)
    val nextGroup=groups.firstOrNull{it.id==next?.id}
    DetailDisclosure("原始分段 / 合并与拆分"){
        parts.forEachIndexed{i,p->
            Text("分段 ${i+1} · "+formatBatteryTime(p.start)+" → "+formatBatteryTime(p.end),fontSize=11.sp,color=muted)
            Text(chargeDuration(p.seconds)+" · "+fmt(p.chargeAh,3)+" Ah · "+fmt(p.chargeWh/1000,3)+" kWh",fontSize=12.sp)
            if(i>0){val left=parts[i-1]
                TextButton(onClick={pending=Triple(left,p,false)}){Text("从此分段拆分")}
            }
        }
        if(next!=null&&nextGroup!=null&&next.id !in bills&&activeId?.let{it in ChargeContinuity.rawIds(nextGroup)}!=true&&ChargeContinuity.adjacent(last,next)){
            TextButton(onClick={pending=Triple(last,next,true)}){Text("与后一条充入记录合并")}
        }
        if(next!=null&&next.id in bills)Text("后段含独立订单 · 不可合并",fontSize=11.sp,color=muted)
        val before=packRows.getOrNull(packRows.indexOf(parts.first())-1)
        if(before!=null&&links[parts.first().id]?.previousId==before.id)TextButton(onClick={message=if(ChargeGrouping.save(c,before,parts.first(),null))"已恢复自动判断" else "保存失败"}){Text("恢复此边界自动判断")}
        if(message.isNotEmpty())Text(message,fontSize=12.sp,color=muted)
        Text("只调整分组 · 原始数据保留 · 费用仍归首段，拆分后核对",fontSize=11.sp,color=muted)
    }
    pending?.let{(left,right,join)->AlertDialog(onDismissRequest={pending=null},title={Text(if(join)"合并充入记录" else "拆分充入记录")},
        text={Text(if(join)"请确认两段属于同一次充电。不会填补断线能耗。已有订单保留在首段。" else "恢复独立记录，原始数据不会改变；已有订单仍在原首段。")},
        confirmButton={TextButton(onClick={message=if(ChargeGrouping.save(c,left,right,join))"已保存分组" else "保存失败";pending=null}){Text("确定")}},
        dismissButton={TextButton(onClick={pending=null}){Text("取消")}})}
}
@Composable private fun ChargeTrends(rows:List<SessionRecord>,bills:Map<String,ChargeBill>){
    var period by rememberSaveable{mutableIntStateOf(0)}
    var metric by rememberSaveable{mutableIntStateOf(0)}
    Tabs(listOf("日","周","月"),period){period=it}
    Tabs(listOf("充入 Ah","充入 kWh","实测时长","实付费用","表计用电"),metric){metric=it}
    val units=listOf("Ah","kWh","h","元","kWh")
    val trend=StatsReports.groups(rows.filter{it.kind==SessionKind.CHARGE},period).entries.toList().takeLast(31).map{(date,rs)->date to when(metric){
        1->rs.sumOf{it.chargeWh}/1000;2->rs.sumOf{it.seconds}/3600;3->rs.mapNotNull{bills[it.id]?.actualPaid}.takeIf{it.isNotEmpty()}?.sum()
        4->rs.mapNotNull{bills[it.id]?.gridKwh}.takeIf{it.isNotEmpty()}?.sum();else->rs.sumOf{it.chargeAh}}}
    val max=trend.mapNotNull{it.second}.maxOrNull()?.coerceAtLeast(.001)?:1.0
    trend.forEach{(date,v)->Row(verticalAlignment=Alignment.CenterVertically){
        Text(date.toString(),Modifier.width(80.dp),fontSize=10.sp)
        Box(Modifier.weight(1f).height(7.dp).background(panel)){if(v!=null)Box(Modifier.fillMaxWidth((v/max).toFloat().coerceIn(0f,1f)).fillMaxHeight().background(mint))}
        Text(fmt(v,2)+" "+units[metric],fontSize=11.sp)
    }}
}
@Composable private fun ChargeLedgerSummary(rows:List<SessionRecord>,bills:Map<String,ChargeBill>,cycles:List<ChargeCycle>){
    val charges=rows.filter{it.kind==SessionKind.CHARGE}
    val confirmed=charges.filter{it.id in bills};val selected=confirmed.mapNotNull{bills[it.id]}
    val actual=selected.mapNotNull{it.actualPaid};val meters=selected.mapNotNull{it.gridKwh}
    val estimates=selected.mapNotNull{it.estimatedFee}
    DetailDisclosure("外部充电与实际费用"){
        Text("已确认外部充电 "+confirmed.size+" 次 · 电池侧 "+fmt(confirmed.sumOf{it.chargeWh}/1000,3)+" kWh",fontSize=12.sp)
        Text("未确认来源 "+(charges.size-confirmed.size)+" 段 · "+fmt(charges.filter{it.id !in bills}.sumOf{it.chargeWh}/1000,3)+" kWh",fontSize=12.sp)
        Text("骑行期间充入 "+fmt(rows.filter{it.kind==SessionKind.RIDE}.sumOf{it.chargeWh}/1000,3)+" kWh",fontSize=12.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("实际电费",fmt(actual.takeIf{it.isNotEmpty()}?.sum(),2)+" 元",Modifier.weight(1f))
            StatsMetric("表计用电",fmt(meters.takeIf{it.isNotEmpty()}?.sum(),3)+" kWh",Modifier.weight(1f))
        }
        Text("费用记录 "+actual.size+"/"+confirmed.size+" · 用电记录 "+meters.size+"/"+confirmed.size+" · 另有估算 "+fmt(estimates.takeIf{it.isNotEmpty()}?.sum(),2)+" 元",fontSize=11.sp,color=muted)
        val matching=cycles.filter{cycle->confirmed.any{it.id==cycle.endingId}}
        matching.take(10).forEach{cycle->Text(formatBatteryTime(cycle.previousEnd)+" → "+formatBatteryTime(cycle.end)+" · "+fmt(cycle.km,2)+" km · "+fmt(cycle.netAh,2)+" Ah · "+fmt(cycle.netWh/1000,3)+" kWh · "+fmt(cycle.actualCostPer100,2)+" 元/100km",fontSize=11.sp)}
        UiHelp("展开充入记录可确认外部充电并录入实际用电/实付费用。百公里费用仅两次确认充电、终点 SOC 相近、骑行证据足够且累计充放电计数对账通过时，以后一次实付除以区间里程估算；未记录的离线充电无法排除。","充电费用口径")
    }
}
private fun writeChargeCosts(w:java.io.Writer,rows:List<SessionRecord>,bills:Map<String,ChargeBill>,cycles:List<ChargeCycle>){
    val charges=rows.filter{it.kind==SessionKind.CHARGE}
    w.write("id,date,pack,confirmed_external,battery_charge_kWh,grid_kWh,actual_fee,rate,estimated_fee,observed_efficiency_pct,cycle_km,cycle_cost_per_100km\n")
    charges.forEach{r->
        val b=bills[r.id];val cycle=cycles.firstOrNull{it.endingId==r.id}
        w.write(listOf(r.id,StatsReports.day(r),r.pack.takeLast(8),b!=null,r.chargeWh/1000,b?.gridKwh,b?.actualPaid,b?.rate,b?.estimatedFee,b?.let{ChargeAccounting.efficiency(r,it)},cycle?.km,cycle?.actualCostPer100).joinToString(","){it?.toString()?:""}+"\n")
    }
}
@Composable private fun ChargeBillEditor(r:SessionRecord,bill:ChargeBill?,cycle:ChargeCycle?){
    val c=LocalContext.current
    var grid by remember(r.id,bill){mutableStateOf(bill?.gridKwh?.toString()?:"")}
    var paid by remember(r.id,bill){mutableStateOf(bill?.paid?.toString()?:"")}
    var rate by remember(r.id,bill){mutableStateOf(bill?.rate?.toString()?:"")}
    var electric by remember(r.id,bill){mutableStateOf(bill?.electricityFee?.toString()?:"")}
    var service by remember(r.id,bill){mutableStateOf(bill?.serviceFee?.toString()?:"")}
    var confirm by remember(r.id,bill){mutableStateOf(bill!=null)}
    var message by remember(r.id){mutableStateOf("")}
    DetailDisclosure("外部充电确认 / 电费"){
        Row(verticalAlignment=Alignment.CenterVertically){Checkbox(checked=confirm,onCheckedChange={confirm=it});Text("我确认本次为外部充电")}
        if(confirm){
            OutlinedTextField(grid,{grid=it},label={Text("表计实际用电 kWh（可空）")},singleLine=true,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(paid,{paid=it},label={Text("实付费用 元（可空）")},singleLine=true,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(rate,{rate=it},label={Text("电价 元/kWh（可空）")},singleLine=true,modifier=Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedTextField(electric,{electric=it},label={Text("电费 元")},singleLine=true,modifier=Modifier.weight(1f))
                OutlinedTextField(service,{service=it},label={Text("服务费 元")},singleLine=true,modifier=Modifier.weight(1f))
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Button(onClick={
                val result=runCatching{
                    fun parse(v:String)=if(v.isBlank())null else v.trim().toDouble()
                    val b=if(confirm)ChargeBill(parse(grid),parse(paid),parse(rate),parse(electric),parse(service))else null
                    check(ChargeBills.save(c,r.id,b))
                }
                message=if(result.isSuccess)"已保存" else "保存失败：请检查数值"
            }){Text("保存")}
        }
        if(message.isNotEmpty())Text(message,fontSize=11.sp,color=muted)
        if(bill!=null){
            Text("表计 "+fmt(bill.gridKwh,3)+" kWh · 实付 "+fmt(bill.actualPaid,2)+" 元 · 均价 "+fmt(bill.actualRate,3)+" 元/kWh · 估算 "+fmt(bill.estimatedFee,2)+" 元",fontSize=12.sp)
            Text("电池侧净充入/表计 "+fmt(ChargeAccounting.efficiency(r,bill),1)+"%（覆盖不足或数据异常不计算）",fontSize=12.sp)
        }
        cycle?.let{Text("上次确认充电至本次： "+fmt(it.km,2)+" km · 净耗 "+fmt(it.netAh,2)+" Ah / "+fmt(it.netWh/1000,3)+" kWh · "+fmt(it.actualCostPer100,2)+" 元/100km",fontSize=12.sp)}
    }
}
@Composable private fun ChargeCounterPanel(r:SessionRecord){
    val c=LocalContext.current
    var counter by remember(r.id){mutableStateOf<Double?>(null)}
    LaunchedEffect(r.id,r.end){counter=withContext(Dispatchers.IO){runCatching{BmsArchiveStore.chargeCounterCheck(c,r)}.getOrNull()}}
    DataFields(listOf("累计充入计数差" to energyAmount(counter,"Ah"),"实测充入" to energyAmount(r.chargeAh,"Ah"),"计数 − 实测（参考）" to energyAmount(counter?.minus(r.chargeAh),"Ah")),"累计充入计数核对")
    UiHelp("端点容许 5 秒偏差；不补造充电量或时长。")
}

@Composable private fun ChargeTotals(rows:List<SessionRecord>,bills:Map<String,ChargeBill>){
    val c=rows.filter{it.kind==SessionKind.CHARGE}
    val sec=c.sumOf{it.seconds};val wh=c.sumOf{it.chargeWh}
    Text("未确认来源 "+c.count{it.id !in bills}+" 组 · 实付 "+fmt(c.mapNotNull{bills[it.id]?.actualPaid}.takeIf{it.isNotEmpty()}?.sum(),2)+" 元",fontSize=12.sp,color=muted)
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("确认外部充电",c.count{it.id in bills}.toString()+" 次",Modifier.weight(1f))
        StatsMetric("实测充入时长",chargeDuration(sec),Modifier.weight(1f))
        StatsMetric("平均充入功率",fmt(if(sec>0)wh*3.6/sec else null,2)+" kW",Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("实测累计充入",energyAmount(c.takeIf{it.isNotEmpty()}?.sumOf{it.chargeAh},"Ah",2),Modifier.weight(1f))
        StatsMetric("平均充入电流",energyAmount(if(sec>0)c.sumOf{it.chargeAh}*3600/sec else null,"A",2),Modifier.weight(1f))
        StatsMetric("实测充入电能",energyAmount((wh/1000).takeIf{c.isNotEmpty()},"kWh"),Modifier.weight(1f))
    }
}
@Composable private fun SessionOptionalChart(name:String,unit:String,points:List<SessionPoint>,value:(SessionPoint)->Double?,color:Color){
    if(points.isNotEmpty()&&points.all{it.at!=null}){
        val ordered=points.sortedBy{it.at}
        val from=ordered.first().at!!;val to=ordered.last().at!!.coerceAtLeast(from+1)
        val window=HistoryWindow(from,to)
        val trace=remember(points,name){
            var prev:Long?=null;var missing=false;var gaps=0
            val dots=ordered.mapNotNull{p->
                val v=value(p)?.takeIf{it.isFinite()}
                if(v==null){missing=true;null}else{
                    val at=p.at!!;val gap=prev?.let{at-it>35000||missing}==true
                    if(gap)gaps++;prev=at;missing=false;HistoryDot(at,v,gap)
                }
            }
            HistoryTrace(dots,dots.size,gaps)
        }
        var selected by rememberSaveable(name){mutableStateOf<Long?>(null)}
        var enlarged by rememberSaveable(name){mutableStateOf(false)}
        TextButton(onClick={enlarged=!enlarged}){Text(if(enlarged)"恢复高度" else "加高")}
        HistoryChart(name,unit,if(unit=="mV"||unit=="°C"||unit=="%")0 else 2,trace,window,selected,{selected=it},enlarged)
        return
    }
    if(points.isEmpty()){Text(name+" · 暂无数据",fontSize=12.sp,color=muted);return}
    val ordered=points.sortedBy{it.second}
    val first=ordered.first().second*1000L
    val last=(ordered.last().second*1000L).coerceAtLeast(first+1)
    val trace=remember(points,name){
        var previous:SessionPoint?=null
        var missing=false
        var gaps=0
        val dots=ordered.mapNotNull{p->
            val v=value(p)?.takeIf{it.isFinite()}
            if(v==null){missing=true;null}else{
                val gap=previous?.let{p.second-it.second>35||it.id!=p.id||missing}==true
                if(gap)gaps++
                previous=p;missing=false
                HistoryDot(p.second*1000L,v,gap)
            }
        }
        HistoryTrace(dots,dots.size,gaps)
    }
    var selected by rememberSaveable(name){mutableStateOf<Long?>(null)}
    HistoryChart(name,unit,if(unit=="mV"||unit=="°C"||unit=="%")0 else 2,trace,HistoryWindow(first,last),selected,{selected=it},maxSnapMs=35000L,relativeTime=true)
}


@Composable internal fun BatteryEnergyPanel(pack:String?,board:Battery?,isLive:Boolean,stamp:Long?,combined:List<SessionRecord>,liveRide:SessionRecord?,active:SessionRecord?,loaded:Boolean,bills:Map<String,ChargeBill>,links:Map<String,ChargeLink>,controls:PanelControls,assetMode:Boolean,assetHistory:AssetHistorySnapshot?,battery:AssetId?){
    if(pack==null){Text("请选择电池",color=muted);return}
    val context=LocalContext.current
    var full by remember(pack,battery){mutableStateOf<List<SessionRecord>?>(null)}
    var error by remember(pack,battery){mutableStateOf(false)}
    var refresh by remember{mutableIntStateOf(0)}
    LaunchedEffect(controls.command){if(controls.command=="energy-refresh"){controls.command=null;refresh++}}
    LaunchedEffect(pack,battery,loaded,refresh,assetMode,assetHistory){
        val result=withContext(Dispatchers.IO){runCatching{if(assetMode)assetHistory?.records else SessionStore.all(context)}}
        full=result.getOrNull();error=result.isFailure
    }
    val original=remember(full,combined,liveRide,active){(listOfNotNull(liveRide,active)+combined+full.orEmpty()).distinctBy{it.id}}
    val scoped=remember(assetHistory,battery,original,links,bills){
        if(assetMode&&assetHistory!=null&&battery!=null)assetHistory.index.summarize(original,AssetHistoryFilter(battery=battery),bills,links)else null
    }
    // Selected battery's logical sessions include its explicitly confirmed old
    // sources. Viewing a raw source affects snapshot/curve details only.
    val raw=if(assetMode)scoped?.raw?.map{it.record}.orEmpty()else original.filter{it.pack==pack}
    val grouped=remember(raw,scoped,bills,links){if(assetMode)scoped?.logical.orEmpty()else ChargeContinuity.group(raw,links,bills.keys)}
    val recorded=remember(full,scoped,grouped,raw,bills){if(full!=null&&(!assetMode||scoped!=null))RecordedBatteryEnergy.from(grouped,raw,bills.keys)else null}
    val life=remember(board){LifetimeBmsEnergy.from(board)}
    val keys=remember(pack,assetMode,assetHistory,battery){
        if(assetMode&&assetHistory!=null&&battery!=null)
            assetHistory.index.scopes.filterValues{it.scope.battery==battery}.keys.toSet()
        else if(!assetMode)setOf(pack)else emptySet()
    }
    // Read a consistent ledger snapshot on entry/explicit refresh. Sampling
    // and Compose recomposition do not trigger database scans every second.
    val energyRevision by CounterEnergyLedger.revision.collectAsState()
    val ledgerEvidence by key(pack,keys){produceState<Result<CounterEnergySummary>?>(null,refresh,loaded,energyRevision){
        if(keys.isNotEmpty())value=withContext(Dispatchers.IO){runCatching{CounterEnergyLedger.read(context,keys)}}
    }}
    val ledger=ledgerEvidence?.getOrNull()
    val counterKeys=remember(assetHistory,battery){if(assetHistory!=null&&battery!=null)assetHistory.index.packKeys(battery)else emptySet()}
    val counterPeriods by key(battery,counterKeys){produceState<AssetCounterSummary?>(null,refresh,loaded){
        if(assetHistory!=null&&battery!=null)value=withContext(Dispatchers.IO){runCatching{AssetCounterHistory.read(context,assetHistory.index,battery)}.getOrNull()}
    }}
    fun since(a:Long?,b:Long?)=if(a!=null&&b!=null)formatBatteryTime(a,"yyyy-MM-dd HH:mm")+" → "+formatBatteryTime(b,"yyyy-MM-dd HH:mm")else "暂无有效时间范围"
    fun pair(input:Double?,output:Double?)=energyAmount(input,"Ah")+" / "+energyAmount(output,"Ah")
    val observed=ledger?.segments?.let{it>0}==true
    val online=(ledger?.onlineCount?:0)>0
    val compared=(ledger?.comparisonCount?:0)>0
    val compensated=(ledger?.compensatedCount?:0)>0
    val references=(ledger?.comparisonCount?:0)>(ledger?.compensatedCount?:0)||(ledger?.referenceInAh?:0.0)>0||(ledger?.referenceOutAh?:0.0)>0
    val unknownIn=ledger?.unclassifiedInAh.takeIf{compensated}
    val unknownOut=ledger?.unclassifiedOutAh.takeIf{compensated}
    // This sum is within the RC6 ledger only: disjoint integrated blocks and
    // verified residual gaps. It does not include legacy/session accounting.
    val ledgerNet=ledger?.takeIf{online||compensated}?.let{
        (if(online)it.measuredOutAh-it.measuredInAh else 0.0)+(if(compensated)it.compensatedOutAh-it.compensatedInAh else 0.0)
    }
    LaunchedEffect(controls.command){
        if(controls.command=="energy-diagnostic"){
            controls.command=null
            val report=buildString{
                appendLine("MotoDash V0.37 RC6 · 电池能量诊断")
                appendLine("当前查看范围："+if(assetMode)"已确认电池全历史，${keys.size} 个当前/历史采集分区" else "选定电池")
                appendLine("BMS 品牌："+(board?.family?.name?:"未知")+" · "+(if(isLive)"实时样本"else "历史快照")+" · "+(stamp?.let{formatBatteryTime(it,"yyyy-MM-dd HH:mm:ss")}?:"—"))
                appendLine("保护板累计（非 Dash 统计）充/放：${pair(life.inputAh,life.outputAh)}")
                appendLine("保护板 kWh（充/放）：${energyAmount(life.inputWh?.div(1000),"kWh")} / ${energyAmount(life.outputWh?.div(1000),"kWh")}")
                appendLine("循环次数 ${life.cycleCount?:"—"}；循环累计容量 ${energyAmount(life.cycleAh,"Ah")}；累计充/放时间（秒） ${life.chargeSeconds?:"—"} / ${life.dischargeSeconds?:"—"}")
                counterPeriods?.let{p->appendLine("历史计数证据 ${p.periods.size} 周期、未确认 ${p.unknown}；各周期增量充/放 ${pair(p.reportedInAh.takeIf{p.periods.isNotEmpty()},p.reportedOutAh.takeIf{p.periods.isNotEmpty()})}（独立参考）")}
                appendLine("已记录会话（原实测口径）："+since(recorded?.from,recorded?.to))
                recorded?.let{r->appendLine("骑行放出/充入："+pair(r.ride.outputAh,r.ride.inputAh)+"；确认外充："+energyAmount(r.external.inputAh,"Ah")+"；待确认充入："+energyAmount(r.unconfirmed.inputAh,"Ah"))
                    appendLine("会话净耗："+energyAmount(r.all.netAh,"Ah")+" / "+energyAmount(r.all.netWh?.div(1000),"kWh"))
                    appendLine("会话计数恢复/参考：${pair(r.chargeRecoveryAh,r.chargeReferenceAh)}；未确认缺口 ${r.chargeUnknownGaps}（不加进会话实测）")}
                appendLine("RC6 核对范围：${since(ledger?.start,ledger?.end)}；${ledger?.segments?:"—"} 段；未核对 ${ledger?.unresolved?:"—"}")
                ledger?.takeIf{observed}?.let{l->
                    appendLine("核对在线 ${l.onlineCount} 区间；充/放：${pair(l.measuredInAh.takeIf{online},l.measuredOutAh.takeIf{online})}；在线电能 ${energyAmount(l.measuredInWh.takeIf{online},"Wh")} / ${energyAmount(l.measuredOutWh.takeIf{online},"Wh")}")
                    appendLine("计数核对 ${l.comparisonCount}；有效差额 ${l.compensatedCount}；充/放：${pair(l.compensatedInAh.takeIf{compensated},l.compensatedOutAh.takeIf{compensated})}；参考差额充/放：${pair(l.referenceInAh.takeIf{references},l.referenceOutAh.takeIf{references})}")
                    appendLine("未分类离线充/放：${pair(unknownIn,unknownOut)}；已计入原充电会话的重叠量：${energyAmount(l.coveredChargeAh,"Ah")}（不重复加）；待核对 ${l.pendingCount} 个区间")
                    appendLine("停车有效观测：${chargeDuration(l.parkingSeconds)}；${energyAmount(l.parkingMeasuredAh.takeIf{l.parkingSeconds>0},"Ah")} / ${energyAmount(l.parkingMeasuredWh.takeIf{l.parkingSeconds>0},"Wh")}")
                    appendLine("RC6 已核对部分净变化：${energyAmount(ledgerNet,"Ah")}（放出−充入；不代表全程）")
                    appendLine("最近 ${l.rows.size} 条证据类型："+l.rows.groupingBy{it.kind.name}.eachCount().entries.joinToString("；"){it.key+" "+it.value})
                }
                appendLine("累计读数、历史会话与 RC6 核对范围可能重叠，禁止相加；SOC/剩余容量跳变不是耗电，Ah 不估造 Wh。")
            }
            val clip=ClipData.newPlainText("MotoDash 电池能量诊断",report)
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            Toast.makeText(context,"已复制电池能量诊断",Toast.LENGTH_SHORT).show()
        }
    }
    Column(Modifier.testTag("energy-lifetime"),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text("BMS 自身累计",fontWeight=FontWeight.Bold)
        Text((board?.family?.name?:"未知保护板")+" · "+(if(isLive)"实时读数" else "历史快照")+" · "+(stamp?.let{formatBatteryTime(it)}?:"—")+" · 当前选定来源",fontSize=11.sp,color=muted)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("累计充入",energyAmount(life.inputAh,"Ah"),Modifier.weight(1f))
            StatsMetric("累计放出",energyAmount(life.outputAh,"Ah"),Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("累计充入电能",energyAmount(life.inputWh?.div(1000),"kWh"),Modifier.weight(1f))
            StatsMetric("累计放出电能",energyAmount(life.outputWh?.div(1000),"kWh"),Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("循环次数",life.cycleCount?.let{"$it 次"}?:"—",Modifier.weight(1f))
            StatsMetric("循环累计容量",energyAmount(life.cycleAh,"Ah"),Modifier.weight(1f))
        }
        DetailDisclosure("计数器详情"){
            DataFields(listOf("累计充电时间" to (life.chargeSeconds?.let{chargeDuration(it.toDouble())}?:"—"),
                "累计放电时间" to (life.dischargeSeconds?.let{chargeDuration(it.toDouble())}?:"—")))
            counterPeriods?.let{p->
                Text("历史计数证据 ${p.periods.size} 周期 · 未确认边界 ${p.unknown}",fontSize=12.sp)
                if(p.periods.isNotEmpty())Text("各有效周期增量：充 "+energyAmount(p.reportedInAh,"Ah")+" / 放 "+energyAmount(p.reportedOutAh,"Ah"),fontSize=12.sp)
            }
            Text("保护板累计读数可能含回充及计数重置；不是 MotoDash 外充总量，不与下方统计相加。",fontSize=11.sp,color=muted)
        }
    }
    HorizontalDivider()
    Column(Modifier.testTag("energy-recorded"),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text("MotoDash 已记录会话",fontWeight=FontWeight.Bold)
        Text(since(recorded?.from,recorded?.to)+" · "+if(assetMode)"已确认电池全部来源"else "选定电池",fontSize=11.sp,color=muted)
        if(recorded==null){
            Text(if(error)"历史读取失败" else "正在读取历史…",color=muted);TextButton({refresh++}){Text("刷新")}
        }else{
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                StatsMetric("骑行放出",energyAmount(recorded.ride.outputAh,"Ah"),Modifier.weight(1f))
                StatsMetric("骑行充入 / 回充参考",energyAmount(recorded.ride.inputAh,"Ah"),Modifier.weight(1f))
            }
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                StatsMetric("确认外部充电",energyAmount(recorded.external.inputAh,"Ah"),Modifier.weight(1f))
                StatsMetric("未确认来源充入",energyAmount(recorded.unconfirmed.inputAh,"Ah"),Modifier.weight(1f))
            }
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                StatsMetric("会话净耗",energyAmount(recorded.all.netAh,"Ah"),Modifier.weight(1f))
                StatsMetric("会话净电能",energyAmount(recorded.all.netWh?.div(1000),"kWh"),Modifier.weight(1f))
            }
            Text("会话实测 · 未包含未知离线量及额外停车观测。旧记录缺放出 Ah 时显示 —。",fontSize=11.sp,color=muted)
            DetailDisclosure("当前外充周期 · 选定来源"){
                val cycle=ChargeAccounting.openCycle(grouped,bills,pack,System.currentTimeMillis(),active?.id,board?.counters?.chargeAh.takeIf{isLive},board?.counters?.dischargeAh.takeIf{isLive})
                if(cycle==null)Text("无确认结束的外充",fontSize=12.sp,color=muted)else{
                    Text("起点 "+formatBatteryTime(cycle.anchor.end)+" · "+cycle.anchor.endSoc+"% · "+cycle.rides+" 次骑行",fontSize=12.sp)
                    DataFields(listOf("周期里程" to (fmt(cycle.km,2)+" km"),"骑行净耗" to energyAmount(cycle.netAh,"Ah"),"骑行净电能" to energyAmount(cycle.netWh/1000,"kWh"),
                        "周期充入计数参考" to energyAmount(cycle.counterIn,"Ah"),"周期放出计数参考" to energyAmount(cycle.counterOut,"Ah")))
                    Text("周期计数差为未独立核验参考，不另加。",fontSize=11.sp,color=muted)
                    if(cycle.incomplete)Text("存在未确认来源或采样缺口",color=amber,fontSize=11.sp)
                }
            }
        }
    }
    HorizontalDivider()
    Column(Modifier.testTag("energy-reconciliation"),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text("RC6 能量核对与补偿",fontWeight=FontWeight.Bold)
        Text(since(ledger?.start,ledger?.end)+" · 升级后的独立核对范围",fontSize=11.sp,color=muted)
        if(ledgerEvidence?.isFailure==true)Text("核对记录读取失败，请刷新",fontSize=11.sp,color=amber)
        else if(!observed)Text("尚无有效核对区间，历史会话不受影响。",fontSize=11.sp,color=muted)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("在线采样充入",energyAmount(ledger?.measuredInAh.takeIf{online},"Ah"),Modifier.weight(1f))
            StatsMetric("在线采样放出",energyAmount(ledger?.measuredOutAh.takeIf{online},"Ah"),Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("有效差额充入",energyAmount(ledger?.compensatedInAh.takeIf{compensated},"Ah"),Modifier.weight(1f))
            StatsMetric("有效差额放出",energyAmount(ledger?.compensatedOutAh.takeIf{compensated},"Ah"),Modifier.weight(1f))
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("未分类离线充入",energyAmount(unknownIn,"Ah"),Modifier.weight(1f))
            StatsMetric("未分类离线放出",energyAmount(unknownOut,"Ah"),Modifier.weight(1f))
        }
        Text("RC6 已核对部分净变化： "+energyAmount(ledgerNet,"Ah")+" · 放出−充入，不代表全程。",fontSize=11.sp,color=muted)
        DetailDisclosure("补偿证据与未确认差额"){
            Text("核对区间 ${ledger?.segments?:"—"} · 有效计数对账 ${ledger?.comparisonCount?:"—"} · 未确认 ${ledger?.unresolved?:"—"}",fontSize=12.sp)
            if(!compared)Text("暂无有效的同设备计数比较；不以零代替未知。",fontSize=11.sp,color=muted)
            Text("新计数需经过延迟更新核对窗口后才显示有效差额。待核对 ${ledger?.pendingCount?:"—"} 个区间。",fontSize=11.sp,color=muted)
            DataFields(listOf("参考充入" to energyAmount(ledger?.referenceInAh.takeIf{references},"Ah"),
                "参考放出" to energyAmount(ledger?.referenceOutAh.takeIf{references},"Ah"),
                "核对在线充入电能" to energyAmount(ledger?.measuredInWh.takeIf{online},"Wh"),
                "核对在线放出电能" to energyAmount(ledger?.measuredOutWh.takeIf{online},"Wh"),
                "已排除充电会话重叠" to energyAmount(ledger?.coveredChargeAh.takeIf{compared},"Ah"),
                "充电会话计数恢复" to energyAmount(recorded?.chargeRecoveryAh,"Ah"),
                "充电会话参考差额" to energyAmount(recorded?.chargeReferenceAh,"Ah")))
            Text("会话恢复、RC6 核对与在线积分可能覆盖相同时间；不能彼此追加。未分类差额不认定为骑行、外充或停车。",fontSize=11.sp,color=muted)
            ledger?.rows?.sortedByDescending{it.end}?.take(30)?.forEach{r->
                val label=when(r.kind.name){"UNCLASSIFIED"->"未分类离线";"CHARGE"->"充电证据";"PARKING"->"停车证据";"REFERENCE"->"待核对";"RESET"->"计数器边界";"MISMATCH"->"异常差额";else->"计数证据"}
                Text("$label · "+since(r.start,r.end)+" · 充 "+energyAmount(r.inputAh,"Ah")+" / 放 "+energyAmount(r.outputAh,"Ah"),fontSize=11.sp)
            }
        }
    }
    HorizontalDivider()
    Text("停车耗电 · RC6 核对",fontWeight=FontWeight.Bold)
    val parking=ledger?.parkingSpans.orEmpty()
    val latest=parking.maxByOrNull{it.end}
    val todayStart=remember(refresh){java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()}
    val today=parking.filter{it.start>=todayStart}
    val crossing=parking.any{it.start<todayStart&&it.end>todayStart}
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("最近观测时长",latest?.let{chargeDuration((it.end-it.start)/1000.0)}?:"—",Modifier.weight(1f))
        StatsMetric("最近停车耗电",energyAmount(latest?.ah,"Ah"),Modifier.weight(1f))
        StatsMetric("平均待机功率",energyAmount(latest?.takeIf{it.end>it.start}?.let{it.wh*3600000/(it.end-it.start)},"W",2),Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        StatsMetric("今日停车耗电",energyAmount(today.takeIf{it.isNotEmpty()&&!crossing}?.sumOf{it.ah},"Ah"),Modifier.weight(1f))
        StatsMetric("核对累计停车耗电",energyAmount(ledger?.parkingMeasuredAh.takeIf{(ledger?.parkingSeconds?:0.0)>0},"Ah"),Modifier.weight(1f))
    }
    Text("仅可信在线观测 · "+energyAmount(ledger?.parkingMeasuredWh.takeIf{(ledger?.parkingSeconds?:0.0)>0},"Wh")+" · 跨日或未知边界不分摊"+if(crossing)"，今日待核对"else "",fontSize=11.sp,color=muted)
    if(latest!=null)Text("最近停车 SOC："+(latest.startSoc?.let{"$it%"}?:"—")+" → "+(latest.endSoc?.let{"$it%"}?:"—")+" · 仅观测",fontSize=11.sp,color=muted)
    DetailDisclosure("历史停车与电压容量对照 · 选定来源"){
        LegacyParkingEnergyPanel(pack,raw,refresh,full!=null,assetHistory?.index.takeIf{assetMode})
    }
    UiHelp("BMS 生命周期读数与会话/核对分开。Ah 没有可靠电压证据就不换算 Wh。核对中的未分类、异常及未知区间独立保留，不对应实际停车、回充或外充。","计算口径")
}

/** Read-only historical reference, not included in RC6 parking or session sums. */
@Composable private fun LegacyParkingEnergyPanel(pack:String,raw:List<SessionRecord>,refresh:Int,ready:Boolean,index:AssetHistoryIndex?){
    val context=LocalContext.current
    var range by rememberSaveable(pack){mutableIntStateOf(0)}
    Tabs(listOf("24小时","7天","30天"),range){range=it}
    val snapshot=remember(pack,range,refresh,ready){System.currentTimeMillis()}
    val window=remember(snapshot,range){HistoryWindow((snapshot-listOf(1L,7L,30L)[range.coerceIn(0,2)]*86400000L).coerceAtLeast(0),snapshot)}
    val evidence by produceState<Result<ParkingEnergy>?>(null,pack,window,ready,index?.scopes?.get(pack),index?.legacy?.get(pack)){
        value=null
        if(ready)value=withContext(Dispatchers.IO){runCatching{
            val builder=ParkingEvidence(raw.filter{it.pack==pack});var previous:Long?=null
            BmsArchiveStore.visitCanonicalTelemetry(context,pack,window){v->
                if(index==null||index.containsEvidence(pack,v.point.at,v.point.at)){
                    val prior=previous
                    val boundary=prior!=null&&index!=null&&!index.containsEvidence(pack,prior,v.point.at)
                    builder.accept(v.point,v.breakBefore||boundary,v.counterBreak||boundary)
                    previous=v.point.at
                }
            }
            builder.result()
        }}
    }
    val result=evidence?.getOrNull()
    if(result==null)Text(if(evidence?.isFailure==true)"采样读取失败" else "等待/读取采样…",color=muted,fontSize=12.sp)
    else{
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            StatsMetric("观测停车",if(result.intervals>0)chargeDuration(result.seconds)else "—",Modifier.weight(1f))
            StatsMetric("停车日志估算",energyAmount(result.wh.takeIf{result.intervals>0},"Wh",2),Modifier.weight(1f))
            StatsMetric("耗电容量",energyAmount(result.ah.takeIf{result.intervals>0},"Ah"),Modifier.weight(1f))
        }
        DataFields(listOf("观测停车" to (result.sessions.toString()+" 段"),"计数对账净放" to energyAmount(result.counterAh,"Ah"),"对账时长" to chargeDuration(result.counterSeconds)),"历史参考（不另加）")
        if(result.gapCount>0)Text("缺速/离线 "+result.gapCount+" 段 · 计数参考充/放 "+energyAmount(result.gapCounterIn,"Ah")+" / "+energyAmount(result.gapCounterOut,"Ah")+"（可能骑行或充电，不计停车）",fontSize=11.sp,color=amber)
        if(result.spans.isNotEmpty())DetailDisclosure("最近观测停车分段"){
            result.spans.asReversed().forEach{span->Text(formatBatteryTime(span.start)+" → "+formatBatteryTime(span.end)+" · "+energyAmount(span.wh,"Wh",2)+" / "+energyAmount(span.ah,"Ah")+(if(span.startSoc!=null&&span.endSoc!=null)" · SOC ${span.startSoc}% → ${span.endSoc}%" else ""),fontSize=12.sp)}
        }
        DetailDisclosure("电压－BMS剩余Ah · 低电流样本"){
            Text("0.5 V 分档、|电流|≤2 A · BMS 剩余量参考，非实测容量",fontSize=11.sp,color=muted)
            if(result.bands.isEmpty())Text("暂无有效样本",fontSize=12.sp,color=muted)
            result.bands.asReversed().forEach{band->Text(fmt(band.voltage,1)+"–"+fmt(band.voltage+0.5,1)+" V · "+fmt(band.minAh,2)+"–"+fmt(band.maxAh,2)+" Ah · "+band.count+" 样本",fontSize=12.sp)}
        }
    }
}

@Composable private fun BatteryReportPanel(pack:String?,b:Battery?,live:Boolean,capturedAt:Long?,prefs:RidePreferences,controls:PanelControls){
    val context=LocalContext.current
    val advanced by AdvancedStore.state.collectAsState()
    LaunchedEffect(pack){if(pack!=null)AdvancedStore.load(context,pack)}
    var report by remember(pack){mutableStateOf<String?>(null)}
    fun generate(){
        if(pack==null)return
        val battery=b?:return
        val cells=battery.cells
        val counters=battery.counters
        val stamp=if(live)System.currentTimeMillis()else capturedAt
        val last=pack?.let{advanced[it]}?.reports?.maxByOrNull{it.end}
        report=buildString{
            appendLine("MotoDash 电池检测报告")
            appendLine("电池 "+pack?.takeLast(8)+" · "+(if(live)"实时读取" else "历史快照")+" · "+(stamp?.let{formatBatteryTime(it)}?:"时间未知"))
            appendLine("SOC "+battery.soc+"% · "+fmt(battery.voltage,2)+" V · "+fmt(battery.current,2)+" A")
            appendLine("剩余 "+fmt(battery.remaining,3)+" Ah · "+(if(battery.family==BmsFamily.JK)"BMS 满充容量 " else "BMS报告容量 ")+fmt(battery.capacity,3)+" Ah · 配置额定 "+fmt(prefs.ratedAh,2)+" Ah")
            appendLine("单体 "+cells.size+" 串 · 最低 "+(cells.minOrNull()?:"—")+" mV · 最高 "+(cells.maxOrNull()?:"—")+" mV · 压差 "+battery.delta+" mV")
            appendLine("温度 "+(battery.temperatures.takeIf{it.isNotEmpty()}?.joinToString("/")?.let{"$it °C"}?:"—")+" · MOS "+(battery.mosTemperature?.bmsTemperatureText()?:"—"))
            appendLine("BMS报告 SOH "+(counters.soh?.let{"$it%"}?:"—")+" · 累计充入 "+fmt(counters.chargeAh,3)+" / 放出 "+fmt(counters.dischargeAh,3)+" Ah")
            appendLine("观察告警/保护："+UnifiedBatteryStatus.reported(battery).joinToString("、").ifEmpty{if(battery.family!=BmsFamily.ANT)"独立告警位未提供；保护 "+(if(battery.protectionKnown)"未观察到" else "未知") else "未观察到"})
            appendLine(if(last==null)"独立容量检测：暂无报告" else "最近容量检测 "+formatBatteryTime(last.end)+" · "+fmt(last.netAh,3)+" Ah · SOC "+last.startSoc+"→"+last.endSoc+"% · 覆盖 "+fmt(last.coverage*100,1)+"%")
            appendLine("仅汇总已有观测，非专业检测结论；缺失不补造，SOC/Ah校准不计真实充入，不能据一次快照认定电池健康。")
        }
    }
    SideEffect{controls.reportAvailable=pack!=null&&b!=null}
    LaunchedEffect(controls.command){if(controls.command=="battery-report"){controls.command=null;generate()}}
    report?.let{value->AlertDialog(onDismissRequest={report=null},title={Text("电池检测报告")},text={Column(Modifier.verticalScroll(rememberScrollState())){Text(value,fontSize=12.sp)}},
        confirmButton={TextButton({context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,value),"分享电池报告"))}){Text("分享")}},
        dismissButton={TextButton({report=null}){Text("关闭")}})}
}
