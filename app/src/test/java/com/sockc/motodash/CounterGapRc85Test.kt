package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class CounterGapRc85Test{
    private val at=1_000_000L
    private val pack="pack"
    private fun p(at:Long,cin:Double,cout:Double=213.090,current:Double=-12.5,speed:Double?=0.0,event:String="连接/恢复")=
        BatteryLogPoint(at,76.67,current,(76.67*current).toInt(),66,88.996,6,16,18,"3830,3836",event,speed,"GPS",cin,cout)
    @Test fun actualSevenPointFourSecondChargingObservationIsData(){
        val a=p(at,201.864)
        val b=p(at+7400,201.890).copy(voltage=76.68,remaining=89.022)
        val session=CounterGapCharge(pack,"charge-1",at-60000,at,b.at,1000,1007)
        val d=CounterGapClassifier.classify(pack,a,b,CounterGapContext(BatteryLogRecoveryReason.SAMPLE_GAP,session,CounterGapClock(a.at,7400)))!!
        assertEquals(CounterGapKind.NORMAL,d.kind)
        assertEquals("charge-1",d.chargeSessionId)
        assertTrue(d.point.event.startsWith(CounterGapClassifier.NORMAL_PREFIX))
        assertTrue(d.point.event.contains("+0.026 Ah"))
        assertTrue(d.point.event.contains("采样间隔"))
        assertEquals(b,d.point.copy(event=b.event))
        assertNull(d.point.integratedAh)
    }
    @Test fun repeatedCounterCompensationOnlyLinksSameQualifiedSession(){
        listOf(.011,.060,.225).forEach{input->
            val elapsed=(input/12.5*3600000).toLong()
            val a=p(at,100.0)
            val b=p(at+elapsed,100.0+input)
            val session=CounterGapCharge(pack,"charge-1",at-60000,at,b.at,1000,1000+elapsed/1000)
            val context=CounterGapContext(BatteryLogRecoveryReason.TRANSPORT_CLOSED,session,CounterGapClock(a.at,elapsed))
            val d=CounterGapClassifier.classify(pack,a,b,context)!!
            assertEquals(CounterGapKind.NORMAL,d.kind)
            assertEquals("charge-1",d.chargeSessionId)
            val other=CounterGapClassifier.classify("different-pack",a,b,context)!!
            assertNull(other.chargeSessionId)
            assertTrue(other.point.event.contains("来源未确认"))
            val afterSwitch=CounterGapClassifier.classify(pack,a,b,context.copy(reason=BatteryLogRecoveryReason.PACK_CHANGED))!!
            assertEquals(CounterGapKind.UNKNOWN,afterSwitch.kind)
            assertNull(afterSwitch.chargeSessionId)
        }
    }
    @Test fun unknownSourceAndDirectionRemainDistinct(){
        val a=p(at,100.0)
        val b=p(at+10000,100.035)
        val c=CounterGapContext()
        val mixed=b.copy(cumOut=213.110)
        assertEquals(CounterGapKind.UNKNOWN,CounterGapClassifier.classify(pack,a,mixed,c)!!.kind)
        val regen=CounterGapClassifier.classify(pack,a.copy(speed=15.0),b.copy(speed=14.0),c)!!
        assertEquals(CounterGapKind.NORMAL,regen.kind)
        assertTrue(regen.point.event.contains("回充方向一致"))
        assertNull(regen.chargeSessionId)
        val out=CounterGapClassifier.classify(pack,p(at,100.0,current=12.5),p(at+10000,100.0,213.125,current=12.5),c)!!
        assertEquals(CounterGapKind.NORMAL,out.kind)
        assertTrue(out.point.event.contains("放电方向一致"))
        val parked=CounterGapClassifier.classify(pack,p(at,100.0,current=0.0),p(at+10000,100.1,current=0.0),c)!!
        assertEquals(CounterGapKind.UNKNOWN,parked.kind)
    }
    @Test fun rollbackAndImpossibleDeltaRequireSeparateEvidence(){
        val a=p(at,100.0);val b=p(at+1000,1010.0)
        assertEquals(CounterGapKind.RESET,CounterGapClassifier.classify(pack,a,b.copy(cumIn=10.0),CounterGapContext())!!.kind)
        assertEquals(CounterGapKind.UNKNOWN,CounterGapClassifier.classify(pack,a,b,CounterGapContext())!!.kind)
        val clock=CounterGapContext(BatteryLogRecoveryReason.SAMPLE_GAP,clock=CounterGapClock(a.at,1000))
        assertEquals(CounterGapKind.IMPLAUSIBLE,CounterGapClassifier.classify(pack,a,b,clock)!!.kind)
        assertEquals(CounterGapKind.UNKNOWN,CounterGapClassifier.classify(pack,a,b,clock.copy(clock=CounterGapClock(a.at,10000)))!!.kind)
        assertNull(CounterGapClassifier.classify(pack,a,b.copy(cumIn=null),clock))
    }
    @Test fun physicalDuplicateEvidenceNeverInventsEndpoint(){
        val a=p(at,100.0)
        assertNotNull(CounterGapClassifier.endpoint(listOf(a,a.copy(event="跳变前"))))
        assertNull(CounterGapClassifier.endpoint(listOf(a,a.copy(cumIn=100.5))))
    }
    @Test fun samplingGapAndTransportClosureAreDifferent(){
        val s=BatteryLogSampler()
        val b=Battery(77.0,0.5,50,135.0,67.5,38,listOf(3850,3851),listOf(20),22,20,0L,0L,0,1,1)
        s.step(pack,1000,at,b,null,false)
        assertEquals(BatteryLogRecoveryReason.INITIAL,s.recoveryReason)
        assertEquals("连接/恢复",s.step(pack,9000,at+8000,b,null,false).single().event)
        assertEquals(BatteryLogRecoveryReason.SAMPLE_GAP,s.recoveryReason)
        assertEquals(CounterGapClock(at,8000),s.recoveryClock)
        s.reset(BatteryLogRecoveryReason.TRANSPORT_CLOSED);s.reset()
        assertEquals("连接/恢复",s.step(pack,19000,at+18000,b,null,false).single().event)
        assertEquals(BatteryLogRecoveryReason.TRANSPORT_CLOSED,s.recoveryReason)
        assertEquals(CounterGapClock(at+8000,10000),s.recoveryClock)
        s.step("different",20000,at+19000,b,null,false)
        assertEquals(BatteryLogRecoveryReason.PACK_CHANGED,s.recoveryReason)
        assertNull(s.recoveryClock)
    }
    @Test fun trackerAlreadyAccountsCounterIntervalWithoutArchiveDoubleCount(){
        val tracker=PersistentChargeTracker{"charge-1"}
        fun sample(t:Long)=SessionSample(pack,t,at+t,0.0,-958.375,-12.5,66,6,16,cumIn=100.0+12.5*t/3600000,cumOut=213.09,
            voltage=76.67,remaining=88.996,chargeCounterSeconds=1000+t/1000)
        val observed=ChargeCounterObservation("same-scope",10L,true)
        (0L..31L).forEach{tracker.step(sample(it*1000),false,true,observation=observed)}
        val prior=tracker.captureRecord!!
        val a=p(prior.end,prior.endIn!!)
        val t=38400L
        tracker.step(sample(t),false,true,observation=observed)
        val after=tracker.captureRecord!!
        val b=p(after.end,after.endIn!!)
        val d=CounterGapClassifier.classify(pack,a,b,CounterGapContext(BatteryLogRecoveryReason.SAMPLE_GAP,CounterGapCharge.from(prior,after),CounterGapClock(a.at,7400)))!!
        assertEquals("charge-1",d.chargeSessionId)
        assertEquals(prior.chargeAh,after.chargeAh,1e-9)
        assertEquals(prior.chargeWh,after.chargeWh,1e-9)
        assertEquals(12.5*7400/3600000.0,after.evidence!!.chargeProof!!.recoveredAh,1e-9)
        tracker.step(sample(t+1000),false,true,observation=observed)
        val next=tracker.captureRecord!!
        assertEquals(prior.chargeAh+12.5/3600.0,next.chargeAh,1e-9)
        assertEquals(after.evidence!!.chargeProof!!.recoveredAh,next.evidence!!.chargeProof!!.recoveredAh,1e-9)
    }
    @Test fun gapInspectorShowsCounterReferenceButNotContinuousIntegral(){
        val b=EventEvidenceBuilder(at+7400)
        val stream=CanonicalLogStream(b::accept)
        val a=p(at,201.864,event="")
        val z=p(at+7400,201.890)
        stream.accept(a);stream.accept(z);stream.accept(z.copy(event="正常计数补偿"));stream.finish()
        val evidence=b.result()
        assertFalse(evidence.adjacent);assertNull(evidence.counterIn)
        assertEquals(.026,evidence.counterGap!!.input,1e-9)
        assertEquals(0.0,evidence.counterGap!!.output,1e-9)
        val reset=EventEvidenceBuilder(z.at)
        val resetStream=CanonicalLogStream(reset::accept)
        resetStream.accept(a);resetStream.accept(z);resetStream.accept(z.copy(event="BMS 累计计数器重置/回退"));resetStream.finish()
        assertNull(reset.result().counterGap)
    }
}
