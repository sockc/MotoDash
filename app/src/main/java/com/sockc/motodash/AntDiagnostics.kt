package com.sockc.motodash

import java.util.Locale

/** Process-local counters; capture is opt-in and bounded. No automatic upload. */
data class AntDiagnostics(
    val attempts:Long=0,val failures:Long=0,val requests:Long=0,val notifications:Long=0,
    val valid:Long=0,val rejected:Long=0,val lastFailure:String="",
    val gpsAccuracy:Float?=null,val gpsSpeedAccuracy:Float?=null,val gpsSampleAt:Long=0,
    val capture:Boolean=false,val trace:List<String> = emptyList(),
    val stage:String="",val mtu:Int?=null,val properties:String="",val profile:String="",val subscription:String="",val services:String="",
    val linkNotifications:Long=0,val writeCallbacks:Long=0,val linkWriteCallbacks:Long=0,val lastGattStatus:Int?=null,val events:List<String> = emptyList(),val candidateCount:Int=0
){
    fun packet(at:Long,direction:String,bytes:ByteArray):AntDiagnostics {
        if(!capture)return this
        val hex=bytes.take(256).joinToString(" "){String.format(Locale.ROOT,"%02X",it.toInt() and 255)}
        return copy(trace=(trace+("${at}ms $direction ${bytes.size}B $hex"+(if(bytes.size>256)" …" else ""))).takeLast(64))
    }
    fun report():String=buildString{
        appendLine("MotoDash ANT read-only diagnostics")
        appendLine("attempts=$attempts failures=$failures requests=$requests notifications=$notifications valid=$valid rejectedPayloads=$rejected")
        appendLine("stage=$stage mtu=$mtu properties=$properties profile=$profile subscription=$subscription")
        appendLine("candidateCount=$candidateCount ffe0Characteristics=$services writeCallbacks=$writeCallbacks linkWriteCallbacks=$linkWriteCallbacks linkNotifications=$linkNotifications lastGattStatus=$lastGattStatus")
        appendLine("lastFailure=$lastFailure")
        events.forEach{appendLine(it)}
        trace.forEach{appendLine(it)}
    }
}
