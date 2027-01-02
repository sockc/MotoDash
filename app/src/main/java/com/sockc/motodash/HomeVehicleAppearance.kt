package com.sockc.motodash

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class HomeFxColor(val title:String,val tint:Color?){
    AUTO("跟随场景",null),MINT("青绿",Color(0xff32bd92)),PURPLE("幻影紫",Color(0xff9477d7)),BLUE("冰蓝",Color(0xff3e9cd7)),AMBER("暖金",Color(0xffc79a4b))
}
internal data class HomeVehicleAppearance(
    val standby:HomeFxTheme=HomeFxTheme.HALO,val ride:HomeFxTheme=HomeFxTheme.PULSE,val charge:HomeFxTheme=HomeFxTheme.ARC,
    val scale:Int=100,val offset:Int=0,val brightness:Int=100,val thickness:Int=100,val speed:Int=100,val color:HomeFxColor=HomeFxColor.AUTO,
    val fullscreen:FullscreenMotionOptions=FullscreenMotionOptions()
){
    fun theme(mode:HomeFxMode)=when(mode){HomeFxMode.STANDBY->standby;HomeFxMode.RIDE->ride;HomeFxMode.CHARGE->charge}
    fun withTheme(mode:HomeFxMode,theme:HomeFxTheme)=when(mode){HomeFxMode.STANDBY->copy(standby=theme);HomeFxMode.RIDE->copy(ride=theme);HomeFxMode.CHARGE->copy(charge=theme)}
    fun encode():String {
        val base=listOf(standby.name,ride.name,charge.name,scale,offset,brightness,thickness,speed,color.name)
        // Preserve the v1 representation for unchanged fullscreen defaults.
        val version=if(fullscreen==FullscreenMotionOptions())listOf("v1")+base else listOf("v2")+base+listOf(
            fullscreen.enabled,fullscreen.quality.name,fullscreen.intensity,fullscreen.wheels,fullscreen.background,fullscreen.chargeTheme.name,fullscreen.theme.name)
        return version.joinToString("|")
    }
    companion object{
        fun decode(raw:String?):HomeVehicleAppearance?=runCatching{
            require(raw!=null&&raw.length<=256)
            val p=raw.split('|');require((p.size==10&&p[0]=="v1")||(p.size==17&&p[0]=="v2"))
            fun number(i:Int,range:IntRange)=p[i].toInt().also{require(it in range)}
            HomeVehicleAppearance(HomeFxTheme.valueOf(p[1]),HomeFxTheme.valueOf(p[2]),HomeFxTheme.valueOf(p[3]),
                number(4,70..100),number(5,-12..12),number(6,40..100),number(7,70..130),number(8,50..150),HomeFxColor.valueOf(p[9]),
                if(p[0]=="v1")FullscreenMotionOptions() else FullscreenMotionOptions(p[10].toBooleanStrict(),FullscreenMotionQuality.valueOf(p[11]),
                    number(12,0..100),p[13].toBooleanStrict(),p[14].toBooleanStrict(),FullscreenChargeTheme.valueOf(p[15]),FullscreenDisplayTheme.valueOf(p[16])))
        }.getOrNull()
    }
}

/** No BMS, battery, MAC, cloud binding, runtime selection or AA settings are written.
 * A legacy-only phone profile lives separately until a vehicle ID is available. */
