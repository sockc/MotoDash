package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
class StatsReportsTest{
    @Test fun comparisonsUseSameElapsedDaysAndFeesStayUnknown(){
        val zone=ZoneId.of("UTC")
        fun ride(day:Int,km:Double):SessionRecord{
            val t=LocalDate.of(2026,12,day).atStartOfDay(zone).toInstant().toEpochMilli()
            return SessionRecord("r"+day,"p",SessionKind.RIDE,t,t+60000,seconds=60.0,km=km,dischargeWh=100.0,startSoc=80,maxDelta=10,maxTemp=20)
        }
        val rows=listOf(ride(14,2.0),ride(15,3.0),ride(17,99.0),ride(21,4.0),ride(22,5.0))
        val (cur,prev)=StatsReports.comparison(rows,emptyMap(),LocalDate.of(2026,12,22),false,zone)
        assertEquals(9.0,cur.km,0.0);assertEquals(5.0,prev.km,0.0);assertNull(cur.actualFee)
        assertEquals(5,StatsReports.csv(rows,emptyMap(),zone).trim().lines().size-1)
    }
}
