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
}
