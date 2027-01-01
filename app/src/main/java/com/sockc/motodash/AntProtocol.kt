package com.sockc.motodash

/** Independently implemented from documented ANT 7E A1 read-only protocol. */
data class Battery(val voltage: Double, val current: Double, val soc: Int, val capacity: Double, val remaining: Double, val power: Int, val cells: List<Int>, val temperatures: List<Int>, val mos: Int, val balanceTemp: Int, val protection: Long, val warning: Long, val state: Int, val chargeMos: Int, val dischargeMos: Int, val counters: BmsCounters = BmsCounters(), val extra:BmsExtra=BmsExtra(), val family:BmsFamily=BmsFamily.ANT, val jbd:JbdBatteryInfo?=null,val jk:JkBatteryInfo?=null) {
    val mosTemperature get()=mos.knownBmsTemperature()
    val balanceTemperature get()=balanceTemp.knownBmsTemperature()
    val maxTemperature get()=if(family==BmsFamily.JK&&jk?.temperatureDataComplete!=true)null else (temperatures+listOfNotNull(mosTemperature,balanceTemperature)).maxOrNull()
    val observedMaxTemperature get()=maxTemperature?:jbd?.observedTemperatures?.maxOrNull()?:(jk?.observedTemperatures.orEmpty()+listOfNotNull(mosTemperature)).maxOrNull()
    val protectionKnown get()=when(family){BmsFamily.ANT->true;BmsFamily.JBD->jbd?.protectionMask!=null;BmsFamily.JK->jk?.protectionMask!=null}
    val hasProtection get()=protection!=0L
    val antProtection get()=protection.takeIf{family==BmsFamily.ANT}?:0L
    val antWarning get()=warning.takeIf{family==BmsFamily.ANT}?:0L
    val delta get() = (cells.maxOrNull() ?: 0) - (cells.minOrNull() ?: 0)
}
object AntProtocol {
    // Only documented read functions. No arbitrary register writes or authentication.
    fun request(full:Boolean=false)=readRequest(1,0,if(full)0xf5 else 0xbe)
    fun deviceInfoRequest()=readRequest(2,0x026c,0x20)
    private fun readRequest(function:Int,register:Int,length:Int):ByteArray {
        val a=byteArrayOf(0x7e,0xa1.toByte(),function.toByte(),register.toByte(),(register shr 8).toByte(),length.toByte(),0,0,0xaa.toByte(),0x55)
        val crc=crc(a,1,6);a[6]=crc.toByte();a[7]=(crc shr 8).toByte()
        return a
    }
    fun crc(a: ByteArray, from: Int, until: Int): Int {
        var crc = 0xffff
        for (i in from until until) { crc = crc xor (a[i].toInt() and 255); repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xa001 else crc ushr 1 } }
        return crc
    }
    fun u(a: ByteArray, i: Int) = a[i].toInt() and 255
    fun validCrc(a: ByteArray, from: Int, end: Int) = crc(a, from, end) == (u(a,end) or (u(a,end+1) shl 8))
    fun decode(a: ByteArray): Battery? = runCatching {
        require(a.size >= 10 && u(a,0)==0x7e && u(a,1)==0xa1 && u(a,2)==0x11 && u(a,3)==0 && u(a,4)==0)
        val end = 6+u(a,5); require(a.size >= end+4 && validCrc(a,1,end))
        fun word(i:Int):Int { require(i+2<=end); return u(a,i) or (u(a,i+1) shl 8) }
        fun dword(i:Int):Long = word(i).toLong() or (word(i+2).toLong() shl 16)
        val n=u(a,9); val m=u(a,8); require(n in 1..32 && m in 0..12)
        var p=34
        fun w():Int = word(p).also { p+=2 }
        fun s():Int=w().toShort().toInt()
        fun d():Long=dword(p).also { p+=4 }
        fun b():Int { require(p<end); return u(a,p++) }
        val cells=List(n){w()}; val temps=List(m){s()}; val mos=s(); val balance=s(); val voltage=w()/100.0; val current=s()/10.0; val soc=w(); val soh=w(); val dis=b(); val ch=b(); w(); val capacity=d()/1e6; val remaining=d()/1e6; val cycle=d(); val power=d().toInt()
        val tail=6+2*n+2*m
        fun optionalD(offset:Int):Long?=if(tail+offset+4<=end)dword(tail+offset).takeUnless{it==0xffffffffL} else null
        val counters=BmsCounters(soh.takeIf{it in 1..100},cycle.takeUnless{it==0xffffffffL}?.div(1000.0),optionalD(90)?.div(1000.0),optionalD(94)?.div(1000.0),optionalD(98),optionalD(102),optionalD(106),if(tail+116<=end)word(tail+114).takeUnless{it==0xffff} else null)
        fun optionalW(offset:Int):Int?=if(tail+offset+2<=end)word(tail+offset).takeUnless{it==0xffff} else null
        fun optionalB(offset:Int):Int?=if(tail+offset<end)u(a,tail+offset).takeUnless{it==255} else null
        val extra=BmsExtra(optionalB(42),optionalB(43),optionalD(60),optionalD(64),
            optionalW(80)?.toShort()?.toInt()?.div(10.0),optionalW(82)?.div(10.0),optionalW(84)?.div(10.0),
            optionalB(88),optionalD(110),optionalW(116),optionalW(118)?.toShort()?.toInt()?.div(10.0))
        require(cells.all { it in 500..5000 } && voltage in 1.0..200.0 && soc in 0..100 && capacity in 0.0..1000.0 && remaining in 0.0..1000.0)
        Battery(voltage,current,soc,capacity,remaining,power,cells,temps,mos,balance,dword(10) or (dword(14) shl 32),dword(18) or (dword(22) shl 32),u(a,7),ch,dis,counters,extra)
    }.getOrNull()
}
class AntAssembler {
    private var buffer=byteArrayOf()
    fun clear() { buffer=byteArrayOf() }
    fun feed(chunk: ByteArray): List<Battery> = feedFrames(chunk).mapNotNull(AntProtocol::decode)
    fun feedFrames(chunk: ByteArray): List<ByteArray> {
        buffer += chunk; if(buffer.size>4096) buffer=buffer.takeLast(1024).toByteArray()
        val out=mutableListOf<ByteArray>()
        fun u(i:Int)=AntProtocol.u(buffer,i)
        fun drop(n:Int){buffer=buffer.copyOfRange(n,buffer.size)}
        while(buffer.size>=2){
            if(u(0)!=0x7e || u(1)!=0xa1){drop(1);continue}; if(buffer.size<6)break
            val end=6+u(5); if(u(2)!=0x11 && u(2)!=0x13){drop(1);continue}; if(buffer.size<end+4)break
            if(!AntProtocol.validCrc(buffer,1,end)){drop(1);continue}
            val size=if(u(end+2)==0xaa && u(end+3)==0x55) end+4 else {
                if(u(2)==0x13){drop(1);continue}
                if(buffer.size<end+6)break
                if(u(end+2)!=0xff){drop(1);continue}; val extraEnd=end+6+u(end+5)
                if(buffer.size<extraEnd+4)break
                if(!AntProtocol.validCrc(buffer,end+2,extraEnd)||u(extraEnd+2)!=0xaa||u(extraEnd+3)!=0x55){drop(1);continue}; extraEnd+4
            }
            out.add(buffer.copyOfRange(0,size)); drop(size)
        }; return out
    }
}

