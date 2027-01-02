package com.sockc.motodash

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as NativeCanvas
import android.graphics.Color as NativeColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.PowerManager
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.*

private const val FX_W=1290f
private const val FX_H=1219f
private const val MAX_DECODE_WIDTH=768

/** Last 512 actual dynamic draws for P95; totals since last diagnostic reset.
 * No per-frame logs, device identifiers, data queries or sample writes. */
internal data class FullscreenArtMetrics(
    val frameCount:Long,val averageDrawMs:Double,val p95DrawMs:Double,val maxDrawMs:Double,
    val activeTasks:Int,val cacheBytes:Int,val bitmapDecodes:Long,val droppedFrames:Long,
    val currentFpsCap:Int,val failedDraws:Long,
    val backgroundFrames:Long,val wheelFrames:Long,val aaThrottledFrames:Long,val aaPriorityReason:String
)
internal object FullscreenArtDiagnostics {
    private val recent=LongArray(512)
    private var count=0L;private var sum=0.0;private var max=0L
    private var active=0;private var decodes=0L;private var drops=0L;private var cap=0;private var failures=0L
    private var backgroundFrames=0L;private var wheelFrames=0L;private var aaThrottledFrames=0L;private var aaReason=FullscreenAaPriorityReason.NONE
    @Synchronized fun resetFrameMetrics(){count=0;sum=0.0;max=0;drops=0;failures=0;backgroundFrames=0L;wheelFrames=0L;aaThrottledFrames=0L;recent.fill(0)}
    @Synchronized fun snapshot():FullscreenArtMetrics {
        val n=minOf(count,recent.size.toLong()).toInt()
        val p95=if(n==0)0L else recent.copyOf(n).apply{sort()}[(ceil(n*.95).toInt()-1).coerceAtLeast(0)]
        return FullscreenArtMetrics(count,if(count==0L)0.0 else sum/count/1e6,p95/1e6,max/1e6,active,FxBitmapCache.bytes(),decodes,drops,cap,failures,backgroundFrames,wheelFrames,aaThrottledFrames,aaReason.name)
    }
    @Synchronized internal fun enter(fps:Int){active++;cap=fps}
    @Synchronized internal fun exit(){active=(active-1).coerceAtLeast(0);if(active==0){cap=0;aaReason=FullscreenAaPriorityReason.NONE}}
    @Synchronized internal fun decoded(){decodes++}
    @Synchronized internal fun failed(){failures++}
    @Synchronized internal fun frame(ns:Long,dropped:Boolean,fps:Int,road:Boolean,wheels:Boolean,reason:FullscreenAaPriorityReason,aaLimited:Boolean){
        recent[(count%recent.size).toInt()]=ns;count++;sum+=ns;max=maxOf(max,ns)
        if(dropped)drops++
        cap=fps
        if(road)backgroundFrames++
        if(wheels)wheelFrames++
        if(aaLimited)aaThrottledFrames++
        aaReason=reason
    }
    internal fun clearCache(){FxBitmapCache.clear()}
}
private data class WheelImage(val texture:Bitmap,val mask:Bitmap)
private class FxLayers(val original:Bitmap,val body:Bitmap,val occlusion:Bitmap,val frontTire:WheelImage,val frontHub:WheelImage,val rearTire:WheelImage,val rearHub:WheelImage){
    val bytes=listOf(original,body,occlusion,frontTire.texture,frontTire.mask,frontHub.texture,frontHub.mask,rearTire.texture,rearTire.mask,rearHub.texture,rearHub.mask).sumOf{it.allocationByteCount}
}
private object FxBitmapCache {
    private val cache=object:LruCache<Int,FxLayers>(32*1024*1024){override fun sizeOf(key:Int,value:FxLayers)=value.bytes}
    fun bytes()=cache.size()
    fun clear()=cache.evictAll()
    fun peek(width:Int):FxLayers?=cache.get(width)
    fun key(width:Int) = ((width.coerceIn(128,MAX_DECODE_WIDTH)+63)/64*64).coerceAtMost(MAX_DECODE_WIDTH)
    // The caller runs on IO. One loader at a time even when the preview changes rapidly.
    @Synchronized fun load(context:Context,width:Int,checkCancellation:()->Unit):FxLayers? {
        checkCancellation()
        cache.get(width)?.let{return it}
        val height=(width*FX_H/FX_W).roundToInt()
        fun bitmap(name:String):Bitmap {
            checkCancellation()
            val id=context.resources.getIdentifier(name,"drawable",context.packageName)
            require(id!=0){"FX layer unavailable"}
            val sample=if(width<=322)4 else if(width<=645)2 else 1
            val raw=BitmapFactory.decodeResource(context.resources,id,BitmapFactory.Options().apply{
                inScaled=false;inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888
            })?:error("FX layer decode")
            val scaled=Bitmap.createScaledBitmap(raw,width,height,true)
            if(raw!==scaled)raw.recycle()
            FullscreenArtDiagnostics.decoded()
            checkCancellation()
            return scaled
        }
        fun wheel(name:String)=WheelImage(bitmap("fx_motion_${name}_texture"),bitmap("fx_motion_${name}_mask"))
        return try {
            FxLayers(bitmap("home_fx_vehicle"),bitmap("fx_motion_body"),bitmap("fx_motion_occlusion"),
                wheel("front_tire"),wheel("front_hub"),wheel("rear_tire"),wheel("rear_hub")).also{cache.put(width,it)}
        } catch(cancel:CancellationException){throw cancel} catch(_:Exception){null} catch(_:OutOfMemoryError){cache.evictAll();null}
    }
}
private fun currentAaSample():FullscreenAaSample {
    val d=SurfaceProbeDiagnostics.state.value
    val t=d.trace
    val startup=maxOf(t.serviceAt?:0L,t.sessionAt?:0L,t.screenAt?:0L,t.registrationAt?:0L,t.surfaceAt?:0L,t.layoutAt?:0L).takeIf{it>0L}
    val hasCost=t.paintMs!=null&&t.postMs!=null
    // Failure/close must not hold a startup priority from a historical timestamp.
    val startupAllowed=d.stage.contains("已创建")||d.stage.contains("已建立")||d.stage.contains("Surface")||
        d.stage=="区域更新"||d.stage.contains("可见")||d.stage.contains("稳定")||d.stage.contains("布局")||d.stage.contains("等待")
    val canStart=startupAllowed&&!d.stage.contains("失败")&&!d.stage.contains("关闭")&&!d.stage.contains("离开")&&!d.stage.contains("销毁")
    return FullscreenAaSample(d.frames,startup.takeIf{canStart},t.normalFirstAt,
        d.stage=="绘制中"&&d.width>0&&d.height>0,
        if(hasCost)(t.sampleMs?:0)+(t.lockMs?:0)+t.paintMs!!+t.postMs!! else null,
        t.surfaceAt?:t.sessionAt?:t.serviceAt)
}
/** Screen-off cancels rather than merely polling an animation clock. */
@Composable internal fun rememberFullscreenInteractive():Boolean {
    val c=LocalContext.current
    val power=remember(c){c.getSystemService(PowerManager::class.java)}
    val keyguard=remember(c){c.getSystemService(KeyguardManager::class.java)}
    fun now()=power?.isInteractive==true&&keyguard?.isKeyguardLocked!=true
    var interactive by remember(c){mutableStateOf(now())}
    DisposableEffect(c){
        val receiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){interactive=now()}}
        ContextCompat.registerReceiver(c,receiver,IntentFilter().apply{
            addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_USER_PRESENT)
        },ContextCompat.RECEIVER_NOT_EXPORTED)
        interactive=now()
        onDispose{c.unregisterReceiver(receiver)}
    }
    return interactive
}

