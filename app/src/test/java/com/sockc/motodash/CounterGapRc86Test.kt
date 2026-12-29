package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class CounterGapRc86Test {
    private val start=1_000_000L
    private fun b(ah:Double=89.0)=Battery(76.67,-12.5,66,135.0,ah,-958,listOf(3830,3836),listOf(16),18,16,0L,0L,0,1,1)
    private fun point(at:Long,cin:Double)=BatteryLogPoint(at,76.67,-12.5,-958,66,89.0,6,16,18,
        "3830,3836",speed=0.0,source="GPS",cumIn=cin,cumOut=213.09)
    @Test fun latestUnsavedPhysicalBaselineSurvivesGapAndDuplicatePoll(){
        val sampler=BatteryLogSampler()
        sampler.step("A",1000,start,b(),null,false)
        assertTrue(sampler.step("A",2000,start+1000,b(89.0034),null,false).isEmpty())
        assertTrue(sampler.step("A",2000,start+1100,b(90.0),null,false).isEmpty())
        sampler.reset(BatteryLogRecoveryReason.TRANSPORT_CLOSED)
        sampler.reset()
        sampler.step("A",9400,start+8400,b(89.029),null,false)
        assertEquals(BatteryLogRecoveryReason.TRANSPORT_CLOSED,sampler.recoveryReason)
        assertEquals(start+1000,sampler.recoveryBaseline!!.point.at)
        assertEquals(89.0034,sampler.recoveryBaseline!!.point.remaining,0.00001)
        assertEquals(2000L,sampler.recoveryBaseline!!.elapsed)
        assertEquals(7400L,sampler.recoveryClock!!.observedMillis)
    }
    @Test fun transportClosureUsesNewerDecodedBleFrameNotOlderHistoryTick(){
        val sampler=BatteryLogSampler()
        sampler.step("A",1000,start,b(),null,false)
        val raw=BatteryLogPoint.from(start+900,b(89.003))
        val capture=CounterGapBaseline("A",raw,1900L)
        val preserved=sampler.reset(BatteryLogRecoveryReason.TRANSPORT_CLOSED,capture)!!
        assertEquals(capture,preserved)
        assertTrue(preserved.archivePoint().event.startsWith(CounterGapClassifier.BASELINE_EVENT))
        assertTrue(preserved.archivePoint().event.contains("1900 ms"))
        assertNull(sampler.reset(BatteryLogRecoveryReason.SAMPLE_UNAVAILABLE,capture))
        sampler.step("A",9300,start+8300,b(89.03),null,false)
        assertEquals(raw,sampler.recoveryBaseline!!.point)
        assertEquals(7400L,sampler.recoveryClock!!.observedMillis)
    }
    @Test fun contradictorySameReceiveClockCannotBecomeGapBaseline(){
        val sampler=BatteryLogSampler()
        sampler.step("A",1000,start,b(),null,false)
        assertNull(sampler.reset(BatteryLogRecoveryReason.TRANSPORT_CLOSED,
            CounterGapBaseline("A",BatteryLogPoint.from(start,b(100.0)),1000L)))
        sampler.step("A",8400,start+7400,b(),null,false)
        assertEquals(BatteryLogRecoveryReason.CLOCK_RESET,sampler.recoveryReason)
        assertNull(sampler.recoveryBaseline)
    }
    @Test fun wallClockChangesAndDeviceSwitchBreakEvidence(){
        val sampler=BatteryLogSampler()
        sampler.step("A",1000,start,b(),null,false)
        sampler.step("A",2000,start+5000,b(),null,false)
        assertEquals(BatteryLogRecoveryReason.CLOCK_RESET,sampler.recoveryReason)
        assertNull(sampler.recoveryBaseline)
        sampler.reset()
        sampler.step("B",3000,start+6000,b(),null,false)
        assertEquals(BatteryLogRecoveryReason.PACK_CHANGED,sampler.recoveryReason)
        assertNull(sampler.recoveryBaseline)
        sampler.reset();sampler.step("B",500,start+7000,b(),null,false)
        assertEquals(BatteryLogRecoveryReason.CLOCK_RESET,sampler.recoveryReason)
        assertNull(sampler.recoveryClock)
    }
    @Test fun exactBaselineAndMonotonicTimeRequiredForRuntimeNormal(){
        val a=point(start,201.864)
        val z=point(start+8400,201.890)
        val context=CounterGapContext(BatteryLogRecoveryReason.SAMPLE_GAP,clock=CounterGapClock(a.at,7400),
            baseline=CounterGapBaseline("A",a,500),requirePhysicalClock=true)
        val d=CounterGapClassifier.classify("A",a,z,context)!!
        assertEquals(CounterGapKind.NORMAL,d.kind)
        assertTrue(d.point.event.contains("7400 ms"))
        assertEquals(CounterGapKind.UNKNOWN,CounterGapClassifier.classify("A",a,z,context.copy(baseline=null))!!.kind)
        assertEquals(CounterGapKind.UNKNOWN,CounterGapClassifier.classify("B",a,z,context)!!.kind)
        assertEquals(CounterGapKind.UNKNOWN,CounterGapClassifier.classify("A",a.copy(cumIn=201.8),z,context)!!.kind)
        assertEquals(CounterGapKind.UNKNOWN,CounterGapClassifier.classify("A",a,z,context.copy(clock=CounterGapClock(a.at,100)))!!.kind)
    }
    @Test fun archiveOnlyClockBoundaryCannotBecomeRecoveredCounterEvidence(){
        val a=point(start,201.864)
        val b=point(start+7400,201.890).copy(event="连接/恢复")
        val context=CounterGapContext(requirePhysicalClock=true)
        val d=CounterGapClassifier.classify("A",a,b,context)!!
        assertEquals(CounterGapKind.UNKNOWN,d.kind)
        // Explicit gap event is a hard counter boundary, regardless of wall difference.
        val evidence=EventEvidenceBuilder(b.at);val s=CanonicalLogStream(evidence::accept)
        s.accept(a);s.accept(b);s.accept(d.point);s.finish()
        assertNull(evidence.result().counterGap)
        assertFalse(evidence.result().adjacent)
    }
    @Test fun voltageStableSupportsCounterAndIntegralButIsNeverSufficient(){
        val a=point(start,201.864).copy(current=0.0,power=0)
        val z=a.copy(at=a.at+1000,soc=69,remaining=a.remaining+3.0,integratedAh=0.0,event="SOC/Ah 跳变")
        val e=CapacityCorrection.evidence(a,z)
        assertEquals(CorrectionClass.CAPACITY,e.classification)
        assertEquals(CorrectionVoltageEvidence.STABLE_NEAR_ZERO,e.voltage)
        assertTrue(e.counterAgrees)
        assertEquals(3.0,e.residual!!,1e-8)
        val unknown=CapacityCorrection.evidence(a.copy(cumIn=null),z)
        assertEquals(CorrectionClass.UNKNOWN,unknown.classification)
        assertEquals(CorrectionVoltageEvidence.STABLE_NEAR_ZERO,unknown.voltage)
        assertFalse(unknown.counterAgrees)
        assertEquals(CorrectionVoltageEvidence.LOAD_CHANGE,
            CapacityCorrection.voltageEvidence(a,z.copy(current=20.0,power=1500,voltage=76.0)))
    }
}