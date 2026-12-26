package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class ChargerProtocolTest{
    private fun frame(part:Int,data:ByteArray)=ByteArray(20).also{
        it[0]=0x55;it[1]=3;it[2]=part.toByte();it[3]=data.size.toByte();data.copyInto(it,4)
    }
    private fun status():ByteArray {
        val b=ByteArray(34)
        byteArrayOf(0x11,0x55,0x42,0x0a,0,0x1a).copyInto(b)
        fun put(i:Int,v:Int){b[i]=v.toByte();b[i+1]=(v shr 8).toByte()}
        put(10,8483);put(12,2998);put(20,10759);put(22,33);put(24,43)
        b[26]=4;b[27]=2
        val crc=ChargerStatusCodec.crc16Cms(b,32)
        b[32]=(crc shr 8).toByte();b[33]=crc.toByte()
        return b
    }
    private fun split(p:ByteArray)=listOf(frame(0,byteArrayOf(p.size.toByte(),(p.size shr 8).toByte())))+
        p.asList().chunked(16).mapIndexed{i,chunk->frame(i+1,chunk.toByteArray())}+
        frame(255,byteArrayOf(4))
    @Test fun crcCheckAndFields(){
        assertEquals(0xAEE7,ChargerStatusCodec.crc16Cms("123456789".toByteArray()))
        val r=ChargerStatusCodec.decode(status(),1000)!!
        assertEquals(84.83,r.voltageV,0.00001)
        assertEquals(29.98,r.currentA,0.00001)
        assertEquals(2543.2034,r.powerW,0.00001)
        assertEquals(107.59,r.chargedAh,0.00001)
        assertEquals(33,r.temperature1);assertEquals(43,r.temperature2)
        assertEquals(2,r.phase);assertEquals(4,r.phases)
    }
    @Test fun fragmentedAndBadCrc(){
        val assembler=ChargerStatusAssembler()
        val pieces=split(status())
        pieces.dropLast(1).forEach{assertNull(assembler.accept(it,1000))}
        assertNotNull(assembler.accept(pieces.last(),1001));assertEquals(1,assembler.crcOk)
        val broken=status();broken[10]=(broken[10].toInt() xor 1).toByte()
        split(broken).forEach{assertNull(assembler.accept(it,1002))}
        assertEquals(1,assembler.crcOk);assertEquals(1,assembler.rejected)
    }
    @Test fun missingWrongOrderAndForeignType(){
        val a=ChargerStatusAssembler();val f=split(status())
        a.accept(f.first(),1);a.accept(f[2],2)
        f.drop(3).forEach{assertNull(a.accept(it,3))}
        assertEquals(0,a.crcOk)
        a.accept(f.first(),4);a.gap()
        f.drop(1).forEach{assertNull(a.accept(it,5))}
        val foreign=f.first().clone();foreign[1]=1
        assertNull(a.accept(foreign,6));assertEquals(0,a.crcOk)
        val pad=f.first().clone();pad[19]=1
        assertNull(a.accept(pad,6))
    }
    private fun record(session:Long,seq:Int,body:ByteArray,rx:Boolean=true,pid:Int=7)=
        "prefix MotoDashBleCapture ts=${session+seq} session=$session elapsed=$seq pid=$pid seq=$seq ${if(rx)"RX" else "TX type=1"} len=${body.size} data="+body.joinToString(" "){ "%02X".format(it.toInt() and 255) }
    @Test fun importSessionsDedupAndGaps(){
        val f=split(status())
        val first=f.mapIndexed{i,b->record(10000,i+1,b)}
        val second=f.mapIndexed{i,b->record(20000,i+1,b)}
        val result=ChargerCaptureImport.parse((first+second+second).reversed().joinToString("\n"))
        assertEquals(2,result.sessions.size);assertEquals(second.size,result.duplicates)
        assertEquals(20000L,result.sessions.first().sessionMs);assertEquals(1,result.sessions.first().statusCount)
        assertEquals(10759,result.sessions.first().recent.last().chargedCah)
        val gap=ChargerCaptureImport.parse(first.filterIndexed{i,_->i!=2}.joinToString("\n"))
        assertEquals(0,gap.sessions.single().statusCount)
        val bad=f[2].clone();bad[4]=(bad[4].toInt() xor 1).toByte()
        val conflict=ChargerCaptureImport.parse((first+record(10000,3,bad)).joinToString("\n"))
        assertEquals(1,conflict.conflicts);assertEquals(0,conflict.sessions.single().statusCount)
        val tx=ChargerCaptureImport.parse(f.mapIndexed{i,b->record(10000,i+1,b,false)}.joinToString("\n"))
        assertEquals(0,tx.sessions.single().statusCount)
    }
    @Test fun liveBridgeRejectsStaleAndNewEmptySession(){
        val rows=split(status()).mapIndexed{i,b->record(10000,i+1,b)}
        val snapshot=ChargerBridgeStatus.parse(rows.joinToString("\n"),10010)
        assertEquals(1,snapshot.count)
        assertTrue(ChargerBridgeStatus.isFresh(snapshot,10010))
        assertFalse(ChargerBridgeStatus.isFresh(snapshot,26000))
        assertFalse(ChargerBridgeStatus.isFresh(snapshot,10000))
        val next=ChargerBridgeStatus.parse((rows+"MotoDashBleCapture ts=11000 PREF session=11000 validMac=true active=true").joinToString("\n"),11001)
        assertEquals(11000L,next.sessionMs)
        assertNull(next.reading)
        assertFalse(ChargerBridgeStatus.isFresh(next,11001))
        assertNull(ChargerBridgeStatus.parse(rows.joinToString("\n"),610001).reading)
        val missing=ChargerBridgeStatus.parse(rows.filterIndexed{i,_->i!=2}.joinToString("\n"),10010)
        assertNull(missing.reading)
        val duplicate=ChargerBridgeStatus.parse((rows+rows).joinToString("\n"),10010)
        assertEquals(1,duplicate.count)
    }
}
