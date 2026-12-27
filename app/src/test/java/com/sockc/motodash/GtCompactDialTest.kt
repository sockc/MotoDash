package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class GtCompactDialTest {
    @Test fun speedScaleAndSmoothArcAreIndependentOfRawReading(){
        val d=GtCompactDial.speed(80.0,40.0,120,true,false,false)
        assertEquals(80f,d.sweep,.001f)
        assertEquals(240f,GtCompactDial.speed(180.0,180.0,120,true,false,false).sweep,0f)
        assertEquals(0f,GtCompactDial.speed(0.0,0.0,120,true,false,false).sweep,0f)
        assertNotEquals(GtCompactDial.speed(20.0,20.0,120,true,false,false).color,GtCompactDial.speed(90.0,90.0,120,true,false,false).color)
        assertEquals(GtCompactDial.speed(20.0,20.0,120,false,false,false).color,GtCompactDial.speed(90.0,90.0,120,false,false,false).color)
    }
    @Test fun bipolarPowerAndMissingData(){
        val drive=GtCompactDial.power(5.0,5.0,10,true,false)
        val regen=GtCompactDial.power(-5.0,-5.0,10,true,false)
        assertEquals(225f,drive.start,0f);assertEquals(225f,regen.start,0f)
        assertEquals(82.5f,drive.sweep,0f);assertEquals(-37.5f,regen.sweep,0f)
        assertNotEquals(drive.color,regen.color)
        assertEquals(regen.sweep,GtCompactDial.power(-5.0,5.0,10,true,false).sweep,0f)
        assertEquals(0f,GtCompactDial.power(null,5.0,10,true,false).sweep,0f)
        assertFalse(GtCompactDial.speed(null,55.0,120,true,false,false).available)
        assertFalse(GtCompactDial.power(Double.NaN,5.0,10,true,false).available)
        assertNotEquals(drive.color,GtCompactDial.power(10.0,10.0,10,true,false).color)
        assertNotEquals(drive.color,GtCompactDial.power(5.0,5.0,10,true,true).color)
    }
}
