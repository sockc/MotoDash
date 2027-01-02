package com.sockc.motodash

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.app.KeyguardManager
import android.os.PowerManager
import android.os.SystemClock
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/** Two compact, equal-width tabs in a single settings page. */
@Composable internal fun AaConfigurationMenu(animation:Boolean,select:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        listOf(Triple("仪表配置",R.drawable.aa_speed,"aa-instrument-config"),
            Triple("动画配置",R.drawable.aa_power,"aa-animation-config")).forEachIndexed{index,(title,icon,tag)->
            val selected=animation==(index==1)
            val accent=MaterialTheme.colorScheme.primary
            val ink=if(selected)accent else MaterialTheme.colorScheme.onSurface
            OutlinedCard(Modifier.weight(1f).heightIn(min=48.dp).testTag(tag)
                .selectable(selected=selected,role=Role.Tab,onClick={select(index==1)}),
                colors=CardDefaults.outlinedCardColors(containerColor=if(selected)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
                border=BorderStroke(1.dp,if(selected)accent else MaterialTheme.colorScheme.outlineVariant)){
                Row(Modifier.fillMaxWidth().heightIn(min=46.dp).padding(horizontal=6.dp,vertical=4.dp),
                    horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                    Icon(painterResource(icon),contentDescription=null,tint=ink,modifier=Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(title,fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Medium,fontSize=13.sp,color=ink)
                }
            }
        }
    }
}

/** The instrument and animation editor use the same real host geometry policy. */
internal object SurfaceSettingsGeometry{
    fun resolve(wide:Boolean,size:Int,recorded:SurfaceGeometry?,calibrated:Boolean,preferNativeTabs:Boolean):SurfaceGeometry{
        val geometry=when(size){
            0->recorded?:SurfaceGeometry.sample(wide)
            1->SurfaceGeometry.sample(wide)
            2->SurfaceGeometry.sample(wide,800,480,160)
            3->SurfaceGeometry.sample(wide,1024,600,160)
            else->SurfaceGeometry.sample(wide,1280,720,160)
        }
        return geometry.copy(calibrated=calibrated,nativeTabs=SurfacePageLayout.nativeTabsSupported(geometry.hostApi,preferNativeTabs))
    }
    fun sizeLabel(size:Int,recorded:SurfaceGeometry?)=when(size){
        0->recorded?.let{"最近实车 · ${it.width}×${it.height}"}?:"最近实车（未记录，使用640×410）"
        1->"640×410";2->"800×480";3->"1024×600";else->"1280×720"
    }
}
@Composable internal fun SurfacePreviewSize(size:Int,recorded:SurfaceGeometry?,onChange:(Int)->Unit){
    SurfaceChoice("预览尺寸",size,listOf(0,1,2,3,4),{SurfaceSettingsGeometry.sizeLabel(it,recorded)},Modifier.fillMaxWidth().testTag("aa-preview-size"),onChange)
}

/** Pure fixture: never calls the collection service, session database or battery calculator. */
internal object SurfaceAnimationPreviewSample{
    fun snapshot(scene:SurfaceAnimationScene,day:Boolean,wall:Long):WebDashboardSnapshot{
        val charge=scene==SurfaceAnimationScene.CHARGING
        val full=scene==SurfaceAnimationScene.COMPLETE
        val awaiting=scene==SurfaceAnimationScene.AWAITING
        return WebDashboardSnapshot(0.0,3000,if(awaiting)null else if(charge)-1.02 else 0.0,3000,
            if(full)100 else 68,102.0,12,if(awaiting)null else 81.6,if(awaiting)null else if(charge)-12.5 else 0.0,
            if(full)135.0 else 91.8,135.0,25,29,0.0,null,emptyList(),if(awaiting)"waiting" else "online",day,
            capacitySnapshotAt=if(awaiting)wall-10_000L else null,gtVehicleConnected=true)
    }
    fun frame(scene:SurfaceAnimationScene,o:SurfaceAnimationOptions,phase:Long,wall:Long):SurfaceAnimationFrame{
        val isCharge=scene in listOf(SurfaceAnimationScene.CHARGING,SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.AWAITING,SurfaceAnimationScene.COMPLETE)
        val flowing=scene==SurfaceAnimationScene.CHARGING
        val full=scene==SurfaceAnimationScene.COMPLETE
        return SurfaceAnimationFrame(scene,o,phase,startWall=if(isCharge)wall-5_160_000 else null,
            elapsedSeconds=if(isCharge)5160L else null,etaMinutes=if(flowing)208 else null,
            finishWall=if(flowing)wall+208*60_000L else null,etaSource=if(flowing)"恒流参考" else null,
            chargeAh=if(isCharge)if(full)61.2 else 18.0 else null,chargeWh=if(isCharge)if(full)4820.0 else 1450.0 else null,
            full=full,effectiveSeconds=if(isCharge)4800L else null,
            liveData=scene!=SurfaceAnimationScene.AWAITING,observedWall=wall)
    }
}

/** Keep the approved host crop/status band, even when rasterizing a large host
 * at a phone-friendly resolution. Never recalculate calibration from a resized
 * Surface; only scale the already approved viewport. */
internal data class SurfaceAnimationPreviewRaster(val width:Int,val height:Int,val viewport:SurfaceViewport){
    companion object{
        fun from(g:SurfaceGeometry):SurfaceAnimationPreviewRaster{
            val v=checkNotNull(g.viewport())
            val scale=minOf(1.0,1280.0/g.width,720.0/g.height)
            if(scale==1.0)return SurfaceAnimationPreviewRaster(g.width,g.height,v)
            fun n(i:Int)=(i*scale).roundToInt()
            fun rect(r:ProbeRect)=ProbeRect(n(r.left),n(r.top),n(r.right),n(r.bottom))
            val resized=v.copy(safe=rect(v.safe),body=rect(v.body),statusBand=v.statusBand?.let(::rect),dpi=n(v.dpi).coerceAtLeast(1))
            return SurfaceAnimationPreviewRaster(n(g.width).coerceAtLeast(1),n(g.height).coerceAtLeast(1),resized)
        }
    }
}

private fun Context.previewLifecycle():Lifecycle?{
    var current:Context=this
    while(current is ContextWrapper){
        if(current is LifecycleOwner)return current.lifecycle
        val next=current.baseContext
        if(next===current)break
        current=next
    }
    return (current as? LifecycleOwner)?.lifecycle
}

/** STARTED alone includes a paused window. Screen/keyguard evidence also
 * prevents animation while the phone is locked or the display is off. */
private enum class PreviewPhoneState(val label:String){ACTIVE("手机前台"),SCREEN_OFF("屏幕关闭"),LOCKED("锁屏"),BACKGROUND("应用不在前台")}

@Composable private fun rememberPreviewScreenState():PreviewPhoneState{
    val c=LocalContext.current
    val lifecycle=remember(c){c.previewLifecycle()}
    val power=remember(c){c.getSystemService(PowerManager::class.java)}
    val keyguard=remember(c){c.getSystemService(KeyguardManager::class.java)}
    fun screenState()=when{
        power?.isInteractive!=true->PreviewPhoneState.SCREEN_OFF
        keyguard?.isKeyguardLocked==true->PreviewPhoneState.LOCKED
        lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==false->PreviewPhoneState.BACKGROUND
        else->PreviewPhoneState.ACTIVE
    }
    var allowed by remember(c,lifecycle){mutableStateOf(screenState())}
    DisposableEffect(c,lifecycle){
        val observer=LifecycleEventObserver{_,_->allowed=screenState()}
        val receiver=object:BroadcastReceiver(){
            override fun onReceive(context:Context?,intent:Intent?){
                allowed=if(intent?.action==Intent.ACTION_SCREEN_OFF)PreviewPhoneState.SCREEN_OFF else screenState()
            }
        }
        lifecycle?.addObserver(observer)
        val filter=IntentFilter().apply{
            addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(c,receiver,filter,ContextCompat.RECEIVER_NOT_EXPORTED)
        allowed=screenState()
        onDispose{
            lifecycle?.removeObserver(observer)
            runCatching{c.unregisterReceiver(receiver)}
        }
    }
    return allowed
}

private fun actuallyVisible(c:LayoutCoordinates):Boolean{
    if(!c.isAttached||c.size.width==0||c.size.height==0)return false
    // boundsInWindow clips through scroll containers and the window. Require
    // at least a small visible portion rather than a 1px edge during scrolling.
    val clipped=c.boundsInWindow()
    return clipped.width>1f&&clipped.height>=minOf(12f,c.size.height*.25f)
}

private fun usesFx(scene:SurfaceAnimationScene,o:SurfaceAnimationOptions)=
    if(scene in chargePreviews)o.chargeTheme==ChargeAnimationTheme.RING else o.standbyTheme==StandbyAnimationTheme.FX

/** Bounded preview-only pacing. An over-budget frame must recur before a
 * downshift; the final tier uses the chosen static artwork, never another theme. */
internal class AnimationPreviewPacing{
    var tier=0;private set
    private var consecutive=0
    val static get()=tier>=3
    fun interval(base:Long)=(base*(1L shl tier.coerceAtMost(2))).coerceAtMost(1000L)
    fun observe(cost:Long,budget:Long):Int{
        if(static)return tier
        if(cost<=budget){consecutive=0;return tier}
        if(++consecutive>=3){consecutive=0;tier=(tier+1).coerceAtMost(3)}
        return tier
    }
    fun fallback():Int{consecutive=0;tier=3;return tier}
}

/** Read only on explicit copy, updated only when the preview gate changes. */
private class SurfacePreviewReasons{
    private var current="尚未绘制"
    private var previous="—"
    private var at=0L
    private var lastRecovery=0L
    private var recovered=0
    private var changes=0
    @Synchronized fun update(reason:String){
        if(current==reason)return
        previous=current;current=reason;at=SystemClock.elapsedRealtime();changes++
        if(reason.startsWith("动态预览")&&!previous.startsWith("动态预览")){recovered++;lastRecovery=at}
    }
    @Synchronized fun report()="当前=$current · 上一状态=$previous · 切换=$changes · 原因时间=$at · 恢复动态次数=$recovered · 最近恢复=$lastRecovery"
}

/** Render into one reusable, preallocated raster. Only the selected visible
 * preview references this Canvas. It consumes no actual MonitorService samples. */
@Composable private fun AnimationPreviewCanvas(
    raster:SurfaceAnimationPreviewRaster,buffer:Bitmap,scene:SurfaceAnimationScene,day:Boolean,o:SurfaceAnimationOptions,
    options:SurfaceOptions,wallpaper:Bitmap?,phase:()->Long,wall:Long,modifier:Modifier=Modifier,ringVehicle:Bitmap?=null,
    animate:Boolean=false,budgetMillis:Long?=null,onFrameCost:(Long)->Unit={},onDrawError:()->Unit={}
){
    val viewport=raster.viewport
    val crop=viewport.crop
    val renderer=remember{SurfaceDashboardRenderer()}
    // The bitmap is published to Compose's hardware display list: keep it
    // immutable in size, and drop references rather than prematurely recycle.
    val bitmapCanvas=remember(buffer){android.graphics.Canvas(buffer)}
    val paint=remember{Paint(Paint.FILTER_BITMAP_FLAG)}
    val source=remember(crop){Rect(crop.left,crop.top,crop.right,crop.bottom)}
    val snapshot=remember(scene,day,wall){SurfaceAnimationPreviewSample.snapshot(scene,day,wall)}
    Canvas(modifier){
        val t=SystemClock.elapsedRealtimeNanos()
        val tick=phase()
        val frame=SurfaceAnimationPreviewSample.frame(scene,o,tick,wall).copy(ringVehicle=ringVehicle)
        try{
            renderer.draw(bitmapCanvas,viewport.body,viewport.wide,SurfaceFrame(snapshot,snapshot.speed,snapshot.power),
                day,options,wallpaper.takeIf{o.wallpaper},pagesEnabled=viewport.wide,nativeTabs=viewport.nativeTabs,
                topBand=viewport.statusBand,dpi=viewport.dpi,criticalBounds=viewport.safe,now=tick,
                view=options.theme,animation=frame)
            drawContext.canvas.nativeCanvas.drawBitmap(buffer,source,RectF(0f,0f,size.width,size.height),paint)
            val cost=(SystemClock.elapsedRealtimeNanos()-t)/1_000_000L
            SurfaceAnimationPreviewDiagnostics.frame(cost,budgetMillis=budgetMillis,moving=animate)
            if(animate)onFrameCost(cost)
        }catch(_:Exception){SurfaceAnimationPreviewDiagnostics.failed();onDrawError()}
        catch(_:OutOfMemoryError){SurfaceAnimationPreviewDiagnostics.failed();onDrawError()}
    }
}

/** Small, immutable renderer snapshots. Each theme is a single selectable card,
 * and no thumbnail owns a frame timer or a host-sized mutable Canvas. */
@Composable private fun AnimationThemeCard(
    title:String,tag:String,selected:Boolean,choose:()->Unit,geometry:SurfaceGeometry,scene:SurfaceAnimationScene,
    day:Boolean,o:SurfaceAnimationOptions,options:SurfaceOptions,wallpaper:Bitmap?,wallpaperRevision:Long,
    wallpaperReady:Boolean,wall:Long,screenActive:Boolean,cache:SurfaceAnimationThumbnailCache,
    pageToken:Long,generation:Long,modifier:Modifier=Modifier
){
    val context=LocalContext.current
    val crop=checkNotNull(geometry.viewport()).crop
    val ratio=crop.width.toFloat()/crop.height
    var visible by remember{mutableStateOf(false)}
    // Selection and cadence do not change the thumbnail artwork. Retain
    // canonical theme-specific options even when another card is selected.
    val static=o.copy(rate=SurfaceAnimationRate.STATIC,random=false,
        boot=true,standby=true,charge=true,
        standbyTheme=if(scene in chargePreviews)StandbyAnimationTheme.HALO else o.standbyTheme,
        chargeTheme=if(scene in chargePreviews)o.chargeTheme else ChargeAnimationTheme.LIQUID)
    var bitmap by remember(tag,geometry,scene,day,static,options,wallpaperRevision,wallpaperReady){mutableStateOf<Bitmap?>(null)}
    var failed by remember(tag,geometry,scene,day,static,options,wallpaperRevision,wallpaperReady){mutableStateOf(false)}
    // Each tab has only four or five bounded immutable thumbnails. Prepare
    // them serially via the existing cache when the tab is active, even if a
    // particular image box is clipped. Scroll/geometry callbacks must not
    // cancel a still-render job and leave its visible card without an image.
    // Only the large selected *moving* preview remains viewport-gated.
    LaunchedEffect(screenActive,tag,geometry,scene,day,static,options,wallpaperRevision,wallpaperReady){
        if(screenActive&&wallpaperReady&&bitmap==null&&!failed){
            val result=cache.render(context,geometry,scene,day,static,options,wallpaper,wallpaperRevision,wall)
            bitmap=result;failed=result==null
        }
    }
    LaunchedEffect(pageToken,generation,bitmap,visible,screenActive){
        if(pageToken>0&&generation>0&&bitmap!=null&&screenActive&&visible)
            SurfaceAnimationPreviewDiagnostics.thumbnailReady(pageToken,tag,generation)
    }
    val accent=MaterialTheme.colorScheme.primary
    OutlinedCard(modifier.testTag(tag).selectable(selected=selected,role=Role.RadioButton,onClick=choose),
        colors=CardDefaults.outlinedCardColors(containerColor=if(selected)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
        border=BorderStroke(1.dp,if(selected)accent else MaterialTheme.colorScheme.outlineVariant)){
        Column(Modifier.padding(4.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Box(Modifier.fillMaxWidth().aspectRatio(ratio).onGloballyPositioned{visible=actuallyVisible(it)},contentAlignment=Alignment.Center){
                val image=bitmap
                if(image!=null)Image(image.asImageBitmap(),contentDescription=null,modifier=Modifier.fillMaxSize().testTag(tag+"-image"),contentScale=ContentScale.Fit)
                else Text(if(failed)"预览不可用" else "预览准备中",fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(title,fontSize=12.sp,color=if(selected)accent else MaterialTheme.colorScheme.onSurface,
                fontWeight=if(selected)FontWeight.SemiBold else FontWeight.Normal,modifier=Modifier.padding(vertical=3.dp))
        }
    }
}

@Composable private fun SelectedAnimationPreview(
    geometry:SurfaceGeometry,scene:SurfaceAnimationScene,day:Boolean,o:SurfaceAnimationOptions,options:SurfaceOptions,
    wallpaper:Bitmap?,wallpaperReady:Boolean,wall:Long,screenActive:Boolean,projected:Boolean,replay:Int,
    assets:SurfaceAnimationPreviewAssets,pauseReason:String?,reasons:SurfacePreviewReasons
){
    val context=LocalContext.current
    val raster=remember(geometry){SurfaceAnimationPreviewRaster.from(geometry)}
    val fx=usesFx(scene,o)
    val charge=scene in chargePreviews
    val viewport=raster.viewport
    val crop=viewport.crop
    val ratio=crop.width.toFloat()/crop.height
    var visible by remember{mutableStateOf(false)}
    // One frame buffer for the selected geometry, prepared outside composition
    // and kept across scrolling. No second host surface on Android Auto.
    var buffer by remember(raster){mutableStateOf<Bitmap?>(null)}
    var bufferFailed by remember(raster){mutableStateOf(false)}
    var sprite by remember(raster,fx,charge){mutableStateOf<Bitmap?>(null)}
    var spriteFailed by remember(raster,fx,charge){mutableStateOf(false)}
    LaunchedEffect(screenActive,visible,raster){
        if(screenActive&&visible&&buffer==null&&!bufferFailed){
            val next=SurfaceAnimationPreviewDiagnostics.operation{withContext(Dispatchers.Default){runCatching{
                Bitmap.createBitmap(raster.width,raster.height,Bitmap.Config.ARGB_8888)
            }.getOrNull()}}
            buffer=next;bufferFailed=next==null
        }
    }
    LaunchedEffect(screenActive,visible,raster,fx,charge){
        if(screenActive&&visible&&fx&&sprite==null&&!spriteFailed){
            val next=assets.sprite(context,viewport,scene)
            sprite=next;spriteFailed=next==null
        }
    }
    val pacing=remember(geometry,scene,o.rate,o.chargeTheme,o.standbyTheme,day,replay){AnimationPreviewPacing()}
    var tier by remember(pacing){mutableIntStateOf(0)}
    var drawFailed by remember(pacing){mutableStateOf(false)}
    val ready=buffer!=null&&wallpaperReady&&(!fx||sprite!=null)&&!drawFailed
    val movingScene=scene==SurfaceAnimationScene.BOOT||scene==SurfaceAnimationScene.STANDBY||scene==SurfaceAnimationScene.CHARGING
    val phaseState=remember(scene,o.rate,o.standbyTheme,o.chargeTheme,replay,geometry){mutableLongStateOf(0L)}
    var phase by phaseState
    val bootFinished by remember(scene,phaseState){derivedStateOf{scene==SurfaceAnimationScene.BOOT&&phaseState.longValue>=1800L}}
    val animate=screenActive&&visible&&ready&&!projected&&movingScene&&o.rate!=SurfaceAnimationRate.STATIC&&tier<3&&!bootFinished
    val baseStep=if(fx&&o.rate==SurfaceAnimationRate.STANDARD)(if(viewport.wide)50L else 67L)else o.rate.interval
    val step=pacing.interval(baseStep)
    DisposableEffect(animate,step){
        SurfaceAnimationPreviewDiagnostics.motion(animate,step)
        onDispose{SurfaceAnimationPreviewDiagnostics.motion(false)}
    }
    LaunchedEffect(animate,scene,o.rate,replay,geometry,step){
        if(animate)SurfaceAnimationPreviewDiagnostics.operation{
            while(scene!=SurfaceAnimationScene.BOOT||phase<1800L){
                delay(step)
                phase=if(scene==SurfaceAnimationScene.BOOT)(phase+step).coerceAtMost(1800L)else (phase+step)%4000L
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        val maxPreviewHeight=if(viewport.wide)245.dp else 290.dp
        Box(Modifier.width(minOf(maxWidth,maxPreviewHeight*ratio)).aspectRatio(ratio)
            .testTag("aa-animation-preview").semantics{stateDescription=animationSceneLabel(scene)}
            .onGloballyPositioned{visible=actuallyVisible(it)},contentAlignment=Alignment.Center){
            val frameBuffer=buffer
            if(screenActive&&visible&&ready&&frameBuffer!=null){
                val shown=if(animate)o else o.copy(rate=SurfaceAnimationRate.STATIC)
                AnimationPreviewCanvas(raster,frameBuffer,scene,day,shown,options,wallpaper,{if(animate)phase else 900L},wall,
                    Modifier.fillMaxSize().testTag("aa-preview-rendered"),sprite,animate,step,
                    onFrameCost={cost->val next=pacing.observe(cost,step);if(next!=tier)tier=next},
                    onDrawError={if(animate)tier=pacing.fallback() else drawFailed=true})
            }else if(screenActive&&visible){
                Text(if(drawFailed)"预览绘制异常 · 切换主题重试" else if(spriteFailed)"FX 素材不可用" else if(bufferFailed)"预览资源不足" else "预览准备中",
                    fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    val motion=when{
        !screenActive->"手机预览已暂停"
        !visible->"预览移出可见区域 · 已暂停"
        drawFailed->"预览绘制异常 · 已暂停"
        spriteFailed||bufferFailed->"预览资源不可用"
        !ready->"预览准备中"
        projected->"车机连接中 · 静态预览"
        tier>=3->"静态预览 · 绘制保护"
        bootFinished->"静态预览 · 开机完成"
        !animate->"静态预览"
        tier>0->"动态预览 · 降帧"
        else->"动态预览"
    }
    val reason=when{
        !screenActive->pauseReason?:"手机不可见"
        !visible->"预览移出可见区域"
        drawFailed->"静态绘制失败"
        spriteFailed->"FX 素材不可用"
        bufferFailed->"预览缓冲区不足"
        !ready->"资源准备中"
        projected->"Android Auto 已连接，仅静态预览"
        tier>=3->"连续绘制超时/异常，降为当前主题静态"
        bootFinished->"开机动画播放结束"
        !movingScene->"暂停/待确认/充满场景静态"
        o.rate==SurfaceAnimationRate.STATIC->"用户选择静态模式"
        tier>0->"动态预览 · 降帧 ${step}ms"
        else->"动态预览 · ${step}ms"
    }
    LaunchedEffect(reason){reasons.update(reason)}
    DisposableEffect(reasons){onDispose{reasons.update("离开动画页面")}}
    Text(motion,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("aa-preview-motion"))
}

private fun animationSceneLabel(scene:SurfaceAnimationScene)=when(scene){
    SurfaceAnimationScene.BOOT->"开机"
    SurfaceAnimationScene.STANDBY->"待骑行"
    SurfaceAnimationScene.CHARGING->"充电"
    SurfaceAnimationScene.PAUSED->"暂停"
    SurfaceAnimationScene.AWAITING->"待确认"
    SurfaceAnimationScene.COMPLETE->"充满"
}
private val standbyPreviews=listOf(SurfaceAnimationScene.BOOT,SurfaceAnimationScene.STANDBY)
private val chargePreviews=listOf(SurfaceAnimationScene.CHARGING,SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.AWAITING,SurfaceAnimationScene.COMPLETE)

@Composable internal fun SurfaceAnimationSettings(){
    val context=LocalContext.current
    val prefs=remember(context){context.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    var o by remember(context){mutableStateOf(SurfaceAnimationOptions.read(context))}
    var options by remember(context){mutableStateOf(SurfaceOptions.read(context))}
    var wide by rememberSaveable{mutableStateOf(true)}
    var previewSize by rememberSaveable{mutableIntStateOf(0)}
    var scene by rememberSaveable{mutableStateOf(SurfaceAnimationScene.STANDBY)}
    var replay by remember{mutableIntStateOf(0)}
    var revision by remember{mutableIntStateOf(0)}
    val systemDay=!isSystemInDarkTheme()
    var day by rememberSaveable{mutableStateOf(when(prefs.getString("aa_surface_theme","auto")){
        "day"->true;"night"->false;else->systemDay
    })}
    // Authoritative connection includes projection even if Dash's car Screen
    // is not visible (e.g. another AA tab). It is not tied to BMS collection.
    val projected by remember{AutoWake.diagnostics.map{it.carConnected}.distinctUntilChanged()}.collectAsState(initial=AutoWake.diagnostics.value.carConnected)
    val phoneVisible by MonitorService.phoneVisible.collectAsState()
    val phoneState=rememberPreviewScreenState()
    val screenActive=phoneVisible&&phoneState==PreviewPhoneState.ACTIVE
    val pauseReason=if(phoneState!=PreviewPhoneState.ACTIVE)phoneState.label else if(!phoneVisible)"应用进入后台" else null
    val reports by SurfaceProbeDiagnostics.saved.collectAsState()
    LaunchedEffect(Unit){SurfaceProbeDiagnostics.load(context)}
    DisposableEffect(prefs){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,key->
            if(key?.startsWith("aa_")==true){
                o=SurfaceAnimationOptions.read(context)
                options=SurfaceOptions.read(context)
                revision++
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val calibrated=remember(revision){prefs.getBoolean("aa_expand_top_calibrated",true)}
    val nativeTabs=remember(revision){prefs.getBoolean("aa_native_tabs",true)}
    val recorded=remember(reports,wide,calibrated){SurfaceGeometry.recorded(if(wide)reports.wide else reports.compact,wide,calibrated)}
    val geometry=remember(wide,previewSize,recorded,calibrated,nativeTabs){SurfaceSettingsGeometry.resolve(wide,previewSize,recorded,calibrated,nativeTabs)}
    val wallpaperRevision=remember(day,revision){SurfaceWallpaper.revision(context,day)}
    val reasons=remember{SurfacePreviewReasons()}
    val assets=remember{SurfaceAnimationPreviewAssets()}
    val thumbnailCache=remember(assets){SurfaceAnimationThumbnailCache(assets=assets)}
    var wallpaper by remember(day,o.wallpaper,wallpaperRevision){mutableStateOf<Bitmap?>(null)}
    var wallpaperReady by remember(day,o.wallpaper,wallpaperRevision){mutableStateOf(!o.wallpaper)}
    LaunchedEffect(screenActive,day,o.wallpaper,wallpaperRevision){
        if(screenActive&&o.wallpaper&&!wallpaperReady){
            wallpaper=assets.wallpaper(context,day,wallpaperRevision)
            wallpaperReady=true
        }
    }
    val wall=remember{System.currentTimeMillis()}
    val chargeTab=scene in chargePreviews
    val expectedThumbnails=if(chargeTab)ChargeAnimationTheme.entries.size else StandbyAnimationTheme.entries.size
    var pageToken by remember{mutableLongStateOf(0L)}
    DisposableEffect(Unit){
        val token=SurfaceAnimationPreviewDiagnostics.pageOpen(expectedThumbnails)
        pageToken=token
        onDispose{SurfaceAnimationPreviewDiagnostics.pageClose(token)}
    }
    val generationKey=remember(day,geometry,chargeTab,options,o.wallpaper,wallpaperRevision){
        listOf(day,geometry,chargeTab,options,o.wallpaper,wallpaperRevision)
    }
    var generation by remember(pageToken,generationKey){mutableLongStateOf(0L)}
    LaunchedEffect(pageToken,generationKey){
        if(pageToken>0)generation=SurfaceAnimationPreviewDiagnostics.thumbnailGeneration(pageToken,expectedThumbnails)
    }
    fun change(transform:(SurfaceAnimationOptions)->SurfaceAnimationOptions){
        // Re-read current vehicle's restored preferences before writing one edit.
        val next=transform(SurfaceAnimationOptions.read(context))
        next.save(context);o=next
    }
    @Composable fun toggle(text:String,value:Boolean,tag:String,transform:(SurfaceAnimationOptions,Boolean)->SurfaceAnimationOptions){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(text,Modifier.weight(1f),fontSize=13.sp)
            Switch(value,{v->change{transform(it,v)}},modifier=Modifier.testTag(tag))
        }
    }
    Text("车机动画主题",fontWeight=FontWeight.Medium,modifier=Modifier.testTag("aa-animation-settings"))
    if(AaMode.state(context)!="native")Text("当前不是原生仪表模式。动画设置保留，切换原生仪表后生效。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
        FilterChip(!chargeTab,{scene=SurfaceAnimationScene.STANDBY},label={Text("开机与待骑行")},modifier=Modifier.weight(1f).testTag("aa-group-standby"))
        FilterChip(chargeTab,{scene=SurfaceAnimationScene.CHARGING},label={Text("充电动画")},modifier=Modifier.weight(1f).testTag("aa-group-charge"))
    }
    if(chargeTab)toggle("充电动画",o.charge,"aa-enable-charge"){p,v->p.copy(charge=v)}
    else{
        toggle("开机启动动画",o.boot,"aa-enable-boot"){p,v->p.copy(boot=v)}
        toggle("待骑行动画",o.standby,"aa-enable-standby"){p,v->p.copy(standby=v)}
    }
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
        FilterChip(wide,{wide=true},label={Text("全屏")},modifier=Modifier.weight(1f).testTag("aa-preview-wide"))
        FilterChip(!wide,{wide=false},label={Text("分屏")},modifier=Modifier.weight(1f).testTag("aa-preview-split"))
    }
    SurfacePreviewSize(previewSize,recorded){previewSize=it}
    val viewport=checkNotNull(geometry.viewport())
    val actualContent=viewport.content.intersect(viewport.safe)
    Text("总 Surface ${geometry.width}×${geometry.height} · 显示区 ${viewport.crop.width}×${viewport.crop.height} · 安全内容 ${actualContent.width}×${actualContent.height}",
        fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("aa-preview-geometry"))
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
        FilterChip(!day,{day=false},label={Text("深色预览")},modifier=Modifier.weight(1f).testTag("aa-preview-night"))
        FilterChip(day,{day=true},label={Text("浅色预览")},modifier=Modifier.weight(1f).testTag("aa-preview-day"))
    }
    Text("主题",fontWeight=FontWeight.SemiBold,fontSize=13.sp)
    // Canonical stills are tied to theme and layout, not preview phase.
    // Each card owns one click target and a small lazily prepared image.
    if(chargeTab){
        ChargeAnimationTheme.entries.chunked(2).forEach{items->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items.forEach{theme->
                    AnimationThemeCard(theme.label,"aa-charge-"+theme.name,o.chargeTheme==theme,
                        {change{it.copy(chargeTheme=theme)}},geometry,SurfaceAnimationScene.CHARGING,day,
                        o.copy(chargeTheme=theme),options,wallpaper,wallpaperRevision,wallpaperReady,wall,screenActive,
                        thumbnailCache,pageToken,generation,Modifier.weight(1f))
                }
                repeat(2-items.size){Spacer(Modifier.weight(1f))}
            }
        }
    }else{
        StandbyAnimationTheme.entries.chunked(2).forEach{items->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items.forEach{theme->
                    AnimationThemeCard(theme.label,"aa-standby-"+theme.name,o.standbyTheme==theme,
                        {change{it.copy(standbyTheme=theme)}},geometry,SurfaceAnimationScene.STANDBY,day,
                        o.copy(standbyTheme=theme),options,wallpaper,wallpaperRevision,wallpaperReady,wall,screenActive,
                        thumbnailCache,pageToken,generation,Modifier.weight(1f))
                }
                repeat(2-items.size){Spacer(Modifier.weight(1f))}
            }
        }
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text("实时预览 · 演示数据",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=13.sp)
        if(scene==SurfaceAnimationScene.BOOT)TextButton({replay++},enabled=screenActive&&!projected,modifier=Modifier.testTag("aa-boot-replay")){Text("重播")}
    }
    if(projected)Text("车机连接中 · 手机静态预览",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("aa-preview-paused"))
    // Avoid nested horizontal/vertical scrolling here: a chip could be
    // visible to the inner scroll container but clipped by the settings page.
    // Four compact chips fit normal widths; reflow to two per row on narrow
    // phones or large fonts so all scenes remain directly tappable.
    val sceneFontScale=LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("aa-preview-scenes")){
        val columns=if(chargeTab&&maxWidth>=320.dp&&sceneFontScale<=1.2f)4 else 2
        Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
            (if(chargeTab)chargePreviews else standbyPreviews).chunked(columns).forEach{row->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    row.forEach{item->
                        FilterChip(scene==item,{scene=item;if(item==SurfaceAnimationScene.BOOT)replay++},
                            label={Text(animationSceneLabel(item),fontSize=12.sp)},
                            modifier=Modifier.weight(1f).testTag("aa-scene-"+item.name))
                    }
                    repeat(columns-row.size){Spacer(Modifier.weight(1f))}
                }
            }
        }
    }
    SelectedAnimationPreview(geometry,scene,day,o,options,wallpaper,wallpaperReady,wall,
        screenActive,projected,replay,assets,pauseReason,reasons)
    Text("预览与行驶数据隔离；配色和壁纸沿用仪表配置。随机主题开启时，车机启动随机选择，预览仍显示选定主题。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Text("动画效果等级",fontSize=13.sp,fontWeight=FontWeight.SemiBold)
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
        SurfaceAnimationRate.entries.forEach{rate->
            FilterChip(o.rate==rate,{change{it.copy(rate=rate)}},label={Text(rate.label,fontSize=12.sp)},modifier=Modifier.weight(1f).testTag("aa-rate-"+rate.name))
        }
    }
    toggle("沿用车机壁纸",o.wallpaper,"aa-animation-wallpaper"){p,v->p.copy(wallpaper=v)}
    toggle("每次车机启动随机主题",o.random,"aa-animation-random"){p,v->p.copy(random=v)}
    OutlinedButton(onClick={
        copyDeviceReport(context,"MotoDash 手机动画预览 V${BuildConfig.VERSION_NAME}",
            "MotoDash 手机动画预览 V${BuildConfig.VERSION_NAME}\n"+
                "场景=${animationSceneLabel(scene)} · 布局=${if(wide)"全屏" else "分屏"} · 主题=${if(chargeTab)o.chargeTheme.label else o.standbyTheme.label} · 车机连接=$projected\n"+
                reasons.report()+"\n"+SurfaceAnimationPreviewDiagnostics.report())
    },modifier=Modifier.fillMaxWidth().testTag("aa-preview-copy-diagnostics")){Text("复制预览诊断",fontSize=12.sp)}
}
