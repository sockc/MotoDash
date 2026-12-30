package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SmartHomeCardsTest {
    private fun ride(id:String,pack:String,start:Long,end:Long)=SessionRecord(
        id,pack,SessionKind.RIDE,start,end,seconds=120.0,km=2.0,startSoc=80,maxDelta=5,maxTemp=22,dischargeAh=1.0)
    private fun charge(id:String,pack:String,start:Long,end:Long,phase:ChargePhase)=SessionRecord(
        id,pack,SessionKind.CHARGE,start,end,seconds=60.0,startSoc=70,maxDelta=5,maxTemp=22,evidence=SessionEvidence(chargeProof=ChargeProof(phase=phase)))
    @Test fun activeRideAndLastRideNeverMixPackOrActiveId(){
        val a=ride("a","p",1000,2000)
        val b=ride("b","q",3000,4000)
        val live=ride("live","p",5000,6000)
        val data=HomeData(pack="p",trip=live,rows=listOf(live,b,a))
        assertEquals(live,SmartHomeCardsPresentation.activeRide(data))
        assertEquals(a,smartHomeLastRide(data))
        assertEquals(null,SmartHomeCardsPresentation.activeRide(data.copy(pack="q")))
        assertEquals(b,smartHomeLastRide(data.copy(assetScoped=true)))
        assertNull(smartHomeLastRide(data.copy(pack=null)))
    }
    @Test fun completedChargeAndOlderOpenProofAreNotLive(){
        val active=charge("open","p",1000,2000,ChargePhase.PAUSED)
        val newest=charge("closed","p",3000,4000,ChargePhase.COMPLETE)
        val data=HomeData(pack="p",liveCharge=active,rows=listOf(newest,active))
        assertEquals(active,SmartHomeCardsPresentation.activeCharge(data))
        assertNull(SmartHomeCardsPresentation.activeCharge(data.copy(liveCharge=newest)))
        assertNull(SmartHomeCardsPresentation.chargeCheckpoint(data))
        assertEquals(active,SmartHomeCardsPresentation.chargeCheckpoint(data.copy(rows=listOf(active))))
        assertNull(SmartHomeCardsPresentation.chargeCheckpoint(data.copy(pack="q")))
    }
    @Test fun todayUsesRecordedStartDayAndExactPackUnlessExplicitlyScoped(){
        val now=java.time.ZonedDateTime.now().withHour(12).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
        val a=ride("a","p",now-2000,now-1000)
        val b=ride("b","q",now-2000,now-1000)
        val old=ride("old","p",now-86400000,now-86400000+1000)
        val data=HomeData(pack="p",rows=listOf(a,a,b,old))
        assertEquals(listOf(a),SmartHomeCardsPresentation.today(data,now))
        assertEquals(listOf(a,b),SmartHomeCardsPresentation.today(data.copy(assetScoped=true),now))
    }
}
