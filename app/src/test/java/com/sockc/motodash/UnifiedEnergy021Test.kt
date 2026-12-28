package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class UnifiedEnergy021Test {
    private val prefs=RidePreferences(ratedAh=135.0,nominalV=72.0,reserve=10)
    private val display=BatteryDisplay(63.5,135.0,47.0,1000,"BMS",false,BatteryConfidence.LOW,false)
    @Test fun overallAndRecentAreIndependent(){
        val p=RangeProfile(recent=listOf(EnergySlice(10.0,500.0)))
        val v=UnifiedEnergy.predict(display,prefs,p,36.0,1000)
        assertEquals(3600.0,v.availableWh!!,.0001)
        assertEquals(100.0,v.overallKm!!,.0001)
        assertEquals(72.0,v.recentKm!!,.0001)
        assertFalse(v.recent.reference)
    }
    @Test fun missingRecentIsNotOverallAndShortRecentIsReference(){
        assertNull(UnifiedEnergy.predict(display,prefs,null,36.0,1000).recentKm)
        val v=UnifiedEnergy.predict(display,prefs,RangeProfile(recent=listOf(EnergySlice(1.0,40.0))),36.0,1000)
        assertTrue(v.recent.reference)
        assertEquals(90.0,v.recentKm!!,.0001)
    }
    @Test fun noCapacityNeverFabricatesRange(){
        val v=UnifiedEnergy.predict(display.copy(remaining=null),prefs,null,36.0,1000)
        assertNull(v.availableWh);assertNull(v.overallKm);assertNull(v.recentKm)
    }
    @Test fun eventReferencesSeparatePacksAndKinds(){
        val id=SharedEvidence.eventId("a",1234,"Ah 异常")
        assertEquals(id,SharedEvidence.eventId("a",1234,"Ah 异常"))
        assertNotEquals(id,SharedEvidence.eventId("b",1234,"Ah 异常"))
        assertNotEquals(id,SharedEvidence.eventId("a",1234,"SOC 跳变"))
    }
    @Test fun unpairedReturnIsNotMovingEvidence(){
        val r=SessionRecord("x","a",SessionKind.RIDE,1,1000,chargeWh=10.0,startSoc=50,maxDelta=0,maxTemp=20)
        assertNull(SharedEvidence.movingReturnWh(r))
        val e=SessionEvidence(bins=mapOf(0 to RideBin(km=1.0,inWh=8.0,count=1),20 to RideBin(km=1.0,inWh=2.0,count=1)),centeredBins=true)
        assertEquals(2.0,SharedEvidence.movingReturnWh(r.copy(evidence=e))!!,.0001)
        assertEquals(10.0,r.chargeWh,.0001)
    }
    @Test fun pausedChargeKeepsObservedSessionWithoutClaimingCharging(){
        val tracker=PersistentChargeTracker{"charge"}
        fun sample(second:Int,charging:Boolean)=SessionSample("a",second*1000L+1,100000+second*1000L,0.0,if(charging)-720.0 else 0.0,if(charging)-10.0 else 0.0,50,5,20,SpeedSource.GPS)
        for(i in 0..40)tracker.step(sample(i,true),false,false)
        val before=tracker.active!!
        tracker.step(sample(41,false),false,false)
        assertNull(tracker.active)
        assertEquals(ChargePhase.PAUSED,tracker.present!!.evidence!!.chargeProof!!.phase)
        assertEquals(before.id,tracker.present!!.id)
        assertTrue(tracker.present!!.seconds>=before.seconds)
        tracker.detach()
        assertNull(tracker.present)
    }
}
