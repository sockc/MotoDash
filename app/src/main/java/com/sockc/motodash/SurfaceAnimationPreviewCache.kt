package com.sockc.motodash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Aggregate, local-only preview counters. No device, user, wallpaper or vehicle identifiers. */
internal data class SurfaceAnimationPreviewStats(
    val thumbnailHits:Long=0,val thumbnailMisses:Long=0,val thumbnailRenders:Long=0,val thumbnailBytes:Long=0,
    val spriteHits:Long=0,val spriteDecodes:Long=0,val spriteBytes:Long=0,
    val wallpaperHits:Long=0,val wallpaperDecodes:Long=0,val lastRenderMs:Long=0,val lastDecodeMs:Long=0,
    val previewFrames:Long=0,val lastFrameMs:Long=0,val peakFrameMs:Long=0,val failures:Long=0
)
internal object SurfaceAnimationPreviewDiagnostics{
    private var stats=SurfaceAnimationPreviewStats()
    private val measured=SurfaceAnimationPreviewMeasurements()
    @Synchronized fun snapshot()=stats
    @Synchronized internal fun thumbnailHit(){stats=stats.copy(thumbnailHits=stats.thumbnailHits+1)}
    @Synchronized internal fun thumbnailMiss(){stats=stats.copy(thumbnailMisses=stats.thumbnailMisses+1)}
    @Synchronized internal fun thumbnailRendered(cost:Long,bytes:Long){stats=stats.copy(thumbnailRenders=stats.thumbnailRenders+1,lastRenderMs=cost,thumbnailBytes=bytes)}
    @Synchronized internal fun spriteHit(){stats=stats.copy(spriteHits=stats.spriteHits+1)}
    @Synchronized internal fun spriteDecoded(cost:Long){stats=stats.copy(spriteDecodes=stats.spriteDecodes+1,lastDecodeMs=cost)}
    @Synchronized internal fun spriteBytes(bytes:Long){stats=stats.copy(spriteBytes=bytes)}
    @Synchronized internal fun wallpaperHit(){stats=stats.copy(wallpaperHits=stats.wallpaperHits+1)}
    @Synchronized internal fun wallpaperDecoded(cost:Long){stats=stats.copy(wallpaperDecodes=stats.wallpaperDecodes+1,lastDecodeMs=cost)}
    @Synchronized internal fun failed(){stats=stats.copy(failures=stats.failures+1)}
    @Synchronized fun measurementSnapshot()=measured.snapshot()
    @Synchronized fun pageOpen(expectedThumbnails:Int=0)=measured.pageOpen(SystemClock.elapsedRealtime(),expectedThumbnails)
    @Synchronized fun pageClose(token:Long)=measured.pageClose(token,SystemClock.elapsedRealtime())
    @Synchronized fun thumbnailGeneration(token:Long,expected:Int)=measured.thumbnailGeneration(token,expected,SystemClock.elapsedRealtime())
    @Synchronized fun thumbnailReady(token:Long,key:String,generation:Long?=null)=
        measured.thumbnailReady(token,key,generation,SystemClock.elapsedRealtime())
    @Synchronized fun motion(active:Boolean,budgetMillis:Long?=null)=measured.motion(active,budgetMillis)
    @Synchronized fun frame(costMillis:Long,atMillis:Long=(SystemClock.elapsedRealtime()-costMillis.coerceAtLeast(0)).coerceAtLeast(0),budgetMillis:Long?=null,moving:Boolean=true){
        val cost=costMillis.coerceAtLeast(0)
        measured.frame(cost,atMillis,budgetMillis,moving)
        if(moving)stats=stats.copy(previewFrames=stats.previewFrames+1,lastFrameMs=cost,peakFrameMs=maxOf(stats.peakFrameMs,cost))
    }
    @Synchronized fun task(delta:Int){
        if(delta>0)repeat(delta){measured.operationStarted()}
        if(delta<0)repeat(-delta){measured.operationFinished(SystemClock.elapsedRealtime())}
    }
    @Synchronized private fun operationStart(){measured.operationStarted()}
    @Synchronized private fun operationFinish(cancelled:Boolean){measured.operationFinished(SystemClock.elapsedRealtime(),cancelled)}
    internal suspend fun <T> operation(block:suspend ()->T):T{
        operationStart()
        var cancelled=false
        try{return block()}catch(e:CancellationException){cancelled=true;throw e}
        finally{operationFinish(cancelled)}
    }
    @Synchronized fun report():String{
        val s=stats;val m=measured.snapshot()
        fun ms(value:Long?)=value?.let{"${it}ms"}?:"—"
        fun decimal(value:Double?)=value?.let{String.format(java.util.Locale.ROOT,"%.1f",it)}?:"—"
        return "页面=${if(m.pageToken==0L)"未进入" else if(m.pageVisible)"显示中" else "已离开"} · 首次预览=${ms(m.pageFirstPreviewMs)} · 首张=${ms(m.pageFirstThumbnailMs)} · 初始全部=${ms(m.pageAllInitialThumbnailsMs)}\n"+
            "当前缩略图=${m.thumbnailsReady}/${m.thumbnailsExpected} 首张=${ms(m.firstThumbnailMs)} 全部=${ms(m.allThumbnailsMs)} hit=${s.thumbnailHits} miss=${s.thumbnailMisses} render=${s.thumbnailRenders} cacheLastBytes=${s.thumbnailBytes} renderMs=${s.lastRenderMs}\n"+
            "FX hit=${s.spriteHits} decode=${s.spriteDecodes} cacheLastBytes=${s.spriteBytes} wallHit=${s.wallpaperHits} wallDecode=${s.wallpaperDecodes} decodeMs=${s.lastDecodeMs}\n"+
            "手机实际绘制（最近${m.frameSamples}帧，${if(m.moving)"动态" else "暂停/静态"}） FPS=${decimal(m.renderedFps)} avgMs=${decimal(m.meanFrameMs)} maxMs=${m.maxFrameMs?:"—"} p95Ms=${m.p95FrameMs?:"—"} 超时帧=${m.lateDraws} 估计错过目标帧=${m.estimatedMissedTargets}\n"+
            "任务=${m.activeOperations} 峰值=${m.peakOperations} started=${m.operationsStarted} finished=${m.operationsFinished} cancelled=${m.operationsCancelled} 离页任务退出=${ms(m.drainAfterCloseMs)} failures=${s.failures}\n"+
            "FPS 为手机预览 Canvas 实际绘制频率，错过目标帧按间隔估算；不代表车机或系统合成器帧率。缓存字节为最近一次记录。"
    }
}

