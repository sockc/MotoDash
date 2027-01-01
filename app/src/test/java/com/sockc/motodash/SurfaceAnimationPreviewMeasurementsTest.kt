package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceAnimationPreviewMeasurementsTest{
    @Test fun pageAndGenerationTimingIsMonotonicAndNotFabricated(){
        val m=SurfaceAnimationPreviewMeasurements()
        val token=m.pageOpen(100)
        val generation=m.thumbnailGeneration(token,3,105)
        m.frame(8,120,null,false)
        m.thumbnailReady(token,"HALO",generation,130)
        m.thumbnailReady(token,"HALO",generation,140) // duplicate is not another ready tile
        m.thumbnailReady(token,"FX",generation-1,145) // stale generation ignored
        assertEquals(1,m.snapshot().thumbnailsReady)
        assertNull(m.snapshot().pageAllInitialThumbnailsMs)
        m.thumbnailReady(token,"FX",generation,150)
        m.thumbnailReady(token,"DIGITAL",generation,180)
        val result=m.snapshot()
        assertEquals(28L,result.pageFirstPreviewMs)
        assertEquals(30L,result.pageFirstThumbnailMs)
        assertEquals(80L,result.pageAllInitialThumbnailsMs)
        assertEquals(25L,result.firstThumbnailMs)
        assertEquals(75L,result.allThumbnailsMs)
        assertEquals(0,result.frameSamples) // static preview is not a moving frame
        assertNull(result.renderedFps)
        val next=m.thumbnailGeneration(token,1,200)
        m.thumbnailReady(token,"FX",generation,201)
        assertEquals(0,m.snapshot().thumbnailsReady)
        m.thumbnailReady(token,"FX",next,215)
        assertEquals(15L,m.snapshot().allThumbnailsMs)
        assertEquals(80L,m.snapshot().pageAllInitialThumbnailsMs)
    }
    @Test fun measuredDrawCadenceAndLateSlotsUseActualEvents(){
        val m=SurfaceAnimationPreviewMeasurements()
        m.pageOpen(80)
        m.motion(true,50)
        m.frame(10,100,50,true)
        m.frame(55,150,50,true)
        m.frame(20,250,50,true)
        val result=m.snapshot()
        assertEquals(3,result.frameSamples)
        assertEquals(13.3333,result.renderedFps!!,0.001)
        assertEquals(28.3333,result.meanFrameMs!!,0.001)
        assertEquals(55L,result.maxFrameMs)
        assertEquals(55L,result.p95FrameMs)
        assertEquals(2L,result.lateDraws)
        assertEquals(1L,result.estimatedMissedTargets)
        m.motion(false)
        assertFalse(m.snapshot().moving)
        m.frame(7,900,null,false)
        assertEquals(3,m.snapshot().frameSamples)
        // Resume starts a fresh cadence window; the paused interval is not a missed-frame count.
        m.motion(true,50)
        m.frame(10,2000,50,true)
        assertEquals(1,m.snapshot().frameSamples)
        assertEquals(0L,m.snapshot().estimatedMissedTargets)
        assertNull(m.snapshot().renderedFps)
    }
    @Test fun windowBoundAndPercentileAreIndependentOfOlderFrames(){
        val m=SurfaceAnimationPreviewMeasurements()
        m.pageOpen(10)
        for(i in 1..140)m.frame(i.toLong(),10L+i*50,50,true)
        val result=m.snapshot()
        assertEquals(120,result.frameSamples)
        assertEquals(20.0,result.renderedFps!!,0.001)
        assertEquals(80.5,result.meanFrameMs!!,0.001)
        assertEquals(140L,result.maxFrameMs)
        assertEquals(134L,result.p95FrameMs)
        assertEquals(0L,result.estimatedMissedTargets)
    }
    @Test fun closureWaitsForAllOutstandingOperationsAndRejectsStalePageCallbacks(){
        val m=SurfaceAnimationPreviewMeasurements()
        val token=m.pageOpen(10)
        m.operationStarted();m.operationStarted()
        m.pageClose(token,100)
        assertFalse(m.snapshot().pageVisible)
        assertEquals(2,m.snapshot().activeOperations)
        assertNull(m.snapshot().drainAfterCloseMs)
        m.operationFinished(120,true)
        assertNull(m.snapshot().drainAfterCloseMs)
        m.operationFinished(145,false)
        val result=m.snapshot()
        assertEquals(0,result.activeOperations)
        assertEquals(45L,result.drainAfterCloseMs)
        assertEquals(2L,result.operationsStarted)
        assertEquals(2L,result.operationsFinished)
        assertEquals(1L,result.operationsCancelled)
        val next=m.pageOpen(150)
        m.pageClose(token,151)
        assertTrue(next!=token&&m.snapshot().pageVisible)
        assertNull(m.snapshot().drainAfterCloseMs)
    }
}