@Composable internal fun VehicleFullscreenArt(
    vehicle:AssetId?,appearance:HomeAppearanceState,artWidth:Dp,speedKmh:Double,mode:FullscreenArtMode,
    foreground:Boolean,options:FullscreenMotionOptions,regen:Boolean=false,modifier:Modifier=Modifier,light:Boolean=false,socPercent:Int?=null,temporaryStop:Boolean=false
){
    val context=LocalContext.current
    val pixelWidth=with(LocalDensity.current){artWidth.roundToPx()}
    val cacheKey=FxBitmapCache.key(pixelWidth)
    val speed=FullscreenKinematics.admissibleSpeed(speedKmh,mode)
    val currentSpeed by rememberUpdatedState(speed)
    val interactive=rememberFullscreenInteractive()
    var visible by remember{mutableStateOf(false)}
    // Key static/dynamic recovery by scope and configuration, not telemetry or per-frame state.
    var failed by remember(vehicle,appearance.revision,mode,options){mutableStateOf(false)}
    var reducedStatic by remember(vehicle,appearance.revision,mode,options){mutableStateOf(false)}
    val hasEffect=when(mode){
        FullscreenArtMode.RIDE->(options.wheels&&!appearance.custom)||(options.background&&options.intensity>0)
        FullscreenArtMode.CHARGING,FullscreenArtMode.STANDBY->options.intensity>0
        else->false
    }
    val animated=FullscreenKinematics.active(mode,speed,options.enabled&&hasEffect,options.quality.maxFps,visible,
        foreground,interactive&&ValueAnimator.areAnimatorsEnabled(),failed||reducedStatic)
    val aaPriority=remember(vehicle,mode,options.quality,animated){
        FullscreenAaPriority().apply{if(animated)observe(SystemClock.elapsedRealtime(),currentAaSample())}
    }
    var firstNormalPending by remember(aaPriority){mutableStateOf(aaPriority.reason==FullscreenAaPriorityReason.FIRST_NORMAL_PENDING)}
    val needLayers=animated&&options.wheels&&!appearance.custom&&mode==FullscreenArtMode.RIDE&&speed>0.0
    val layers=key(cacheKey,vehicle,appearance.revision,appearance.custom){
        val cached=remember { if(appearance.custom)null else FxBitmapCache.peek(cacheKey) }
        val loaded by produceState<FxLayers?>(cached,needLayers,firstNormalPending){
            // Existing wheel assets continue rendering. Only postpone expensive
            // uncached bitmap preparation while AA has an actual bounded
            // first-normal-frame startup observation.
            if(needLayers&&value==null&&!firstNormalPending)value=withContext(Dispatchers.IO){
                val worker=coroutineContext
                FxBitmapCache.load(context.applicationContext,cacheKey){worker.ensureActive()}
            }
        }
        loaded
    }
    val rotating=needLayers&&layers!=null
    val clock=remember(vehicle,appearance.revision){FullscreenMotionClock()}
    val seq=remember{mutableLongStateOf(0L)}
    val budget=remember(vehicle,mode,options.quality,animated){FullscreenFrameBudget(options.quality.maxFps)}
    var lastGapNs by remember{mutableLongStateOf(0L)}
    val painter=remember{FullscreenArtPainter()}
    LaunchedEffect(animated,mode,clock,budget){
        if(!animated){clock.clearSpeed();return@LaunchedEffect}
        FullscreenArtDiagnostics.enter(budget.fps)
        try {
            var previous=0L
            var aaCheckedAt=Long.MIN_VALUE
            while(isActive&&budget.fps>0){
                withFrameNanos{ now->
                    val elapsed=SystemClock.elapsedRealtime()
                    if(aaCheckedAt==Long.MIN_VALUE||elapsed-aaCheckedAt>=200L){
                        aaCheckedAt=elapsed;aaPriority.observe(elapsed,currentAaSample())
                        firstNormalPending=aaPriority.reason==FullscreenAaPriorityReason.FIRST_NORMAL_PENDING
                    }
                    if(previous>0L){
                        lastGapNs=now-previous
                        clock.step(currentSpeed,mode,lastGapNs/1e9)
                        seq.longValue++
                    }
                    previous=now
                }
                val cap=aaPriority.cap(budget.fps)
                if(cap>0)delay((1000L/cap-3L).coerceAtLeast(1L))
            }
            if(budget.fps==0)reducedStatic=true
        } finally {clock.clearSpeed();FullscreenArtDiagnostics.exit()}
    }
    // Neither background nor vehicle animation publishes speed or starts a collector.
    Box(modifier.onGloballyPositioned{
        val rect=it.boundsInWindow()
        visible=it.isAttached&&it.size.width>0&&it.size.height>0&&rect.width>=it.size.width*.5f&&rect.height>=it.size.height*.5f
    },contentAlignment=Alignment.Center){
        Canvas(Modifier.matchParentSize().then(when{
            rotating->Modifier.testTag("vehicle-fullscreen-wheel-motion")
            layers!=null->Modifier.testTag("vehicle-fullscreen-art-ready")
            else->Modifier
        })){
            val frame=seq.longValue // draw-phase observation only
            val start=SystemClock.elapsedRealtimeNanos()
            val w=minOf(pixelWidth.toFloat(),size.width,size.height*FX_W/FX_H)
            val h=w*FX_H/FX_W
            val l=(size.width-w)/2f;val t=(size.height-h)/2f
            if(w<=0f||h<=0f)return@Canvas
            drawIntoCanvas{ac->
                val c=ac.nativeCanvas
                try {
                    painter.background(c,size.width,size.height,l,t,w,h,clock,animated,mode,options,regen,light,socPercent,temporaryStop&&speed==0.0)
                    if(rotating){layers?.let{painter.vehicle(c,it,l,t,w,h,clock,lastGapNs/1e9)}}else layers?.let{painter.fallback(c,it.original,l,t,w,h)}
                } catch(_:Exception) {
                    if(!failed){failed=true;FullscreenArtDiagnostics.failed()}
                    layers?.let{painter.fallback(c,it.original,l,t,w,h)}
                } catch(_:OutOfMemoryError) {
                    if(!failed){failed=true;FullscreenArtDiagnostics.failed()}
                    layers?.let{painter.fallback(c,it.original,l,t,w,h)}
                }
            }
            if(animated&&painter.lastFrame!=frame){
                painter.lastFrame=frame
                val cost=SystemClock.elapsedRealtimeNanos()-start
                val prior=budget.dropped
                val cap=aaPriority.cap(budget.fps)
                val aaLimited=cap<budget.fps
                budget.observe(cost,lastGapNs,cap)
                FullscreenArtDiagnostics.frame(cost,budget.dropped!=prior,aaPriority.cap(budget.fps),
                    mode==FullscreenArtMode.RIDE&&options.background&&options.intensity>0&&clock.speed>0&&!failed,
                    rotating&&!failed,aaPriority.reason,aaLimited)
            }
        }
        if(layers==null)HomeVehicleArt(vehicle,appearance,artWidth,Modifier.size(artWidth,artWidth*(FX_H/FX_W)))
    }
}

