package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceGaugeColorsTest {
    @Test fun speedPaletteAndMissing() {
        for(day in listOf(true,false)){
            val gray=SurfaceGaugeColors.speed(0.0,day)
            assertEquals(gray,SurfaceGaugeColors.speed(null,day))
            assertEquals(gray,SurfaceGaugeColors.speed(Double.NaN,day))
            val green=SurfaceGaugeColors.speed(25.0,day)
            val cyan=SurfaceGaugeColors.speed(45.0,day)
            val blue=SurfaceGaugeColors.speed(65.0,day)
            val amber=SurfaceGaugeColors.speed(75.0,day)
            assertEquals(4,setOf(green,cyan,blue,amber).size)
            assertNotEquals(gray,green)
            assertNotEquals(green,SurfaceGaugeColors.speed(35.0,day))
            assertNotEquals(cyan,SurfaceGaugeColors.speed(35.0,day))
            assertEquals(amber,SurfaceGaugeColors.speed(150.0,day))
        }
    }
    @Test fun powerDirectionAndIdle() {
        for(day in listOf(true,false)){
            assertEquals(SurfaceGaugeColors.power(null,day),SurfaceGaugeColors.power(0.02,day))
            assertNotEquals(SurfaceGaugeColors.power(-2.0,day),SurfaceGaugeColors.power(2.0,day))
            assertNotEquals(SurfaceGaugeColors.power(2.0,day),SurfaceGaugeColors.power(9.0,day))
            assertEquals(SurfaceGaugeColors.power(9.0,day),SurfaceGaugeColors.power(25.0,day))
        }
    }
}
