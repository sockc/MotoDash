package com.sockc.motodash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.nativeCanvas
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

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

/** Render into one reusable host-sized buffer. Draw the approved safe crop as
 * with SurfaceThemePreview; no allocation of a full bitmap on each frame. */
@Composable private fun AnimationPreviewCanvas(
    geometry:SurfaceGeometry,scene:SurfaceAnimationScene,day:Boolean,o:SurfaceAnimationOptions,
    options:SurfaceOptions,wallpaper:Bitmap?,phase:()->Long,wall:Long,modifier:Modifier=Modifier,ringVehicle:Bitmap?=null
){
    val viewport=checkNotNull(geometry.viewport())
    val crop=viewport.crop
    val renderer=remember{SurfaceDashboardRenderer()}
    val buffer=remember(geometry.width,geometry.height){Bitmap.createBitmap(geometry.width,geometry.height,Bitmap.Config.ARGB_8888)}
    // Do not recycle a bitmap still potentially referenced by a hardware display list.
    // Leaving the tab releases this composition's renderer, Canvas and buffer references.
    val bitmapCanvas=remember(buffer){android.graphics.Canvas(buffer)}
    val paint=remember{Paint(Paint.FILTER_BITMAP_FLAG)}
    val source=remember(crop){Rect(crop.left,crop.top,crop.right,crop.bottom)}
    val snapshot=remember(scene,day,wall){SurfaceAnimationPreviewSample.snapshot(scene,day,wall)}
    Canvas(modifier.aspectRatio(crop.width.toFloat()/crop.height.coerceAtLeast(1))){
        val frame=SurfaceAnimationPreviewSample.frame(scene,o,phase(),wall).copy(ringVehicle=ringVehicle)
        renderer.draw(bitmapCanvas,viewport.body,viewport.wide,SurfaceFrame(snapshot,snapshot.speed,snapshot.power),
            day,options,wallpaper.takeIf{o.wallpaper},pagesEnabled=viewport.wide,nativeTabs=viewport.nativeTabs,
            topBand=viewport.statusBand,dpi=viewport.dpi,criticalBounds=viewport.safe,now=phase(),
            view=options.theme,animation=frame)
        drawContext.canvas.nativeCanvas.drawBitmap(buffer,source,RectF(0f,0f,size.width,size.height),paint)
    }
}

