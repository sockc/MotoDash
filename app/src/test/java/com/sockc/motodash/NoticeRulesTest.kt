package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class NoticeRulesTest{
    @Test fun rawIdentityPriorityAndRecovery(){
        val p=BatteryLogPoint(1000,84.22,0.0,0,99,131.4,9,23,27,"4211","BMS 首次观察 保护·单体过压")
        val first=NoticeRules.raw("pack",p)!!
        assertEquals(NoticeKind.PROTECT,first.kind)
        assertTrue(first.open)
        assertEquals(EventFocus.of("pack",1000,p.event,first.title),first.focus)
        val same=NoticeRules.raw("pack",p.copy(at=2000))!!
        assertTrue(NoticeRules.matchingActive(listOf(first),same))
        val recovery=NoticeRules.raw("pack",p.copy(at=3000,event="BMS 恢复 保护·单体过压"))!!
        assertTrue(recovery.recovery)
        assertFalse(recovery.open)
        assertFalse(NoticeRules.matchingActive(listOf(first),recovery))
    }
    @Test fun sampleEvidenceAndCooldownDoNotInventValues(){
        val p=BatteryLogPoint(1000,84.22,0.0,0,99,131.4,9,23,27,"4211","SOC/Ah 跳变",ahChange=3.528,integratedAh=0.0)
        val a=NoticeRules.raw("pack",p)!!.copy(lastSystemAt=1000)
        val b=NoticeRules.raw("pack",p.copy(at=2000))!!
        assertTrue(a.detail.contains("3.528 Ah"))
        assertEquals(a,NoticeRules.grouping(listOf(a),b))
        assertFalse(NoticeRules.eligibleSystem(60,2000,listOf(a),b))
        assertTrue(NoticeRules.eligibleSystem(60,61000,listOf(a),b))
        assertNull(NoticeRules.raw("pack",p.copy(event="跳变前")))
        assertNull(NoticeRules.raw("pack",p.copy(event="连接/恢复")))
        assertEquals(NoticeKind.COUNTER,NoticeRules.raw("pack",p.copy(event="BMS 累计计数器重置/回退"))!!.kind)
    }
    @Test fun sessionPhaseHasStableIdAndNoFalseFullClaim(){
        val r=SessionRecord("id","pack",SessionKind.CHARGE,1000,32000,seconds=30.0,chargeAh=.1,chargeWh=8.0,startSoc=60,endSoc=61,maxTemp=20,maxDelta=5)
        val a=NoticeRules.session(r,NoticeKind.CHARGE_END)
        val b=NoticeRules.session(r.copy(end=50000),NoticeKind.CHARGE_END)
        assertEquals(a.id,b.id)
        assertEquals("id",a.sessionId)
        assertTrue(a.detail.contains("不代表已充满"))
        assertNotEquals(a.id,NoticeRules.session(r,NoticeKind.CHARGE_START).id)
    }
    @Test fun customDurationReusesReminderEngine(){
        val p=RidePreferences(alerts=true)
        val b=DemoEngine.sample(DemoScene.LOW,0,p).battery
        val e=ReminderEngine()
        val limits=mapOf(Reminder.SOC to 10000L)
        for(i in 0 until 10)assertTrue(e.step(i*1000L,b,p,limits).raised.isEmpty())
        assertEquals(setOf(Reminder.SOC),e.step(10000,b,p,limits).raised)
        assertTrue(e.step(11000,b,p,limits).raised.isEmpty())
    }
}
