package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class AntLogProtocolTest {
    private fun frame(index:Int=1, event:Int=83, groups:List<List<Int>> = listOf(listOf(1,0,0x2a,3),listOf(2,0x80,0x38,0xff),listOf(15,0,5,0),listOf(200,0,0xff,0xff))):ByteArray{
        val payload=listOf(0xdc,0xfe,groups.size,event,0x01,0x02,0x03,0xf0)+groups.flatten()
        val a=(listOf(0x7e,0xa1,0x13,index and 255,index shr 8,payload.size)+payload+listOf(0,0,0xaa,0x55)).map{it.toByte()}.toByteArray()
        val end=a.size-4
        val crc=AntProtocol.crc(a,1,end);a[end]=crc.toByte();a[end+1]=(crc shr 8).toByte()
        return a
    }
    @Test fun matchesOfficialRequest(){
        assertArrayEquals(listOf(0x7e,0xa1,3,1,0,0,0xc8,0x5d,0xaa,0x55).map{it.toByte()}.toByteArray(),AntLogProtocol.request(1))
        val a=AntLogProtocol.request(256);assertEquals(0,AntProtocol.u(a,3));assertEquals(1,AntProtocol.u(a,4));assertTrue(AntProtocol.validCrc(a,1,6))
    }
    @Test fun decodesSignedUnsignedAndScale(){
        val log=AntLogProtocol.decode(frame(256))!!
        assertEquals(256,log.index);assertEquals(83,log.event);assertEquals(0xf0030201L,log.runtimeSeconds)
        assertEquals("81.0 V",log.values[0].display());assertEquals(-200,log.values[1].raw);assertEquals("-20.0 A",log.values[1].display())
        assertEquals("5 mV",log.values[2].display());assertEquals(65535,log.values[3].raw)
        assertEquals("数据项 #200",log.values[3].label)
    }
    @Test fun rejectsBadFrames(){
        val a=frame();assertNull(AntLogProtocol.decode(a.copyOf(a.size-1)))
        assertNull(AntLogProtocol.decode(a.copyOf().apply{this[9]=2}))
        assertNull(AntLogProtocol.decode(a.copyOf().apply{this[lastIndex]=0}))
        assertNull(AntLogProtocol.decode(frame(0)))
        val b=frame().apply{this[8]=50};val end=b.size-4;val crc=AntProtocol.crc(b,1,end);b[end]=crc.toByte();b[end+1]=(crc shr 8).toByte()
        assertNull(AntLogProtocol.decode(b))
    }
    @Test fun fragmentedAndConcatenated(){
        val a=frame(12);val b=frame(13)
        val assembler=AntAssembler()
        assertTrue(assembler.feedFrames(byteArrayOf(0,1)+a.copyOfRange(0,9)).isEmpty())
        val rows=assembler.feedFrames(a.copyOfRange(9,a.size)+b).mapNotNull(AntLogProtocol::decode)
        assertEquals(listOf(12,13),rows.map{it.index})
        assertTrue(assembler.feed(a).isEmpty()) // logs cannot become live battery data
    }
    @Test fun pageBoundsAndOutOfOrder(){
        var p=AntLogPage().begin(10)
        assertEquals(p,p.accept(AntLogProtocol.decode(frame(11))!!))
        for(i in 10..29){p=p.accept(AntLogProtocol.decode(frame(i))!!)}
        assertFalse(p.running);assertEquals(20,p.rows.size);assertEquals(30,p.next)
        assertEquals(p,p.accept(AntLogProtocol.decode(frame(30))!!))
        val edge=AntLogPage().begin(65535).accept(AntLogProtocol.decode(frame(65535))!!)
        assertFalse(edge.running);assertEquals(1,edge.rows.size)
    }
    @Test fun partialPageRetainedOnStop(){
        val p=AntLogPage().begin(1).accept(AntLogProtocol.decode(frame())!!).stop("timeout")
        assertFalse(p.running);assertEquals(1,p.rows.size);assertEquals(2,p.next);assertEquals("timeout",p.status)
    }

    @Test fun readDriverPreservesHistorySeparation(){
        val a=frame(12);val b=frame(13)
        val d=AntReadDriver()
        assertTrue(d.receive(a.copyOfRange(0,9)).isEmpty())
        val rows=d.receive(a.copyOfRange(9,a.size)+b)
        assertEquals(listOf(AntLogProtocol.decode(a),AntLogProtocol.decode(b)),rows.map{(it as BmsReadFrame.AntHistory).log})
        assertTrue(rows.none{it is BmsReadFrame.Live})
        val malformed=frame(0)
        assertNull((d.receive(malformed).single() as BmsReadFrame.AntHistory).log)
    }
}
