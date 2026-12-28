package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class EventInspector024Test{
    private fun point(at:Long,remaining:Double=10.0,cin:Double=5.0,event:String="")=
        BatteryLogPoint(at,84.2,0.0,0,96,remaining,9,23,27,"4210,4209",event,cumIn=cin,cumOut=1.0,integratedAh=0.0)
    @Test fun exactIdentityAndDefaults(){
        val focus=EventFocus.of("pack",600000,"SOC/Ah 跳变")
        assertEquals(HistoryWindow(300000,900000),focus.window(5))
        assertEquals(BatteryHistoryMetric.REMAIN,focus.metric)
        assertEquals(BatteryHistoryMetric.SOC,focus.comparison)
        assertEquals(SharedEvidence.eventId("pack",600000,"SOC/Ah 跳变"),focus.id)
        assertEquals(BatteryHistoryMetric.DELTA,EventFocus.of("pack",600000,"DELTA").metric)
        assertEquals(BatteryHistoryMetric.TEMP,EventFocus.of("pack",600000,"BMS 触发 告警·充电高温").metric)
    }
    @Test fun exactAndAdjacentEvidence(){
        val b=EventEvidenceBuilder(10000)
        val stream=CanonicalLogStream(b::accept)
        stream.accept(point(9000));stream.accept(point(10000,11.0,event="Ah 异常"))
        stream.accept(point(10000,11.0,event="跳变后"));stream.accept(point(11000,11.0));stream.finish()
        val r=b.result()
        assertEquals(9000L,r.before!!.at);assertEquals(10000L,r.exact!!.at);assertEquals(11000L,r.after!!.at)
        assertTrue(r.adjacent);assertEquals(0.0,r.counterIn!!,0.0)
    }
    @Test fun conflictingOrMissingTimeIsNotReconstructed(){
        val b=EventEvidenceBuilder(10000)
        val stream=CanonicalLogStream(b::accept)
        stream.accept(point(8000));stream.accept(point(10000));stream.accept(point(10000,11.0))
        stream.accept(point(11000));stream.finish()
        val r=b.result()
        assertNull(r.exact);assertFalse(r.adjacent);assertNull(r.counterIn)
        assertEquals(11000L,r.after!!.at)
    }
    @Test fun reconnectAndCounterResetDoNotInventDelta(){
        val b=EventEvidenceBuilder(10000)
        b.accept(CanonicalLogSample(point(9000),false,false))
        b.accept(CanonicalLogSample(point(10000,cin=0.0),true,true))
        assertFalse(b.result().adjacent);assertNull(b.result().counterIn)
        val chart=BatteryTraceBuilder(HistoryWindow(8000,12000),listOf(BatteryHistoryMetric.VOLTAGE))
        chart.accept(point(9000));chart.accept(point(10000),true)
        assertTrue(chart.result().traces.first().dots.last().breakBefore)
    }
}
