package com.sockc.motodash

import java.io.InputStream

/** Read-only MLC-CS2600-PFC status codec. This file never creates or sends a command. */
internal data class ChargerReading(
    val wallMs: Long,
    val voltageCv: Int,
    val currentCa: Int,
    val chargedCah: Int,
    val temperature1: Int,
    val temperature2: Int,
    val phase: Int,
    val phases: Int
) {
    val voltageV get() = voltageCv / 100.0
    val currentA get() = currentCa / 100.0
    val chargedAh get() = chargedCah / 100.0
    val powerW get() = voltageV * currentA
}

internal object ChargerStatusCodec {
    fun crc16Cms(bytes: ByteArray, length: Int = bytes.size): Int {
        require(length in 0..bytes.size)
        var crc = 0xffff
        for (i in 0 until length) {
            crc = crc xor ((bytes[i].toInt() and 255) shl 8)
            repeat(8) { crc = ((crc shl 1) xor (if (crc and 0x8000 != 0) 0x8005 else 0)) and 0xffff }
        }
        return crc
    }
    fun crcValid(p: ByteArray): Boolean = p.size >= 8 &&
        crc16Cms(p, p.size - 2) == ((u(p[p.size - 2]) shl 8) or u(p.last()))
    fun u(b: Byte) = b.toInt() and 255
    private fun le(p: ByteArray, i: Int) = u(p[i]) or (u(p[i+1]) shl 8)
    private fun signedLe(p: ByteArray, i: Int) = le(p,i).toShort().toInt()
    fun decode(p: ByteArray, wallMs: Long): ChargerReading? {
        // Only the exact validated status response. Other frames stay anonymous.
        if (p.size != 34 || !p.copyOfRange(0,6).contentEquals(byteArrayOf(0x11,0x55,0x42,0x0a,0,0x1a)) || !crcValid(p)) return null
        val phase=u(p[27]);val phases=u(p[26])
        if (phases !in 1..16 || phase !in 0..phases) return null
        return ChargerReading(wallMs,le(p,10),le(p,12),le(p,20),signedLe(p,22),signedLe(p,24),phase,phases)
    }
}

/** Per independent connection or capture process. Fail closed on missing/invalid fragments. */
internal class ChargerStatusAssembler {
    private var expected=0
    private var next=1
    private var payload=ByteArray(0)
    private var used=0
    var crcOk=0;private set
    var rejected=0;private set
    fun reset(){expected=0;next=1;payload=ByteArray(0);used=0}
    private fun reject(){rejected++;reset()}
    fun gap(){if(expected!=0)reject()}
    fun accept(frame:ByteArray, wallMs:Long):ChargerReading?{
        if(frame.size==1){if(ChargerStatusCodec.u(frame[0])==0x15)gap();return null}
        if(frame.size!=20 || ChargerStatusCodec.u(frame[0])!=0x55){gap();return null}
        if(ChargerStatusCodec.u(frame[1])!=3){gap();return null}
        val part=ChargerStatusCodec.u(frame[2]);val count=ChargerStatusCodec.u(frame[3])
        if(count !in 1..16 || frame.drop(4+count).any{it.toInt()!=0}){reject();return null}
        if(part==0){
            gap()
            if(count!=2){reject();return null}
            val size=ChargerStatusCodec.u(frame[4]) or (ChargerStatusCodec.u(frame[5]) shl 8)
            // <= 254 numbered fragments.
            if(size !in 8..4064){reject();return null}
            expected=size;next=1;payload=ByteArray(size);used=0
            return null
        }
        if(expected==0)return null
        if(part==255){
            if(count!=1 || ChargerStatusCodec.u(frame[4])!=4 || used!=expected){reject();return null}
            val complete=payload;reset()
            if(!ChargerStatusCodec.crcValid(complete)){rejected++;return null}
            crcOk++
            return ChargerStatusCodec.decode(complete,wallMs)
        }
        if(part!=next || count!=minOf(16,expected-used)){reject();return null}
        frame.copyInto(payload,used,4,4+count);used+=count;next++
        return null
    }
}

