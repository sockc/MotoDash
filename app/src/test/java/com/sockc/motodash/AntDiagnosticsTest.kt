package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class AntDiagnosticsTest{
    @Test fun captureMustBeEnabled(){
        val d=AntDiagnostics().packet(1,"RX",byteArrayOf(1,2))
        assertTrue(d.trace.isEmpty())
    }
    @Test fun captureIsBoundedAndStops(){
        var d=AntDiagnostics(capture=true)
        repeat(70){d=d.packet(it.toLong(),"RX",ByteArray(300){0x7e})}
        assertEquals(64,d.trace.size)
        assertTrue(d.trace.first().startsWith("6ms RX 300B"))
        assertEquals(256,Regex("7E").findAll(d.trace.last()).count())
        assertTrue(d.trace.last().endsWith("…"))
        assertEquals(d.trace,d.copy(capture=false).packet(71,"RX",byteArrayOf(1)).trace)
    }
}
