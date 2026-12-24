package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceProbeLayoutTest{
    @Test fun missingSurfaceAndFallback(){
        assertNull(SurfaceProbeLayout.calculate(0,480,160,null,null))
        val r=SurfaceProbeLayout.calculate(800,480,160,null,null)!!
        assertEquals(ProbeRect(80,48,720,432),r.bounds)
        assertTrue(r.wide)
    }
    @Test fun hostAreasRespected(){
        val r=SurfaceProbeLayout.calculate(800,480,160,ProbeRect(390,20,800,440),ProbeRect(410,0,780,480))!!
        assertEquals(ProbeRect(410,20,780,440),r.bounds)
        assertFalse(r.wide)
        assertNull(SurfaceProbeLayout.calculate(800,480,160,ProbeRect(0,0,300,480),ProbeRect(400,0,800,480)))
    }
    @Test fun actualRc2HostAreas(){
        val split=ProbeRect(291,31,620,388)
        val full=ProbeRect(11,78,629,399)
        val compact=SurfaceProbeLayout.calculate(640,410,140,split,split)!!
        val wide=SurfaceProbeLayout.calculate(640,410,140,full,full)!!
        assertFalse(compact.wide);assertEquals(329,compact.bounds.width);assertEquals(357,compact.bounds.height)
        assertTrue(wide.wide);assertEquals(618,wide.bounds.width);assertEquals(321,wide.bounds.height)
        assertEquals(split,compact.bounds);assertEquals(full,wide.bounds)
    }
    @Test fun reclaimOnlyExplicitVisibleTopBand(){
        val stable=ProbeRect(11,78,629,399)
        val visible=ProbeRect(11,26,629,399)
        val expanded=SurfaceProbeLayout.calculate(640,410,140,visible,stable)!!
        assertEquals(stable,expanded.bounds)
        assertEquals(ProbeRect(11,26,629,78),expanded.topBand)
        assertNull(SurfaceProbeLayout.calculate(640,410,140,stable,stable)!!.topBand)
        assertNull(SurfaceProbeLayout.calculate(640,410,140,null,stable)!!.topBand)
        assertNull(SurfaceProbeLayout.calculate(640,410,140,ProbeRect(11,65,629,399),stable)!!.topBand)
    }
    @Test fun compactMetricsFitMeasuredDevice(){
        assertTrue(SurfaceProbeLayout.showCompactTrip(329,334,140))
        assertFalse(SurfaceProbeLayout.showCompactTrip(200,190,160))
        assertEquals(22,SurfaceProbeLayout.statusHeight(357,140))
        assertTrue(SurfaceProbeLayout.statusHeight(80,140)<=8)
    }
    @Test fun exactCalibratedFullAndSplit(){
        val wide=ProbeRect(11,162,629,399);val split=ProbeRect(291,87,620,388)
        fun plan(r:ProbeRect,on:Boolean=true,api:Int=7,native:Boolean=true)=SurfaceExpansion.plan(
            SurfaceProbeLayout.calculate(640,410,140,r,r)!!,640,410,140,r,r,api,native,on)
        assertEquals(ProbeRect(11,106,629,399),plan(wide).body)
        assertEquals("calibrated-wide",plan(wide).mode)
        assertNull(plan(wide).statusBand)
        assertEquals(split,plan(split).body)
        assertEquals(ProbeRect(481,27,614,71),plan(split).statusBand)
        assertEquals("calibrated-compact-status",plan(split).mode)
        assertEquals(wide,plan(wide,false).body)
        assertNull(plan(split,false).statusBand)
        assertEquals(wide,plan(wide,true,8).body)
        assertEquals(wide,plan(wide,true,7,false).body)
        val changed=ProbeRect(11,163,629,399)
        assertEquals(changed,plan(changed).body)
    }
    @Test fun compactStatusFollowsEitherSideAndRowsMatch(){
        val left=ProbeRect(20,87,349,388)
        val right=ProbeRect(291,87,620,388)
        for(r in listOf(left,right)){
            val layout=SurfaceProbeLayout.calculate(640,410,140,r,r)!!
            val plan=SurfaceExpansion.plan(layout,640,410,140,r,r,7,true,true)
            assertEquals(r,plan.body)
            val band=plan.statusBand!!
            assertTrue(band.left>=r.left+(r.width*.58f).toInt())
            assertTrue(band.right<=r.right)
            assertTrue(band.bottom<r.top)
            val rows=CompactDashboardLayout.rows(r.top.toFloat(),r.bottom-5f,5f,true)
            assertEquals(rows.statTop+rows.rowHeight+5f,rows.tripTop!!,.01f)
            assertEquals(rows.tripTop!!+rows.rowHeight+5f,rows.capacityTop,.01f)
            assertTrue(rows.gaugeBottom-r.top>r.height*.55f)
        }
    }
    @Test fun expandedGridUsesEqualRowsAndReliableValueBaselines(){
        for(count in 1..4){
            val rows=SurfaceMetricGrid.rows(111f,394f,5f,count,162)
            assertTrue(rows.height>0)
            assertTrue(rows.top+rows.height*.78f>=161.99f)
            assertEquals(394f,rows.rowTop(count-1)+rows.height,.01f)
            for(i in 1 until count)assertEquals(rows.height+rows.gap,rows.rowTop(i)-rows.rowTop(i-1),.01f)
        }
        val safe=SurfaceMetricGrid.rows(165f,394f,5f,4,162)
        assertEquals(165f,safe.top,.01f)
    }
    @Test fun hostVisibleBandWorksWithoutCalibration(){
        val stable=ProbeRect(11,162,629,399);val visible=ProbeRect(11,106,629,399)
        val l=SurfaceProbeLayout.calculate(640,410,140,visible,stable)!!
        val p=SurfaceExpansion.plan(l,640,410,140,visible,stable,7,true,false)
        assertEquals(visible,p.body)
        assertEquals("host-visible",p.mode)
        assertNull(p.statusBand)
    }
    @Test fun diagnosticSnapshotsIndependent(){
        val a=SurfaceSavedReports().withReport("wide","full A").withReport("compact","split A")
        val b=a.withReport("wide","full B").withReport("—","invalid")
        assertEquals("full B",b.wide)
        assertEquals("split A",b.compact)
        assertTrue(b.report().contains("full B"))
        assertTrue(b.report().contains("split A"))
    }
    @Test fun dpiAndUnexpectedBounds(){
        assertFalse(SurfaceProbeLayout.calculate(1000,480,320,ProbeRect(0,0,1000,480),null)!!.wide)
        assertEquals(ProbeRect(0,0,800,480),SurfaceProbeLayout.calculate(800,480,160,ProbeRect(-20,-20,900,520),null)!!.bounds)
    }
}

