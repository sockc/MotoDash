package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class AntProtocolTest {
    private fun frame(extra:Boolean=false):ByteArray {
        val n=20;val m=4;val payload=190;val end=6+payload
        val a=ByteArray(if(extra)end+10 else end+4)
        fun put(i:Int,v:Int,count:Int=2){repeat(count){j->a[i+j]=(v ushr (8*j)).toByte()}}
        a[0]=0x7e;a[1]=0xa1.toByte();a[2]=0x11;a[5]=payload.toByte();a[7]=4;a[8]=m.toByte();a[9]=n.toByte()
        repeat(n){put(34+2*it,if(it==12)4049 else if(it==2)4054 else 4052)}
        var p=34+2*n;repeat(m){put(p,13);p+=2};put(p,15);p+=2;put(p,15);p+=2;put(p,8104);p+=2;put(p,492);p+=2;put(p,76);p+=2;put(p,100);p+=2
        a[p++]=1;a[p++]=1;p+=2
        put(p,135000000,4);p+=4;put(p,102600000,4);p+=4;p+=4;put(p,3987,4)
        put(end,AntProtocol.crc(a,1,end))
        if(extra){a[end+2]=0xff.toByte();a[end+3]=1;put(end+6,AntProtocol.crc(a,end+2,end+6))}
        a[a.size-2]=0xaa.toByte();a[a.size-1]=0x55
        return a
    }
    @Test fun requestCRC(){val r=AntProtocol.request();assertEquals(0x5518,AntProtocol.crc(r,1,6))}
    @Test fun data(){val b=AntAssembler().feed(frame()).single();assertEquals(81.04,b.voltage,0.001);assertEquals(49.2,b.current,0.001);assertEquals(5,b.delta);assertEquals(20,b.cells.size);assertEquals(102.6,b.remaining,0.001);assertEquals(135.0,b.capacity,0.001);assertEquals(3987,b.power)}
    @Test fun fragmentation(){val a=frame(true);val assembler=AntAssembler();val out=a.asList().chunked(20).flatMap{assembler.feed(it.toByteArray())};assertEquals(1,out.size)}
    @Test fun crcFailure(){val a=frame();a[40]=0;assertTrue(AntAssembler().feed(a).isEmpty())}
    @Test fun multiple(){assertEquals(2,AntAssembler().feed(frame()+frame()).size)}
}