/** Pure memory policy; the renderer gets the canonical viewport and exact sprite dimensions. */
internal object SurfaceAnimationPreviewBudget{
    const val THUMB_WIDTH=320
    const val THUMB_HEIGHT=190
    const val THUMB_SOURCE_PIXELS=640*410
    const val MAX_SPRITE_EDGE=1024
    fun thumbSize(width:Int,height:Int):Pair<Int,Int>{
        require(width>0&&height>0)
        val scale=minOf(1f,THUMB_WIDTH.toFloat()/width,THUMB_HEIGHT.toFloat()/height)
        return (width*scale).roundToInt().coerceAtLeast(1) to (height*scale).roundToInt().coerceAtLeast(1)
    }
    fun sourceRaster(g:SurfaceGeometry):SurfaceAnimationThumbnailRaster?=SurfaceAnimationThumbnailRaster.from(g)
    fun spriteBytes(w:Int,h:Int):Long?=if(w in 1..MAX_SPRITE_EDGE&&h in 1..MAX_SPRITE_EDGE)w.toLong()*h*4 else null
    fun staticOptions(scene:SurfaceAnimationScene,o:SurfaceAnimationOptions):SurfaceAnimationOptions{
        val charged=scene!=SurfaceAnimationScene.STANDBY&&scene!=SurfaceAnimationScene.BOOT
        // Selecting a theme changes only the relevant thumbnail, not every
        // inactive theme. Enable/rate/random affect selected moving preview,
        // but not a static forced-scene tile.
        return SurfaceAnimationOptions(standbyTheme=if(charged)StandbyAnimationTheme.HALO else o.standbyTheme,
            chargeTheme=if(charged)o.chargeTheme else ChargeAnimationTheme.LIQUID,rate=SurfaceAnimationRate.STATIC,wallpaper=o.wallpaper,random=false)
    }
}

