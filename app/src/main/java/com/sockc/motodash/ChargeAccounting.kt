package com.sockc.motodash

/** A user confirmation is distinct from an inferred BMS charge segment. */
data class ChargeBill(val gridKwh:Double?,val paid:Double?,val rate:Double?,val electricityFee:Double?=null,val serviceFee:Double?=null){
    init {require(gridKwh==null||gridKwh.isFinite()&&gridKwh>0&&gridKwh<=10000)
        require(paid==null||paid.isFinite()&&paid in 0.0..1000000.0)
        require(rate==null||rate.isFinite()&&rate in 0.0..10000.0)
        require(listOf(electricityFee,serviceFee).all{it==null||it.isFinite()&&it in 0.0..1000000.0})}
    val actualPaid get()=paid?:if(electricityFee!=null&&serviceFee!=null)electricityFee+serviceFee else null
    val actualRate get()=if(actualPaid!=null&&gridKwh!=null)actualPaid!!/gridKwh else null
    val estimatedFee get()=if(actualPaid==null&&gridKwh!=null&&rate!=null)gridKwh*rate else null
    fun encode()=listOf(gridKwh,paid,rate,electricityFee,serviceFee).joinToString("|"){it?.toString()?:""}
    companion object{
        fun decode(s:String):ChargeBill{require(s.length<=128);val p=s.split("|");require(p.size in listOf(3,5));fun value(i:Int)=p.getOrNull(i)?.takeIf{it.isNotEmpty()}?.toDouble()
            return ChargeBill(value(0),value(1),value(2),value(3),value(4))}
    }
}
data class ChargeCycle(val endingId:String,val previousEnd:Long,val end:Long,val km:Double,val netAh:Double?,val netWh:Double,val rideCount:Int,val unconfirmed:Boolean,val actualCostPer100:Double?)
object ChargeAccounting{
    fun csv(rows:List<SessionRecord>,raw:List<SessionRecord>,bills:Map<String,ChargeBill>,pauseEvidence:(SessionRecord)->PauseResult?={null}):String=buildString{
        appendLine("id,pack,start_iso,end_iso,raw_ids,confirmed_external,measured_seconds,wall_seconds,missing_seconds,observed_pause_seconds,observed_other_gap_seconds,unobserved_gap_seconds,gaps,measured_in_Ah,measured_in_kWh,measured_net_in_Ah,measured_net_in_kWh,counter_gap_Ah,bms_charge_seconds,bms_gap_charge_seconds,soc_start,soc_end,first_voltage,last_voltage,grid_kWh,paid,electricity_fee,service_fee,actual_rate,estimated_fee,efficiency_pct,persisted_phase,observed_pause_internal_seconds,offline_internal_seconds,recovered_counter_Ah,unverified_counter_Ah,unknown_gaps,inferred_continuity")
        rows.filter{it.kind==SessionKind.CHARGE}.forEach{r->
            val d=ChargeContinuity.breakdown(r,raw);val b=bills[r.id];val pause=pauseEvidence(r)
            val actualPause=d.persistedPauseSeconds?.let{it+(pause?.pauseSeconds?:0.0)}?:pause?.pauseSeconds
            val actualObserved=d.persistedPauseSeconds?.let{it+(pause?.observedGapSeconds?:0.0)}?:pause?.observedGapSeconds
            appendLine(listOf(r.id,r.pack.takeLast(8),java.time.Instant.ofEpochMilli(r.start),java.time.Instant.ofEpochMilli(r.end),ChargeContinuity.rawIds(r).joinToString("|"),b!=null,
                d.measuredSeconds,d.wallSeconds,d.missingSeconds,actualPause,actualObserved?.let{(it-(actualPause?:0.0)).coerceAtLeast(0.0)},actualObserved?.let{(d.missingSeconds-it).coerceAtLeast(0.0)},d.gapCount,r.chargeAh,r.chargeWh/1000,r.netAh?.let{-it},-r.netWh/1000,d.counterGapAh,d.bmsChargeSeconds,d.gapChargeSeconds,r.startSoc,r.endSoc,r.evidence?.firstV,r.evidence?.lastV,b?.gridKwh,b?.actualPaid,b?.electricityFee,b?.serviceFee,b?.actualRate,b?.estimatedFee,b?.let{efficiency(r,it)},d.phase,d.persistedPauseSeconds,d.persistedOfflineSeconds,d.recoveredAh,d.referenceAh,d.unknownGaps,d.inferred).joinToString(","){csvCell(it)})
        }
    }
    fun efficiency(r:SessionRecord,b:ChargeBill):Double?{
        val grid=b.gridKwh?:return null
        val wall=(r.end-r.start)/1000.0
        if(r.kind!=SessionKind.CHARGE||wall<=0||r.seconds/wall<0.98||r.gapEnd||r.evidence?.chargeProof?.let{it.phase!=ChargePhase.COMPLETE||it.gaps>0||it.inferred}==true)return null
        val net=(r.chargeWh-r.dischargeWh)/1000
        return (net/grid*100).takeIf{it in 0.0..100.0}
    }
    fun cycles(rows:List<SessionRecord>,bills:Map<String,ChargeBill>):List<ChargeCycle>{
        val out=mutableListOf<ChargeCycle>()
        rows.groupBy{it.pack}.values.forEach{rs->
            val ordered=rs.sortedBy{it.start}
            val confirmed=ordered.filter{it.kind==SessionKind.CHARGE&&it.id in bills}
            confirmed.zipWithNext().forEach{(a,b)->
                if(b.start<a.end)return@forEach
                val between=ordered.filter{it.id!=a.id&&it.id!=b.id&&it.start<b.start&&it.end>a.end}
                val rides=between.filter{it.kind==SessionKind.RIDE&&it.start>=a.end&&it.end<=b.start}
                val unknown=between.any{it.kind==SessionKind.CHARGE||it !in rides}
                val km=rides.sumOf{it.km};val wh=rides.sumOf{it.netWh}
                val net=rides.mapNotNull{it.netAh}.takeIf{it.size==rides.size&&it.isNotEmpty()}?.sum()
                // A fill-to-fill comparison only with similar final SOC, no other recorded charging,
                // all rides high-confidence, and actual paid fee. Not proof against off-device charging.
                val totalIn=AdvancedMeasure.delta(a.endIn,b.startIn)
                val totalOut=AdvancedMeasure.delta(a.endOut,b.startOut)
                val rideIn=rides.sumOf{it.chargeAh}
                val rideOut=rides.mapNotNull{it.dischargeAh}.takeIf{it.size==rides.size}?.sum()
                fun match(a:Double?,b:Double?)=a!=null&&b!=null&&kotlin.math.abs(a-b)<=maxOf(0.5,a*0.05)
                val reconciled=match(totalIn,rideIn)&&match(totalOut,rideOut)
                val cost=bills[b.id]?.actualPaid?.takeIf{km>0&&wh>0&&net!=null&&net>0&&rides.isNotEmpty()&&!unknown&&reconciled&&rides.all{it.usable}&&kotlin.math.abs(a.endSoc-b.endSoc)<=2}
                    ?.let{it*100/km}
                out+=ChargeCycle(b.id,a.end,b.end,km,net,wh,rides.size,unknown||!reconciled,cost)
            }
        }
        return out.sortedByDescending{it.end}
    }
}
