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
        assertEquals(SurfaceAnimationScene.PAUSED,SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,false,false,s,false,true))
        assertEquals(SurfaceAnimationScene.PAUSED,SurfaceAnimationPolicy.chargeScene(ChargePhase.PAUSED,true,false,s,false,true))
        assertNull(SurfaceAnimationPolicy.chargeScene(ChargePhase.CHARGING,true,true,s,false,false))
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
}