/** Native canvas uses the source pixel coordinate system for the stock FX.
 * The projected wheel silhouette is fixed; only the hidden-fill texture turns.
 * Four small bounded saveLayers clip tyres/hubs independently. No per-frame Bitmap,
 * Path or full-size offscreen buffers are constructed by the application. */
private class FullscreenArtPainter {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskPaint=Paint(Paint.FILTER_BITMAP_FLAG).apply{xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_IN)}
    private val bitmapRect=RectF(0f,0f,FX_W,FX_H)
    private val temp=RectF()
    private val matrix=Matrix()
    private val m=FloatArray(9)
    private val frontBounds=RectF(60f,830f,438f,1219f)
    private val rearBounds=RectF(910f,875f,1200f,1160f)
    private val rideBackground=FullscreenRidingBackground()
    private val rideProfile=FullscreenRideProfile()
    private val auraDark=RadialGradient(.50f,.48f,.57f,intArrayOf(0x4030e7b5,0x6430c8a8,0x0030c8a8),floatArrayOf(0f,.60f,1f),Shader.TileMode.CLAMP)
    private val auraLight=RadialGradient(.50f,.48f,.57f,intArrayOf(0x3019977b,0x5019977b,0x0019977b),floatArrayOf(0f,.60f,1f),Shader.TileMode.CLAMP)
    private val halo=RectF(.045f,.095f,.955f,.95f)
    var lastFrame=-1L
    private fun color(rgb:Int,alpha:Float){paint.color=(rgb and 0x00ffffff) or ((alpha.coerceIn(0f,1f)*255).toInt() shl 24)}
    fun fallback(c:NativeCanvas,b:Bitmap,x:Float,y:Float,w:Float,h:Float){
        paint.reset();paint.isFilterBitmap=true
        temp.set(x,y,x+w,y+h);c.drawBitmap(b,null,temp,paint)
    }
    fun vehicle(c:NativeCanvas,b:FxLayers,x:Float,y:Float,w:Float,h:Float,k:FullscreenMotionClock,frameSeconds:Double){
        val checkpoint=c.save()
        try {
            c.translate(x,y);c.scale(w/FX_W,h/FX_H)
            paint.style=Paint.Style.FILL;paint.alpha=255
            c.drawBitmap(b.body,null,bitmapRect,paint)
            val frontExposure=FullscreenKinematics.wheelExposure(k.speed,FullscreenKinematics.FRONT_VISUAL_CIRCUMFERENCE_M,frameSeconds)
            val rearExposure=FullscreenKinematics.wheelExposure(k.speed,FullscreenKinematics.REAR_VISUAL_CIRCUMFERENCE_M,frameSeconds)
            wheel(c,b.frontTire,277f,993f,108f,-33f,143f,k.front.toFloat(),frontExposure,frontBounds)
            wheel(c,b.frontHub,277f,993f,108f,-33f,143f,k.front.toFloat(),frontExposure,frontBounds)
            wheel(c,b.rearTire,1067f,970f,85f,-23f,118f,k.rear.toFloat(),rearExposure,rearBounds)
            wheel(c,b.rearHub,1067f,970f,85f,-23f,118f,k.rear.toFloat(),rearExposure,rearBounds)
            paint.alpha=255;c.drawBitmap(b.occlusion,null,bitmapRect,paint)
        } finally{c.restoreToCount(checkpoint)}
    }
    // A*R*A^-1 conjugates planar rotation through the calibrated oblique wheel plane.
    private fun wheel(c:NativeCanvas,b:WheelImage,cx:Float,cy:Float,rx:Float,skew:Float,ry:Float,angle:Float,exposure:Float,bounds:RectF){
        val layer=c.saveLayer(bounds,null)
        try{
            fun texture(a:Float,alpha:Int){
                val rad=-a*PI/180.0 // left-facing vehicle travels left; wheels rotate counterclockwise
                val co=cos(rad).toFloat();val si=sin(rad).toFloat()
                val p=co+skew/rx*si
                val q=-si*(rx*rx+skew*skew)/(rx*ry)
                val r=ry/rx*si
                val s=co-skew/rx*si
                m[0]=p;m[1]=q;m[2]=cx-p*cx-q*cy
                m[3]=r;m[4]=s;m[5]=cy-r*cx-s*cy
                m[6]=0f;m[7]=0f;m[8]=1f;matrix.setValues(m)
                val checkpoint=c.save()
                try{c.concat(matrix);paint.alpha=alpha;c.drawBitmap(b.texture,null,bitmapRect,paint)}finally{c.restoreToCount(checkpoint)}
            }
            texture(angle,255)
            // Direction/sign is unchanged. Integrate several angular samples over
            // a bounded display shutter so high-RPM spokes do not appear to reverse
            // or strobe. All samples remain clipped to the one fixed wheel outline.
            if(exposure>1f){
                val weight=(exposure/70f).coerceIn(.05f,1f)
                texture(angle-exposure*.40f,(120f*weight).roundToInt())
                texture(angle-exposure*.72f,(84f*weight).roundToInt())
                if(exposure>70f)texture(angle-exposure,(64f*weight).roundToInt())
            }
            c.drawBitmap(b.mask,null,bitmapRect,maskPaint)
        }finally{paint.alpha=255;c.restoreToCount(layer)}
    }
    /** A broad breathing contact glow, not a fake SOC indicator. The two
     * quadrature phases make width and moving highlights vary continuously
     * even at a brightness maximum/minimum. Both highlights stay on the
     * forward-facing, visible lower arc instead of hiding behind the tyres. */
    private fun activeGroundGlow(c:NativeCanvas,x:Float,w:Float,h:Float,groundY:Float,screenH:Float,
                                 phase:Float,strength:Float,tone:Int,charging:Boolean){
        val angle=phase*2.0*PI
        val breath=.5f+.5f*sin(angle).toFloat()
        val spread=.5f+.5f*cos(angle).toFloat()
        val inner=(if(charging).53f else 1f)*strength
        val radiusY=h*(.045f+.022f*spread)
        val bottom=minOf(screenH-2f,groundY+radiusY)
        val left=x+w*(.07f-.012f*spread)
        val right=x+w*(.95f+.012f*spread)
        temp.set(left,groundY-radiusY,right,bottom)
        val saved=c.save()
        try{
            // Keep all strokes within center artwork; no side data interference.
            c.clipRect(x,groundY-h*.12f,x+w,screenH)
            paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.ROUND
            paint.strokeWidth=maxOf(2f,w*(.035f+.012f*spread))
            color(tone,(.08f+.15f*breath)*inner)
            c.drawOval(temp,paint)
            paint.strokeWidth=maxOf(2f,w*(.019f+.008f*spread))
            color(tone,(.13f+.20f*breath)*inner)
            c.drawOval(temp,paint)
            paint.strokeWidth=maxOf(1.5f,w*(.006f+.010f*spread))
            color(tone,(.36f+.37f*breath)*inner)
            c.drawOval(temp,paint)
            // The elliptical bottom arc is visible between both wheels. Two
            // slow phase-offset highlights reveal motion at every part of the
            // breath, without strobing or implying a numerical charge value.
            paint.strokeWidth=maxOf(1.8f,w*.012f)
            color(tone,.82f*inner)
            c.drawArc(temp,45f+46f*breath,24f,false,paint)
            color(tone,.56f*inner)
            c.drawArc(temp,91f+39f*spread,19f,false,paint)
        }finally{paint.strokeCap=Paint.Cap.BUTT;c.restoreToCount(saved)}
    }
    /** Body-scale charging field. It is behind the stock/custom image and
     * independent of the numeric SOC. Only active charging advances the phase. */
    private fun bodyAura(c:NativeCanvas,x:Float,y:Float,w:Float,h:Float,phase:Float,strength:Float,
                         tone:Int,light:Boolean,active:Boolean,charge:Boolean,ring:Boolean){
        if(w<=0f||h<=0f||strength<=0f)return
        val breath=.5f+.5f*sin(phase*2.0*PI).toFloat()
        val saved=c.save()
        try{
            c.translate(x,y);c.scale(w,h)
            paint.style=Paint.Style.FILL
            paint.shader=if(light)auraLight else auraDark
            paint.alpha=((if(active)170f+65f*breath else 110f)*strength).roundToInt()
            c.drawRect(0f,.015f,1f,.99f,paint)
            paint.shader=null
            paint.strokeCap=Paint.Cap.ROUND;paint.style=Paint.Style.STROKE
            val base=if(charge).42f else .24f
            paint.strokeWidth=.038f
            color(tone,base*.25f*strength)
            c.drawOval(halo,paint)
            paint.strokeWidth=.012f
            color(tone,base*strength)
            c.drawOval(halo,paint)
            if(active){
                paint.strokeWidth=.018f
                val sweep=if(ring)104f else 65f
                for(i in 0..1){
                    color(tone,(if(i==0).88f else .48f)*strength)
                    c.drawArc(halo,-90f+phase*360f+i*180f,sweep,false,paint)
                }
                paint.style=Paint.Style.FILL
                for(i in 0..11){
                    val p=(phase+i*.618034f)%1f
                    val px=if(i%2==0).055f+.10f*(i%3) else .945f-.10f*(i%3)
                    val py=.90f-.77f*p
                    color(tone,.85f*strength*FullscreenKinematics.loopFade(p))
                    c.drawCircle(px,py,.005f+.005f*(1f-p),paint)
                }
            }
        }finally{paint.shader=null;paint.strokeCap=Paint.Cap.BUTT;paint.alpha=255;c.restoreToCount(saved)}
    }
    fun background(c:NativeCanvas,screenW:Float,screenH:Float,x:Float,y:Float,w:Float,h:Float,k:FullscreenMotionClock,moving:Boolean,mode:FullscreenArtMode,o:FullscreenMotionOptions,regen:Boolean,light:Boolean,socPercent:Int?,temporaryStop:Boolean){
        paint.isAntiAlias=true;paint.isFilterBitmap=true
        val groundY=(y+h*.965f).coerceAtMost(screenH-1f)
        val neon=if(light)0xff16886f.toInt() else 0xff35d8b0.toInt()
        val strength=o.intensity.coerceIn(0,100)/100f
        // Stable contact shadow even when stopped. Softly layered ellipses respect perspective.
        paint.style=Paint.Style.FILL
        for(i in 0..4){
            val f=i/4f
            color(0xff000000.toInt(),if(light).045f else .055f)
            temp.set(x+w*(.09f+f*.06f),groundY-h*(.045f-f*.005f),x+w*(.94f-f*.06f),groundY+h*(.030f-f*.003f))
            c.drawOval(temp,paint)
        }
        if(mode==FullscreenArtMode.RIDE&&moving&&o.background&&strength>0f){
            // A separate native painter only affects the central vehicle zone.
            // Body, wheels, fixed shadow and dashboard remain independent.
            rideBackground.draw(c,x-w*.13f,y,w*1.26f,h,k,rideProfile.update(k.speed,o.intensity,true),light,regen)
        }
        val charge=mode==FullscreenArtMode.CHARGING||mode==FullscreenArtMode.PAUSED||mode==FullscreenArtMode.FULL
        val standby=mode==FullscreenArtMode.STANDBY||(temporaryStop&&mode==FullscreenArtMode.RIDE&&!moving)
        val fraction=socPercent?.takeIf{it in 0..100}?.div(100f)
        if((charge||standby)&&strength>0f){
            val phase=if(moving)k.glow.toFloat() else 0f
            val alpha=if(temporaryStop).20f else if(mode==FullscreenArtMode.PAUSED).26f else if(mode==FullscreenArtMode.FULL).58f else .42f
            val glow=if(moving)(.8f+.2f*sin(phase*2f*PI).toFloat()) else .85f
            if(mode==FullscreenArtMode.CHARGING||mode==FullscreenArtMode.STANDBY){
                bodyAura(c,x,y,w,h,phase,strength,neon,light,moving&&!temporaryStop,charge,o.chargeTheme==FullscreenChargeTheme.RING)
            }
            if(moving&&!temporaryStop&&(mode==FullscreenArtMode.STANDBY||mode==FullscreenArtMode.CHARGING)){
                activeGroundGlow(c,x,w,h,groundY,screenH,phase,strength,neon,charge)
            }
            // Restore the charge gauge's own independent, fixed geometry.
            paint.style=Paint.Style.STROKE;paint.strokeWidth=maxOf(1f,w*.009f)
            temp.set(x+w*.08f,groundY-h*.045f,x+w*.94f,groundY+h*.042f)
            color(neon,if(charge)alpha*strength*.26f else alpha*strength*glow)
            c.drawOval(temp,paint)
            if(charge){
                // Six low-opacity rising energy particles, independent of SOC
                // values. Only confirmed active charging may move them; pause,
                // complete and stale data use the existing static charge theme.
                if(mode==FullscreenArtMode.CHARGING&&moving){
                    paint.style=Paint.Style.FILL
                    for(i in 0..5){
                        val progress=(phase+i*.381966f)%1f
                        val px=x+w*(if(i%2==0).09f+.048f*(i/2) else .91f-.048f*(i/2))
                        val py=groundY-h*(.03f+.31f*progress)
                        color(neon,.72f*strength*FullscreenKinematics.loopFade(progress))
                        c.drawCircle(px,py,maxOf(1.5f,w*.009f*(1f-progress*.35f)),paint)
                    }
                    paint.style=Paint.Style.STROKE
                }
                when(o.chargeTheme){
                    FullscreenChargeTheme.RING->{
                        if(fraction!=null&&fraction>0f){
                            paint.strokeWidth=maxOf(1f,w*.013f);color(neon,alpha*strength*glow);c.drawArc(temp,-90f,360f*fraction,false,paint)
                            if(moving){val sweep=minOf(45f,360f*fraction);color(neon,.80f*strength);c.drawArc(temp,-90f+phase*(360f*fraction-sweep),sweep,false,paint)}
                        }
                    }
                    FullscreenChargeTheme.LIQUID->{
                        paint.style=Paint.Style.FILL
                        for(i in 0..14){val p=i/14f
                            color(neon,alpha*strength*(if(fraction!=null&&p<=fraction&&fraction>0f).8f else .13f))
                            val wave=(if(moving)sin((p-phase)*2f*PI)else 0.0).toFloat()
                            val barX=x+w*(.12f+.76f*p)
                            val barH=h*(.025f+.010f*wave)
                            c.drawRect(barX,groundY-barH,barX+w*.018f,groundY,paint)
                        }
                    }
                    FullscreenChargeTheme.CELLS->{
                        paint.style=Paint.Style.FILL
                        for(i in 0..8){val cell=x+w*(.12f+i*.095f)
                            color(neon,alpha*strength*(if(fraction!=null&&(i+1)/9f<=fraction)if(moving&&i==(phase*9).toInt())1f else .8f else .15f))
                            c.drawRoundRect(cell,groundY-h*.024f,cell+w*.072f,groundY+h*.016f,w*.008f,w*.008f,paint)
                        }
                    }
                    FullscreenChargeTheme.MINIMAL->{
                        paint.style=Paint.Style.FILL;color(neon,alpha*.65f*strength)
                        c.drawRect(x+w*.15f,groundY,x+w*.86f,groundY+h*.006f,paint)
                        if(fraction!=null&&fraction>0f){color(neon,.70f*strength*glow);c.drawRect(x+w*.15f,groundY,x+w*(.15f+.71f*fraction),groundY+h*.009f,paint)}
                    }
                }
            }
        }
        paint.style=Paint.Style.FILL;paint.alpha=255
    }
}
