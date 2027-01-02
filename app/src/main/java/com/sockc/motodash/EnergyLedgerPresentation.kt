package com.sockc.motodash

/** Display-only summaries. The source of truth remains the existing grouped
 * SessionRecords and the RC6 counter ledger; these views never write history. */
internal data class MeasuredEnergy(val count:Int,val outputAh:Double?,val inputAh:Double?,
    val outputWh:Double?,val inputWh:Double?){
    val netAh get()=if(outputAh!=null&&inputAh!=null)outputAh-inputAh else null
    val netWh get()=if(outputWh!=null&&inputWh!=null)outputWh-inputWh else null
}
internal data class RecordedBatteryEnergy(val ride:MeasuredEnergy,val external:MeasuredEnergy,
    val unconfirmed:MeasuredEnergy,val all:MeasuredEnergy,val from:Long?,val to:Long?,
    val chargeRecoveryAh:Double?,val chargeReferenceAh:Double?,val chargeUnknownGaps:Int){
    companion object {
        /** Call only with the exact selected battery's logical session rows;
         * raw parts are consulted for evidence, never added to logical totals. */
        fun from(logical:List<SessionRecord>, raw:List<SessionRecord>, bills:Set<String>):RecordedBatteryEnergy{
            val rows=logical.distinctBy{it.id}.filter{it.qualified&&it.end>=it.start}
            fun summary(group:List<SessionRecord>):MeasuredEnergy{
                fun sum(select:(SessionRecord)->Double?):Double? {
                    if(group.isEmpty())return null
                    val values=group.mapNotNull{select(it)?.takeIf{v->v.isFinite()&&v>=0.0}}
                    return values.takeIf{it.size==group.size}?.sum()?.takeIf(Double::isFinite)
                }
                return MeasuredEnergy(group.size,sum{it.dischargeAh},sum{it.chargeAh},sum{it.dischargeWh},sum{it.chargeWh})
            }
            val charge=rows.filter{it.kind==SessionKind.CHARGE}
            val byId=raw.associateBy{it.id}
            val evidence=charge.map{r->ChargeContinuity.breakdown(r,ChargeContinuity.rawIds(r).mapNotNull(byId::get))}
            return RecordedBatteryEnergy(summary(rows.filter{it.kind==SessionKind.RIDE}),
                summary(charge.filter{it.id in bills}),summary(charge.filter{it.id !in bills}),summary(rows),
                rows.minOfOrNull{it.start},rows.maxOfOrNull{it.end},
                evidence.mapNotNull{it.recoveredAh}.takeIf{it.isNotEmpty()}?.sum(),
                evidence.mapNotNull{it.referenceAh}.takeIf{it.isNotEmpty()}?.sum(),evidence.sumOf{it.unknownGaps})
        }
    }
}
internal data class LifetimeBmsEnergy(val inputAh:Double?,val outputAh:Double?,val inputWh:Double?,val outputWh:Double?,
    val cycleCount:Long?,val cycleAh:Double?,val chargeSeconds:Long?,val dischargeSeconds:Long?){
    companion object{
        fun from(b:Battery?):LifetimeBmsEnergy{
            val ant=b?.takeIf{it.family==BmsFamily.ANT}?.counters
            // ANT's cycle capacity is not a count, and JK's vendor cycle
            // capacity is not an independent lifetime charge/discharge counter.
            return LifetimeBmsEnergy(ant?.chargeAh?.takeIf{it.isFinite()&&it>=0},
                ant?.dischargeAh?.takeIf{it.isFinite()&&it>=0},null,null,
                when(b?.family){
                    BmsFamily.JBD->b.jbd?.cycleCount?.toLong()?.takeIf{it>=0}
                    BmsFamily.JK->b.jk?.cycleCount?.takeIf{it>=0}
                    else->null
                },when(b?.family){
                    BmsFamily.ANT->ant?.cycleAh?.takeIf{it.isFinite()&&it>=0}
                    BmsFamily.JK->b.jk?.cycleCapacity?.takeIf{it.isFinite()&&it>=0}
                    else->null
                },ant?.chargeSeconds?.takeIf{it>=0},ant?.dischargeSeconds?.takeIf{it>=0})
        }
    }
}
internal fun chargeRecordSource(record:SessionRecord, raw:List<SessionRecord>):String{
    val d=ChargeContinuity.breakdown(record,raw)
    val recovered=d.recoveredAh?.takeIf{it.isFinite()&&it>0}!=null
    return when{
        recovered&&record.seconds>0->"在线 + 计数恢复"
        recovered->"计数补偿"
        record.seconds>0->"在线采样"
        else->"来源待核对"
    }
}
internal fun energyAmount(v:Double?,unit:String,digits:Int=3):String=
    v?.takeIf(Double::isFinite)?.let{String.format(java.util.Locale.ROOT,"%.${digits}f",it)+" "+unit}?:"—"

/** Calendar-day projection only. Never prorate a span across midnight or a clock correction. */
internal data class ParkingDaySummary(val ah:Double?,val crossing:Boolean){
    companion object{
        fun from(spans:List<ParkingSpan>,now:Long,zone:java.time.ZoneId):ParkingDaySummary{
            val date=java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val start=date.atStartOfDay(zone).toInstant().toEpochMilli()
            val end=date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val valid=spans.filter{it.start<it.end&&it.end<=now&&it.ah.isFinite()&&it.ah>=0}
            val crossing=valid.any{it.start<start&&it.end>start}
            val today=valid.filter{it.start>=start&&it.end<=end}
            return ParkingDaySummary(today.takeIf{it.isNotEmpty()&&!crossing}?.sumOf{it.ah}?.takeIf(Double::isFinite),crossing)
        }
    }
}
