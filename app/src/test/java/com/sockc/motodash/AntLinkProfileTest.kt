package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class AntLinkProfileTest{
    @Test fun profilesHonorProperties(){
        val both=AntLinkProfile.options(true,true)
        assertEquals(listOf("WRITE_NO_RESPONSE / BE","WRITE_NO_RESPONSE / F5","WRITE_DEFAULT / F5","WRITE_DEFAULT / BE"),both.map{it.label})
        assertEquals(both.first(),AntLinkProfile.pick(both,4))
        assertTrue(AntLinkProfile.options(false,true).none{it.noResponse})
        assertTrue(AntLinkProfile.options(true,false).all{it.noResponse})
        assertNull(AntLinkProfile.pick(emptyList(),0))
    }
    @Test fun readFramesMatchKnownExamples(){
        fun hex(b:ByteArray)=b.joinToString(" "){ "%02X".format(it.toInt() and 255) }
        assertEquals("7E A1 01 00 00 BE 18 55 AA 55",hex(AntProtocol.request()))
        assertEquals("7E A1 01 00 00 F5 58 62 AA 55",hex(AntProtocol.request(true)))
        assertEquals("7E A1 02 6C 02 20 58 C4 AA 55",hex(AntProtocol.deviceInfoRequest()))
    }
}