internal object HomeAppearanceStore{
    private const val PROFILE="home_vehicle_appearance_v1_"
    private const val REV="home_vehicle_image_revision_v1_"
    private const val IMAGE="home_vehicle_image_v1_"
    const val MAX_IMAGE=1024*1024
    private const val MAX_INPUT=8*1024*1024
    fun scope(vehicle:AssetId?)=vehicle?.value?:"legacy"
    private fun validScope(s:String)=s=="legacy"||(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}").matches(s)&&runCatching{AssetId.parse(s).value==s}.getOrDefault(false))
    fun profileKey(scope:String)=PROFILE+scope.also{require(validScope(it))}
    fun revisionKey(scope:String)=REV+scope.also{require(validScope(it))}
    fun imageName(scope:String)=IMAGE+scope.also{require(validScope(it))}+".png"
    fun isProfileKey(key:String)=key.startsWith(PROFILE)&&validScope(key.removePrefix(PROFILE))
    fun isImageName(name:String)=name.startsWith(IMAGE)&&name.endsWith(".png")&&validScope(name.removePrefix(IMAGE).removeSuffix(".png"))
    fun imageRevisionKey(name:String)=revisionKey(name.removePrefix(IMAGE).removeSuffix(".png").also{require(isImageName(name))})
    fun prefs(c:Context)=SmartHomeLayoutStore.preferences(c)
    fun read(p:SharedPreferences,scope:String):HomeVehicleAppearance{
        val saved=HomeVehicleAppearance.decode(p.all[profileKey(scope)] as? String)
        if(saved!=null)return saved
        // Existing RC3 selections remain initial defaults; future edits affect only this vehicle.
        return HomeVehicleAppearance(HomeFxSettings.read(p,HomeFxMode.STANDBY),HomeFxSettings.read(p,HomeFxMode.RIDE),HomeFxSettings.read(p,HomeFxMode.CHARGE))
    }
    @Synchronized fun update(p:SharedPreferences,scope:String,change:(HomeVehicleAppearance)->HomeVehicleAppearance){
        val next=change(read(p,scope));require(HomeVehicleAppearance.decode(next.encode())==next)
        p.edit().putString(profileKey(scope),next.encode()).apply()
    }
    fun validImage(bytes:ByteArray):Boolean{
        if(bytes.size !in 1..MAX_IMAGE)return false
        val o=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,o)
        return o.outMimeType=="image/png"&&o.outWidth in 1..1024&&o.outHeight in 1..1024
    }
    fun file(c:Context,scope:String)=File(c.filesDir,imageName(scope))
    @Synchronized fun importImage(c:Context,scope:String,uri:Uri){
        val input=c.contentResolver.openInputStream(uri)?:error("无法读取图片")
        val bytes=input.use{stream->
            val out=ByteArrayOutputStream();val buf=ByteArray(8192)
            while(true){val n=stream.read(buf);if(n<0)break;require(out.size()+n<=MAX_INPUT){"PNG 超过 8 MB"};out.write(buf,0,n)}
            out.toByteArray()
        }
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        require(bounds.outMimeType=="image/png"&&bounds.outWidth in 1..8192&&bounds.outHeight in 1..8192){"请选择有效 PNG 图片"}
        var sample=1
        while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1024)sample*=2
        var bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888})?:error("图片解码失败")
        var normalized:ByteArray?=null
        try{
            while(true){
                val out=ByteArrayOutputStream()
                check(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))
                if(out.size()<=MAX_IMAGE&&maxOf(bitmap.width,bitmap.height)<=1024){normalized=out.toByteArray();break}
                require(maxOf(bitmap.width,bitmap.height)>128){"PNG 无法压缩到限制内"}
                val next=Bitmap.createScaledBitmap(bitmap,(bitmap.width*.75f).toInt().coerceAtLeast(1),(bitmap.height*.75f).toInt().coerceAtLeast(1),true)
                if(next!==bitmap)bitmap.recycle()
                bitmap=next
            }
        }finally{bitmap.recycle()}
        val result=checkNotNull(normalized)
        require(validImage(result))
        val atomic=AtomicFile(file(c,scope));val stream=atomic.startWrite()
        try{stream.write(result);atomic.finishWrite(stream)}catch(t:Throwable){atomic.failWrite(stream);throw t}
        check(prefs(c).edit().putLong(revisionKey(scope),System.nanoTime()).commit())
    }
    @Synchronized fun remove(c:Context,scope:String){
        AtomicFile(file(c,scope)).delete()
        check(prefs(c).edit().putLong(revisionKey(scope),System.nanoTime()).commit())
    }
}

internal data class HomeAppearanceState(val config:HomeVehicleAppearance,val revision:Long,val custom:Boolean)
@Composable internal fun rememberHomeAppearance(vehicle:AssetId?):HomeAppearanceState{
    val c=LocalContext.current;val p=remember(c){HomeAppearanceStore.prefs(c)}
    val scope=HomeAppearanceStore.scope(vehicle)
    fun read()=HomeAppearanceState(HomeAppearanceStore.read(p,scope),p.all[HomeAppearanceStore.revisionKey(scope)] as? Long?:0L,HomeAppearanceStore.file(c,scope).isFile)
    var current by remember(p,scope){mutableStateOf(read())}
    DisposableEffect(p,scope){
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,k->
            if(k==null||k==HomeAppearanceStore.profileKey(scope)||k==HomeAppearanceStore.revisionKey(scope)||HomeFxSettings.matches(k))current=read()
        }
        p.registerOnSharedPreferenceChangeListener(listener);current=read()
        onDispose{p.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return current
}
@Composable internal fun HomeVehicleArt(vehicle:AssetId?,appearance:HomeAppearanceState,width:Dp,modifier:Modifier=Modifier){
    val c=LocalContext.current;val scope=HomeAppearanceStore.scope(vehicle)
    val pixels=with(LocalDensity.current){width.roundToPx()}
    val sample=if(pixels<=645)2 else 1
    // Key the image state itself, not just its producer: an old vehicle bitmap is never shown during a switch.
    key(scope,appearance.revision,sample){
        val art by produceState<ImageBitmap?>(null,c,scope,appearance.revision,sample){
            value=withContext(Dispatchers.IO){
                runCatching{
                    val custom=HomeAppearanceStore.file(c,scope)
                    val bitmap=runCatching{if(custom.isFile&&custom.length() in 1L..HomeAppearanceStore.MAX_IMAGE.toLong()){
                        val bytes=AtomicFile(custom).readFully()
                        if(HomeAppearanceStore.validImage(bytes))BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample})else null
                    }else null}.getOrNull()
                    (bitmap?:BitmapFactory.decodeResource(c.resources,R.drawable.home_fx_vehicle,BitmapFactory.Options().apply{inSampleSize=sample}))?.asImageBitmap()
                }.getOrNull()
            }
        }
        art?.let{Image(it,contentDescription="车辆外观",modifier=modifier.testTag("home-vehicle-image"),contentScale=ContentScale.Fit)}
    }
}

