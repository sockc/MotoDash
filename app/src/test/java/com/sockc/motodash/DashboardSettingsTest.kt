package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class DashboardSettingsTest {
    @Test fun movesAndHidesWithoutLosingMetrics() {
        val s=DashboardSettings().move(DashMetric.DELTA,-1).toggle(DashMetric.MOS)
        assertEquals(DashMetric.DELTA,s.order.first())
        assertEquals(DashMetric.entries.size,s.order.size)
        assertFalse(DashMetric.MOS in s.visible)
        assertTrue(DashMetric.MOS in s.toggle(DashMetric.MOS).visible)
    }
    @Test fun oldSettingsRestoreMissingAndUnknownFields() {
        val s=DashboardSettings.restore("DELTA,INVALID,DELTA,RANGE","MOS,INVALID",false,true)
        assertEquals(DashMetric.DELTA,s.order.first())
        assertEquals(DashMetric.entries.toSet(),s.order.toSet())
        assertEquals(DashMetric.entries.size,s.order.size)
        assertEquals(setOf(DashMetric.MOS),s.hidden)
        assertFalse(s.autoConnect)
    }
    @Test fun historyIsBoundedAndKeepsMissingValuesNull() {
        var p=emptyList<LivePoint>()
        for(i in 1..500)p=LiveHistory.append(p,LivePoint(i*1000L,null,null,null))
        assertEquals(121,p.size)
        assertEquals(380000L,p.first().at)
        assertNull(p.last().power)
        assertEquals(p,LiveHistory.append(p,LivePoint(499000L,20.0,1.0,75.0)))
    }
    @Test fun historyDoesNotPresentStaleSpeedOrBattery() {
        val d=Dashboard(speed=40.0,gpsAt=1000L)
        assertNull(LiveHistory.sample(d,4001L).speed)
        assertEquals(40.0,LiveHistory.sample(d,4000L).speed!!,0.0)
        assertNull(LiveHistory.sample(d,4000L).power)
    }
}