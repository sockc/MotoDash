package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class ChargeContinuityTest {
    private val a=SessionRecord("a","A",SessionKind.CHARGE,1000,61000,60.0,chargeWh=20.0,chargeAh=0.25,startSoc=40,endSoc=41,maxDelta=5,maxTemp=20,
        startIn=10.0,endIn=10.25,startOut=20.0,endOut=20.0,gapEnd=true)
    private val b=a.copy(id="b",start=181000,end=241000,startSoc=42,endSoc=43,startIn=11.0,endIn=11.25,gapEnd=false)
    @Test fun evidenceMergePreservesMeasuredAndRaw(){
        val merged=ChargeContinuity.group(listOf(b,a)).single()
        assertEquals(120.0,merged.seconds,0.0)
        assertEquals(40.0,merged.chargeWh,0.0)
        assertEquals(0.5,merged.chargeAh,0.0)
        assertEquals(0.75,ChargeContinuity.counterGap(merged)!!,0.00001)
        assertEquals(listOf("a","b"),merged.segments)
        assertEquals(60.0,a.seconds,0.0)
    }
    @Test fun noGuessingWhenEvidenceMissing(){
        assertFalse(ChargeContinuity.canJoin(a.copy(gapEnd=false),b))
        assertFalse(ChargeContinuity.canJoin(a,b.copy(startOut=20.1)))
        assertFalse(ChargeContinuity.canJoin(a,b.copy(startIn=10.0)))
        assertFalse(ChargeContinuity.canJoin(a,b.copy(startIn=null)))
        assertFalse(ChargeContinuity.canJoin(a,b.copy(pack="B")))
        assertFalse(ChargeContinuity.canJoin(a,b.copy(start=a.end+ChargeContinuity.GAP_MS+1)))
        val ride=SessionRecord("r","A",SessionKind.RIDE,62000,180000,60.0,km=1.0,startSoc=41,maxDelta=5,maxTemp=20)
        assertEquals(3,ChargeContinuity.group(listOf(a,ride,b)).size)
    }
    @Test fun pairedEfficiencyUsesSameNumerator(){
        val r=SessionRecord("r","A",SessionKind.RIDE,1000,101000,100.0,4.0,400.0,startSoc=50,maxDelta=5,maxTemp=20,
            gpsMissing=true,coveredSeconds=90.0,pairedWh=160.0,pairedAh=2.0,movingSeconds=90.0)
        assertEquals(40.0,r.consumption!!,0.001)
        assertEquals(40.0,SessionStats.totals(listOf(r)).whPerKm!!,0.001)
        assertEquals(40.0,SessionStats.recentConsumption(listOf(r),"A")!!,0.001)
    }
}
