package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class BatteryHistoryPresentationTest {
    private fun p(at:Long,v:Double,event:String="",speed:Double?=null)=BatteryLogPoint(at,v,1.0,80,80,100.0,5,20,22,"4000,4005",event,speed)
    @Test fun rangeExtremaAndGapRetainRealSamples(){
        val samples=listOf(p(1000,80.0),p(2000,81.0),p(3000,79.0),p(4000,80.1),p(80000,82.0,"连接/恢复"),p(81000,81.5))
        val builder=BatteryTraceBuilder(HistoryWindow(0,100000),listOf(BatteryHistoryMetric.VOLTAGE),1)
        samples.forEach{builder.accept(it)}
        val result=builder.result()
        assertEquals(6,result.sampleCount)
        val trace=result.traces.single()
        assertEquals(79.0,trace.dots.minOf{it.value},0.0)
        assertEquals(82.0,trace.dots.maxOf{it.value},0.0)
        assertTrue(trace.dots.single{it.at==80000L}.breakBefore)
        assertTrue(trace.dots.all{dot->samples.any{it.at==dot.at&&it.voltage==dot.value}})
    }
    @Test fun duplicateEventSnapshotsCountOnceAndMissingSpeedBreaks(){
        val b=BatteryTraceBuilder(HistoryWindow(0,10000),listOf(BatteryHistoryMetric.SPEED))
        b.accept(p(1000,80.0,speed=10.0));b.accept(p(1000,80.0,"BMS 首次观察 告警·压差",10.0))
        b.accept(p(2000,80.0));b.accept(p(3000,80.0,speed=20.0))
        val r=b.result();assertEquals(3,r.sampleCount)
        assertEquals(2,r.traces.single().samples)
        assertTrue(r.traces.single().dots.last().breakBefore)
    }
    @Test fun firstObservationGroupingDoesNotMergeConfirmedEvents(){
        val rows=listOf(p(1,80.0,"BMS 首次观察 告警·压差"),p(2,80.0,"BMS 首次观察 告警·压差"),
            p(3,80.0,"BMS 触发 告警·压差"),p(4,80.0,"BMS 恢复 告警·压差"),p(5,80.0,"连接/恢复"))
        val groups=BatteryHistoryEvents.groups(rows)
        assertEquals(4,groups.size);assertEquals(5,groups.sumOf{it.size})
        assertEquals(1,rows.count{BatteryHistoryEvents.confirmed(it.event)})
        assertEquals("BMS告警",BatteryHistoryEvents.type(rows.first().event))
        assertEquals("连接",BatteryHistoryEvents.type(rows.last().event))
    }
    @Test fun rangeAndCsvPreserveTimeAndPrecision(){
        val w=HistoryWindow.dates("2026-12-25","2026-12-25",ZoneId.of("Asia/Shanghai"))!!
        assertEquals(86400000L,w.to-w.from+1)
        assertNull(HistoryWindow.dates("2026-12-26","2026-12-25"))
        assertEquals(4.005,BatteryHistoryMetric.MAX.value(p(1000,80.0))!!,0.000001)
        assertNull(BatteryHistoryMetric.SPEED.value(p(1000,80.0)))
        assertEquals("\"a,\"\"b\"",csvCell("a,\"b"))
    }
    @Test fun thinnedLongRangeIsBoundedEvenWithManyMissingSpeedIntervals(){
        val builder=BatteryTraceBuilder(HistoryWindow(0,10000000),listOf(BatteryHistoryMetric.SPEED),10)
        for(i in 0..9999)builder.accept(p(i*1000L,80.0,speed=if(i%2==0)20.0 else null))
        val r=builder.result().traces.single()
        assertEquals(5000,r.samples)
        assertTrue(r.dots.size<=40)
        assertTrue(r.dots.drop(1).all{it.breakBefore})
    }
}