internal data class ChargerCaptureSession(
    val sessionMs:Long, val uniqueFrames:Int, val crcOk:Int, val rejected:Int,
    val statusCount:Int, val recent:List<ChargerReading>,
    val handshake:ChargerHandshakeEvidence=ChargerHandshakeEvidence()
)
internal data class ChargerCaptureResult(val sessions:List<ChargerCaptureSession>,val duplicates:Int,val conflicts:Int,val malformed:Int)

internal object ChargerCaptureImport {
    private const val LIMIT_BYTES=8*1024*1024
    private const val MAX_FRAMES=20000
    // Only the diagnostic tool's explicit payload records, not arbitrary hex or handshake traces.
    private val pattern=Regex("""MotoDashBleCapture ts=(\d+) session=(\d+) elapsed=(\d+) pid=(\d+) seq=(\d+) (TX|RX)(?: type=\d+)? len=(\d+) data=([0-9A-Fa-f ]+)\s*$""")
    private data class Key(val session:Long,val pid:Int,val seq:Int)
    private data class Record(val wall:Long,val elapsed:Long,val rx:Boolean,val body:ByteArray)
    fun read(input:InputStream):ChargerCaptureResult {
        val out=java.io.ByteArrayOutputStream()
        val block=ByteArray(16384)
        while(true){
            val n=input.read(block);if(n<0)break;if(n==0)continue
            require(out.size()+n<=LIMIT_BYTES){"文件超过8 MiB"}
            out.write(block,0,n)
        }
        return parse(out.toString(Charsets.UTF_8.name()))
    }
    fun parse(text:String):ChargerCaptureResult{
        val map=HashMap<Key,Record>()
        val conflict=HashSet<Key>()
        var duplicates=0;var malformed=0
        for(line in text.lineSequence()){
            if(!line.contains("MotoDashBleCapture ts=") || !line.contains(" seq="))continue
            if(line.length>4096){malformed++;continue}
            val m=pattern.find(line)
            if(m==null){malformed++;continue}
            val g=m.groupValues
            val wall=g[1].toLongOrNull();val session=g[2].toLongOrNull();val elapsed=g[3].toLongOrNull()
            val pid=g[4].toIntOrNull();val seq=g[5].toIntOrNull();val size=g[7].toIntOrNull()
            if(wall==null||session==null||elapsed==null||pid==null||seq==null||size==null||session<=0||wall<session||wall-session>600000L||pid<=0||seq<=0||size !in 1..512){malformed++;continue}
            val parts=g[8].trim().split(' ')
            if(parts.size!=size || parts.any{it.length!=2||it.toIntOrNull(16)==null}){malformed++;continue}
            val row=Record(wall,elapsed,g[6]=="RX",ByteArray(size){parts[it].toInt(16).toByte()})
            val key=Key(session,pid,seq)
            if(key in conflict)continue
            val old=map[key]
            if(old!=null){
                if(old.wall==row.wall&&old.elapsed==row.elapsed&&old.rx==row.rx&&old.body.contentEquals(row.body))duplicates++
                else{map.remove(key);conflict.add(key)}
                continue
            }
            require(map.size+conflict.size<MAX_FRAMES){"报文超过20000条"}
            map[key]=row
        }
        val sessions=map.entries.groupBy{it.key.session}.map{(session,items)->
            var ok=0;var bad=0;var evidence=ChargerHandshakeEvidence();val readings=mutableListOf<ChargerReading>()
            items.groupBy{it.key.pid}.values.forEach{frames->
                val assembly=ChargerStatusAssembler();val audit=ChargerHandshakeEvidenceTracker();var last=0;var lastElapsed=-1L
                frames.sortedBy{it.key.seq}.forEach{(key,record)->
                    if(key.seq!=last+1||record.elapsed<lastElapsed){assembly.gap();audit.gap()}
                    last=key.seq;lastElapsed=record.elapsed
                    audit.accept(record.rx,record.body)
                    if(record.rx)assembly.accept(record.body,record.wall)?.let{readings.add(it);audit.status()}
                }
                assembly.gap();ok+=assembly.crcOk;bad+=assembly.rejected;evidence+=audit.evidence
            }
            ChargerCaptureSession(session,items.size,ok,bad,readings.size,readings.sortedBy{it.wallMs}.takeLast(30),evidence)
        }.sortedByDescending{it.sessionMs}
        return ChargerCaptureResult(sessions,duplicates,conflict.size,malformed)
    }
}
