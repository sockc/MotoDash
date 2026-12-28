package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class HomePresentationTest{
    @Test fun offlineCannotClaimCurrentProtectionAndLiveFlagsKeepTheirSeverity(){
        val b=Battery(80.0,0.2,75,135.0,101.0,16,listOf(4000,4005),listOf(14),15,14,2L,16L,0,1,1)
        assertTrue(HomePresentation.active(null,setOf(Reminder.DELTA)).isEmpty())
        val rows=HomePresentation.active(b,setOf(Reminder.DELTA))
        assertTrue(rows.first().title.startsWith("保护·"))
        assertEquals(MetricTone.RED,rows.first().tone)
        assertTrue(rows.any{it.title.startsWith("告警·")&&it.tone==MetricTone.ORANGE})
        assertTrue(rows.any{it.title==Reminder.DELTA.label&&it.detail.contains("5 mV")})
    }
    @Test fun historyKeepsExactOriginalEventIdentityAndPackScope(){
        val p=BatteryLogPoint(1000L,84.22,0.0,0,99,131.472,9,23,27,"4211","SOC/Ah 跳变",ahChange=3.528,integratedAh=0.0)
        val raw=listOf(p,p.copy(event="跳变前"),p.copy(at=700L,event="BMS 首次观察 保护·总压过压"),p.copy(at=800L,event="BMS 首次观察 保护·总压过压"))
        val custom=listOf(AlarmEvent("other",1200L,Reminder.DELTA,50,40),AlarmEvent("pack",1100L,Reminder.SOC,19,20))
        val rows=HomePresentation.recent("pack",raw,custom,HistoryWindow(0,2000))
        assertEquals(2,rows.size)
        assertEquals(EventFocus.of("pack",1100L,"SOC",Reminder.SOC.label),rows[0].focus)
        assertEquals(EventFocus.of("pack",1000L,p.event),rows[1].focus)
        assertTrue(rows[1].detail.contains("3.528 Ah"))
        assertTrue(rows.all{it.tone==MetricTone.MUTED})
    }
    @Test fun todayTotalsRespectPackAndExistingSessionStats(){
        val start=1700000000000L
        val r=SessionRecord("one","pack",SessionKind.RIDE,start,start+60000,seconds=60.0,km=2.0,dischargeWh=70.0,chargeWh=10.0,startSoc=80,maxDelta=6,maxTemp=20)
        val foreign=r.copy(id="other",pack="else")
        val charge=r.copy(id="charge",kind=SessionKind.CHARGE)
        val result=HomePresentation.rideTotals(listOf(r,foreign,charge),"pack",start+60000)
        assertEquals(listOf(r),result.first)
        assertEquals(SessionStats.totals(listOf(r)),result.second)
        assertEquals(30.0,result.second.whPerKm!!,0.001)
    }
}
