package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class ReconnectPolicyTest{
    @Test fun awayStopsButCarKeepsRetrying(){
        assertFalse(ReconnectPolicy.shouldSleep(false,1,0))
        assertTrue(ReconnectPolicy.shouldSleep(false,2,0))
        assertFalse(ReconnectPolicy.shouldSleep(false,0,7))
        assertTrue(ReconnectPolicy.shouldSleep(false,0,8))
        assertFalse(ReconnectPolicy.shouldSleep(true,12,12))
    }
    @Test fun phoneCooldown(){
        assertFalse(ReconnectPolicy.phoneCooling(1000,null))
        assertTrue(ReconnectPolicy.phoneCooling(120999,1000))
        assertFalse(ReconnectPolicy.phoneCooling(121000,1000))
    }
}
