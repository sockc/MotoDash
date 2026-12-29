package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class CapacityEndGateTest{
    @Test fun distinctOnlineIdleOnly(){
        val gate=CapacityEndGate()
        assertFalse(gate.step("charge",1000,false))
        for(i in 2L..16L)assertFalse(gate.step("charge",i*1000,true))
        assertFalse(gate.step("charge",16000,true))
        assertTrue(gate.step("charge",17000,true))
        assertFalse(gate.step("charge",18000,false))
        assertFalse(gate.step("charge",19000,true))
    }
    @Test fun offlineAndSessionChangeCannotProveEnd(){
        val gate=CapacityEndGate()
        for(i in 1L..8L)assertFalse(gate.step("a",i*1000,true))
        assertFalse(gate.step("a",90000,true))
        assertFalse(gate.step("b",91000,true))
        gate.reset()
        for(i in 92L..106L)assertFalse(gate.step("b",i*1000,true))
        assertTrue(gate.step("b",107000,true))
    }
}