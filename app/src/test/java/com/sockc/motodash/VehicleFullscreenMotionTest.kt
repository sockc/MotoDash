package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class VehicleFullscreenMotionTest {
    @Test fun admitsOnlyConfirmedFreshLocalMotion(){
        fun speed(v:Double?,estimated:Boolean=false,confirmed:Boolean=true,riding:Boolean=true,aa:Boolean=false)=VehicleFullscreenMotion.speed(v,estimated,confirmed,riding,aa)
        assertEquals(36.0,speed(36.0),0.0)
        listOf(speed(null),speed(Double.NaN),speed(-3.0),speed(0.0),speed(1.0),speed(300.0),
            speed(36.0,estimated=true),speed(36.0,confirmed=false),speed(36.0,riding=false),speed(36.0,aa=true)).forEach{assertEquals(0.0,it,0.0)}
    }
    @Test fun angularTravelIsProportionalAndBounded(){
        val slow=VehicleFullscreenMotion.advance(0.0,9.0,50)
        val fast=VehicleFullscreenMotion.advance(0.0,18.0,50)
        assertEquals(slow*2,fast,0.00001)
        assertEquals(350.0,VehicleFullscreenMotion.advance(350.0,0.0,50),0.0)
        assertEquals(VehicleFullscreenMotion.advance(0.0,12.0,100),VehicleFullscreenMotion.advance(0.0,12.0,10000),0.0)
        assertEquals(0f,VehicleFullscreenMotion.intensity(0.0),0f)
        assertTrue(VehicleFullscreenMotion.intensity(50.0)>VehicleFullscreenMotion.intensity(20.0))
        assertEquals(1f,VehicleFullscreenMotion.intensity(200.0),0f)
    }
}