@Composable internal fun HomeVehicleAppearanceSettings(vehicle:AssetId?,vehicleTitle:String,aa:Boolean){
    val c=LocalContext.current;val p=remember(c){HomeAppearanceStore.prefs(c)}
    val scope=HomeAppearanceStore.scope(vehicle);val state=rememberHomeAppearance(vehicle);val config=state.config
    val coroutine=rememberCoroutineScope()
    var pending by remember{mutableStateOf<String?>(null)}
    var busy by remember{mutableStateOf(false)}
    var message by remember(scope){mutableStateOf("")}
    var preview by remember(scope){mutableStateOf(HomeFxMode.STANDBY)}
    val currentScope by rememberUpdatedState(scope)
    fun edit(change:(HomeVehicleAppearance)->HomeVehicleAppearance)=HomeAppearanceStore.update(p,scope,change)
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        val target=pending;pending=null
        if(uri!=null&&target!=null&&target==currentScope){
            busy=true
            coroutine.launch{
                val result=withContext(Dispatchers.IO){runCatching{HomeAppearanceStore.importImage(c,target,uri)}}
                busy=false
                if(target==currentScope)message=if(result.isSuccess)"车辆图片已保存" else result.exceptionOrNull()?.message?:"图片导入失败"
            }
        }
    }
    Text("车辆外观 · "+vehicleTitle,style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("home-appearance-settings"))
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        OutlinedButton(onClick={pending=scope;picker.launch("image/png")},enabled=!busy,modifier=Modifier.weight(1f).testTag("home-appearance-import")){Text("导入 PNG")}
        OutlinedButton(onClick={
            busy=true
            coroutine.launch{
                val result=withContext(Dispatchers.IO){runCatching{HomeAppearanceStore.remove(c,scope)}}
                busy=false;message=if(result.isSuccess)"已恢复默认图片" else "恢复失败"
            }
        },enabled=state.custom&&!busy,modifier=Modifier.weight(1f)){Text("默认车图")}
    }
    if(message.isNotBlank())Text(message,fontSize=12.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
        HomeFxMode.entries.forEach{mode->FilterChip(preview==mode,{preview=mode},label={Text(mode.title)})}
    }
    val defaultTone=when(preview){HomeFxMode.STANDBY->Color(0xff9477d7);HomeFxMode.RIDE->Color(0xff3e9cd7);HomeFxMode.CHARGE->Color(0xff32bd92)}
    BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        val width=maxWidth.coerceAtMost(220.dp);val h=width*.945f
        Box(Modifier.size(width,h).clipToBounds()){
            HomeFxRing(config.color.tint?:defaultTone,if(aa)null else preview,config.theme(preview),Modifier.fillMaxSize(),config)
            HomeVehicleArt(vehicle,state,width,Modifier.align(Alignment.Center).offset(y=config.offset.dp).size(width*(config.scale/100f),h*(config.scale/100f)))
        }
    }
    HomeFxMode.entries.forEach{mode->
        Text(mode.title,fontSize=13.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            HomeFxTheme.entries.forEach{theme->FilterChip(config.theme(mode)==theme,{edit{it.withTheme(mode,theme)};preview=mode},label={Text(theme.title)},modifier=Modifier.testTag("home-fx-"+mode.name+"-"+theme.name))}
        }
    }
    Text("光效颜色",fontSize=13.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        HomeFxColor.entries.forEach{color->FilterChip(config.color==color,{edit{it.copy(color=color)}},label={Text(color.title)})}
    }
    AppearanceSlider("车辆大小",config.scale,70..100){v->edit{it.copy(scale=v)}}
    AppearanceSlider("上下位置",config.offset,-12..12){v->edit{it.copy(offset=v)}}
    AppearanceSlider("光效亮度",config.brightness,40..100){v->edit{it.copy(brightness=v)}}
    AppearanceSlider("光效粗细",config.thickness,70..130){v->edit{it.copy(thickness=v)}}
    AppearanceSlider("动画速度",config.speed,50..150){v->edit{it.copy(speed=v)}}
    OutlinedButton(onClick={edit{HomeVehicleAppearance(fullscreen=it.fullscreen)}},modifier=Modifier.fillMaxWidth()){Text("恢复默认光效与尺寸")}
    Text("按车辆保存；连接车机时上方首页光效预览保持静态。图片与配置可随配置备份导出。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    HorizontalDivider(Modifier.padding(vertical=8.dp))
    FullscreenMotionSettings(vehicle,state){change->edit{it.copy(fullscreen=change(it.fullscreen))}}
}
@Composable private fun AppearanceSlider(title:String,value:Int,range:IntRange,onChange:(Int)->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(title,Modifier.width(84.dp),fontSize=12.sp)
        Slider(value.toFloat(),{onChange(it.toInt().coerceIn(range))},modifier=Modifier.weight(1f),valueRange=range.first.toFloat()..range.last.toFloat())
        Text(value.toString(),Modifier.width(40.dp),fontSize=12.sp)
    }
}