@Composable private fun AnimationThemeThumbnail(geometry:SurfaceGeometry,scene:SurfaceAnimationScene,day:Boolean,
    o:SurfaceAnimationOptions,options:SurfaceOptions,wallpaper:Bitmap?,wall:Long,ringVehicle:Bitmap?=null){
    BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        val crop=checkNotNull(geometry.viewport()).crop
        val ratio=crop.width.toFloat()/crop.height
        AnimationPreviewCanvas(geometry,scene,day,o,options,wallpaper,{900L},wall,
            Modifier.width(minOf(maxWidth,65.dp*ratio)),ringVehicle=ringVehicle)
    }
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
    var phase by remember{mutableLongStateOf(0L)}
    var replay by remember{mutableIntStateOf(0)}
    var revision by remember{mutableIntStateOf(0)}
    val systemDay=!isSystemInDarkTheme()
    var day by rememberSaveable{mutableStateOf(when(prefs.getString("aa_surface_theme","auto")){
        "day"->true;"night"->false;else->systemDay
    })}
    val aaVisible by AutoWake.carVisible.collectAsState()
    val aaConnected by remember{MonitorService.data.map{it.aaConnected}.distinctUntilChanged()}.collectAsState(initial=MonitorService.data.value.aaConnected)
    val phoneVisible by MonitorService.phoneVisible.collectAsState()
    val projected=aaVisible||aaConnected
    val previewAllowed=phoneVisible&&!projected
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
    val sampleGeometry=remember(wide,calibrated,nativeTabs){SurfaceSettingsGeometry.resolve(wide,1,null,calibrated,nativeTabs)}
    val wallpaperRevision=remember(day,revision){SurfaceWallpaper.revision(context,day)}
    val wallpaper=remember(day,o.wallpaper,wallpaperRevision){if(o.wallpaper)SurfaceWallpaper.load(context,day)else null}
    DisposableEffect(wallpaper){onDispose{wallpaper?.recycle()}}
    val wall=remember{System.currentTimeMillis()}
    val chargeTab=scene in chargePreviews
    // Separate phone-only cache. No decoding or resize on Canvas, and no
    // optional image preparation or moving preview while the car is projecting.
    val previewFxCache=remember{SurfaceFxSpriteCache()}
    var mainRing by remember{mutableStateOf<Bitmap?>(null)}
    var sampleRing by remember{mutableStateOf<Bitmap?>(null)}
    LaunchedEffect(previewAllowed,chargeTab,geometry,sampleGeometry){
        if(previewAllowed){
            mainRing=null;sampleRing=null
            val pair=withContext(Dispatchers.IO){runCatching{
                fun vehicle(g:SurfaceGeometry)=g.viewport()?.let{
                    if(chargeTab)SurfaceFxRingLayout.fromViewport(it)?.vehicle else SurfaceFxStandbyLayout.fromViewport(it)?.vehicle
                }
                val a=vehicle(geometry)?.let{previewFxCache.prepare(context,it)}
                val b=vehicle(sampleGeometry)?.let{previewFxCache.prepare(context,it)}
                a to b
            }.getOrElse{null to null}}
            mainRing=pair.first;sampleRing=pair.second
        }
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
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
        FilterChip(!day,{day=false},label={Text("深色预览")},modifier=Modifier.weight(1f).testTag("aa-preview-night"))
        FilterChip(day,{day=true},label={Text("浅色预览")},modifier=Modifier.weight(1f).testTag("aa-preview-day"))
    }
    Text("主题",fontWeight=FontWeight.SemiBold,fontSize=13.sp)
    // Static renderer-based thumbnails do not create extra animation timers.
    if(chargeTab){
        ChargeAnimationTheme.entries.chunked(2).forEach{items->
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items.forEach{theme->
                    Column(Modifier.weight(1f).clickable{change{it.copy(chargeTheme=theme)}}){
                        AnimationThemeThumbnail(sampleGeometry,scene,day,o.copy(chargeTheme=theme),options,wallpaper,wall,if(theme==ChargeAnimationTheme.RING)sampleRing else null)
                        FilterChip(o.chargeTheme==theme,{change{it.copy(chargeTheme=theme)}},label={Text(theme.label,fontSize=12.sp)},modifier=Modifier.fillMaxWidth().testTag("aa-charge-"+theme.name))
                    }
                }
            }
        }
    }else{
        StandbyAnimationTheme.entries.chunked(2).forEach{items->
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items.forEach{theme->
                    Column(Modifier.weight(1f).clickable{change{it.copy(standbyTheme=theme)}}){
                        AnimationThemeThumbnail(sampleGeometry,scene,day,o.copy(standbyTheme=theme),options,wallpaper,wall,if(theme==StandbyAnimationTheme.FX)sampleRing else null)
                        FilterChip(o.standbyTheme==theme,{change{it.copy(standbyTheme=theme)}},label={Text(theme.label,fontSize=12.sp)},modifier=Modifier.fillMaxWidth().testTag("aa-standby-"+theme.name))
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text("实时预览 · 演示数据",Modifier.weight(1f),fontWeight=FontWeight.SemiBold,fontSize=13.sp)
        if(scene==SurfaceAnimationScene.BOOT)TextButton({replay++},enabled=previewAllowed,modifier=Modifier.testTag("aa-boot-replay")){Text("重播")}
    }
    if(projected)Text("车机连接中 · 手机预览已暂停动画",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("aa-preview-paused"))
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
    // Only the main preview animates. Stop on static/paused/awaiting/complete
    // and on leaving this screen. Boot is bounded and can be replayed.
    LaunchedEffect(scene,o.rate,wide,replay,o.standbyTheme,o.chargeTheme,previewAllowed){
        phase=if(!previewAllowed||o.rate==SurfaceAnimationRate.STATIC)900L else 0L
        if(previewAllowed&&o.rate!=SurfaceAnimationRate.STATIC&&scene in listOf(SurfaceAnimationScene.BOOT,SurfaceAnimationScene.STANDBY,SurfaceAnimationScene.CHARGING)){
            val step=if(((scene==SurfaceAnimationScene.CHARGING&&o.chargeTheme==ChargeAnimationTheme.RING)||(!chargeTab&&o.standbyTheme==StandbyAnimationTheme.FX))&&o.rate==SurfaceAnimationRate.STANDARD)
                (if(wide)50L else 67L) else o.rate.interval
            while(scene!=SurfaceAnimationScene.BOOT||phase<1800L){
                delay(step)
                phase=if(scene==SurfaceAnimationScene.BOOT)(phase+step).coerceAtMost(1800L)else (phase+step)%4000L
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        val crop=checkNotNull(geometry.viewport()).crop
        val ratio=crop.width.toFloat()/crop.height
        val maxPreviewHeight=if(wide)245.dp else 290.dp
        AnimationPreviewCanvas(geometry,scene,day,o,options,wallpaper,{phase},wall,
            Modifier.width(minOf(maxWidth,maxPreviewHeight*ratio)).testTag("aa-animation-preview")
                .semantics{stateDescription=animationSceneLabel(scene)},ringVehicle=if((chargeTab&&o.chargeTheme==ChargeAnimationTheme.RING)||(!chargeTab&&o.standbyTheme==StandbyAnimationTheme.FX))mainRing else null)
    }
    Text("预览与行驶数据隔离；配色和壁纸沿用仪表配置。随机主题开启时，车机启动随机选择，预览仍显示选定主题。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Text("动画效果等级",fontSize=13.sp,fontWeight=FontWeight.SemiBold)
    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
        SurfaceAnimationRate.entries.forEach{rate->
            FilterChip(o.rate==rate,{change{it.copy(rate=rate)}},label={Text(rate.label,fontSize=12.sp)},modifier=Modifier.weight(1f).testTag("aa-rate-"+rate.name))
        }
    }
    toggle("沿用车机壁纸",o.wallpaper,"aa-animation-wallpaper"){p,v->p.copy(wallpaper=v)}
    toggle("每次车机启动随机主题",o.random,"aa-animation-random"){p,v->p.copy(random=v)}
}
