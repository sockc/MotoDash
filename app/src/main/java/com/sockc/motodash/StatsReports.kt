package com.sockc.motodash

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

data class ReportTotals(val rides:Int,val km:Double,val netWh:Double,val netAh:Double?,val ahCount:Int,val whKm:Double?,val kmAh:Double?,
    val seconds:Double,val chargedWh:Double,val confirmed:Int,val actualFee:Double?,val feeCount:Int)
object StatsReports{
    fun day(r:SessionRecord,zone:ZoneId=ZoneId.systemDefault())=Instant.ofEpochMilli(r.start).atZone(zone).toLocalDate()
    fun totals(rows:List<SessionRecord>,bills:Map<String,ChargeBill>):ReportTotals{
        val rides=rows.filter{it.kind==SessionKind.RIDE};val charges=rows.filter{it.kind==SessionKind.CHARGE}
        val ah=rides.mapNotNull{it.netAh};val fees=charges.mapNotNull{bills[it.id]?.actualPaid}
        return ReportTotals(rides.size,rides.sumOf{it.km},rides.sumOf{it.netWh},ah.takeIf{it.isNotEmpty()}?.sum(),ah.size,
            SessionStats.totals(rides).whPerKm,RideStatistics.summarize(rides).high.kmAh.value,rides.sumOf{it.seconds},charges.sumOf{it.chargeWh},charges.count{it.id in bills},fees.takeIf{it.isNotEmpty()}?.sum(),fees.size)
    }
    fun groups(rows:List<SessionRecord>,period:Int,zone:ZoneId=ZoneId.systemDefault())=rows.groupBy{r->val d=day(r,zone);when(period){1->d.minusDays((d.dayOfWeek.value-1).toLong());2->d.withDayOfMonth(1);else->d}}.toSortedMap()
    fun comparison(rows:List<SessionRecord>,bills:Map<String,ChargeBill>,today:LocalDate,month:Boolean,zone:ZoneId=ZoneId.systemDefault()):Pair<ReportTotals,ReportTotals>{
        val first=if(month)today.withDayOfMonth(1)else today.minusDays((today.dayOfWeek.value-1).toLong())
        val previous=if(month)first.minusMonths(1)else first.minusWeeks(1)
        val days=java.time.temporal.ChronoUnit.DAYS.between(first,today)
        val previousEnd=previous.plusDays(days).coerceAtMost(first.minusDays(1))
        return totals(rows.filter{day(it,zone) in first..today},bills) to totals(rows.filter{day(it,zone) in previous..previousEnd},bills)
    }
    fun csv(rows:List<SessionRecord>,bills:Map<String,ChargeBill>,zone:ZoneId=ZoneId.systemDefault()):String=buildString{
        appendLine("date,pack,rides,km,net_kWh,net_Ah_known,Ah_ride_count,high_confidence_Wh_per_km,high_confidence_km_per_Ah,observed_ride_min,charge_kWh,confirmed_external_count,actual_fee,fee_count")
        fun f(n:Double?)=n?.let{String.format(Locale.US,"%.4f",it)}?:""
        rows.groupBy{day(it,zone) to it.pack}.entries.sortedWith(compareBy({it.key.first},{it.key.second})).forEach{(key,rs)->
            val t=totals(rs,bills)
            appendLine(listOf(key.first,key.second.takeLast(8),t.rides,f(t.km),f(t.netWh/1000),f(t.netAh),t.ahCount,f(t.whKm),f(t.kmAh),f(t.seconds/60),f(t.chargedWh/1000),t.confirmed,f(t.actualFee),t.feeCount).joinToString(","))
        }
    }
}