/** Scale an already-approved host viewport exactly once. Never feed a
 * scaled viewport back into SurfaceGeometry/SurfaceExpansion: that would
 * recalculate calibration and could turn a split layout into a wide layout. */
internal data class SurfaceAnimationThumbnailRaster(val width:Int,val height:Int,val viewport:SurfaceViewport){
    companion object{
        fun from(g:SurfaceGeometry):SurfaceAnimationThumbnailRaster?{
            if(g.width<=0||g.height<=0)return null
            val v=g.viewport()?:return null
            val scale=minOf(1.0,1280.0/g.width,720.0/g.height,
                sqrt(SurfaceAnimationPreviewBudget.THUMB_SOURCE_PIXELS.toDouble()/(g.width.toDouble()*g.height)))
            val w=(g.width*scale).toInt().coerceAtLeast(1)
            val h=(g.height*scale).toInt().coerceAtLeast(1)
            fun x(p:Int)=(p.toDouble()*w/g.width).roundToInt().coerceIn(0,w)
            fun y(p:Int)=(p.toDouble()*h/g.height).roundToInt().coerceIn(0,h)
            fun rect(r:ProbeRect)=ProbeRect(x(r.left),y(r.top),x(r.right),y(r.bottom))
            val safe=rect(v.safe).takeIf{it.usable}?:return null
            val body=rect(v.body).takeIf{it.usable}?:return null
            val status=v.statusBand?.let(::rect)?.takeIf{it.usable}
            val dpi=(v.dpi*scale).roundToInt().coerceAtLeast(1)
            return SurfaceAnimationThumbnailRaster(w,h,SurfaceViewport(safe,body,status,v.wide,dpi,v.nativeTabs,v.mode))
        }
    }
}

/** Screen-owned worker/cache. Every bitmap handed to a display list remains
 * immutable and is never manually recycled. Only unpublished work buffers can
 * be recycled; eviction releases references without racing a Canvas. */
