package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class RideContinuityTest{
    private fun sample(t:Long,speed:Double?=36.0,power:Double=3600.0,current:Double=36.0,pack:String="A",source:SpeedSource?=SpeedSource.VEHICLE)=
        SessionSample(pack,10000+t*1000,1700000000000+t*1000,speed,power,current,80,5,25,source)
    private fun admit(g:RideGate){
        for(t in 0L..3L)g.step(1000+t*1000,RecordMode.SMART,false,false,36.0,1000.0)
        assertTrue(g.admitted)
    }
    @Test fun missingSpeedAndRegenDoNotEndRide(){
        val g=RideGate();admit(g)
        for(t in 5L..20L)assertTrue(g.step(t*1000,RecordMode.SMART,false,false,null,-500.0,-5.0))
        assertTrue(g.step(21000,RecordMode.SMART,false,false,25.0,-500.0,-5.0))
        for(t in 22L..200L)assertTrue(g.step(t*1000,RecordMode.SMART,false,false,0.0,40.0,0.5))
        assertTrue(g.step(201000,RecordMode.SMART,false,false,20.0,500.0))
        assertNull(g.endReason)
    }
    @Test fun expiryBoundariesAndMode(){
        val g=RideGate();admit(g)
        assertTrue(g.step(5000,RecordMode.SMART,false,false,null,20.0))
        for(t in 6L..305L)g.step(t*1000,RecordMode.SMART,false,false,0.0,20.0)
        assertFalse(g.admitted);assertEquals("5 分钟无有效骑行速度",g.endReason)
        val b=RideGate();admit(b)
        for(t in 5L..94L)assertTrue(b.step(t*1000,RecordMode.SMART,false,false,30.0,null))
        assertFalse(b.step(95000,RecordMode.SMART,false,false,30.0,1000.0))
        assertEquals("BMS 长时间无数据",b.endReason)
        val m=RideGate();admit(m)
        assertFalse(m.step(5000,RecordMode.AA_ONLY,false,false,30.0,1000.0))
    }
    @Test fun stationaryChargeNotShortRegen(){
        val g=RideGate();admit(g)
        for(t in 5L..34L)assertTrue(g.step(t*1000,RecordMode.SMART,false,false,0.0,-600.0,-8.0))
        assertFalse(g.step(35000,RecordMode.SMART,false,false,0.0,-600.0,-8.0))
        assertEquals("持续静止充电",g.endReason)
    }
    @Test fun speedGapContinuesMeasuredEnergyUnderSameId(){
        var n=0
        val s=SessionTracker{(++n).toString()}
        for(t in 0L..20L)s.step(sample(t),true)
        for(t in 21L..25L)s.step(sample(t,null),true)
        for(t in 26L..40L)s.step(sample(t,source=SpeedSource.GPS),true)
        val r=s.finish()!!.record
        assertEquals("1",r.id);assertEquals(1,n)
        assertEquals(0.34,r.km,0.00001)
        assertEquals(40.0,r.dischargeWh,0.00001)
        assertEquals(0.4,r.dischargeAh!!,0.00001)
        assertTrue(r.gpsMissing);assertEquals(1.0,r.kmPerAh!!,0.00001);assertEquals(100.0,r.consumption!!,0.00001)
    }
    @Test fun shortGapPreservesEnergyButDoesNotInventPairedDistance(){
        val s=SessionTracker{"one"}
        for(t in 0L..20L)s.step(sample(t),true)
        for(t in 21L..23L)s.step(sample(t,null),true)
        s.step(sample(24,18.0),true)
        for(t in 25L..40L)s.step(sample(t,18.0),true)
        val r=s.finish()!!.record
        assertEquals(0.28,r.km,0.00001)
        assertEquals(0.0,r.estimatedSeconds!!,0.00001)
        assertEquals(36.0,r.coveredSeconds!!,0.00001)
        assertEquals(28.0,r.averageKmh!!,0.00001)
        assertEquals(36.0/0.28,r.consumption!!,0.00001)
        assertEquals(40.0,r.dischargeWh,0.00001)
        assertEquals(4.0,RideStatistics.time(r).unpaired!!,0.00001)
        assertTrue(r.estimatedMetrics)
        assertEquals(36.0,r.maxSpeed,0.0)
    }
    @Test fun bmsDisconnectNoIntegrationAcrossGapAndPackBoundary(){
        var n=0
        val s=SessionTracker{(++n).toString()}
        for(t in 0L..20L)s.step(sample(t),true)
        assertEquals("1",s.step(null,true).single().record.id)
        assertTrue(s.step(null,true).isEmpty())
        for(t in 50L..70L)s.step(sample(t),true)
        val r=s.step(sample(71,pack="B"),true).single().record
        assertEquals("1",r.id);assertEquals(0.4,r.km,0.00001)
        assertEquals(40.0,r.seconds,0.00001);assertEquals(40.0,r.dischargeWh,0.00001)
        assertTrue(r.gpsMissing);assertEquals("2",s.liveRide!!.id)
    }
    @Test fun incompleteSessionsExcludedFromEfficiency(){
        val a=SessionRecord("a","A",SessionKind.RIDE,0,50000,50.0,1.0,20.0,startSoc=80,maxDelta=5,maxTemp=20)
        val b=a.copy(id="b",km=0.1,dischargeWh=100.0,gpsMissing=true)
        val totals=SessionStats.totals(listOf(a,b))
        assertEquals(1.1,totals.km,0.0001)
        assertEquals(20.0,totals.whPerKm!!,0.0001)
        assertNull(SessionStats.totals(listOf(b)).whPerKm)
    }
    @Test fun lowSpeedCoverageShowsPairedMetricsButDoesNotLearn(){
        val t=SessionTracker{"partial"}
        for(i in 0L..20L)t.step(sample(i),true)
        for(i in 21L..80L)t.step(sample(i,null,power=7200.0,current=72.0),true)
        for(i in 81L..100L)t.step(sample(i),true)
        val r=t.finish()!!.record
        assertEquals(0.39,r.km,0.00001)
        assertEquals(0.39,r.speedCoverage!!,0.00001)
        assertEquals(100.0,r.consumption!!,0.00001)
        assertEquals(1.0,r.kmPerAh!!,0.00001)
        assertEquals(1.0,r.ahPerKm!!,0.00001)
        assertEquals(36.0,r.averageKmh!!,0.00001)
        assertTrue(r.netWh>r.pairedWh!!)
        assertTrue(r.partialSampling);assertFalse(r.usable)
        assertNull(r.learningConsumption)
        assertNull(SessionStats.totals(listOf(r)).whPerKm)
        assertNull(SessionStats.recentConsumption(listOf(r.copy(km=4.0,pairedWh=400.0)),"A"))
        val csv=SessionStats.csv(listOf(r)).lines()
        val columns=csv[0].split(",").zip(csv[1].split(",")).toMap()
        assertEquals("100.0000",columns["Wh_per_km"])
        assertEquals("36.0000",columns["average_moving_kmh"])
        assertEquals("39.0000",columns["speed_coverage_pct"])
        assertEquals("false",columns["range_eligible"])
    }
    @Test fun stoppedAndBmsGapNeverBridgeMissingTime(){
        val t=SessionTracker{"held"}
        for(i in 0L..20L)t.step(sample(i),true)
        for(i in 21L..40L)t.step(sample(i,0.0,0.0,0.0),true)
        t.step(null,true)
        for(i in 100L..120L)t.step(sample(i),true)
        val r=t.finish()!!.record
        assertEquals("held",r.id)
        assertEquals(60.0,r.seconds,0.00001)
        assertEquals(41.0,r.movingSeconds!!,0.00001)
        assertEquals(0.405,r.km,0.00001)
        assertEquals(1.0,r.speedCoverage!!,0.00001)
        assertEquals(0.5,r.bmsCoverage!!,0.00001)
        assertTrue(r.partialSampling)
        assertNotNull(r.consumption);assertNotNull(r.kmPerAh);assertNotNull(r.averageKmh)
        assertNull(r.learningConsumption)
    }
    @Test fun independentMetricsDoNotInventMissingPairedEvidence(){
        val r=SessionRecord("paired","A",SessionKind.RIDE,0,100000,100.0,1.0,100.0,
            startSoc=80,maxDelta=5,maxTemp=20,dischargeAh=2.0,coveredSeconds=40.0,
            pairedWh=40.0,pairedAh=0.5,movingSeconds=40.0)
        assertEquals(40.0,r.consumption!!,0.00001)
        assertEquals(2.0,r.kmPerAh!!,0.00001)
        assertEquals(90.0,r.averageKmh!!,0.00001)
        assertNull(r.copy(pairedWh=null).consumption)
        assertNotNull(r.copy(pairedWh=null).kmPerAh)
        assertNull(r.copy(pairedAh=null).kmPerAh)
        assertNotNull(r.copy(pairedAh=null).consumption)
        assertNull(r.copy(movingSeconds=null).averageKmh)
        assertNotNull(r.copy(movingSeconds=null).consumption)
        assertNull(r.copy(coveredSeconds=0.0).consumption)
        assertNull(r.copy(coveredSeconds=null,gpsMissing=true).consumption)
    }
    @Test fun coverageBoundaryAndSurfaceUseSamePolicy(){
        val r=SessionRecord("boundary","A",SessionKind.RIDE,0,100000,80.0,1.0,100.0,
            startSoc=80,maxDelta=5,maxTemp=20,coveredSeconds=64.0,pairedWh=40.0,
            pairedAh=0.5,movingSeconds=50.0)
        assertTrue(r.usable)
        assertEquals(40.0,r.learningConsumption!!,0.00001)
        val partial=r.copy(coveredSeconds=63.0)
        assertFalse(partial.usable);assertNull(partial.learningConsumption)
        val surface=SurfaceTripSummary.from(partial,false)
        assertEquals(partial.consumption,surface.whPerKm)
        assertEquals(partial.kmPerAh,surface.kmPerAh)
        assertEquals(partial.averageKmh,surface.averageKmh)
        assertEquals(partial.samplingLabel,surface.samplingLabel)
        assertTrue(surface.estimated)
        assertNull(r.copy(coveredSeconds=null).consumption)
        assertNull(CapacityAnalysis.range(listOf(partial.copy(km=3.0),
            partial.copy(id="2",km=3.0),partial.copy(id="3",km=3.0)),"A",null,100.0,RidePreferences()).typicalKm)
    }
    @Test fun autoVehicleGpsRecoveryKeepsOneRideAndNeverDoubleCounts(){
        var created=0
        val tracker=SessionTracker{(++created).toString()}
        for(i in 0L..40L){
            val elapsed=10000L+i*1000
            val gps=SpeedReading(36.0,elapsed,SpeedSource.GPS)
            val vehicle=SpeedReading(36.0,if(i in 11L..30L)elapsed-5000 else elapsed,SpeedSource.VEHICLE)
            val selected=SpeedSelector.choose(SpeedMode.AUTO,elapsed,gps,vehicle)!!
            assertEquals(if(i in 11L..30L)SpeedSource.GPS else SpeedSource.VEHICLE,selected.source)
            tracker.step(sample(i,selected.kmh,source=selected.source),true)
        }
        val record=tracker.finish()!!.record
        assertEquals(1,created)
        assertEquals("1",record.id)
        // Original integration semantics: the two source-change boundaries
        // are deliberately unpaired, rather than crediting both sources.
        assertEquals(0.38,record.km,0.00001)
        assertEquals(40.0,record.seconds,0.00001)
        assertEquals(40.0,record.dischargeWh,0.00001)
        assertEquals(0.4,record.dischargeAh!!,0.00001)
        val zero=SpeedReading(0.0,60000L,SpeedSource.VEHICLE)
        assertEquals(zero,SpeedSelector.choose(SpeedMode.AUTO,60000L,SpeedReading(36.0,60000L,SpeedSource.GPS),zero))
    }
}


