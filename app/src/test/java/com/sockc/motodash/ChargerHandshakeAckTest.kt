package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class ChargerHandshakeAckTest {
    private fun frame(part:Int,data:ByteArray)=ByteArray(20).also{
        it[0]=0x55;it[1]=1;it[2]=part.toByte();it[3]=data.size.toByte();data.copyInto(it,4)
    }
    private fun header()=frame(0,byteArrayOf(136.toByte(),0))
    private fun part(i:Int)=frame(i,ByteArray(if(i==9)8 else 16){0x41})
    private fun end()=frame(255,byteArrayOf(4))
    @Test fun exactFirstEnvelopeAndOnlyTwoAcks(){
        val h=ChargerHandshakeAck()
        assertEquals(ChargerHandshakeAck.Action.HEADER_ACK,h.accept(header()))
        for(i in 1..9)assertEquals(ChargerHandshakeAck.Action.FRAGMENT,h.accept(part(i)))
        assertEquals(136,h.payloadBytes)
        assertEquals(ChargerHandshakeAck.Action.END_ACK,h.accept(end()))
        assertEquals(ChargerHandshakeAck.State.COMPLETE,h.state)
        assertEquals(ChargerHandshakeAck.Action.REJECT,h.accept(header()))
        assertEquals(ChargerHandshakeAck.Action.REJECT,h.accept(end()))
    }
    @Test fun duplicateAndWrongLengthFailClosed(){
        val h=ChargerHandshakeAck()
        h.accept(header())
        assertEquals(ChargerHandshakeAck.Action.REJECT,h.accept(header()))
        assertEquals(ChargerHandshakeAck.Action.REJECT,h.accept(part(1)))
        val g=ChargerHandshakeAck()
        assertEquals(ChargerHandshakeAck.Action.REJECT,g.accept(frame(0,byteArrayOf(100,0))))
        val j=ChargerHandshakeAck();j.accept(header())
        assertEquals(ChargerHandshakeAck.Action.REJECT,j.accept(frame(1,ByteArray(8))))
    }
    @Test fun missingPartForeignTypeAndPadReject(){
        val h=ChargerHandshakeAck();h.accept(header())
        assertEquals(ChargerHandshakeAck.Action.REJECT,h.accept(part(2)))
        val g=ChargerHandshakeAck();g.accept(header())
        assertEquals(ChargerHandshakeAck.Action.REJECT,g.accept(end()))
        val other=header().also{it[1]=3}
        assertEquals(ChargerHandshakeAck.Action.REJECT,ChargerHandshakeAck().accept(other))
        val bad=header().also{it[19]=1}
        assertEquals(ChargerHandshakeAck.Action.REJECT,ChargerHandshakeAck().accept(bad))
    }
}