internal class SurfaceAnimationPreviewAssets{
    private val lock=Mutex()
    private val sprites=LinkedHashMap<Pair<Int,Int>,Bitmap>(4,.75f,true)
    private val walls=LinkedHashMap<Pair<Boolean,Long>,Bitmap?>(2,.75f,true)
    private var source:Bitmap?=null
    internal fun spriteRect(v:SurfaceViewport,scene:SurfaceAnimationScene):ProbeRect?=when(scene){
        SurfaceAnimationScene.BOOT,SurfaceAnimationScene.STANDBY->SurfaceFxStandbyLayout.fromViewport(v)?.vehicle
        else->SurfaceFxRingLayout.fromViewport(v)?.vehicle
    }
    suspend fun sprite(context:Context,geometry:SurfaceGeometry,scene:SurfaceAnimationScene):Bitmap?=
        geometry.viewport()?.let{sprite(context,it,scene)}
    suspend fun sprite(context:Context,viewport:SurfaceViewport,scene:SurfaceAnimationScene):Bitmap?=
        spriteRect(viewport,scene)?.let{sprite(context,it)}
    internal suspend fun sprite(context:Context,vehicle:ProbeRect):Bitmap?=SurfaceAnimationPreviewDiagnostics.operation{withContext(Dispatchers.IO){
        lock.withLock{
            coroutineContext.ensureActive()
            val w=vehicle.width;val h=vehicle.height
            if(SurfaceAnimationPreviewBudget.spriteBytes(w,h)==null)return@withLock null
            val key=w to h
            sprites[key]?.takeUnless{it.isRecycled}?.let{SurfaceAnimationPreviewDiagnostics.spriteHit();return@withLock it}
            try{
                val original=source?.takeUnless{it.isRecycled}?:run{
                    val begin=SystemClock.elapsedRealtime()
                    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true;inScaled=false}
                    BitmapFactory.decodeResource(context.resources,R.drawable.aa_fx_ring_vehicle,bounds)
                    require(bounds.outWidth in 1..1024&&bounds.outHeight in 1..1024)
                    val options=BitmapFactory.Options().apply{inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888}
                    checkNotNull(BitmapFactory.decodeResource(context.resources,R.drawable.aa_fx_ring_vehicle,options)).also{
                        source=it
                        SurfaceAnimationPreviewDiagnostics.spriteDecoded(SystemClock.elapsedRealtime()-begin)
                    }
                }
                coroutineContext.ensureActive()
                val value=if(original.width==w&&original.height==h)original else Bitmap.createScaledBitmap(original,w,h,true)
                // A canceled job may not publish a scaled result.
                if(!coroutineContext.isActive){
                    if(value!==original)value.recycle()
                    coroutineContext.ensureActive()
                }
                sprites[key]=value
                fun bytes()=sprites.values.filter{it!==original}.sumOf{it.allocationByteCount.toLong()}+original.allocationByteCount.toLong()
                while(sprites.size>4||bytes()>6L*1024*1024){
                    val iter=sprites.entries.iterator()
                    if(!iter.hasNext())break
                    iter.next();iter.remove()
                }
                SurfaceAnimationPreviewDiagnostics.spriteBytes(bytes())
                value
            }catch(e:CancellationException){throw e}
            catch(_:Exception){SurfaceAnimationPreviewDiagnostics.failed();null}
            catch(_:OutOfMemoryError){SurfaceAnimationPreviewDiagnostics.failed();null}
        }
    }}
    suspend fun wallpaper(context:Context,day:Boolean,revision:Long):Bitmap?=SurfaceAnimationPreviewDiagnostics.operation{withContext(Dispatchers.IO){
        lock.withLock{
            coroutineContext.ensureActive()
            val key=day to revision
            if(walls.containsKey(key)){SurfaceAnimationPreviewDiagnostics.wallpaperHit();return@withLock walls[key]?.takeUnless{it.isRecycled}}
            try{
                val begin=SystemClock.elapsedRealtime()
                val loaded=SurfaceWallpaper.load(context,day)
                SurfaceAnimationPreviewDiagnostics.wallpaperDecoded(SystemClock.elapsedRealtime()-begin)
                // Import already bounds wallpaper to 1280px. Preview retains at
                // most a 1024px image and two day/night revisions.
                val scaled=loaded?.let{
                    val scale=minOf(1f,1024f/maxOf(it.width,it.height))
                    try{
                        if(scale==1f)it else Bitmap.createScaledBitmap(it,(it.width*scale).roundToInt().coerceAtLeast(1),(it.height*scale).roundToInt().coerceAtLeast(1),true)
                    }catch(t:Throwable){it.recycle();throw t}
                }
                if(loaded!=null&&scaled!==loaded)loaded.recycle()
                if(SurfaceWallpaper.revision(context,day)!=revision||!coroutineContext.isActive){
                    scaled?.recycle();coroutineContext.ensureActive();return@withLock null
                }
                walls[key]=scaled
                while(walls.size>2||walls.values.sumOf{it?.allocationByteCount?.toLong()?:0L}>6L*1024*1024){
                    val iter=walls.entries.iterator();if(!iter.hasNext())break;iter.next();iter.remove()
                }
                scaled
            }catch(e:CancellationException){throw e}
            catch(_:Exception){SurfaceAnimationPreviewDiagnostics.failed();null}
            catch(_:OutOfMemoryError){SurfaceAnimationPreviewDiagnostics.failed();null}
        }
    }}
}

/** Small static thumbnails only. No animation timer, no capture, no DB query.
 * One private software scratch; serial cache misses cannot fan out into
 * multiple full-size software buffers (one 640×410-equivalent pixel budget). */
