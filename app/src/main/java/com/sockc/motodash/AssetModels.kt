package com.sockc.motodash

import android.content.Context
import java.security.MessageDigest
import java.util.Locale

/** Existing stores keep their validated 64-hex key format. The namespace is
 * distinct from legacy Bluetooth hashes and connection partitions. */
internal object AssetModelKeys{
    private fun sha(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt() and 255)}
    fun engine(battery:AssetId)=sha("asset-battery-engine-v1|"+battery.value)
    fun range(vehicle:AssetId,battery:AssetId)=sha("asset-range-v1|"+vehicle.value+"|"+battery.value)
    fun range(scope:CaptureScope?):String?{
        val s=scope?:return null
        if(s.installation==null)return null
        return range(s.vehicle?:return null,s.battery?:return null)
    }
    fun engine(scope:CaptureScope?)=scope?.battery?.let{engine(it)}
}
internal object AssetBatteryEngine{
    /** Same physical battery, new BMS binding/installation: keep prior measured
     * history, never bridge the old hardware counters, discard incomplete cycle
     * and rest witness, require a fresh independent calibration anchor. */
    fun rebase(old:EngineState?,sample:EngineSample,rated:Double):EngineState{
        val n=BatteryEngine.initial(sample,rated)
        if(old==null)return n
        val sameConfig=old.last.cells==sample.cells&&kotlin.math.abs(old.rated-n.rated)<=.01
        // Keep the physical battery's independently learned history. A new BMS or
        // installation is an unresolved observation gap, not proof that its raw SOC
        // represents independent remaining Ah. A same-config previous estimate is
        // explicitly a low-confidence reference; no old counter is bridged.
        val retained=if(sameConfig)old.remaining else null
        val basis=if(retained!=null)BatteryBasis.SOURCE_CHANGE_REFERENCE else BatteryBasis.UNKNOWN
        val next=n.copy(remaining=retained,basis=basis,confidence=if(retained!=null)BatteryConfidence.LOW else BatteryConfidence.UNKNOWN,
            measured=old.measured,recovered=old.recovered,reference=old.reference,
            capacityEvidence=if(sameConfig)old.capacityEvidence else emptyList(),
            restEvidence=if(sameConfig)old.restEvidence else emptyList(),
            lastFullAt=old.latestFull,correctionSteps=old.correctionSteps,correctionNetAh=old.correctionNetAh,
            events=(old.events+EngineEvent(sample.wall,"资产采集基准重建","保护板或安装关系变化；旧剩余容量仅参考，不跨来源积分或恢复累计计数",old.remaining,retained)).takeLast(120),
            unknownGaps=old.unknownGaps+1,verifiedIn=false,verifiedOut=false,sinceFull=false,cycle=null,rest=null)
        val bounded=next.remaining?.takeIf{it<=next.capacity}
        return if(bounded!=null)next else next.copy(remaining=null,basis=BatteryBasis.UNKNOWN,confidence=BatteryConfidence.UNKNOWN)
    }
}
internal data class AssetRangeResult(val prediction:RangePrediction,val basis:String)
internal object AssetRangeModels{
    /** Missing combination history is clearly marked. No use of another battery's
     * consumption, no fixed-speed fiction, and no fallback to a legacy pack model. */
    fun prediction(c:Context,s:AssetHistorySnapshot,vehicle:AssetId,battery:AssetId,wall:Long,basicWhPerKm:Double?=null):AssetRangeResult{
        val key=AssetModelKeys.range(vehicle,battery)
        val profile=RangeLearningStore.prediction(c,key,wall)
        val history=s.index.historical(s.records,vehicle,battery)
        return classify(profile,history,basicWhPerKm)
    }
    fun classify(profile:RangeProfile?,historical:Double?,basicWhPerKm:Double?=null):AssetRangeResult{
        val p=DynamicRange.overall(profile,historical)
        val baseline=basicWhPerKm?.takeIf{it.isFinite()&&it in 5.0..300.0}
        if(p.consumption==null&&baseline!=null)return AssetRangeResult(RangePrediction(baseline,true),"配置基础参考 · 非组合实测")
        return AssetRangeResult(p,when{
            p.consumption==null->"组合样本不足 · 尚无可用估算"
            p.reference->"组合历史参考估算"
            else->"车辆与电池组合实测历史"
        })
    }
}
