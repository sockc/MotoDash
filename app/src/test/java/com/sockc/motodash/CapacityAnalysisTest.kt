package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class CapacityAnalysisTest {
    private fun charge(id:String,ah:Double=54.0)=SessionRecord(id,"pack1",SessionKind.CHARGE,1000,3601000,3600.0,chargeWh=4000.0,chargeAh=ah,startSoc=40,endSoc=80,maxDelta=5,maxTemp=30)
    private fun ride(id:String,wh:Double)=SessionRecord(id,"pack1",SessionKind.RIDE,1000,601000,600.0,10.0,wh,startSoc=80,endSoc=70,maxDelta=8,maxTemp=25)
    @Test fun capacityUsesIndependentRecordedSegmentsAndMedian(){
        val rows=listOf(charge("a",52.0),charge("b",54.0),charge("c",56.0),charge("a",52.0),charge("active",90.0),charge("other",90.0).copy(pack="pack2"),charge("nogps").copy(gpsMissing=true),charge("gap").copy(end=10000000),charge("small").copy(endSoc=50),charge("mixed").copy(dischargeWh=200.0))
        val s=CapacityAnalysis.summarize(rows,"pack1","active")
        assertEquals(3,s.samples.size)
        assertEquals(135.0,s.medianAh!!,0.001)
        assertEquals(130.0,s.minAh!!,0.001)
        assertEquals(140.0,s.maxAh!!,0.001)
    }
    @Test fun insufficientAndUnknownPackAreNotCapacityMeasurements(){
        assertNull(CapacityAnalysis.summarize(listOf(charge("a"),charge("b")),"pack1",null).medianAh)
        assertTrue(CapacityAnalysis.summarize(listOf(charge("a")),null,null).samples.isEmpty())
    }
    @Test fun scenariosUseFreshRemainingAndSeparatePack(){
        val rows=listOf(ride("a",300.0),ride("b",400.0),ride("c",500.0),ride("active",900.0),ride("other",900.0).copy(pack="pack2"))
        val p=RidePreferences()
        val s=CapacityAnalysis.range(rows,"pack1","active",100.0,p)
        assertEquals(3,s.rides)
        assertEquals(40.0,s.typicalWhKm!!,0.001)
        assertEquals(155.7,s.typicalKm!!,0.001)
        assertEquals(124.56,s.shortKm!!,0.001)
        assertEquals(207.6,s.longKm!!,0.001)
        assertNull(CapacityAnalysis.range(rows,"pack1","active",null,p).typicalKm)
        assertNull(CapacityAnalysis.range(rows.take(2),"pack1",null,100.0,p).typicalKm)
    }
    @Test fun dailyCellSpreadRequiresMatchedSamples(){
        val day=86400000L
        val rows=(0..4).map{CellSnapshot(day+it*60000L,80,1.0,listOf(4000,4000+it*2))}+
            (0..3).map{CellSnapshot(day*2+it*60000L,80,1.0,listOf(4000,4020))}+
            CellSnapshot(day,80,4.0,listOf(4000,4100))
        val r=CapacityAnalysis.dailyCells(rows,2,4,ZoneId.of("UTC"))
        assertEquals(1,r.size)
        assertEquals(5,r[0].samples)
        assertEquals(4.0,r[0].medianMv,0.001)
        assertEquals(8,r[0].maxMv)
    }
    @Test fun alarmSnapshotPreservesActualTriggerAndThreshold(){
        val b=Battery(81.04,10.0,15,135.0,20.0,810,listOf(4000,4110),listOf(63),55,12,0,0,0,1,1)
        val p=RidePreferences(alerts=true,deltaMv=100,temperatureC=60,lowSoc=20)
        val e=AlarmEvent.from("pack1",123,Reminder.DELTA,b,p)
        assertEquals(110,e.measured);assertEquals(100,e.threshold);assertEquals("mV",e.unit)
        assertEquals(63,AlarmEvent.from("pack1",123,Reminder.TEMP,b,p).measured)
        assertEquals(15,AlarmEvent.from("pack1",123,Reminder.SOC,b,p).measured)
    }
    @Test fun compensatedOrCorrectionAffectedChargeCannotBecomeCapacityReference(){
        val p=ChargeProof(phase=ChargePhase.COMPLETE)
        fun row(id:String,proof:ChargeProof=p,jumps:Int=0)=charge(id).copy(evidence=SessionEvidence(chargeProof=proof,socJumps=jumps))
        val rows=listOf(row("measured"),row("counter",p.copy(recoveredAh=2.0)),
            row("unverified",p.copy(referenceAh=2.0)),row("offline",p.copy(offlineSeconds=0.5)),
            row("correction",jumps=1),row("gapEnd").copy(gapEnd=true),row("paused",p.copy(phase=ChargePhase.PAUSED)))
        assertEquals(listOf("measured"),CapacityAnalysis.summarize(rows,"pack1",null).samples.map{it.id})
        assertNull(CapacityAnalysis.summarize(rows,"pack1",null).medianAh)
    }
}