internal class SurfaceAnimationThumbnailCache(
    private val maxBytes:Int=2*1024*1024,private val assets:SurfaceAnimationPreviewAssets=SurfaceAnimationPreviewAssets()
){
    private data class Key(val raster:SurfaceAnimationThumbnailRaster,val scene:SurfaceAnimationScene,val day:Boolean,
        val art:SurfaceAnimationOptions,val dashboard:SurfaceOptions,val wallpaperRevision:Long,val wallpaperIdentity:Int,val wall:Long)
    private val lock=Mutex()
    private val cache=LinkedHashMap<Key,Bitmap>(8,.75f,true)
    private var scratch:Bitmap?=null
    private val paint by lazy { Paint(Paint.FILTER_BITMAP_FLAG) }
    init{require(maxBytes>0)}
    suspend fun render(context:Context,geometry:SurfaceGeometry,scene:SurfaceAnimationScene,day:Boolean,
                       options:SurfaceAnimationOptions,dashboard:SurfaceOptions,wallpaper:Bitmap?,wallpaperRevision:Long,wall:Long):Bitmap?=SurfaceAnimationPreviewDiagnostics.operation{withContext(Dispatchers.Default){
        lock.withLock{
            coroutineContext.ensureActive()
            val g=SurfaceAnimationPreviewBudget.sourceRaster(geometry)?:return@withLock null
            val vp=g.viewport
            val crop=vp.crop.takeIf{it.usable}?:return@withLock null
            val o=SurfaceAnimationPreviewBudget.staticOptions(scene,options)
            val back=wallpaper?.takeIf{o.wallpaper&&!it.isRecycled}
            val key=Key(g,scene,day,o,dashboard,if(o.wallpaper)wallpaperRevision else 0L,
                if(back!=null)System.identityHashCode(back) else 0,wall)
            cache[key]?.takeUnless{it.isRecycled}?.let{SurfaceAnimationPreviewDiagnostics.thumbnailHit();return@withLock it}
            SurfaceAnimationPreviewDiagnostics.thumbnailMiss()
            try{
                val start=SystemClock.elapsedRealtime()
                val b=scratch?.takeIf{!it.isRecycled&&it.width==g.width&&it.height==g.height}?:run{
                    scratch?.recycle();scratch=null
                    Bitmap.createBitmap(g.width,g.height,Bitmap.Config.ARGB_8888).also{scratch=it}
                }
                val fixture=SurfaceAnimationPreviewSample.snapshot(scene,day,wall)
                var frame=SurfaceAnimationPreviewSample.frame(scene,o,900L,wall)
                if(frame.fxArt){
                    // No deceptive fallback tile labelled FX: if the real
                    // artwork is unavailable, leave a placeholder and retry
                    // after the user changes inputs.
                    val sprite=assets.sprite(context,vp,scene)?:return@withLock null
                    frame=frame.copy(ringVehicle=sprite)
                }
                coroutineContext.ensureActive()
                SurfaceDashboardRenderer().draw(Canvas(b),vp.body,vp.wide,SurfaceFrame(fixture,fixture.speed,fixture.power),
                    day,dashboard,back,pagesEnabled=vp.wide,nativeTabs=vp.nativeTabs,topBand=vp.statusBand,
                    dpi=vp.dpi,criticalBounds=vp.safe,now=900L,view=dashboard.theme,animation=frame)
                val (w,h)=SurfaceAnimationPreviewBudget.thumbSize(crop.width,crop.height)
                val output=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                try{
                    Canvas(output).drawBitmap(b,Rect(crop.left,crop.top,crop.right,crop.bottom),Rect(0,0,w,h),paint)
                    coroutineContext.ensureActive()
                }catch(t:Throwable){output.recycle();throw t}
                cache[key]=output
                fun bytes()=cache.values.sumOf{it.allocationByteCount.toLong()}
                while(cache.size>16||bytes()>maxBytes){
                    val iter=cache.entries.iterator();if(!iter.hasNext())break;iter.next();iter.remove()
                }
                SurfaceAnimationPreviewDiagnostics.thumbnailRendered(SystemClock.elapsedRealtime()-start,bytes())
                output
            }catch(e:CancellationException){throw e}
            catch(_:Exception){SurfaceAnimationPreviewDiagnostics.failed();null}
            catch(_:OutOfMemoryError){SurfaceAnimationPreviewDiagnostics.failed();null}
        }
    }}
}
