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
    @Test fun optionalCounters(){
        val a=frame();val end=6+AntProtocol.u(a,5);val tail=6+2*20+2*4
        fun put(i:Int,v:Int,n:Int=4){repeat(n){j->a[i+j]=(v ushr (8*j)).toByte()}}
        put(tail+52,123456);put(tail+90,200123);put(tail+94,201234);put(tail+98,3600);put(tail+102,7200);put(tail+106,-1)
        put(end,AntProtocol.crc(a,1,end),2)
        val c=AntProtocol.decode(a)!!.counters
        assertEquals(100,c.soh!!);assertEquals(123.456,c.cycleAh!!,0.0001);assertEquals(200.123,c.dischargeAh!!,0.0001)
        assertEquals(201.234,c.chargeAh!!,0.0001);assertEquals(3600L,c.dischargeSeconds!!);assertEquals(7200L,c.chargeSeconds!!);assertNull(c.lastChargeSeconds)
    }
    @Test fun legacyShortPayloadHasNoCumulativeFields(){
        val end=6+2*20+2*4+60
        val a=frame().copyOf(end+4);a[5]=(end-6).toByte()
        val crc=AntProtocol.crc(a,1,end);a[end]=crc.toByte();a[end+1]=(crc shr 8).toByte();a[end+2]=0xaa.toByte();a[end+3]=0x55
        val b=AntProtocol.decode(a)!!
        assertEquals(3987,b.power);assertNull(b.counters.chargeAh);assertNull(b.counters.dischargeSeconds)
    }
    @Test fun multiple(){assertEquals(2,AntAssembler().feed(frame()+frame()).size)}

    @Test fun readDriverPreservesAntRequestsAndScanBoundary(){
        val d=checkNotNull(BmsReadDrivers.open(BmsFamily.ANT))
        assertEquals(BmsFamily.ANT,d.family)
        for(full in listOf(false,true))assertArrayEquals(AntProtocol.request(full),d.request(BmsReadOperation.Live(full)))
        assertArrayEquals(AntProtocol.deviceInfoRequest(),d.request(BmsReadOperation.DeviceInfo))
        for(index in listOf(1,256,65535))assertArrayEquals(AntLogProtocol.request(index),d.request(BmsReadOperation.History(index)))
        assertNull(d.request(BmsReadOperation.History(0)))
        assertNull(d.request(BmsReadOperation.History(65536)))
        assertTrue(d.matchesAdvertisement("ant-ble123"))
        assertTrue(d.matchesAdvertisement("ANT@BLE123"))
        assertFalse(d.matchesAdvertisement("JBD-BLE"))
        assertFalse(d.matchesAdvertisement("JK-BMS"))
        assertTrue(BmsReadDrivers.open(BmsFamily.JBD) is JbdReadDriver)
        assertTrue(BmsReadDrivers.open(BmsFamily.JK) is JkReadDriver)
    }
    @Test fun readDriverPreservesFrameAndBatteryAcrossFragments(){
        val bytes=frame(true)
        val d=AntReadDriver()
        val items=bytes.asList().chunked(20).flatMap{d.receive(it.toByteArray())}
        val live=items.single() as BmsReadFrame.Live
        assertEquals(AntProtocol.decode(bytes),live.battery)
        assertArrayEquals(bytes,live.raw)
        assertEquals(2,d.receive(bytes+bytes).size)
    }
    @Test fun readDriverSessionBuffersDoNotCrossOrSurviveClear(){
        val bytes=frame()
        val first=AntReadDriver();val second=AntReadDriver()
        assertTrue(first.receive(bytes.copyOfRange(0,20)).isEmpty())
        assertTrue(second.receive(bytes.copyOfRange(20,bytes.size)).isEmpty())
        first.clear()
        assertTrue(first.receive(bytes.copyOfRange(20,bytes.size)).isEmpty())
        assertEquals(1,first.receive(bytes).size)
        assertEquals(1,second.receive(bytes).size)
    }
    @Test fun readDriverPreservesRejectedPayloadAndCrcHandling(){
        val d=AntReadDriver()
        assertTrue(d.receive(frame().apply{this[40]=0}).isEmpty())
        val invalid=frame().apply{
            this[9]=0
            val end=6+AntProtocol.u(this,5)
            val crc=AntProtocol.crc(this,1,end)
            this[end]=crc.toByte();this[end+1]=(crc shr 8).toByte()
        }
        val live=d.receive(invalid).single() as BmsReadFrame.Live
        assertNull(live.battery)
        assertArrayEquals(invalid,live.raw)
    }
}
