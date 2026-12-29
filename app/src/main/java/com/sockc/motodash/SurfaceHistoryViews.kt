package com.sockc.motodash

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class SurfacePeriod(val count:Int,val km:Double,val netAh:Double?,val netWh:Double,val whKm:Double?,val seconds:Double,val partial:Boolean)
data class SurfaceHistoryViews(val today:SurfacePeriod,val week:SurfacePeriod,val daily:List<Pair<String,Double?>>,val cycle:SurfaceCycle?)
data class SurfaceCycle(val anchor:Long,val km:Double,val ah:Double?,val wh:Double,val rides:Int,val incomplete:Boolean,val inAh:Double?,val outAh:Double?)
object SurfaceHistorySummary{
    fun summarize(rows:List<SessionRecord>,pack:String,wall:Long,activeId:String?,bills:Map<String,ChargeBill>,links:Map<String,ChargeLink>,b:Battery?,zone:ZoneId=ZoneId.systemDefault(),rideOverride:List<SessionRecord>?=null):SurfaceHistoryViews{
        val today=Instant.ofEpochMilli(wall).atZone(zone).toLocalDate()
        val all=rows.filter{it.pack==pack}.distinctBy{it.id}
        val rides=(rideOverride?:all).filter{it.kind==SessionKind.RIDE}.distinctBy{it.id}
        fun dates(start:LocalDate,end:LocalDate)=rides.filter{StatsReports.day(it,zone) in start..end}
        fun period(rs:List<SessionRecord>):SurfacePeriod{
            val t=StatsReports.totals(rs,emptyMap())
            return SurfacePeriod(t.rides,t.km,t.netAh.takeIf{t.ahCount==t.rides},t.netWh,t.whKm,t.seconds,rs.any{!it.usable||it.gpsMissing||it.netAh==null})
        }
        val grouped=ChargeContinuity.group(all,links,bills.keys)
        val cycle=ChargeAccounting.openCycle(grouped,bills,pack,wall,activeId,b?.counters?.chargeAh,b?.counters?.dischargeAh)?.let{
            SurfaceCycle(it.anchor.end,it.km,it.netAh,it.netWh,it.rides,it.incomplete||it.counterIn==null||it.counterOut==null,it.counterIn,it.counterOut)
        }
        val daily=(6 downTo 0).map{n->val d=today.minusDays(n.toLong());d.toString().takeLast(5) to period(dates(d,d)).whKm}
        return SurfaceHistoryViews(period(dates(today,today)),period(dates(today.minusDays(6),today)),daily,cycle)
    }
}
