package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class EnergyLedgerPresentationTest{
    private fun record(id:String,kind:SessionKind,pack:String="p",out:Double?=2.0,input:Double=1.0)=
        SessionRecord(id,pack,kind,1_000,41_000,seconds=40.0,km=if(kind==SessionKind.RIDE)2.0 else 0.0,
            dischargeWh=35.0,chargeWh=15.0,chargeAh=input,startSoc=45,endSoc=46,maxDelta=5,maxTemp=20,dischargeAh=out)
    @Test fun parkingCalendarDayExcludesFutureAndNeverSplitsMidnight(){
        val zone=java.time.ZoneId.of("Asia/Shanghai")
        val start=java.time.LocalDate.of(2027,1,2).atStartOfDay(zone).toInstant().toEpochMilli()
        fun span(a:Long,b:Long,ah:Double)=ParkingSpan(a,b,ah*72,ah,null,null)
        val past=span(start-2000,start-1000,10.0)
        val today=span(start+1000,start+2000,2.0)
        val future=span(start+4000,start+5000,99.0)
        assertEquals(2.0,ParkingDaySummary.from(listOf(past,today,future),start+3000,zone).ah!!,0.0)
        assertNull(ParkingDaySummary.from(listOf(past,today,future),start+500,zone).ah)
        val crossing=ParkingDaySummary.from(listOf(today,span(start-1000,start+1000,1.0)),start+3000,zone)
        assertTrue(crossing.crossing);assertNull(crossing.ah)
        assertNull(ParkingDaySummary.from(listOf(today),start+86400000L,zone).ah)
    }
    @Test fun groupedRowsAreCountedOnceAndUnknownChargeIsNotExternal(){
        val a=record("ride",SessionKind.RIDE)
        val b=record("confirmed",SessionKind.CHARGE)
        val c=record("unknown",SessionKind.CHARGE)
        val s=RecordedBatteryEnergy.from(listOf(a,a,b,c),listOf(a,b,c),setOf(b.id))
        assertEquals(3,s.all.count)
        assertEquals(1,s.external.count)
        assertEquals(1,s.unconfirmed.count)
        assertEquals(1.0,s.ride.inputAh!!,0.0)
        assertEquals(3.0,s.all.netAh!!,0.0)
        assertNull(s.chargeRecoveryAh)
    }
    @Test fun missingLegacyDischargeDoesNotBecomeZeroAndNoHistoryIsUnknown(){
        val s=RecordedBatteryEnergy.from(listOf(record("r",SessionKind.RIDE,out=null)),emptyList(),emptySet())
        assertNull(s.ride.outputAh)
        assertNull(s.all.netAh)
        assertNull(s.external.inputAh)
        assertEquals("—",energyAmount(null,"Ah"))
        assertEquals("—",energyAmount(Double.NaN,"Ah"))
        assertEquals("0.000 Ah",energyAmount(0.0,"Ah"))
    }
    @Test fun compensationEvidenceDoesNotAlterMeasuredSessionAmounts(){
        val r=record("charge",SessionKind.CHARGE).copy(evidence=SessionEvidence().copy(chargeProof=ChargeProof(recoveredAh=2.0,referenceAh=3.0)))
        val s=RecordedBatteryEnergy.from(listOf(r),listOf(r),setOf(r.id))
        assertEquals(1.0,s.external.inputAh!!,0.0)
        assertEquals(2.0,s.chargeRecoveryAh!!,0.0)
        assertEquals(3.0,s.chargeReferenceAh!!,0.0)
        assertEquals("在线 + 计数恢复",chargeRecordSource(r,listOf(r)))
    }
    @Test fun antCounterCapacityIsNotCycleCountAndOtherFamiliesCannotInheritAntCounterValues(){
        val b=Battery(80.0,0.0,50,135.0,67.5,0,listOf(4000),emptyList(),20,20,0L,0L,0,0,0,
            counters=BmsCounters(cycleAh=123.0,chargeAh=9.0,dischargeAh=8.0))
        val ant=LifetimeBmsEnergy.from(b)
        assertEquals(9.0,ant.inputAh!!,0.0)
        assertEquals(123.0,ant.cycleAh!!,0.0)
        assertNull(ant.cycleCount)
        assertNull(ant.inputWh)
        assertNull(LifetimeBmsEnergy.from(b.copy(family=BmsFamily.JBD)).inputAh)
        assertNull(LifetimeBmsEnergy.from(b.copy(family=BmsFamily.JK)).outputAh)
    }
}
