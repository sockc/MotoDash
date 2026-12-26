package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class ChargeRecoveryTest{
    private fun charge(id:String,start:Long,end:Long,ah:Double,ci:Double,co:Double=165.768,pack:String="p",gap:Boolean=false,soc0:Int=10,soc1:Int=60,time:Long=0)=
        SessionRecord(id,pack,SessionKind.CHARGE,start,end,seconds=(end-start)/1000.0,chargeAh=ah,chargeWh=ah*77,startSoc=soc0,endSoc=soc1,
            maxDelta=9,maxTemp=23,dischargeAh=0.0,startIn=ci,endIn=ci+ah,startOut=co,endOut=co,gapEnd=gap,
            evidence=SessionEvidence(firstV=72.0,lastV=84.2,firstChargeSeconds=time,lastChargeSeconds=time+(end-start)/1000))
    @Test fun splitAcrossMidnightAndRebootKeepsMeasuredAndOrderSeparate(){
        val midnight=1700000000000L
        val a=charge("a",midnight-7200000,midnight-200000,60.0,80.0,gap=true,time=1000)
        val b=charge("b",midnight+100000,midnight+6482000,55.581,141.5,soc0=61,soc1=96,time=8300)
        val r=ChargeContinuity.group(listOf(a,b)).single()
        assertEquals(115.581,r.chargeAh,0.000001)
        assertEquals(13382.0,r.seconds,0.0) // 3:43:02 observed plus synthetic gap accounting fixture
        assertEquals(listOf("a","b"),r.segments)
        val d=ChargeContinuity.breakdown(r,listOf(a,b))
        assertEquals(300.0,d.missingSeconds,0.0)
        assertEquals(1.5,d.counterGapAh!!,0.000001)
        val bill=ChargeBill(8.894,7.95,null)
        assertEquals(7.95/8.894,bill.actualRate!!,0.0000001)
        assertNull(ChargeAccounting.efficiency(r,bill))
        assertEquals(115.581,r.chargeAh,0.000001)
    }
    @Test fun anotherPackDoesNotSplitButRideOrCounterResetDoes(){
        val a=charge("a",1000,601000,4.0,100.0,gap=true)
        val b=charge("b",901000,1501000,4.0,105.0,soc0=61,time=900)
        val other=charge("c",700000,800000,1.0,10.0,pack="other")
        assertEquals(2,ChargeContinuity.group(listOf(a,b,other)).size)
        assertEquals(3,ChargeContinuity.group(listOf(a,b,other.copy(pack="p",kind=SessionKind.RIDE))).size)
        assertEquals(2,ChargeContinuity.group(listOf(a,b.copy(startIn=1.0,endIn=5.0))).size)
        assertEquals(2,ChargeContinuity.group(listOf(a,b.copy(startOut=166.0,endOut=166.0))).size)
        assertEquals(2,ChargeContinuity.group(listOf(a,b),billed=setOf("b")).size)
        assertEquals(2,ChargeContinuity.group(listOf(a,b),mapOf("b" to ChargeLink("a",false))).size)
        assertEquals(1,ChargeContinuity.group(listOf(a.copy(gapEnd=false),b),mapOf("b" to ChargeLink("a",true))).size)
    }
    @Test fun checkpointMarksInterruptedButFinalNotAndTaperRemains(){
        val t=SessionTracker{"a"}
        fun sample(i:Long,current:Double=-30.0)=SessionSample("p",i*1000,100000+i*1000,0.0,84*current,current,90,9,23,cumIn=100+i/120.0,cumOut=50.0,voltage=84.0,remaining=120.0,chargeCounterSeconds=1000+i)
        val all=(0L..40L).flatMap{t.step(sample(it))}
        assertTrue(all.last().record.gapEnd)
        for(i in 41L..50L)t.step(sample(i,-0.5))
        val r=t.finish()!!.record
        assertFalse(r.gapEnd);assertEquals(50.0,r.seconds,0.0)
        assertEquals(1050L,r.evidence!!.lastChargeSeconds)
        assertEquals(r.evidence, EvidenceCodec.decode(EvidenceCodec.encode(r.evidence!!)).copy(routeBroken=r.evidence!!.routeBroken))
    }
    @Test fun oldBillAndEvidenceDecodeAndFeeComponents(){
        assertEquals(7.95,ChargeBill.decode("8.894|7.95|").actualPaid!!,0.0)
        val b=ChargeBill(8.894,null,null,6.0,1.95)
        assertEquals(7.95,b.actualPaid!!,0.000001)
        assertEquals(b,ChargeBill.decode(b.encode()))
        assertNull(EvidenceCodec.decode("1|0.0,0.0,0.0,0.0,,,,0,0,,,0||").firstChargeSeconds)
    }
}