/** Only user-requested preview, with no connection, telemetry or saved demo state. */
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun FullscreenMotionSettings(vehicle:AssetId?,appearance:HomeAppearanceState,onChange:((FullscreenMotionOptions)->FullscreenMotionOptions)->Unit){
    val options=appearance.config.fullscreen
    Text("手机全屏仪表",style=MaterialTheme.typography.titleMedium,modifier=Modifier.testTag("fullscreen-motion-settings"))
    FullscreenOptionSwitch("全屏车辆动画",options.enabled,"fullscreen-animation-enabled"){v->onChange{it.copy(enabled=v)}}
    Text("动画质量",fontSize=13.sp)
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        FullscreenMotionQuality.entries.forEach{quality->
            FilterChip(options.quality==quality,{onChange{it.copy(quality=quality)}},label={Text(quality.title)},modifier=Modifier.testTag("fullscreen-quality-"+quality.name))
        }
    }
    Text("实际帧率随设备负载调整",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    FullscreenOptionSwitch("车轮动画",options.wheels,"fullscreen-wheels"){v->onChange{it.copy(wheels=v)}}
    FullscreenOptionSwitch("飞驰背景动画",options.background,"fullscreen-background"){v->onChange{it.copy(background=v)}}

    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        listOf(35 to "低",65 to "中",100 to "高").forEach{(strength,title)->
            FilterChip(options.intensity==strength,{onChange{it.copy(intensity=strength)}},label={Text(title)},modifier=Modifier.testTag("fullscreen-intensity-$strength"))
        }
    }
    AppearanceSlider("飞驰强度",options.intensity,0..100){v->onChange{it.copy(intensity=v)}}
    var diagnostics by remember(vehicle){mutableStateOf<FullscreenArtMetrics?>(null)}
    TextButton(onClick={diagnostics=FullscreenArtDiagnostics.snapshot()},modifier=Modifier.testTag("fullscreen-animation-diagnostics")){Text("查看本次动画诊断")}
    diagnostics?.let{m->Text("活动任务 ${m.activeTasks} · 帧 ${m.frameCount} · P95 ${homeNum(m.p95DrawMs,1)} ms · 丢帧 ${m.droppedFrames} · 错误 ${m.failedDraws}\n车轮 ${m.wheelFrames} · 背景 ${m.backgroundFrames} · 车机限频 ${m.aaThrottledFrames} · ${m.aaPriorityReason}",fontSize=11.sp,modifier=Modifier.testTag("fullscreen-animation-diagnostics-result"))}

    Text("充电动画主题",fontSize=13.sp)
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        FullscreenChargeTheme.entries.forEach{theme->
            FilterChip(options.chargeTheme==theme,{onChange{it.copy(chargeTheme=theme)}},label={Text(theme.title)},modifier=Modifier.testTag("fullscreen-charge-"+theme.name))
        }
    }
    Text("手机仪表主题",fontSize=13.sp)
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        FullscreenDisplayTheme.entries.forEach{theme->
            FilterChip(options.theme==theme,{onChange{it.copy(theme=theme)}},label={Text(theme.title)},modifier=Modifier.testTag("fullscreen-theme-"+theme.name))
        }
    }
    FullscreenMotionDemo(vehicle,appearance)
    OutlinedButton(onClick={onChange{FullscreenMotionOptions()}},modifier=Modifier.fillMaxWidth().testTag("fullscreen-reset")){Text("恢复全屏默认设置")}
    Text("仅影响本车辆的手机全屏仪表；不改变 Android Auto 动画或采集。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable private fun FullscreenOptionSwitch(title:String,checked:Boolean,tag:String,onChange:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(title,Modifier.weight(1f),fontSize=13.sp)
        Switch(checked,onChange,modifier=Modifier.testTag(tag))
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun FullscreenMotionDemo(vehicle:AssetId?,appearance:HomeAppearanceState){
    val scope=HomeAppearanceStore.scope(vehicle)
    val view=LocalView.current
    val lifecycle=remember(view){view.findViewTreeLifecycleOwner()?.lifecycle}
    var resumed by remember(lifecycle){mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true)}
    DisposableEffect(lifecycle){
        val observer=LifecycleEventObserver{_,_->resumed=lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true}
        lifecycle?.addObserver(observer)
        onDispose{lifecycle?.removeObserver(observer)}
    }
    val options=appearance.config.fullscreen
    var scene by remember(scope){mutableStateOf(FullscreenArtMode.RIDE)}
    var speed by remember(scope){mutableIntStateOf(30)}
    var playing by remember(scope){mutableStateOf(false)}
    var visible by remember(scope){mutableStateOf(false)}
    LaunchedEffect(playing,visible,resumed,options.enabled,options.quality){
        if(!playing)return@LaunchedEffect
        if(!resumed||!visible||!options.enabled||options.quality==FullscreenMotionQuality.STATIC){playing=false;return@LaunchedEffect}
        delay(5000)
        playing=false
    }
    Text("轻量预览 · 演示数据",style=MaterialTheme.typography.titleSmall,modifier=Modifier.testTag("fullscreen-motion-demo"))
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        listOf(FullscreenArtMode.STANDBY to "停车",FullscreenArtMode.RIDE to "骑行",FullscreenArtMode.CHARGING to "充电").forEach{(mode,title)->
            FilterChip(scene==mode,{scene=mode},label={Text(title)},modifier=Modifier.testTag("fullscreen-demo-"+mode.name))
        }
    }
    if(scene==FullscreenArtMode.RIDE){
        // Presets are transient demonstration state, never a vehicle speed or preference.
        FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            listOf(0,10,30,50,80).forEach{preset->
                FilterChip(speed==preset,{speed=preset},label={Text("$preset")},
                    modifier=Modifier.testTag("fullscreen-demo-speed-$preset"))
            }
        }
        AppearanceSlider("模拟车速 km/h",speed,0..80){speed=it}
    }
    val light=when(options.theme){
        FullscreenDisplayTheme.LIGHT->true
        FullscreenDisplayTheme.DARK->false
        FullscreenDisplayTheme.FOLLOW->MaterialTheme.colorScheme.background.red>.5f
    }
    Surface(color=if(light)Color(0xffdbe4e8)else Color(0xff0b1119),modifier=Modifier.fillMaxWidth().onGloballyPositioned{
        val bounds=it.boundsInWindow()
        visible=it.isAttached&&bounds.width>0f&&bounds.height>0f&&bounds.height>=it.size.height*.35f
    }){
        BoxWithConstraints(Modifier.fillMaxWidth().height(144.dp).clipToBounds(),contentAlignment=Alignment.Center){
            val width=minOf(maxWidth*.68f,maxHeight*1.05f)
            VehicleFullscreenArt(vehicle,appearance,width,if(scene==FullscreenArtMode.RIDE)speed.toDouble() else 0.0,scene,
                foreground=playing&&resumed&&visible,options=options,modifier=Modifier.fillMaxSize(),light=light,socPercent=68)
            Text(if(scene==FullscreenArtMode.RIDE)"$speed km/h · 演示" else if(scene==FullscreenArtMode.CHARGING)"68% · 演示充电" else "停车 · 演示",
                modifier=Modifier.align(Alignment.TopEnd).padding(4.dp),fontSize=12.sp,color=if(light)Color(0xff172a39) else Color(0xffdfedf3))
        }
    }
    OutlinedButton(onClick={playing=!playing},enabled=options.enabled&&options.quality!=FullscreenMotionQuality.STATIC&&resumed&&visible,
        modifier=Modifier.fillMaxWidth().testTag("fullscreen-demo-play")){Text(if(playing)"停止预览" else "播放 5 秒")}
}
