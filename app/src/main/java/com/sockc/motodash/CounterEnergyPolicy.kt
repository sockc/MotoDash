package com.sockc.motodash

import kotlin.math.abs

/** Read-only, documented counter availability. Cycle throughput is NOT a
 * charge/discharge counter; no supported driver currently reports cumulative Wh. */
internal data class CounterCapability(val cumulativeAh:Boolean,val cumulativeSeconds:Boolean,val cumulativeWh:Boolean,val cycleCount:Boolean,val cycleThroughput:Boolean){
    companion object{
        fun of(b:Battery)=when(b.family){
            BmsFamily.ANT->CounterCapability(b.counters.chargeAh!=null&&b.counters.dischargeAh!=null,
                b.counters.chargeSeconds!=null&&b.counters.dischargeSeconds!=null,false,false,b.counters.cycleAh!=null)
            BmsFamily.JBD->CounterCapability(false,false,false,b.jbd?.cycleCount!=null,false)
            BmsFamily.JK->CounterCapability(false,false,false,b.jk?.cycleCount!=null,b.jk?.cycleCapacity!=null)
        }
    }
}
internal data class CounterEnergyFrame(
    val pack:String,val device:String,val family:BmsFamily,val wall:Long,val elapsed:Long,val boot:Long?,val process:String,
    val current:Double,val voltage:Double,val input:Double?,val output:Double?,val chargeSeconds:Long?,val dischargeSeconds:Long?,
    val soc:Int,val remaining:Double,val capacity:Double,val cycleCount:Double?,val throughput:Double?,val stationary:Boolean=false
){
    val valid get()=wall>0&&elapsed>=0&&AssetRules.validPack(pack)&&AssetRules.validPack(device)&&process.isNotBlank()&&
        current.isFinite()&&abs(current)<=3276.8&&voltage.isFinite()&&voltage in 1.0..200.0&&soc in 0..100&&
        remaining.isFinite()&&remaining>=0&&capacity.isFinite()&&capacity>=0&&
        listOf(input,output,cycleCount,throughput).all{it==null||it.isFinite()&&it>=0}&&
        listOf(chargeSeconds,dischargeSeconds,boot).all{it==null||it>=0}
    val paired get()=family==BmsFamily.ANT&&input!=null&&output!=null
    companion object{
        fun from(pack:String,device:String,b:Battery,wall:Long,elapsed:Long,boot:Long?,process:String,stationary:Boolean)=
            CounterEnergyFrame(pack,device,b.family,wall,elapsed,boot,process,b.current,b.voltage,
                b.counters.chargeAh.takeIf{b.family==BmsFamily.ANT},b.counters.dischargeAh.takeIf{b.family==BmsFamily.ANT},
                b.counters.chargeSeconds.takeIf{b.family==BmsFamily.ANT},b.counters.dischargeSeconds.takeIf{b.family==BmsFamily.ANT},
                b.soc,b.remaining,b.capacity,b.jbd?.cycleCount?.toDouble()?:b.jk?.cycleCount?.toDouble(),
                b.counters.cycleAh?:b.jk?.cycleCapacity,stationary)
    }
}
internal enum class CounterEnergyKind { ONLINE, UNCLASSIFIED, CHARGE, PARKING, REFERENCE, RESET, MISMATCH }
internal data class CounterEnergyRecord(
    val pack:String,val start:Long,val end:Long,val kind:CounterEnergyKind,val inputAh:Double?,val outputAh:Double?,
    val sessionId:String?=null,val online:Measure=Measure(),val parking:Measure=Measure(),
    val period:Long=start,val baselineIn:Double?=null,val baselineOut:Double?=null,val endIn:Double?=null,val endOut:Double?=null,
    val gapStart:Long?=null,val gapEnd:Long?=null,val gapCount:Int=0,
    val comparedOnlineIn:Double=0.0,val comparedOnlineOut:Double=0.0,val uncertaintyIn:Double=0.0,val uncertaintyOut:Double=0.0,
    val reason:String="",val coveredChargeAh:Double=0.0,val parkingStartSoc:Int?=null,val parkingEndSoc:Int?=null
){
    val id get()=SessionStore.pack(listOf(pack,start,end,kind.name,period).joinToString("|"))
    val compensated get()=kind in setOf(CounterEnergyKind.UNCLASSIFIED,CounterEnergyKind.CHARGE,CounterEnergyKind.PARKING)
    fun notice():CounterEnergyNotice?{
        if(kind==CounterEnergyKind.ONLINE)return null
        if(compensated&&(inputAh?:0.0)+(outputAh?:0.0)<=.001000001)
            return if(coveredChargeAh>0&&sessionId!=null)CounterEnergyNotice("CHARGE",coveredChargeAh,null,sessionId)else null
        // Mixed unclassified residual has its own range evidence. An overlap
        // receipt is NOT a reason to route that residual to a charge record.
        return CounterEnergyNotice(kind.name,inputAh,outputAh,sessionId.takeUnless{kind==CounterEnergyKind.UNCLASSIFIED})
    }
}
internal data class CounterEnergyNotice(val category:String,val inputAh:Double?,val outputAh:Double?,val sessionId:String?)
internal data class CounterEnergySummary(
    val measuredInAh:Double=0.0,val measuredOutAh:Double=0.0,val measuredInWh:Double=0.0,val measuredOutWh:Double=0.0,
    val compensatedInAh:Double=0.0,val compensatedOutAh:Double=0.0,val referenceInAh:Double=0.0,val referenceOutAh:Double=0.0,
    val parkingMeasuredAh:Double=0.0,val parkingMeasuredWh:Double=0.0,val parkingSeconds:Double=0.0,
    val rows:List<CounterEnergyRecord> = emptyList(),val start:Long?=null,val end:Long?=null,val segments:Int=0,val unresolved:Int=0,
    val parkingSpans:List<ParkingSpan> = emptyList(),val unclassifiedInAh:Double=0.0,val unclassifiedOutAh:Double=0.0,
    val comparisonCount:Int=0,val compensatedCount:Int=0,val onlineCount:Int=0,val pendingCount:Int=0,val coveredChargeAh:Double=0.0
)
/** One witness window per verified physical scope. A new window starts only
 * after matched online counters or a declared uncertain boundary. A clean
 * saved close permits same-boot reconciliation after process restart; a crash,
 * reboot, ambiguous samples, source changes or clock shifts are reference-only. */
