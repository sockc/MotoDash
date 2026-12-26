package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class ChargeAccountingTest{
    private fun r(id:String,kind:SessionKind,start:Long,end:Long,soc:Int=80)=SessionRecord(id,"p",kind,start,end,seconds=(end-start)/1000.0,km=if(kind==SessionKind.RIDE)10.0 else 0.0,dischargeWh=400.0,chargeWh=500.0,chargeAh=5.0,startSoc=70,endSoc=soc,maxDelta=10,maxTemp=20,dischargeAh=6.0)
    @Test fun onlyConfirmedChargesAndActualPaidCost(){
        val a=r("a",SessionKind.CHARGE,1000,11000).copy(endIn=100.0,endOut=50.0)
        val b=r("b",SessionKind.CHARGE,31000,41000).copy(startIn=105.0,startOut=56.0)
        val ride=r("r",SessionKind.RIDE,12000,30000).copy(dischargeWh=600.0)
        val bills=mapOf("a" to ChargeBill(null,null,null),"b" to ChargeBill(1.0,3.0,2.0))
        val cycle=ChargeAccounting.cycles(listOf(a,b,ride),bills).single()
        assertEquals(30.0,cycle.actualCostPer100!!,0.0)
        assertNull(ChargeAccounting.cycles(listOf(a,b.copy(startOut=60.0),ride),bills).single().actualCostPer100)
        assertNull(ChargeAccounting.cycles(listOf(a,b.copy(startIn=null),ride),bills).single().actualCostPer100)
        val unknown=r("u",SessionKind.CHARGE,13000,14000)
        assertNull(ChargeAccounting.cycles(listOf(a,b,ride,unknown),bills).single().actualCostPer100)
        assertNull(ChargeAccounting.cycles(listOf(a,b.copy(endSoc=90),ride),bills).single().actualCostPer100)
        assertEquals(bills["b"],ChargeBill.decode(bills["b"]!!.encode()))
    }
}
