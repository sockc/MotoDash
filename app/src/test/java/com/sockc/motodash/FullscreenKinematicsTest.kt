package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class FullscreenKinematicsTest {
    @Test fun ratesAreSpeedAndTyreDependent(){
        val slow=FullscreenKinematics.turn(0.0,10.0,1.5,.01)
        val fast=FullscreenKinematics.turn(0.0,80.0,1.5,.01)
        assertEquals(8.0,fast/slow,1e-8)
        assertNotEquals(FullscreenKinematics.turn(0.0,30.0,1.50,.02),FullscreenKinematics.turn(0.0,30.0,1.54,.02))
    }
    @Test fun invalidStopAndOtherModesNeverDriveWheels(){
        val c=FullscreenMotionClock()
        repeat(12){c.step(30.0,FullscreenArtMode.RIDE,.02)}
        assertTrue(c.speed>0)
        val angle=c.front
        c.step(Double.NaN,FullscreenArtMode.RIDE,.02)
        assertEquals(0.0,c.speed,0.0)
        assertEquals(angle,c.front,0.0)
        FullscreenArtMode.entries.filter{it!=FullscreenArtMode.RIDE}.forEach {
            assertEquals(0.0,FullscreenKinematics.admissibleSpeed(80.0,it),0.0)
        }
    }
    @Test fun sceneAndLifecycleAdmission(){
        fun allowed(m:FullscreenArtMode,speed:Double=30.0,fg:Boolean=true,visible:Boolean=true,interactive:Boolean=true,enabled:Boolean=true,fps:Int=30,failed:Boolean=false)=FullscreenKinematics.active(m,speed,enabled,fps,visible,fg,interactive,failed)
        assertTrue(allowed(FullscreenArtMode.RIDE))
        assertTrue(allowed(FullscreenArtMode.CHARGING,0.0))
        assertFalse(allowed(FullscreenArtMode.RIDE,0.0))
        assertFalse(allowed(FullscreenArtMode.PAUSED))
        assertFalse(allowed(FullscreenArtMode.FULL))
        assertFalse(allowed(FullscreenArtMode.UNKNOWN))
        assertFalse(allowed(FullscreenArtMode.RIDE,fg=false))
        assertFalse(allowed(FullscreenArtMode.RIDE,visible=false))
        assertFalse(allowed(FullscreenArtMode.RIDE,interactive=false))
        assertFalse(allowed(FullscreenArtMode.RIDE,enabled=false))
        assertFalse(allowed(FullscreenArtMode.RIDE,fps=0))
        assertFalse(allowed(FullscreenArtMode.RIDE,failed=true))
    }
    @Test fun strengthAndRoadMovementContinuous(){
        val samples=listOf(0.0,10.0,30.0,50.0,80.0)
        val effects=samples.map{FullscreenKinematics.intensity(it)}
        assertEquals(0f,effects.first(),0f)
        assertTrue(effects.zipWithNext().all{it.second>it.first})
        assertTrue(FullscreenKinematics.advanceRoad(0.0,80.0,.02)>FullscreenKinematics.advanceRoad(0.0,30.0,.02))
    }
    @Test fun sustainedLoadFallsBackButTransientLoadDoesNot(){
        val b=FullscreenFrameBudget(60)
        repeat(7){b.observe(25_000_000L,40_000_000L)}
        assertEquals(60,b.fps)
        b.observe(1L,1L)
        repeat(8){b.observe(100_000_000L,200_000_000L)}
        assertEquals(30,b.fps)
        repeat(24){b.observe(100_000_000L,200_000_000L)}
        assertEquals(0,b.fps)
    }

    @Test fun distinctContinuousFlyProfilesAndDepthClocks(){
        val profiles=listOf(0.0,10.0,30.0,50.0,80.0).map{fullscreenRideProfile(it,100,true)}
        assertTrue(profiles.zipWithNext().all{(a,b)->b.terrain>a.terrain&&b.wake>a.wake&&b.streak>a.streak})
        assertEquals(0f,fullscreenRideProfile(80.0,100,false).strength,0f)
        assertEquals(0f,fullscreenRideProfile(80.0,0,true).strength,0f)
        assertEquals(profiles.last().strength*.5f,fullscreenRideProfile(80.0,50,true).strength,1e-6f)
        val clock=FullscreenMotionClock()
        repeat(10){clock.step(30.0,FullscreenArtMode.RIDE,.015)}
        assertTrue(clock.road>clock.far)
        assertTrue(clock.near>clock.road)
        assertTrue("visual phase cannot alias direction at 15 FPS",FullscreenKinematics.advanceRoad(0.0,216.0,1.0/15,2.5)<.15)
        val prior=listOf(clock.road,clock.far,clock.near)
        clock.step(0.0,FullscreenArtMode.RIDE,.02)
        assertEquals(prior,listOf(clock.road,clock.far,clock.near))
        assertEquals(0f,FullscreenKinematics.loopFade(0f),1e-5f)
        assertEquals(1f,FullscreenKinematics.loopFade(.5f),1e-5f)
        assertEquals(0f,FullscreenKinematics.loopFade(1f),1e-5f)
    }
    @Test fun wheelBlurTracksVelocityAndDisplayShutterWithoutChangingRotation(){
        val c=FullscreenKinematics.FRONT_VISUAL_CIRCUMFERENCE_M
        assertEquals(0f,FullscreenKinematics.wheelExposure(0.0,c,1.0/15),0f)
        val exposures=listOf(10.0,30.0,50.0,80.0).map{FullscreenKinematics.wheelExposure(it,c,1.0/30)}
        assertTrue(exposures.zipWithNext().all{it.second>it.first})
        assertTrue(FullscreenKinematics.wheelExposure(80.0,c,1.0/15)>FullscreenKinematics.wheelExposure(80.0,c,1.0/60))
        assertTrue(FullscreenKinematics.wheelExposure(216.0,c,1.0)<=180f)
        assertNotEquals(FullscreenKinematics.wheelExposure(50.0,c,1.0/30),
            FullscreenKinematics.wheelExposure(50.0,FullscreenKinematics.REAR_VISUAL_CIRCUMFERENCE_M,1.0/30))
    }
    @Test fun aaPriorityDoesNotThrottleConnectionAloneAndStartupIsBounded(){
        val guard=FullscreenAaPriority()
        guard.observe(1_000L,FullscreenAaSample(0,null,null,false,null,null))
        assertEquals(60,guard.cap(60))
        guard.observe(1_100L,FullscreenAaSample(0,1_000L,null,false,null,1_000L))
        assertEquals(FullscreenAaPriorityReason.FIRST_NORMAL_PENDING,guard.reason)
        assertEquals(15,guard.cap(60));assertEquals(8,guard.cap(8))
        guard.observe(1_300L,FullscreenAaSample(1,1_000L,1_200L,true,8L,1_000L))
        assertEquals(60,guard.cap(60))
        guard.observe(5_000L,FullscreenAaSample(0,1_000L,null,false,null,1_000L))
        assertEquals(60,guard.cap(60))
    }
    @Test fun aaMeasuredLoadRequiresNewReportsAndRecovers(){
        val guard=FullscreenAaPriority()
        fun sample(frame:Long,cost:Long)=FullscreenAaSample(frame,null,100L,true,cost,100L)
        guard.observe(500L,sample(10,70))
        repeat(5){guard.observe(600L+it*50L,sample(10,70))}
        assertEquals(60,guard.cap(60))
        repeat(3){guard.observe(1_000L+it*500L,sample(20L+it*10L,55))}
        assertEquals(15,guard.cap(60))
        assertEquals(FullscreenAaPriorityReason.MEASURED_SURFACE_LOAD,guard.reason)
        repeat(3){guard.observe(2_500L+it*500L,sample(50L+it*10L,5))}
        assertEquals(60,guard.cap(60))
        repeat(3){guard.observe(4_000L+it*500L,sample(80L+it*10L,60))}
        assertEquals(15,guard.cap(60))
        guard.observe(7_000L,sample(100,60))
        assertEquals(60,guard.cap(60))
    }
    @Test fun intentionalAaCapDoesNotLookLikeDroppedPhoneFrames(){
        val budget=FullscreenFrameBudget(60)
        repeat(12){budget.observe(6_000_000L,67_000_000L,15)}
        assertEquals(60,budget.fps)
        assertEquals(0,budget.dropped)
    }
}
