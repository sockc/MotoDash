package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class BatteryAnomalyTest{
    private fun p(at:Long,soc:Int,ah:Double,event:String="",current:Double=0.0,cin:Double?=195.855,cout:Double?=165.768,integrated:Double?=0.0)=
        BatteryLogPoint(at,84.22,current,(84.22*current).toInt(),soc,ah,9,23,27,"4209,4210",event,
            cumIn=cin,cumOut=cout,ahChange=null,integratedAh=integrated)
    @Test fun stationaryFullChargeCalibrationTwoStepsAndDuplicateEvidence(){
        val b=BatteryAnomalyBuilder(HistoryWindow(0,200000))
        b.accept(p(1000,96,127.943,"跳变前"))
        b.accept(p(2000,99,131.472,"SOC/Ah 跳变"))
        b.accept(p(2000,99,131.472,"跳变后"))
        for(t in 3000L..61000L step 1000)b.accept(p(t,99,131.472,"跳变后"))
        b.accept(p(62000,100,133.236,"Ah 异常"))
        b.accept(p(63000,100,133.236,"跳变后"))
        val a=b.result().single()
        assertEquals(BatteryAnomalyKind.CALIBRATION,a.kind)
        assertEquals(2,a.jumps.size)
        assertEquals(96,a.startSoc)
        assertEquals(100,a.endSoc)
        assertEquals(5.293,a.changeAh!!,0.000001)
        assertEquals(1000L,a.start)
        assertEquals(62000L,a.end)
    }
    @Test fun missingCounterDoesNotClaimCalibration(){
        val b=BatteryAnomalyBuilder(HistoryWindow(0,10000))
        b.accept(p(1000,96,127.943,cin=null))
        b.accept(p(2000,99,131.472,"SOC/Ah 跳变",cin=null))
        val a=b.result().single()
        assertEquals(BatteryAnomalyKind.JUMP,a.kind)
        assertFalse(a.jumps.single().likelyCalibration)
    }
    @Test fun disconnectAndCurrentBreakGrouping(){
        for(disconnect in listOf(true,false)){
            val b=BatteryAnomalyBuilder(HistoryWindow(0,100000))
            b.accept(p(1000,96,127.943))
            b.accept(p(2000,99,131.472,"SOC/Ah 跳变"))
            b.accept(p(3000,99,131.472,if(disconnect)"连接/恢复" else "",current=if(disconnect)0.0 else -2.0))
            b.accept(p(4000,99,131.472))
            b.accept(p(5000,100,133.236,"Ah 异常"))
            assertEquals(2,b.result().size)
        }
    }
    @Test fun prefixEvidenceAndUnknownBefore(){
        val b=BatteryAnomalyBuilder(HistoryWindow(2000,10000))
        b.accept(p(1000,96,127.943,"SOC/Ah 跳变"))
        b.accept(p(2000,99,131.472,"Ah 异常"))
        assertEquals(1,b.result().size)
        val g=BatteryAnomalyBuilder(HistoryWindow(0,10000))
        g.accept(p(2000,99,131.472,"Ah 异常"))
        assertNull(g.result().single().jumps.single().before)
    }
    @Test fun counterProgressAndRealCurrentAreNotCalibration(){
        val b=BatteryAnomalyBuilder(HistoryWindow(0,10000))
        b.accept(p(1000,96,127.943))
        b.accept(p(2000,99,131.472,"SOC/Ah 跳变",current=-5.0,cin=196.0))
        assertEquals(BatteryAnomalyKind.JUMP,b.result().single().kind)
    }
}
