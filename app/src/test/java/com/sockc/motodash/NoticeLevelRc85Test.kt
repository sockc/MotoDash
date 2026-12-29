package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class NoticeLevelRc85Test {
    private fun row(pack:String,t:Long,e:String,session:String?=null):NoticeEntry {
        val p=BatteryLogPoint(t,76.68,-12.5,-958,66,89.022,6,16,18,"3834",e)
        return requireNotNull(NoticeRules.raw(pack,p,session))
    }
    @Test fun legacyCounterAndNormalCompensationNeverCountAsUnread() {
        val old=row("p",1000,"BMS 离线计数差 +0.026 Ah · 充入来源未知")
        val normal=row("p",2000,"正常计数补偿 · 充入 +0.026 Ah","s")
        val reset=row("p",3000,"BMS 累计计数器重置/回退")
        val anomaly=row("p",4000,"BMS 计数变化异常 · 待核对")
        val protection=row("p",5000,"BMS 触发 保护·单体过压")
        assertEquals(NoticeLevel.DATA,old.level)
        assertEquals(NoticeLevel.DATA,normal.level)
        assertEquals(NoticeLevel.DATA,reset.level)
        assertEquals(NoticeLevel.WARNING,anomaly.level)
        assertEquals(NoticeLevel.SEVERE,protection.copy(classifiedLevel=NoticeLevel.DATA).level)
        assertEquals(2,NoticeState(true,listOf(old,normal,reset,anomaly,protection)).unread)
        assertEquals(1,NoticeState(true,listOf(protection.copy(read=true))).severe)
    }
    @Test fun compensationGroupRequiresExactSessionAndPackAndKeepsAliases() {
        val a=row("p",1000,"正常计数补偿 · 充入 +0.026 Ah","s")
        val b=row("p",2000,"正常计数补偿 · 充入 +0.011 Ah","s")
        val otherPack=row("q",2000,b.event!!,"s")
        val otherSession=row("p",3000,b.event!!,"s2")
        assertEquals(a,NoticeRules.grouping(listOf(a),b))
        assertNull(NoticeRules.grouping(listOf(a),otherPack))
        assertNull(NoticeRules.grouping(listOf(a),otherSession))
        assertNull(NoticeRules.grouping(listOf(a),b.copy(sessionId=null)))
        val normalized=NoticeProjection.normalize(listOf(a,b.copy(mergedInto=a.id),otherPack.copy(mergedInto=a.id)))
        assertEquals(a.id,normalized.single{it.id==b.id}.mergedInto)
        assertNull(normalized.single{it.id==otherPack.id}.mergedInto)
        assertEquals(2,NoticeState(true,normalized).visibleRows.size)
    }
    @Test fun homeIgnoresCounterRecordsButNotProtection() {
        val p=BatteryLogPoint(1000,76.68,-12.5,-958,66,89.022,6,16,18,"3834","BMS 离线计数差 +0.026 Ah")
        val alerts=HomePresentation.recent("p",listOf(p,p.copy(at=2000,event="BMS 触发 保护·单体过压")),emptyList(),HistoryWindow(0,3000))
        assertEquals(listOf("BMS 触发 保护·单体过压"),alerts.map{it.title})
    }
}
