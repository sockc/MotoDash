package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceAnimationTest {
    @Test fun absoluteChargeRequiresConfirmedPhaseAndNoRideOrMotion(){
        val s=SmartHomeMotion.STATIONARY
        assertNull(SurfaceAnimationPolicy.chargeScene(null,true,true,s,false,true))
        assertNull(SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,true,true,s,true,true))
        assertNull(SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,true,true,SmartHomeMotion.MOVING,false,true))
        assertNull(SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,true,true,SmartHomeMotion.POSSIBLE_MOVING,false,true))
        assertEquals(SurfaceAnimationScene.CHARGING,SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,true,true,s,false,true))
        assertEquals(SurfaceAnimationScene.AWAITING,SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,false,false,s,false,true))
        assertEquals(SurfaceAnimationScene.AWAITING,SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,true,false,s,false,true))
        assertEquals(SurfaceAnimationScene.AWAITING,SurfaceAnimationPolicy.chargeScene(ChargePhase.PAUSED,false,false,s,false,true))
        assertEquals(SurfaceAnimationScene.AWAITING,SurfaceAnimationPolicy.chargeScene(ChargePhase.PAUSED,true,true,s,false,true))
        assertEquals(SurfaceAnimationScene.PAUSED,SurfaceAnimationPolicy.chargeScene(ChargePhase.PAUSED,true,false,s,false,true))
        assertNull(SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,true,true,s,false,false))
        assertEquals(SurfaceAnimationScene.COMPLETE,SurfaceAnimationPolicy.chargeScene(ChargePhase.COMPLETE,true,false,s,false,true))
        assertNull(SurfaceAnimationPolicy.chargeScene(ChargePhase.COMPLETE,true,true,s,false,true))
        assertNull(SurfaceAnimationPolicy.chargeScene(ChargePhase.COMPLETE,false,false,s,false,true))
    }
    @Test fun etaNeverFabricatesEndAndSupportsCrossMidnight(){
        val t=1767225300000L
        assertEquals(t+208*60000L,SurfaceAnimationPolicy.estimateFinish(t,208))
        assertNull(SurfaceAnimationPolicy.estimateFinish(t,null))
        assertNull(SurfaceAnimationPolicy.estimateFinish(t,0))
        assertNull(SurfaceAnimationPolicy.estimateFinish(t,1441))
        assertNull(SurfaceAnimationPolicy.estimateFinish(Long.MAX_VALUE,1))
    }
    @Test fun bootOnlyBeforeRideAndWithStationaryProof(){
        val c=SurfaceAnimationController()
        val b=Battery(79.22,0.0,83,135.0,110.8,0,listOf(3959,3963),listOf(13,15),16,15,0,0,0,1,1)
        val d=Dashboard(active=true,pack="p",battery=b,batteryAt=10000,speed=0.0,gpsAt=10000)
        val o=SurfaceAnimationOptions()
        fun frame(at:Long,motion:SmartHomeMotion,dash:Dashboard=d)=c.project(dash,"p",b,null,null,true,emptySet(),motion,at,1767168000000L,o)
        assertNull(frame(10000,SmartHomeMotion.UNKNOWN))
        assertEquals(SurfaceAnimationScene.BOOT,frame(10001,SmartHomeMotion.STATIONARY)?.scene)
        assertEquals(SurfaceAnimationScene.STANDBY,frame(12000,SmartHomeMotion.STATIONARY)?.scene)
        assertNull(frame(12100,SmartHomeMotion.MOVING))
        assertNull(frame(12200,SmartHomeMotion.STATIONARY))
    }
    @Test fun normalPostGatesAnimationAndFailureQuarantinesOnlyGeneration(){
        val gate=SurfaceAnimationRenderGate()
        assertFalse(gate.mayAnimate)
        gate.normalPostSucceeded()
        assertTrue(gate.mayAnimate)
        gate.fail("draw")
        assertFalse(gate.mayAnimate)
        gate.normalPostSucceeded()
        assertFalse(gate.mayAnimate)
        assertEquals("draw",gate.failure)
        gate.reset()
        assertFalse(gate.mayAnimate)
        assertNull(gate.failure)
        gate.normalPostSucceeded()
        assertTrue(gate.mayAnimate)
    }
    @Test fun renderEntryPointFallsBackToPlainAndDoesNotRetryBadArt(){
        val gate=SurfaceAnimationRenderGate()
        var plain=0;var art=0
        val bad={art++;throw IllegalStateException("synthetic")}
        val fail:(Throwable)->Unit={gate.fail("draw")}
        assertFalse(gate.render(bad,{plain++},fail))
        assertEquals(1,plain);assertEquals(0,art)
        gate.normalPostSucceeded()
        assertFalse(gate.render(bad,{plain++},fail))
        assertEquals(2,plain);assertEquals(1,art)
        assertFalse(gate.render(bad,{plain++},fail))
        assertEquals(3,plain);assertEquals(1,art)
        gate.reset();gate.normalPostSucceeded()
        assertTrue(gate.render({art++},{plain++},fail))
        assertEquals(3,plain);assertEquals(2,art)
    }
    @Test fun staleSurfaceCallbacksRejectedAcrossStopAndRestart(){
        val epochs=SurfaceCallbackEpoch()
        val first=epochs.next()
        assertFalse(epochs.accepts(first,first,false))
        assertTrue(epochs.accepts(first,first,true))
        epochs.next() // synchronous stop invalidation before queued worker cleanup
        assertFalse(epochs.accepts(first,first,true))
        val second=epochs.next()
        assertFalse(epochs.accepts(first,second,true))
        assertFalse(epochs.accepts(second,first,true))
        assertTrue(epochs.accepts(second,second,true))
    }
    @Test fun bootDoesNotReplayAcrossScopeOrTransientMissingProof(){
        val c=SurfaceAnimationController()
        val b=Battery(79.22,0.0,83,135.0,110.8,0,listOf(3959,3963),listOf(13,15),16,15,0,0,0,1,1)
        val o=SurfaceAnimationOptions()
        fun frame(at:Long,pack:String,motion:SmartHomeMotion)=c.project(Dashboard(active=true,pack=pack,battery=b,batteryAt=at,speed=0.0,gpsAt=at),pack,b,null,null,true,emptySet(),motion,at,1767168000000L,o)
        assertEquals(SurfaceAnimationScene.BOOT,frame(10000,"a",SmartHomeMotion.STATIONARY)?.scene)
        assertNull(frame(10100,"a",SmartHomeMotion.UNKNOWN))
        assertEquals(SurfaceAnimationScene.STANDBY,frame(10200,"a",SmartHomeMotion.STATIONARY)?.scene)
        assertEquals(SurfaceAnimationScene.STANDBY,frame(10300,"b",SmartHomeMotion.STATIONARY)?.scene)
    }
    @Test fun afterStartupWindowNeverPlaysBoot(){
        val c=SurfaceAnimationController()
        val b=Battery(79.22,0.0,83,135.0,110.8,0,listOf(3959,3963),listOf(13,15),16,15,0,0,0,1,1)
        val d=Dashboard(active=true,pack="p",battery=b,batteryAt=10000,speed=0.0,gpsAt=10000)
        val o=SurfaceAnimationOptions()
        assertEquals(SurfaceAnimationScene.STANDBY,c.project(d,"p",b,null,null,true,emptySet(),SmartHomeMotion.STATIONARY,10000,1767168000000L,o,allowBoot=false)?.scene)
        assertEquals(SurfaceAnimationScene.STANDBY,c.project(d,"p",b,null,null,true,emptySet(),SmartHomeMotion.STATIONARY,10100,1767168000000L,o)?.scene)
    }
    @Test fun stablePlainFrameWindowAndSingleFlightGeneration(){
        val gate=SurfaceAnimationRenderGate()
        gate.normalPostSucceeded(1000)
        assertFalse(gate.readyAt(3500)) // one posted frame alone is insufficient
        gate.normalPostSucceeded(3100)
        assertFalse(gate.readyAt(3499));assertTrue(gate.readyAt(3500))
        gate.reset();assertFalse(gate.readyAt(9999))
        val work=SurfaceAnimationWorkGate()
        val old=work.begin(1000)!!
        assertNull(work.begin(1100));assertTrue(work.overdue(2501))
        work.invalidate()
        assertFalse(work.overdue(5000));assertNull(work.begin(5000))
        assertFalse(work.complete(old))
        val current=work.begin(5001)!!
        assertFalse(work.complete(old));assertTrue(work.complete(current))
        assertNotNull(work.begin(5100))
    }
}
