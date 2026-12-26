package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class BatteryEnergyTest{
    private fun rec(id:String,kind:SessionKind,start:Long,end:Long,pack:String="p")=SessionRecord(id,pack,kind,start,end,
        seconds=(end-start)/1000.0,km=if(kind==SessionKind.RIDE)5.0 else 0.0,dischargeWh=100.0,chargeWh=10.0,chargeAh=0.1,
        startSoc=80,endSoc=90,maxDelta=10,maxTemp=25,dischargeAh=1.1,endIn=20.0,endOut=10.0)
    @Test fun openCycleUsesConfirmedEndedAnchorAndOnlyThisPack(){
        val anchor=rec("a",SessionKind.CHARGE,0,1000)
        val ride=rec("r",SessionKind.RIDE,2000,12000)
        val unknown=rec("u",SessionKind.CHARGE,13000,14000)
        val active=rec("b",SessionKind.CHARGE,15000,16000)
        val other=rec("other",SessionKind.RIDE,2000,12000,"q")
        val b=ChargeBill(null,null,null)
        val result=ChargeAccounting.openCycle(listOf(anchor,ride,unknown,active,other),mapOf("a" to b,"b" to b),"p",17000,"b",21.0,12.0)!!
        assertEquals("a",result.anchor.id);assertEquals(5.0,result.km,0.0);assertEquals(90.0,result.netWh,0.0)
        assertEquals(1.0,result.netAh!!,0.0001);assertTrue(result.incomplete);assertEquals(1.0,result.counterIn!!,0.0)
        assertNull(ChargeAccounting.openCycle(listOf(unknown),emptyMap(),"p",17000,null,null,null))
    }
    private fun point(t:Long,speed:Double?=0.0,event:String="",current:Double=2.0,power:Int=100)=BatteryLogPoint(t,80.0,current,power,50,50.0,5,20,20,"",event,speed,"GPS")
    @Test fun integratesOnlyObservedStationaryOutsideSessions(){
        val excluded=rec("r",SessionKind.RIDE,40000,50000)
        val e=ParkingEvidence(listOf(excluded))
        listOf(point(0),point(30000),point(30000),point(60000),point(90000,null),point(120000),point(150000,event="连接/恢复"),point(180000,current=-2.0,power=-160),point(240000)).forEach{e.accept(it)}
        val x=e.result()
        assertEquals(1,x.intervals);assertEquals(30.0,x.seconds,0.0);assertEquals(100.0/120,x.wh,0.0001);assertEquals(2.0/120,x.ah,0.0001)
        assertTrue(x.bands.isNotEmpty())
    }
}
