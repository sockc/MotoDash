package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class Rc7EvidenceTest{
    private fun p(t:Long,ah:Double=100.0,cin:Double=10.0,event:String="",integral:Double?=.0)=
        BatteryLogPoint(t,80.0,0.0,0,75,ah,5,20,21,"4000,4005",event,0.0,"GPS",cin,20.0,ahChange=0.0,integratedAh=integral)
    @Test fun oldReminderCopiesDoNotEraseRealSampleAndOldTickCopiesDoNotIntegrate(){
        val emitted=mutableListOf<CanonicalLogSample>()
        val s=CanonicalLogStream{emitted.add(it)}
        val first=p(1000)
        val real=p(2000,101.0,event="Ah 异常").copy(ahChange=1.0)
        s.accept(first);s.accept(real.copy(event="",ahChange=null,integratedAh=null));s.accept(real)
        s.accept(p(2400,101.0,event="自定义低续航提醒",integral=null).copy(speed=null,source="",ahChange=null))
        s.accept(p(3000,101.0))
        s.finish()
        assertEquals(3,emitted.size);assertEquals(0,s.conflicts)
        assertEquals(real.integratedAh,emitted[1].point.integratedAh)
        assertEquals(real.ahChange,emitted[1].point.ahChange)
        assertEquals(listOf(1000L,2000L,3000L),emitted.map{it.point.at})
    }
    @Test fun realContradictionsStillRejected(){
        val results=mutableListOf<CanonicalLogSample>();val s=CanonicalLogStream{results.add(it)}
        s.accept(p(1000));s.accept(p(2000));s.accept(p(2000,101.0,event="Ah 异常"));s.accept(p(3000));s.finish()
        assertEquals(1,s.conflicts);assertEquals(listOf(1000L,3000L),results.map{it.point.at});assertTrue(results.last().breakBefore)
    }
    @Test fun exactObservedPointUsesSamplerTimestampAndIntegral(){
        val b=Battery(80.0,0.0,75,135.0,100.0,0,listOf(4000,4005),listOf(20),21,20,0L,0L,0,1,1)
        val s=BatteryLogSampler()
        s.step("pack",1000,2000,b,null,false)
        val rows=s.step("pack",2000,3000,b.copy(remaining=101.0,soc=76),null,false)
        val observed=s.observedPoint("pack",2000)!!
        val raw=rows.first{it.event=="Ah 异常"}
        assertEquals(raw.copy(event=""),observed)
        assertNull(s.observedPoint("other",2000));assertNull(s.observedPoint("pack",1999))
    }
    @Test fun groupTotalsUseSelectedEventIntervalsAndFormula(){
        val b=BatteryAnomalyBuilder(HistoryWindow(0,10000))
        b.accept(p(1000));b.accept(p(2000,101.0,event="Ah 异常"))
        b.accept(p(3000,101.0));b.accept(p(4000,102.0,event="Ah 异常"))
        val group=b.result().single()
        val left=CorrectionTotals.from(listOf(group.copy(selection=HistoryWindow(0,2500))))
        val right=CorrectionTotals.from(listOf(group.copy(selection=HistoryWindow(2501,10000))))
        assertEquals(1.0,left.net,1e-8);assertEquals(1.0,right.net,1e-8)
        assertEquals(group.correctionAh!!,left.net+right.net,1e-8)
        assertEquals(group.eventDeltaAh!!-group.integratedAh!!,group.correctionAh!!,1e-8)
    }
    @Test fun lowSocMatchesCarAndHomeWithoutCustomAlerts(){
        val b=Battery(76.0,0.0,9,135.0,12.15,0,listOf(3800,3805),listOf(20),21,20,0L,0L,0,1,1)
        assertEquals("warning",UnifiedBatteryStatus.state(Dashboard(active=true),b))
        assertTrue(HomePresentation.active(b,emptySet()).any{it.title=="低电量提示"})
        assertEquals("waiting",UnifiedBatteryStatus.state(Dashboard(active=true),null))
        assertTrue(HomePresentation.active(null,emptySet()).isEmpty())
    }
}
