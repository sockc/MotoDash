package com.sockc.motodash

import kotlin.math.ceil
import kotlin.math.roundToLong

/** Measured selected phone Canvas draws, not Android host/vsync FPS. The
 * missing-target count is an estimate from measured draw-start gaps, not a
 * claim about physical display presentation or GPU compositor drops. */
internal data class SurfaceAnimationPreviewMeasurementsSnapshot(
    val pageToken:Long,val pageVisible:Boolean,val pageFirstPreviewMs:Long?,
    val pageFirstThumbnailMs:Long?,val pageAllInitialThumbnailsMs:Long?,
    val generationToken:Long,val thumbnailsReady:Int,val thumbnailsExpected:Int,
    val firstThumbnailMs:Long?,val allThumbnailsMs:Long?,
    val activeOperations:Int,val peakOperations:Int,val operationsStarted:Long,
    val operationsFinished:Long,val operationsCancelled:Long,val drainAfterCloseMs:Long?,
    val moving:Boolean,val frameSamples:Int,val renderedFps:Double?,
    val meanFrameMs:Double?,val maxFrameMs:Long?,val p95FrameMs:Long?,
    val lateDraws:Long,val estimatedMissedTargets:Long
)

/** State receives explicit monotonic time so timing/cancellation contracts
 * are deterministically testable without Android or a running renderer.
 * Callers synchronize access. Only report/snapshot computes percentiles. */
internal class SurfaceAnimationPreviewMeasurements{
    private data class Sample(val at:Long,val cost:Long,val late:Boolean,val missed:Long)
    private val window=ArrayDeque<Sample>(120)
    private var token=0L
    private var openedAt:Long?=null
    private var closedAt:Long?=null
    private var drainedAt:Long?=null
    private var firstPreview:Long?=null
    private var firstPageThumbnail:Long?=null
    private var allInitialThumbnails:Long?=null
    private var generation=0L
    private var initialGeneration:Long?=null
    private var generationAt:Long?=null
    private var generationFirst:Long?=null
    private var generationAll:Long?=null
    private var expected=0
    private val ready=mutableSetOf<String>()
    private var active=0
    private var peak=0
    private var started=0L
    private var finished=0L
    private var cancelled=0L
    private var moving=false
    private var budget:Long?=null
    private var lastAt:Long?=null
    private fun since(earlier:Long?,later:Long?)=if(earlier!=null&&later!=null&&later>=earlier)later-earlier else null

    fun pageOpen(now:Long,expectedThumbnails:Int=0):Long{
        token++
        openedAt=now;closedAt=null;drainedAt=null
        firstPreview=null;firstPageThumbnail=null;allInitialThumbnails=null
        initialGeneration=null;generationAt=null;generationFirst=null;generationAll=null;expected=0;ready.clear()
        peak=active
        window.clear();moving=false;lastAt=null;budget=null
        if(expectedThumbnails>0)thumbnailGeneration(token,expectedThumbnails,now)
        return token
    }
    fun pageClose(page:Long,now:Long){
        if(page!=token||openedAt==null||closedAt!=null)return
        closedAt=now
        motion(false)
        if(active==0)drainedAt=now
    }
    fun thumbnailGeneration(page:Long,count:Int,now:Long):Long{
        if(page!=token||openedAt==null||closedAt!=null)return -1L
        generation++
        if(initialGeneration==null)initialGeneration=generation
        generationAt=now;generationFirst=null;generationAll=null
        expected=count.coerceIn(0,16);ready.clear()
        return generation
    }
    fun thumbnailReady(page:Long,key:String,gen:Long?,now:Long){
        if(page!=token||openedAt==null||closedAt!=null||generationAt==null||gen!=null&&gen!=generation||
            ready.size>=expected||key.isEmpty()||!ready.add(key))return
        if(firstPageThumbnail==null)firstPageThumbnail=now
        if(generationFirst==null)generationFirst=now
        if(ready.size==expected){
            generationAll=now
            if(initialGeneration==generation)allInitialThumbnails=now
        }
    }
    fun operationStarted(){
        active++;started++;peak=maxOf(active,peak)
        // A task starting after closure must drain before reporting idle again.
        if(closedAt!=null)drainedAt=null
    }
    fun operationFinished(now:Long,wasCancelled:Boolean=false){
        if(active<=0)return
        active--;finished++;if(wasCancelled)cancelled++
        if(active==0&&closedAt!=null)drainedAt=now
    }
    fun motion(enabled:Boolean,targetBudget:Long?=null){
        val valid=targetBudget?.takeIf{it in 1..10_000L}
        if(!enabled){moving=false;lastAt=null;return}
        if(!moving||valid!=budget){
            window.clear();lastAt=null
        }
        moving=true;budget=valid
    }
    fun frame(costMs:Long,at:Long,targetBudget:Long?,isMoving:Boolean){
        if(openedAt!=null&&closedAt!=null)return
        if(firstPreview==null&&openedAt!=null)firstPreview=at+costMs.coerceAtLeast(0)
        if(!isMoving){motion(false);return}
        motion(true,targetBudget?:budget.takeIf{moving})
        val cost=costMs.coerceAtLeast(0)
        val gap=lastAt?.let{at-it}?.takeIf{it>0}
        val b=budget
        val late=b!=null&&(cost>b||gap?.let{it>b*1.5}==true)
        val missed=if(b!=null&&gap!=null)((gap.toDouble()/b).roundToLong()-1).coerceAtLeast(0)else 0
        if(lastAt!=null&&at<lastAt!!){window.clear();lastAt=null}
        if(window.size==120)window.removeFirst()
        window.addLast(Sample(at,cost,late,missed))
        lastAt=at
    }
    fun snapshot():SurfaceAnimationPreviewMeasurementsSnapshot{
        val n=window.size
        val gap=if(n>1)window.last().at-window.first().at else 0
        val sorted=window.map{it.cost}.sorted()
        val fps=if(n>1&&gap>0)(n-1)*1000.0/gap else null
        return SurfaceAnimationPreviewMeasurementsSnapshot(token,openedAt!=null&&closedAt==null,
            since(openedAt,firstPreview),since(openedAt,firstPageThumbnail),since(openedAt,allInitialThumbnails),
            generation,ready.size,expected,since(generationAt,generationFirst),since(generationAt,generationAll),
            active,peak,started,finished,cancelled,since(closedAt,drainedAt),moving,n,fps,
            sorted.takeIf{it.isNotEmpty()}?.average(),sorted.lastOrNull(),
            sorted.takeIf{it.isNotEmpty()}?.get((ceil(n*.95)-1).toInt().coerceIn(0,n-1)),
            window.count{it.late}.toLong(),window.sumOf{it.missed})
    }
}
