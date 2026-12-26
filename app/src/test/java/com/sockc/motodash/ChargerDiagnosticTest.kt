package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class ChargerDiagnosticTest{
    @Test fun boundedRetry(){
        val r=ChargerRetryPolicy()
        assertEquals(2500L,r.nextDelay()!!);assertEquals(5000L,r.nextDelay()!!);assertEquals(10000L,r.nextDelay())
        assertNull(r.nextDelay());r.reset();assertEquals(2500L,r.nextDelay())
    }
    @Test fun exactHexAndBoundedReport(){
        assertEquals("55 01 00 02 88 FF",ChargerDiagnosticLog.hex(byteArrayOf(0x55,1,0,2,0x88.toByte(),0xff.toByte())))
        val log=ChargerDiagnosticLog(2)
        log.add(1000,0,"old");log.add(1010,10,"RX 55 01");log.add(1020,20,"disconnect 133")
        assertEquals(1,log.dropped);assertEquals(2,log.recent(10).size)
        assertFalse(log.report().lineSequence().any{it.endsWith("+0ms old")});assertTrue(log.report().contains("RX 55 01"))
    }
}
