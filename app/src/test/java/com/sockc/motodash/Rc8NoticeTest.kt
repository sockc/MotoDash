package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class Rc8NoticeTest{
    @Test fun unknownBmsWarningUsesSameRawTransitionAndNoticeAsHome(){
        val normal=Battery(80.0,0.0,75,135.0,100.0,0,listOf(4000,4005),listOf(20),21,20,0L,0L,0,1,1)
        val b=normal.copy(warning=Long.MIN_VALUE)
        val warning=UnifiedBatteryStatus.reported(b).single()
        assertTrue(warning.startsWith("告警·"));assertTrue(HomePresentation.active(b,emptySet()).any{it.title==warning})
        val s=BatteryLogSampler()
        s.step("pack",1000,1000,normal,null,false)
        val a=s.step("pack",2000,2000,b,null,false).single{it.event.startsWith("BMS 触发")}
        assertEquals(NoticeKind.WARNING,NoticeRules.raw("pack",a)?.kind)
        val recovery=s.step("pack",3000,3000,normal,null,false).single{it.event.startsWith("BMS 恢复")}
        assertTrue(NoticeRules.raw("pack",recovery)!!.recovery)
    }
    @Test fun lowSocLegacyAndCustomAreOneActiveEpisodeAndPacksDoNotMerge(){
        val a=NoticeEntry.of("a",1000,NoticeKind.SOC_LOW,"低电量提示","9%",activeKey="builtin_low_soc")
        val b=NoticeEntry.of("a",2000,NoticeKind.SOC_LOW,"低电量","9%",activeKey="SOC")
        val c=NoticeEntry.of("b",2000,NoticeKind.SOC_LOW,"低电量","9%",activeKey="SOC")
        val rows=NoticeProjection.normalize(listOf(b,c,a))
        assertEquals(setOf(a.id,c.id),rows.filter{it.open}.map{it.id}.toSet())
        assertEquals(a.id,rows.first{it.id==b.id}.mergedInto)
        assertTrue(NoticeRules.matchingActive(rows,b))
        assertEquals("SOC",rows.first{it.id==a.id}.activeKey)
    }
    @Test fun orphanCrossPackAndCycleAliasesRemainVisible(){
        fun row(pack:String,t:Long)=NoticeEntry.of(pack,t,NoticeKind.JUMP,"容量变化","原始事件",event="Ah 异常")
        val a=row("a",1000);val b=row("a",2000);val c=row("b",3000);val d=row("a",4000)
        val cycle=NoticeProjection.normalize(listOf(a.copy(mergedInto=b.id),b.copy(mergedInto=a.id),c.copy(mergedInto=a.id),d.copy(mergedInto="missing")))
        assertTrue(cycle.all{it.mergedInto==null})
        val flat=NoticeProjection.normalize(listOf(a,b.copy(mergedInto=a.id),d.copy(mergedInto=b.id)))
        assertEquals(a.id,flat.first{it.id==d.id}.mergedInto)
        assertEquals(listOf(a.id),NoticeState(true,flat).visibleRows.map{it.id})
    }
}
