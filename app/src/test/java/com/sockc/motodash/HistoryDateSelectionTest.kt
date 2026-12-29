package com.sockc.motodash

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class HistoryDateSelectionTest{
    @Test fun dayMonthYearAndAllShiftRespectCalendarBoundaries(){
        val leap=LocalDate.of(2024,2,29)
        assertEquals(LocalDate.of(2024,3,1),HistoryDateSelection.day(leap).shifted(1).from)
        assertEquals(LocalDate.of(2024,2,28),HistoryDateSelection.day(leap).shifted(-1).from)
        val feb=HistoryDateSelection.month(LocalDate.of(2024,2,12))
        assertEquals(LocalDate.of(2024,2,1),feb.from)
        assertEquals(leap,feb.to)
        assertEquals(LocalDate.of(2024,3,31),feb.shifted(1).to)
        assertEquals(LocalDate.of(2024,1,31),feb.shifted(-1).to)
        assertEquals(LocalDate.of(2025,1,1),HistoryDateSelection.year(2024).shifted(1).from)
        assertEquals(LocalDate.of(2025,12,31),HistoryDateSelection.year(2024).shifted(1).to)
        assertEquals(HistoryDateSelection.all(),HistoryDateSelection.all().shifted(1))
        assertEquals(HistoryDateSelection.all(),HistoryDateSelection.all().shifted(-1))
        assertEquals(HistoryDateSelection.day(LocalDate.MIN),HistoryDateSelection.day(LocalDate.MIN).shifted(-1))
        assertEquals(HistoryDateSelection.day(LocalDate.MAX),HistoryDateSelection.day(LocalDate.MAX).shifted(1))
    }
    @Test fun inclusiveRangesReverseEndpointsAndShiftByLength(){
        val a=LocalDate.of(2025,12,30);val b=LocalDate.of(2026,1,2)
        val r=HistoryDateSelection.range(b,a)
        assertEquals(a,r.from);assertEquals(b,r.to)
        assertTrue(r.contains(a));assertTrue(r.contains(b));assertFalse(r.contains(a.minusDays(1)));assertFalse(r.contains(b.plusDays(1)))
        val next=r.shifted(1)
        assertEquals(LocalDate.of(2026,1,3),next.from);assertEquals(LocalDate.of(2026,1,6),next.to)
        assertEquals(r,next.shifted(-1))
        val one=HistoryDateSelection.range(a,a).shifted(1)
        assertEquals(a.plusDays(1),one.from);assertEquals(one.from,one.to)
        assertEquals(r,HistoryDateSelection.restore("RANGE",b.toString(),a.toString()))
        assertEquals(HistoryDateSelection.day(a),HistoryDateSelection.restore("bad","","",a))
    }
    private fun row(id:String,kind:SessionKind,time:String,km:Double=0.0,ah:Double=0.0):SessionRecord{
        val at=Instant.parse(time).toEpochMilli()
        return SessionRecord(id,"pack",kind,at,at+60_000,seconds=60.0,km=km,chargeAh=ah,startSoc=40,maxDelta=7,maxTemp=20)
    }
    @Test fun groupedCalendarUsesLocalStartDateAndSeparatesKnownChargeSource(){
        val zone=ZoneId.of("Asia/Singapore")
        val a=LocalDate.of(2026,1,1);val b=LocalDate.of(2026,1,2)
        val rows=listOf(
            row("ride",SessionKind.RIDE,"2026-01-01T16:01:00Z",km=7.25,ah=1.0),
            row("known",SessionKind.CHARGE,"2026-01-01T15:59:00Z",ah=2.5),
            row("unknown",SessionKind.CHARGE,"2026-01-01T16:00:00Z",ah=3.75)
        )
        val rides=HistoryCalendarTotals.daily(rows,false,emptySet(),zone)
        assertEquals(setOf(b),rides.keys);assertEquals(7.25,rides.getValue(b).amount,0.0)
        val charge=HistoryCalendarTotals.daily(rows,true,setOf("known"),zone)
        assertEquals(HistoryCalendarValue(2.5,1,0),charge[a])
        assertEquals(HistoryCalendarValue(3.75,1,1),charge[b])
        val sum=HistoryCalendarValue(6.25,2,1)
        assertEquals(sum,HistoryCalendarTotals.months(charge)[java.time.YearMonth.of(2026,1)])
        assertEquals(sum,HistoryCalendarTotals.years(charge)[2026])
        assertEquals(sum,HistoryCalendarTotals.selected(charge,HistoryDateSelection.range(a,b)))
        assertEquals(0,HistoryCalendarTotals.selected(charge,HistoryDateSelection.day(b.plusDays(1))).count)
    }
}
