package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class BmsWakeRc824Test {
    @Test fun presenceOwnsImplicitPhoneWakeOnly(){
        assertTrue(AutoWakePolicy.phoneDefersToPresence(WakeSource.PHONE,false,true))
        assertFalse(AutoWakePolicy.phoneDefersToPresence(WakeSource.PHONE,true,true))
        assertFalse(AutoWakePolicy.phoneDefersToPresence(WakeSource.PHONE,false,false))
        assertFalse(AutoWakePolicy.phoneDefersToPresence(WakeSource.CAR,false,true))
        assertFalse(AutoWakePolicy.phoneDefersToPresence(WakeSource.PRESENCE,false,true))
    }
    @Test fun sameTargetAndChannelReuseGattOrBackoff(){
        val c=AntChannel.STANDARD
        assertTrue(AutoWakePolicy.reuseBms("AA:BB","aa:bb",c,c,true,false))
        assertTrue(AutoWakePolicy.reuseBms("AA:BB","AA:BB",c,c,false,true))
        assertFalse(AutoWakePolicy.reuseBms("AA:BB","AA:BB",c,c,false,false))
        assertFalse(AutoWakePolicy.reuseBms("AA:BB","CC:DD",c,c,true,true))
        assertFalse(AutoWakePolicy.reuseBms("AA:BB",null,c,c,true,true))
        AntChannel.values().filter{it!=c}.forEach{
            assertFalse(AutoWakePolicy.reuseBms("AA:BB","AA:BB",it,c,true,true))
        }
    }
}
