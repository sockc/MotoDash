package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class CapacityCorrectionTest{
    private fun p(t:Long,ah:Double,soc:Int,cin:Double,event:String="",current:Double=-36.0,integrated:Double=.01,speed:Double?=0.0)=
        BatteryLogPoint(t,80.0,current,(80*current).toInt(),soc,ah,5,22,23,"4000,4005",event,speed,if(speed!=null)"GPS" else "",cin,200.0,integratedAh=integrated)
    @Test fun chargeCorrectionsGroupAndOnlyResidualCounts(){
        val charge=SessionRecord("charge","pack",SessionKind.CHARGE,1000,10000,seconds=50.0,startSoc=60,maxDelta=5,maxTemp=22)
        val context=CorrectionContextIndex(listOf(charge))
        val b=BatteryAnomalyBuilder(HistoryWindow(0,10000),context::context)
        b.accept(p(1000,80.0,60,100.0))
        b.accept(p(2000,81.01,61,100.01,"Ah 异常"))
        b.accept(p(3000,81.02,61,100.02))
        b.accept(p(4000,82.03,62,100.03,"Ah 异常"))
        val a=b.result().single()
        assertEquals(CorrectionClass.CAPACITY,a.classification)
        assertEquals(CorrectionState.CHARGE,a.context!!.state)
        assertEquals(2,a.jumps.size)
        assertEquals(2.03,a.changeAh!!,1e-8)
        assertEquals(2.0,a.correctionAh!!,1e-8)
        assertEquals(.02,a.integratedAh!!,1e-8)
        val stats=CorrectionTotals.from(listOf(a))
        assertEquals(2.0,stats.up,1e-8);assertEquals(0.0,stats.down,1e-8)
    }
    @Test fun classificationsRequireAdjacentEvidenceAndCounterAgreement(){
        val a=p(1000,80.0,60,100.0)
        assertEquals(CorrectionClass.SOC_ONLY,CapacityCorrection.classify(a,p(2000,80.01,64,100.01,"SOC 跳变")))
        assertEquals(CorrectionClass.CONSISTENT,CapacityCorrection.classify(a,p(2000,80.01,60,100.01,"Ah 异常")))
        assertEquals(CorrectionClass.COUNTER_RESET,CapacityCorrection.classify(a,p(2000,81.0,60,99.0,"Ah 异常")))
        assertEquals(CorrectionClass.UNKNOWN,CapacityCorrection.classify(a,p(10000,81.0,61,100.01,"Ah 异常")))
        assertEquals(CorrectionClass.UNKNOWN,CapacityCorrection.classify(a,p(2000,81.0,61,100.5,"Ah 异常")))
        assertNull(CapacityCorrection.residual(a,p(2000,81.0,61,100.5,"Ah 异常")))
    }
    @Test fun parkedAfterRideOrChargeAndUnverifiedRestAreDistinct(){
        val r=SessionRecord("ride","pack",SessionKind.RIDE,1000,3000,seconds=30.0,km=1.0,startSoc=70,maxDelta=4,maxTemp=20)
        val ctx=CorrectionContextIndex(listOf(r))
        val static=p(4000,81.0,61,100.0,current=0.0,integrated=0.0,speed=null)
        assertEquals(CorrectionState.AFTER_RIDE,ctx.context(static).state)
        assertEquals(CorrectionState.LOW_UNKNOWN,ctx.context(static.copy(at=3600000)).state)
        assertEquals(CorrectionState.REST,ctx.context(static.copy(at=3600000,speed=0.0,source="GPS")).state)
        assertEquals(CorrectionState.AFTER_CHARGE,CorrectionContextIndex(listOf(r.copy(kind=SessionKind.CHARGE))).context(static).state)
    }
    @Test fun physicalRideAndChargeAccountingUnaffectedByRawCorrections(){
        val base=1700000000000L
        fun ride(jump:Boolean):SessionRecord{
            val s=SessionTracker{"ride"}
            for(i in 1..250){
                val t=i*1000L
                s.step(SessionSample("pack",t,base+t,60.0,2000.0,25.0,if(jump&&i>=120)75 else 85,5,22,SpeedSource.GPS,remaining=if(jump&&i>=120)100.0 else 115.0))
            }
            return s.liveRide!!
        }
        val a=ride(false);val b=ride(true)
        assertEquals(a.km,b.km,0.0);assertEquals(a.dischargeWh,b.dischargeWh,0.0);assertEquals(a.chargeWh,b.chargeWh,0.0)
        assertEquals(a.dischargeAh!!,b.dischargeAh!!,0.0)
        assertEquals(a.consumption!!,b.consumption!!,0.0)
        assertEquals(SessionStats.recentConsumption(listOf(a),"pack"),SessionStats.recentConsumption(listOf(b),"pack"))
        fun charge(jump:Boolean):SessionRecord{
            val s=PersistentChargeTracker{"charge"}
            for(i in 1..65){
                val t=i*1000L
                s.step(SessionSample("pack",t,base+t,0.0,-2400.0,-30.0,if(jump&&i>=35)95 else 85,5,22,
                    cumIn=100+i*30.0/3600,cumOut=200.0,remaining=if(jump&&i>=35)128.0 else 115.0),false,false)
            }
            return s.present!!
        }
        val c=charge(false);val d=charge(true)
        assertEquals(c.chargeAh,d.chargeAh,0.0);assertEquals(c.chargeWh,d.chargeWh,0.0);assertEquals(c.seconds,d.seconds,0.0)
    }
}
