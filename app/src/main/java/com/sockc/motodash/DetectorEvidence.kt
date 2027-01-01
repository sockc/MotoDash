package com.sockc.motodash

import kotlin.math.abs
import org.json.JSONObject

/** Detector evidence can corroborate one independently confirmed engine cycle, never create a second sample. */
data class DetectorRunProof(val source:String,val boot:Long,val startAt:Long,val endAt:Long){
    val valid get()=source.matches(Regex("[0-9a-f]{64}"))&&boot>=0&&startAt>=0&&endAt>=startAt
}
data class DetectorAnchor(val source:String,val boot:Long,val runStart:Long,val wall:Long,val at:Long,
    val input:Double,val output:Double,val inputCounter:Double,val outputCounter:Double){
    val valid get()=source.matches(Regex("[0-9a-f]{64}"))&&boot>=0&&runStart>0&&wall>=runStart&&at>=0&&
        listOf(input,output,inputCounter,outputCounter).all{it.isFinite()&&it>=0}
}
data class DetectorCapacityLink(val start:DetectorAnchor,val end:DetectorAnchor){
    val netAh get()=(end.output-start.output)-(end.input-start.input)
    val valid get()=start.valid&&end.valid&&start.source==end.source&&start.boot==end.boot&&start.runStart==end.runStart&&
        end.wall>start.wall&&end.at>start.at&&EngineGapClock.proven(start.wall,start.at,start.boot,end.wall,end.at,end.boot,true)&&
        end.input>=start.input&&end.output>=start.output&&end.inputCounter>=start.inputCounter&&end.outputCounter>=start.outputCounter&&netAh.isFinite()&&netAh>0
}
internal object DetectorEvidence {
    private fun agrees(a:Double,b:Double)=a.isFinite()&&b.isFinite()&&abs(a-b)<=maxOf(.05,maxOf(abs(a),abs(b))*.08)
    fun begin(source:String?,boot:Long?,p:MeasureSample):DetectorRunProof?{
        val b=p.battery
        return if(source!=null&&boot!=null&&b.protectionKnown&&b.protection==0L&&b.counters.chargeAh?.let{it.isFinite()&&it>=0}==true&&
            b.counters.dischargeAh?.let{it.isFinite()&&it>=0}==true)
            DetectorRunProof(source,boot,p.at,p.at).takeIf{it.valid}else null
    }
    fun advance(run:CapacityRun,old:MeasureSample?,p:MeasureSample,m:Measure?,source:String?,boot:Long?):DetectorRunProof?{
        val proof=run.detectorProof?:return null
        if(old==null||m==null||!proof.valid||source!=proof.source||boot!=proof.boot||old.wall!=run.end||old.at!=proof.endAt||
            !old.battery.protectionKnown||!p.battery.protectionKnown||old.battery.protection!=0L||p.battery.protection!=0L||
            !EngineGapClock.proven(old.wall,old.at,proof.boot,p.wall,p.at,boot,true)||
            CounterReconciliation.between(run.end,p.wall,run.endIn,run.endOut,p.battery.counters.chargeAh,p.battery.counters.dischargeAh)==null)return null
        return proof.copy(endAt=p.at)
    }
    fun anchor(run:CapacityRun,sample:EngineSample,source:String,rated:Double):DetectorAnchor?{
        val proof=run.detectorProof?:return null
        if(!proof.valid||proof.source!=source||sample.bootCount!=proof.boot||run.charge||!run.trackingGaps||
            run.endUnconfirmed||run.gaps!=0||run.omittedGaps!=0||run.gapEvidence.isNotEmpty()||!run.validCounters||sample.protection||
            !sample.valid||abs(run.rated-rated)>.01||run.end!=sample.wall||proof.endAt!=sample.at||
            run.endSoc!=sample.soc||run.endAh!=sample.remaining||run.endVoltage!=sample.voltage||
            run.endIn!=sample.inAh||run.endOut!=sample.outAh||
            abs(run.totals.seconds*1000-(proof.endAt-proof.startAt))>1.0||
            abs((run.end-run.start)-(proof.endAt-proof.startAt))>2000)return null
        return DetectorAnchor(source,proof.boot,run.start,sample.wall,sample.at,run.totals.inAh,run.totals.outAh,
            sample.inAh?:return null,sample.outAh?:return null).takeIf{it.valid}
    }
    /** Cross-check exact anchored interval. Same measurement is still represented by the engine's one capacity sample. */
    fun link(start:DetectorAnchor?,end:DetectorAnchor?,cycle:EngineCycle,e:CapacityEvidence,previous:List<CapacityEvidence>):DetectorCapacityLink?{
        if(start==null||end==null||cycle.invalid||cycle.recoveredGaps!=0||e.recoveredGaps!=0||e.recoveredAh!=0.0||
            cycle.recovered.input!=0.0||cycle.recovered.output!=0.0||cycle.start!=start.wall||e.start!=start.wall||e.end!=end.wall||
            previous.any{it.start<e.end&&it.end>e.start})return null
        val link=DetectorCapacityLink(start,end)
        if(!link.valid)return null
        val input=end.input-start.input;val output=end.output-start.output
        // Check net (split direction at zero crossings differs between engines) and independently reconcile both counter directions.
        if(!agrees(input,end.inputCounter-start.inputCounter)||!agrees(output,end.outputCounter-start.outputCounter)||
            !agrees(cycle.measured.input,end.inputCounter-start.inputCounter)||!agrees(cycle.measured.output,end.outputCounter-start.outputCounter)||
            abs(link.netAh-e.observedAh)>maxOf(.005,abs(e.observedAh)*.0001)||abs(e.ah-e.observedAh)>.000001)return null
        return link
    }
    fun proofJson(p:DetectorRunProof)=JSONObject().put("source",p.source).put("boot",p.boot).put("startAt",p.startAt).put("endAt",p.endAt)
    fun proof(j:JSONObject)=DetectorRunProof(j.getString("source"),j.getLong("boot"),j.getLong("startAt"),j.getLong("endAt")).takeIf{it.valid}
    fun anchorJson(a:DetectorAnchor)=JSONObject().put("source",a.source).put("boot",a.boot).put("runStart",a.runStart).put("wall",a.wall).put("at",a.at)
        .put("in",a.input).put("out",a.output).put("ci",a.inputCounter).put("co",a.outputCounter)
    fun anchor(j:JSONObject)=DetectorAnchor(j.getString("source"),j.getLong("boot"),j.getLong("runStart"),j.getLong("wall"),j.getLong("at"),
        j.getDouble("in"),j.getDouble("out"),j.getDouble("ci"),j.getDouble("co")).takeIf{it.valid}
    fun linkJson(l:DetectorCapacityLink)=JSONObject().put("start",anchorJson(l.start)).put("end",anchorJson(l.end))
    fun link(j:JSONObject,e:CapacityEvidence):DetectorCapacityLink?{
        val a=anchor(j.getJSONObject("start"))?:return null;val b=anchor(j.getJSONObject("end"))?:return null
        return DetectorCapacityLink(a,b).takeIf{it.valid&&it.start.wall==e.start&&it.end.wall==e.end&&e.recoveredGaps==0&&e.recoveredAh==0.0&&
            abs(it.netAh-e.observedAh)<=maxOf(.005,abs(e.observedAh)*.0001)}
    }
}
