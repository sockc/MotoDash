package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class GaugeColors030Test{
    val default=GaugeColors()
    private fun color(value:Double?,p:GaugeColors=default,estimated:Boolean=false,enabled:Boolean=true)=p.speedColor(value,estimated,enabled,false,0xFF112233.toInt(),0xFF445566.toInt())
    @Test fun exactThresholdsAndContinuousInterpolation(){
        assertEquals(0xFFA78BFA.toInt(),color(0.0))
        assertEquals(0xFF60A5FA.toInt(),color(20.0))
        assertNotEquals(color(0.0),color(10.0))
        assertNotEquals(color(10.0),color(20.0))
        assertEquals(color(75.0),color(90.0))
        assertEquals(color(0.0),color(19.9,default.copy(gradient=false)))
        assertEquals(color(20.0),color(20.0,default.copy(gradient=false)))
    }
    @Test fun estimatedAndMissingDoNotUseSpeedPalette(){
        assertEquals(color(5.0,estimated=true),color(80.0,estimated=true))
        assertNotEquals(color(80.0,estimated=true),color(80.0))
        assertEquals("≈80",GaugeColors.speedText(80.0,true))
        assertEquals("—",GaugeColors.speedText(null,true))
        assertEquals(0xFF445566.toInt(),color(null))
        assertEquals(0xFF445566.toInt(),color(Double.NaN))
        assertEquals(0xFF112233.toInt(),color(80.0,enabled=false))
    }
    @Test fun powerSignAndProfileRoundTrip(){
        assertEquals(0xFF34D399.toInt(),default.powerColor(-2.0,true,false,0,0))
        assertEquals(0xFFFB7185.toInt(),default.powerColor(8.0,true,false,0,0))
        val profile=default.copy(gradient=false,regen=0xAABBCC)
        assertEquals(profile,GaugeColors.decode(profile.encode()))
        assertNull(GaugeColors.decode("1|0:FFFFFF,0:000000|0:FFFFFF,1:000000|123456"))
        assertNull(GaugeColors.decode("invalid"))
        assertFalse(GaugeColors.valid(listOf(GaugeStop(0.0,0),GaugeStop(Double.NaN,0)),200.0))
    }
}
