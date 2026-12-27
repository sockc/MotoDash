package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class SessionTrackerTest {
    private fun sample(sec:Int,speed:Double?=36.0,power:Double=3600.0,current:Double=50.0,pack:String="A")=
        SessionSample(pack,sec*1000L+10000,1700000000000L+sec*1000L,speed,power,current,80,5,25)
    @Test fun capacityAndEfficiencyWithRegen(){
        val t=SessionTracker{"ride"}
        for(i in 0..100)t.step(sample(i,36.0,3600.0,36.0))
        val before=t.liveRide!!
        assertEquals(1.0,before.dischargeAh!!,0.00001)
        assertEquals(1.0,before.kmPerAh!!,0.00001)
        for(i in 101..150)t.step(sample(i,36.0,-1800.0,-18.0))
        val r=t.finish()!!.record
        // Positive/negative endpoint trapezoids integrate the observed current separately.
        assertEquals(1.005,r.dischargeAh!!,0.00001)
        assertEquals(0.2475,r.chargeAh,0.00001)
        assertEquals(0.7575,r.netAh!!,0.00001)
        assertEquals(1.5/r.netAh!!,r.kmPerAh!!,0.00001)
        assertEquals(r.netAh!!/1.5,r.ahPerKm!!,0.00001)
        assertEquals(36.0,r.averageKmh!!,0.00001)
        assertNull(t.liveRide)
    }
    @Test fun legacyAndInsufficientDataStayUnknown(){
        val old=SessionRecord("old","A",SessionKind.RIDE,1000,2000,100.0,1.0,100.0,startSoc=90,maxDelta=5,maxTemp=25)
        assertNull(old.dischargeAh);assertNull(old.netAh);assertNull(old.kmPerAh)
        val csv=SessionStats.csv(listOf(old)).lines(); val columns=csv[0].split(",").zip(csv[1].split(",")).toMap()
        assertEquals("",columns["km_per_Ah"]);assertEquals("",columns["Ah_per_km"]);assertEquals("",columns["average_moving_kmh"])
        val measured=old.copy(id="new",dischargeAh=0.5,chargeAh=0.1)
        assertEquals(2.5,measured.kmPerAh!!,0.00001)
        assertNull(measured.copy(gpsMissing=true).kmPerAh)
        assertTrue(measured.copy(gpsMissing=true).estimatedMetrics)
        assertNull(measured.copy(km=0.01).kmPerAh)
        assertNull(measured.copy(dischargeAh=0.1).kmPerAh)
        assertNull(measured.copy(kind=SessionKind.CHARGE).kmPerAh)
        assertEquals("new",SessionStats.displayRide("A",measured,listOf(old))!!.id)
        assertEquals("old",SessionStats.displayRide("A",measured.copy(pack="B"),listOf(old))!!.id)
        assertNull(SessionStats.displayRide("C",measured,listOf(old)))
    }
    @Test fun rideEnergyDistanceAndStableCheckpoints(){
        val t=SessionTracker{"ride"}
        val saved=(0..100).flatMap{t.step(sample(it))}
        val r=t.finish()!!.record
        assertEquals(1.0,r.km,0.00001);assertEquals(100.0,r.dischargeWh,0.00001)
        assertEquals(100.0,r.consumption!!,0.00001)
        assertTrue(saved.size>=5);assertTrue(saved.all{it.record.id=="ride"})
        assertEquals(100.0,r.seconds,0.001)
    }
    @Test fun chargingRequiresSustainedNegativeCurrentAndPower(){
        val t=SessionTracker{"charge"}
        for(i in 0..29)t.step(sample(i,null,-3600.0,-50.0))
        assertNull(t.active)
        t.step(sample(30,null,-3600.0,-50.0))
        assertEquals(SessionKind.CHARGE,t.active!!.kind);assertTrue(t.active!!.gpsMissing)
        for(i in 31..60)t.step(sample(i,null,-3600.0,-50.0))
        val r=t.finish()!!.record
        assertEquals(60.0,r.chargeWh,0.001);assertEquals(50.0/60,r.chargeAh,0.001);assertEquals(0.0,r.km,0.0)
        val mismatch=SessionTracker();for(i in 0..40)mismatch.step(sample(i,null,-3600.0,50.0))
        assertNull(mismatch.finish())
    }
    @Test fun movingRegenRemainsRide(){
        val t=SessionTracker()
        for(i in 0..40)t.step(sample(i,36.0,-3600.0,-50.0))
        val r=t.finish()!!.record
        assertEquals(SessionKind.RIDE,r.kind);assertEquals(40.0,r.chargeWh,0.001);assertNull(r.consumption)
    }
    @Test fun gapsPackChangeAndMissingLocationDoNotBridge(){
        var id=0;val t=SessionTracker{(++id).toString()}
        for(i in 0..20)t.step(sample(i))
        val old=t.step(sample(90)).single().record
        assertEquals(20.0,old.seconds,0.001)
        assertNull(t.active)
        for(i in 91..110)t.step(sample(i))
        val old2=t.step(sample(111,pack="B")).single().record
        assertNotEquals(old.id,old2.id);assertEquals("A",old2.pack)
        for(i in 112..130)t.step(sample(i,pack="B"))
        val old3=t.step(sample(131,null,pack="B")).single().record
        assertEquals("B",old3.pack);assertEquals(19.0,old3.seconds,0.001)
        assertNull(t.active)
    }
    @Test fun stoppedTrafficSplitsAfterFiveMinutes(){
        val t=SessionTracker()
        for(i in 0..20)t.step(sample(i))
        for(i in 21..320)t.step(sample(i,0.0,100.0,1.0))
        assertEquals(SessionKind.RIDE,t.active!!.kind)
        val end=t.step(sample(321,0.0,100.0,1.0)).single().record
        assertEquals(320.0,end.seconds,0.001);assertNull(t.active)
    }
    @Test fun packScopedRangeAndDedup(){
        fun ride(id:String,pack:String,km:Double,wh:Double)=SessionRecord(id,pack,SessionKind.RIDE,1000,2000,100.0,km,wh,startSoc=90,maxDelta=5,maxTemp=25)
        val a=ride("a","A",2.0,100.0);val b=ride("b","A",2.0,100.0);val c=ride("c","B",10.0,1000.0)
        assertNull(SessionStats.recentConsumption(listOf(a,c),"A"))
        val rows=SessionStats.combined(listOf(a,b,c),b)
        assertEquals(3,rows.size)
        assertEquals(50.0,SessionStats.recentConsumption(rows,"A")!!,0.001)
        assertEquals(124.56,SessionStats.range(100.0,50.0)!!,0.001)
        assertEquals(14.0,SessionStats.totals(rows).km,0.001)
        assertEquals(3,SessionStats.day(rows,2000,true,ZoneId.of("UTC")).size)
        assertEquals(4,SessionStats.csv(rows).trim().lines().size)
    }
}


