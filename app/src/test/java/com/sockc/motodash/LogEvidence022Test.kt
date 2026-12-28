package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class LogEvidence022Test {
    private fun p(t:Long,event:String="",current:Double=-24.0,cin:Double=1.0,cout:Double=2.0,speed:Double?=20.0,source:String="GPS")=
        BatteryLogPoint(t,72.0,current,(72*current).toInt(),50,50.0,8,22,25,"3600,3601",event,speed,source,cin,cout)
    @Test fun eventCopiesCountOnceAndConflictNeverBridges(){
        val b=LogEvidenceBuilder(LogInterval(1000,5000))
        b.accept(p(1000));b.accept(p(2000,cin=1.01));b.accept(p(2000,"跳变前",cin=1.01))
        b.accept(p(3000,cin=1.02));b.accept(p(3000,"Ah 异常",current=-10.0,cin=1.02))
        b.accept(p(4000,cin=1.03));b.accept(p(5000,cin=1.04))
        val r=b.result()
        assertEquals(4,r.samples);assertEquals(2,r.duplicates);assertEquals(1,r.conflicts)
        assertEquals(2.0,r.totals.dense.seconds,1e-6)
        assertEquals(24.0*2/3600,r.totals.dense.inAh,1e-6)
        assertEquals(.02,r.totals.counterIn!!,1e-6)
        assertEquals(2.0,r.unknownSeconds,1e-6)
        assertEquals(r,b.result())
    }
    @Test fun sparseChargingIsReferenceAndReconnectUsesOnlyCounter(){
        val b=LogEvidenceBuilder(LogInterval(1000,21000))
        b.accept(p(1000));b.accept(p(6000,cin=1.033));b.accept(p(21000,"连接/恢复",cin=1.133))
        val r=b.result()
        assertEquals(0.0,r.totals.dense.seconds,1e-6)
        assertEquals(5.0,r.totals.sparse.seconds,1e-6)
        assertEquals(24.0*5/3600,r.totals.sparse.inAh,1e-6)
        assertEquals(.133,r.totals.counterIn!!,1e-6)
        assertEquals(20.0,r.totals.gapCounterSeconds,1e-6)
        assertEquals(15.0,r.unknownSeconds,1e-6)
        assertNull(r.totals.pairedWhKm)
    }
    @Test fun resetAndRollbackDoNotCreateCounterRecovery(){
        val b=LogEvidenceBuilder(LogInterval(1000,4000))
        b.accept(p(1000,cin=10.0));b.accept(p(2000,"BMS 累计计数器重置/回退",cin=1.0))
        b.accept(p(3000,cin=.9));b.accept(p(4000,cin=.91))
        val r=b.result()
        assertEquals(.01,r.totals.counterIn!!,1e-6)
        assertEquals(1.0,r.totals.counterSeconds,1e-6)
        assertEquals(2.0,r.totals.dense.seconds,1e-6)
    }
    @Test fun partialEvidenceDoesNotExtrapolateWindowEdges(){
        val b=LogEvidenceBuilder(LogInterval(0,10000),listOf(LogInterval(2000,8000)))
        b.accept(p(1000));b.accept(p(3000,cin=1.01));b.accept(p(5000,cin=1.02));b.accept(p(9000,cin=1.04))
        val r=b.result()
        assertEquals(2.0,r.gaps.single().amounts.dense.seconds,1e-6)
        assertEquals(.01,r.gaps.single().amounts.counterIn!!,1e-6)
        assertEquals(2.0,r.unknownSeconds,1e-6)
        // Entire-range total and gap subtotal are separate projections.
        assertEquals(.04,r.totals.counterIn!!,1e-6)
    }
    @Test fun speedSourceChangeAndMissingSpeedNotPaired(){
        val b=LogEvidenceBuilder(LogInterval(1000,5000))
        b.accept(p(1000,current=20.0));b.accept(p(2000,current=20.0))
        b.accept(p(3000,source="VEHICLE",current=20.0))
        b.accept(p(4000,speed=null));b.accept(p(5000,speed=null))
        val r=b.result()
        assertEquals(4.0,r.totals.dense.seconds,1e-6)
        assertEquals(1.0,r.totals.pairedSeconds,1e-6)
        assertEquals(20.0/3600,r.totals.pairedKm,1e-6)
    }
    @Test fun noSamplesOrUnknownCountersAreNotZeroEvidence(){
        val b=LogEvidenceBuilder(LogInterval(1000,5000))
        assertEquals(0,b.result().samples)
        assertNull(b.result().totals.counterIn)
        assertEquals(4.0,b.result().unknownSeconds,1e-6)
        val c=LogEvidenceBuilder(LogInterval(1000,5000))
        c.accept(p(1000).copy(cumIn=null,cumOut=null));c.accept(p(2000).copy(cumIn=null,cumOut=null))
        assertNull(c.result().totals.counterIn)
    }
    private fun row(id:String,pack:String,start:Long,end:Long,kind:SessionKind=SessionKind.CHARGE)=
        SessionRecord(id,pack,kind,start,end,startSoc=20,maxDelta=5,maxTemp=20)
    @Test fun chargeGapOnlyWhenNoOtherSessionOwnsIt(){
        val a=row("a","pack",1000,2000);val b=row("b","pack",8000,9000)
        val merged=a.copy(end=b.end,segments=listOf(a.id,b.id))
        assertEquals(listOf(LogInterval(2000,8000)),LogEvidenceWindows.charge(merged,listOf(a,b,row("other","different",3000,4000))))
        assertTrue(LogEvidenceWindows.charge(merged,listOf(a,b,row("ride","pack",3000,4000,SessionKind.RIDE))).isEmpty())
        assertTrue(LogEvidenceWindows.charge(merged,listOf(a)).isEmpty())
    }
    @Test fun capacityNeverReaddsVerifiedOrOverlappingGap(){
        val r=CapacityRun(1000,10000,true,135.0,20,90,20.0,120.0,0.0,0.0,100.0,0.0,trackingGaps=true,
            gapEvidence=listOf(CapacityGap(1000,2000,1.0,0.0,true),CapacityGap(2000,4000,null,null,false),
                CapacityGap(5000,8000,null,null,false),CapacityGap(6000,7000,2.0,0.0,true)))
        assertEquals(listOf(LogInterval(2000,4000)),LogEvidenceWindows.capacity(r))
    }
    @Test fun parkingCanonicalRejectsConflictingDuplicate(){
        val park=ParkingEvidence(emptyList())
        val stream=CanonicalLogStream{park.accept(it.point,it.breakBefore,it.counterBreak)}
        stream.accept(p(1000,current=1.0,speed=0.0))
        stream.accept(p(2000,current=1.0,speed=0.0))
        stream.accept(p(2000,"Ah 异常",current=2.0,speed=0.0))
        stream.accept(p(3000,current=1.0,speed=0.0))
        stream.accept(p(4000,current=1.0,speed=0.0))
        stream.finish()
        assertEquals(1,park.result().intervals)
        assertEquals(2.0,park.result().unknownSeconds,1e-6)
    }
}
