package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.ceil

/** Read-only time-to-full projection shared by the phone and AA. It consumes the
 * existing scoped live dashboard and memory-only sample window; never creates a
 * charge session, learns capacity, requests another sample or changes wake policy. */
internal data class ChargeEta(val minutes:Int,val finishWall:Long,val source:String)
internal object ChargeEtaProjection {
    private const val MAX_MINUTES=1440
    private const val RECENT_MS=12_000L
    private const val WINDOW_MS=60_000L
    private const val GAP_MS=2500L

    fun project(d:Dashboard,pack:String?,motion:SmartHomeMotion,now:Long,wall:Long):ChargeEta? {
        if(pack.isNullOrBlank()||motion==SmartHomeMotion.MOVING||motion==SmartHomeMotion.POSSIBLE_MOVING)return null
        if(d.recording||d.tripLive?.let{it.pack==pack&&it.kind==SessionKind.RIDE}==true)return null
        val record=d.session?.takeIf{it.pack==pack&&it.kind==SessionKind.CHARGE&&it.qualified&&
            it.seconds.isFinite()&&it.evidence?.chargeProof?.phase==ChargePhase.CHARGING}?:return null
        // BMS link, family, scope and monotonic freshness use the established RC5 gate.
        // No Dashboard battery snapshot, independent estimated capacity or cloud SOC.
        val b=UnifiedEnergy.live(d,pack,now)?:return null
        if(!b.current.isFinite()||b.current>=-.1||b.power>=-10||!b.voltage.isFinite()||b.voltage<=0)return null
        if(!b.capacity.isFinite()||b.capacity<=0||!b.remaining.isFinite()||b.remaining<0||b.remaining>=b.capacity)return null
        val freshSpeed=d.speed.takeIf{d.speedSource!=null&&LiveHistory.fresh(now,d.gpsAt)}
        if(freshSpeed?.let{!it.isFinite()||it>=2.0}==true)return null
        val missing=b.capacity-b.remaining
        val sampledWall=wall-(now-d.batteryAt)
        if(wall<=0L||sampledWall<=0L||record.start !in 1L..sampledWall||record.end !in record.start..wall)return null

        // Trust a valid BMS-reported duration first, but only with known raw missing
        // capacity and credible current charge. The estimate is still a reference.
        val reported=b.counters.chargeRemainingMinutes?.takeIf{it in 1..MAX_MINUTES}
        if(reported!=null)return result(reported,sampledWall,wall,"BMS 估算")

        // The rolling history is the existing in-memory chart history, not a second
        // sampler. Only its newest contiguous valid charging suffix is used. A pause,
        // loss, movement, session start, time reversal or correction breaks the window.
        val currents=ArrayList<Pair<Long,Double>>(64)
        val current=-b.current
        currents.add(d.batteryAt to current)
        var prevAt=d.batteryAt
        var prevWall=sampledWall
        var prevRemaining=b.remaining
        var prevSoc=b.soc.toDouble()
        for(p in d.extendedHistory.asReversed()){
            if(p.at>=d.batteryAt)continue
            if(d.batteryAt-p.at>WINDOW_MS||p.wall<record.start)break
            val dt=prevAt-p.at
            val wdt=prevWall-p.wall
            if(dt !in 1..GAP_MS||wdt<=0||abs(wdt-dt)>2000)break
            val a=p.current?:break
            val kw=p.power?:break
            val volts=p.voltage?:break
            val remaining=p.remaining?:break
            val soc=p.soc?:break
            if(!a.isFinite()||a>=-.1||!kw.isFinite()||kw>=-.01||!volts.isFinite()||volts<=0||
                !remaining.isFinite()||remaining !in 0.0..b.capacity||!soc.isFinite()||soc !in 0.0..100.0||
                p.speed?.let{!it.isFinite()||it>=2.0}==true)break
            // Capacity discontinuity is not physical charging and must not connect
            // two history windows across a calibration/asset transition.
            if(abs(prevSoc-soc)>2.0||abs(prevRemaining-remaining)>
                maxOf(.2,maxOf(current,-a)*dt/3_600_000.0*3.0))break
            currents.add(p.at to -a)
            prevAt=p.at;prevWall=p.wall;prevRemaining=remaining;prevSoc=soc
        }
        val recent=currents.filter{d.batteryAt-it.first<=RECENT_MS}.map{it.second}
        val all=currents.map{it.second}
        val stable=recent.size>=4&&currents.any{d.batteryAt-it.first in 3000L..RECENT_MS}
        val nearFull=b.soc>=90||missing/b.capacity<=.10
        val shortMedian=quantile(recent,.5)
        val longMedian=quantile(all,.5)
        // A persistent decrease must lengthen rather than shorten the estimate.
        // Near full, use the lower observed quartile of recent valid rates to avoid
        // extrapolating the earlier constant-current phase. No invented taper model.
        val rate=if(stable)minOf(shortMedian,longMedian,if(nearFull)quantile(recent,.25)else shortMedian)else current
        if(!rate.isFinite()||rate<=.1)return null
        val minutes=ceil(missing/rate*60.0).takeIf{it.isFinite()&&it in 1.0..MAX_MINUTES.toDouble()}?.toInt()?:return null
        val source=when{
            stable&&(nearFull||shortMedian<longMedian*.9)->"低电流参考"
            stable->"近期电流参考"
            else->"当前电流参考"
        }
        return result(minutes,sampledWall,wall,source)
    }

    private fun quantile(values:List<Double>,q:Double):Double{
        val sorted=values.sorted()
        return sorted[(q*(sorted.size-1)).toInt()]
    }
    private fun result(minutes:Int,sampledWall:Long,wall:Long,source:String):ChargeEta?{
        val duration=minutes*60_000L
        if(sampledWall>Long.MAX_VALUE-duration)return null
        val finish=sampledWall+duration
        return ChargeEta(minutes,finish,source).takeIf{finish>=wall}
    }
}

/** Measured charge presentation only. Never backfill totals from SOC, remaining Ah or cloud.
 * A pending/paused session may show its recorded totals, not increasing wall time. */
internal data class ChargeDisplayTotals(val start:Long?=null,val effectiveSeconds:Long?=null,val ah:Double?=null,val wh:Double?=null){
    companion object{
        fun from(record:SessionRecord?,pack:String?,wall:Long):ChargeDisplayTotals{
            val r=record?.takeIf{pack!=null&&it.pack==pack&&it.kind==SessionKind.CHARGE&&it.qualified&&it.start in 1L..wall&&it.end in it.start..wall}
                ?:return ChargeDisplayTotals()
            val duration=r.seconds.takeIf{it.isFinite()&&it>=0.0}
            val measured=duration!=null&&duration>0.0
            return ChargeDisplayTotals(r.start,duration?.toLong(),
                r.chargeAh.takeIf{measured&&it.isFinite()&&it>=0.0},
                r.chargeWh.takeIf{measured&&it.isFinite()&&it>=0.0})
        }
    }
}
