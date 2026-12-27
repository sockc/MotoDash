package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class DynamicRangeCurveTest{
    @Test fun stableTwoComponentReleaseAndCandidateUpgrade(){
        assertEquals(true,ReleaseVersion.newer("0.15.9-RC3","v0.16"))
        assertEquals(false,ReleaseVersion.newer("0.16","v0.16.0"))
        assertEquals(true,ReleaseVersion.newer("0.16","v0.16.1"))
        assertNull(ReleaseVersion.newer("0.16","v0.16-rc1"))
    }
    @Test fun accelerationAndRegenerationAllocateWithoutDuplicateEnergy(){
        val a=EnergySample("a",SpeedSource.GPS,1000,20.0,2000.0)
        val b=a.copy(at=2000,speed=60.0,power=-1000.0)
        val parts=RangeSegments.slices(a,b)
        assertEquals(listOf(20,30,40,50,60),parts.map{it.second})
        assertEquals(40.0/3600,parts.sumOf{it.first.km},1e-10)
        assertEquals(500.0/3600,parts.sumOf{it.first.wh},1e-10)
        assertTrue(parts.last().first.wh<0)
        assertTrue(RangeSegments.slices(a,b.copy(at=4000)).isEmpty())
        assertTrue(RangeSegments.slices(a,b.copy(source=SpeedSource.FUSED)).isEmpty())
        assertTrue(RangeSegments.slices(a.copy(speed=0.0),b.copy(speed=0.0)).isEmpty())
        val decel=RangeSegments.slices(b.copy(at=1000),a.copy(at=2000))
        assertEquals(40.0/3600,decel.sumOf{it.first.km},1e-10)
        assertEquals(500.0/3600,decel.sumOf{it.first.wh},1e-10)
    }
    @Test fun preservesOldBinsAndMergesAcrossSources(){
        val wall=1000000000L
        val old=RangeProfile(mapOf(60 to SpeedBin(2.0,100.0,wall)))
        val newer=RangeProfile(mapOf(60 to SpeedBin(3.0,120.0,wall),70 to SpeedBin(.3,21.0,wall)))
        val merged=DynamicRange.merge(listOf(old,newer),emptyList(),wall)
        assertEquals(44.0,merged.bins[60]!!.consumption!!,0.0001)
        assertEquals(70.0,merged.bins[70]!!.referenceConsumption!!,0.0001)
        assertNull(merged.bins[70]!!.consumption)
        assertEquals(50.0,DynamicRange.overall(merged,50.0).consumption!!,0.0001)
    }
    @Test fun safeRealGeometry(){
        val full=ProbeRect(11,162,629,399);val split=ProbeRect(20,87,349,388)
        for((r,a) in listOf(full to CurveArrangement.WIDE,split to CurveArrangement.COMPACT_STACK,ProbeRect(0,0,410,280) to CurveArrangement.COMPACT_SIDE)){
            val slots=SurfaceCurveModel.layout(r)
            assertEquals(a,slots.arrangement)
            for(rect in listOf(slots.core,slots.chart,slots.footer)){assertTrue(rect.usable);assertEquals(rect,rect.intersect(r))}
            assertEquals(slots.core.width*slots.core.height+slots.chart.width*slots.chart.height+slots.footer.width*slots.footer.height,r.width*r.height)
        }
    }
    private fun point(t:Long,speed:Double?,power:Double?)=LiveDetailPoint(t,t,speed,power,null,null,null,null,null,null,null)
    @Test fun curveHasIndependentGapsAndSignedZero(){
        val ps=listOf(point(1000,20.0,2.0),point(2000,22.0,null),point(3000,24.0,-1.0),point(7000,30.0,5.0))
        assertEquals(listOf(1,1,1),SurfaceCurveModel.runs(ps,LiveMetric.POWER,7000,60).map{it.size})
        assertEquals(listOf(3,1),SurfaceCurveModel.runs(ps,LiveMetric.SPEED,7000,60).map{it.size})
        val scale=SurfaceCurveModel.scale(LiveMetric.POWER,listOf(-3.2,12.0),false,120,10)
        assertTrue(scale.first<=-3.2&&scale.second>=12.0)
    }
    @Test fun expiredLiveReadsDoNotBecomeOfflineSnapshotUnlessExplicit(){
        val s=WebDashboardSnapshot(40.0,100,3.0,100,80,150.0,10,80.0,40.0,100.0,135.0,20,25,10.0,40.0,emptyList(),"online",false)
        val t=SurfaceTelemetry();t.update(s,1000);assertNull(t.frame(1200)!!.snapshot.range)
        t.update(s.copy(state="waiting",power=null,rangeSnapshotAt=1234L),1300)
        val frame=t.frame(1500)!!.snapshot
        assertEquals(150.0,frame.range!!,0.001);assertNull(frame.power);assertNull(frame.soc)
    }
}
