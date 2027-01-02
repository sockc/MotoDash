package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class VehicleFullscreenMotionTest {
    @Test fun admitsOnlyConfirmedFreshLocalMotion(){
        fun speed(v:Double?,estimated:Boolean=false,confirmed:Boolean=true,riding:Boolean=true,fresh:Boolean=true)=FullscreenKinematics.liveSpeed(v,estimated,fresh,confirmed,if(riding)FullscreenArtMode.RIDE else FullscreenArtMode.OFFLINE)
        assertEquals(36.0,speed(36.0),0.0)
        listOf(speed(null),speed(Double.NaN),speed(-3.0),speed(0.0),speed(300.0),
            speed(36.0,estimated=true),speed(36.0,confirmed=false),speed(36.0,riding=false),speed(36.0,fresh=false)).forEach{assertEquals(0.0,it,0.0)}
    }
    @Test fun angularTravelIsProportionalAndBounded(){
        val slow=FullscreenKinematics.turn(0.0,9.0,1.5,.05)
        val fast=FullscreenKinematics.turn(0.0,18.0,1.5,.05)
        assertEquals(slow*2,fast,0.00001)
        assertEquals(350.0,FullscreenKinematics.turn(350.0,0.0,1.5,.05),0.0)
        assertEquals(FullscreenKinematics.turn(0.0,12.0,1.5,.1),FullscreenKinematics.turn(0.0,12.0,1.5,10.0),0.0)
        assertEquals(0f,FullscreenKinematics.intensity(0.0),0f)
        assertTrue(FullscreenKinematics.intensity(50.0)>FullscreenKinematics.intensity(20.0))
        assertEquals(1f,FullscreenKinematics.intensity(200.0),0f)
    }
}