internal data class CounterEnergyChargeCover(val start:Long,val end:Long,val ah:Double,val sessionId:String)
internal data class CounterEnergyCheckpoint(
    val previous:CounterEnergyFrame,val anchor:CounterEnergyFrame=previous,val period:Long=previous.wall,
    val observed:Measure=Measure(),val synchronized:Boolean=false,val marginIn:Double=0.0,val marginOut:Double=0.0,
    val gapStart:Long?=null,val gapEnd:Long?=null,val gapCount:Int=0,val gapUnsafe:Boolean=false,
    val cleanClose:Boolean=false,val invalidBoundary:Boolean=false,val stationarySince:Long?=null,val chargeCovers:List<CounterEnergyChargeCover> = emptyList()
)
internal data class CounterEnergyStep(val state:CounterEnergyCheckpoint,val rows:List<CounterEnergyRecord> = emptyList())
/** This is an evidence ledger, not a new ride/charge session engine. The
 * lifetime counter and old session/independent-engine totals stay separate.
 * Recover only positive residual after subtracting ALL observed integration
 * since a matched anchor, plus a conservative measurement/quantization margin.
 * Unsupported/cross-reboot or unqualified differences remain references. */
internal object CounterEnergyPolicy{
    const val VERIFY_MS=60_000L
    const val SETTLE_MS=120_000L
    private const val QUANTUM=.001
    private fun tolerance(measured:Double)=maxOf(2*QUANTUM,measured*.01)
    private fun margin(measured:Double)=if(measured<=0.0)0.0 else tolerance(measured)
    private fun paired(a:CounterEnergyFrame,b:CounterEnergyFrame)=a.pack==b.pack&&a.device==b.device&&a.family==b.family
    private fun clock(a:CounterEnergyFrame,b:CounterEnergyFrame)=EngineGapClock.proven(a.wall,a.elapsed,a.boot,b.wall,b.elapsed,b.boot,a.process==b.process)
    private fun delta(a:CounterEnergyFrame,b:CounterEnergyFrame)=if(a.paired&&b.paired)
        CounterReconciliation.between(a.wall,b.wall,a.input,a.output,b.input,b.output)else null
    private fun resets(a:CounterEnergyFrame,b:CounterEnergyFrame)=listOf(a.input to b.input,a.output to b.output,
        a.chargeSeconds?.toDouble() to b.chargeSeconds?.toDouble(),a.dischargeSeconds?.toDouble() to b.dischargeSeconds?.toDouble()).any{(x,y)->x!=null&&y!=null&&y<x}
    private fun plausibleClock(a:CounterEnergyFrame,b:CounterEnergyFrame)=b.wall>a.wall&&b.elapsed>a.elapsed&&clock(a,b)
    // Match the independent physical engine's sign-crossing integration. Do
    // not allocate the same interval to charge or ride totals a second time.
    internal fun measured(a:CounterEnergyFrame,b:CounterEnergyFrame):Measure{
        val h=(b.elapsed-a.elapsed)/3600000.0
        fun split(x:Double,y:Double):Pair<Double,Double>{
            if(x*y>=0)return ((maxOf(0.0,-x)+maxOf(0.0,-y))/2*h) to ((maxOf(0.0,x)+maxOf(0.0,y))/2*h)
            val f=abs(x)/(abs(x)+abs(y))
            return if(x<0) abs(x)*f*h/2 to y*(1-f)*h/2 else abs(y)*(1-f)*h/2 to x*f*h/2
        }
        val (i,o)=split(a.current,b.current);val (iw,ow)=split(a.current*a.voltage,b.current*b.voltage)
        return Measure(o,i,ow,iw,h*3600)
    }
    fun step(previous:CounterEnergyCheckpoint?,b:CounterEnergyFrame):CounterEnergyStep{
        require(b.valid)
        val old=previous?:return CounterEnergyStep(CounterEnergyCheckpoint(b,stationarySince=b.wall.takeIf{b.stationary}))
        val a=old.previous
        if(!paired(a,b)||b.wall<=a.wall)return CounterEnergyStep(old)
        fun row(kind:CounterEnergyKind,from:CounterEnergyFrame,reason:String,input:Double?=null,output:Double?=null,
                s:CounterEnergyCheckpoint=old,mi:Double=0.0,mo:Double=0.0,covered:Double=0.0)=CounterEnergyRecord(b.pack,from.wall,b.wall,kind,input,output,
            sessionId=s.chargeCovers.map{it.sessionId}.distinct().singleOrNull().takeIf{covered>0},
            period=s.period,baselineIn=from.input,baselineOut=from.output,endIn=b.input,endOut=b.output,
            gapStart=s.gapStart,gapEnd=s.gapEnd,gapCount=s.gapCount,comparedOnlineIn=s.observed.inAh,comparedOnlineOut=s.observed.outAh,
            uncertaintyIn=mi,uncertaintyOut=mo,reason=reason,coveredChargeAh=covered)
        fun base(period:Long=old.period,qualified:Boolean=false,mi:Double=0.0,mo:Double=0.0,stationarySince:Long?=null)=
            CounterEnergyCheckpoint(b,period=period,synchronized=qualified,marginIn=mi,marginOut=mo,stationarySince=stationarySince)
        val sameProcess=a.process==b.process
        val proven=plausibleClock(a,b)
        val adjacent=sameProcess&&!old.cleanClose&&!old.invalidBoundary&&proven&&b.elapsed-a.elapsed in 1..2500
        val rows=mutableListOf<CounterEnergyRecord>()
        val m=if(adjacent)measured(a,b)else Measure()
        val stationarySince=if(adjacent&&a.stationary&&b.stationary)old.stationarySince?:a.wall else b.wall.takeIf{b.stationary}
        if(adjacent){
            val park=if(stationarySince!=null&&a.wall-stationarySince>=VERIFY_MS&&a.stationary&&b.stationary)m else Measure()
            rows+=CounterEnergyRecord(b.pack,a.wall,b.wall,CounterEnergyKind.ONLINE,null,null,online=m,parking=park,period=old.period,
                parkingStartSoc=a.soc.takeIf{park.seconds>0},parkingEndSoc=b.soc.takeIf{park.seconds>0})
        }
        if(resets(a,b)){
            rows+=row(CounterEnergyKind.RESET,old.anchor,"COUNTER_ROLLBACK")
            return CounterEnergyStep(base(period=b.wall,stationarySince=stationarySince),rows)
        }
        val currentGap=!adjacent
        var s=old.copy(previous=b,observed=old.observed+m,cleanClose=false,invalidBoundary=false,stationarySince=stationarySince)
        if(currentGap)s=s.copy(gapStart=old.gapStart?:a.wall,gapEnd=b.wall,gapCount=old.gapCount+1,
            gapUnsafe=old.gapUnsafe||!proven||(!sameProcess&&!old.cleanClose)||old.invalidBoundary)
        if(!a.paired||!b.paired||!s.anchor.paired){
            if(s.gapStart!=null)rows+=row(CounterEnergyKind.REFERENCE,s.anchor,"COUNTERS_UNAVAILABLE",s=s)
            return CounterEnergyStep(base(stationarySince=stationarySince),rows)
        }
        val d=delta(s.anchor,b)
        if(d==null){
            // An individual counter publication may include delayed increments.
            // Wait across the existing witness window, not one 1s sample.
            val enough=if(s.gapStart!=null)b.wall-(s.gapEnd?:b.wall)>=SETTLE_MS else b.wall-s.anchor.wall>=VERIFY_MS
            if(!s.gapUnsafe&&!enough)return CounterEnergyStep(s,rows)
            val extreme=s.anchor.input!=null&&s.anchor.output!=null&&b.input!=null&&b.output!=null&&
                clock(s.anchor,b)&&b.input-s.anchor.input+b.output-s.anchor.output>
                    (b.wall-s.anchor.wall)/3600000.0*3276.8+.1
            rows+=row(if(extreme&&!s.gapUnsafe)CounterEnergyKind.MISMATCH else CounterEnergyKind.REFERENCE,s.anchor,"BOUNDARY_OR_PROTOCOL_BOUND",s=s)
            return CounterEnergyStep(base(period=b.wall,stationarySince=stationarySince),rows)
        }
        val inDiff=d.input-s.observed.inAh
        val outDiff=d.output-s.observed.outAh
        val ti=tolerance(s.observed.inAh);val to=tolerance(s.observed.outAh)
        if(s.gapStart!=null){
            // A reboot or unclean process death might have uncommitted online
            // coverage. Preserve bounded *reported* difference as reference;
            // never silently call it missing energy or add to measured totals.
            if(s.gapUnsafe){
                rows+=row(CounterEnergyKind.REFERENCE,s.anchor,"TIME_OR_COVERAGE_UNPROVEN",maxOf(0.0,inDiff),maxOf(0.0,outDiff),s)
                return CounterEnergyStep(base(period=b.wall,stationarySince=stationarySince),rows)
            }
            // Delay is measured from the LAST reconnect, not the first gap or
            // query timestamp. A new outage extends the witness window.
            if(b.wall-(s.gapEnd?:b.wall)<SETTLE_MS)return CounterEnergyStep(s,rows)
            if(!s.synchronized||inDiff< -ti||outDiff< -to){
                rows+=row(CounterEnergyKind.REFERENCE,s.anchor,"WITNESS_OR_DELAY_UNCONFIRMED",maxOf(0.0,inDiff),maxOf(0.0,outDiff),s)
            }else{
                val mi=s.marginIn+margin(s.observed.inAh);val mo=s.marginOut+margin(s.observed.outAh)
                val i=maxOf(0.0,inDiff-mi);val o=maxOf(0.0,outDiff-mo)
                // No continuous external-charge/parking witness exists over
                // the missing interval. Direction/quiet endpoints/SOC cannot
                // distinguish regen, parked drain or more than one charge.
                // A previously qualified charge tracker may have already
                // credited this gap. Preserve a receipt, subtract its capped
                // overlap from the NEW unclassified amount. Even a receipt
                // for overlapping endpoints is never added a second time.
                val covered=minOf(i,s.chargeCovers.sumOf{it.ah})
                rows+=row(CounterEnergyKind.UNCLASSIFIED,s.anchor,
                    if(covered>0)"RESIDUAL_EXCLUDES_EXISTING_CHARGE" else "RESIDUAL_AFTER_OBSERVED_AND_DELAY",i-covered,o,s,
                    minOf(maxOf(0.0,inDiff),mi),minOf(maxOf(0.0,outDiff),mo),covered)
            }
            // Never carry unexplained current-window surplus into the next gap.
            return CounterEnergyStep(base(stationarySince=stationarySince),rows)
        }
        if(b.wall-s.anchor.wall>=VERIFY_MS&&abs(inDiff)<=ti&&abs(outDiff)<=to){
            // Actual agreement within the quantization/integration tolerance;
            // carry an error allowance so lag is not counted again.
            return CounterEnergyStep(base(qualified=true,mi=if(s.observed.inAh>0.0)ti else 0.0,
                mo=if(s.observed.outAh>0.0)to else 0.0,stationarySince=stationarySince),rows)
        }
        // Do not generate warning spam for ordinary delayed online updates.
        // If they never converge, restart an unqualified witness and retain
        // discrepancy only as evidence (never as compensation).
        if(b.wall-s.anchor.wall>=3_600_000L){
            rows+=row(CounterEnergyKind.REFERENCE,s.anchor,"ONLINE_COUNTER_DIVERGENCE",maxOf(0.0,inDiff),maxOf(0.0,outDiff),s)
            return CounterEnergyStep(base(stationarySince=stationarySince),rows)
        }
        return CounterEnergyStep(s,rows)
    }
}
