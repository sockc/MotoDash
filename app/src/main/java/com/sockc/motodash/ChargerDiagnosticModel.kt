package com.sockc.motodash

import java.time.Instant
import java.util.Locale

internal data class ChargerDevice(val name:String,val address:String,val rssi:Int?)
internal data class ChargerProbeState(val phase:String="未开始",val devices:List<ChargerDevice> = emptyList(),
    val target:ChargerDevice?=null,val active:Boolean=false,val scanning:Boolean=false,val attempt:Int=0,
    val notifications:Int=0,val bytes:Long=0,val lastHex:String="",val lastDisconnect:String?=null,val lines:List<String> = emptyList(),val reading:ChargerReading?=null, val crcOk:Int=0,val rejectedFrames:Int=0,
    val ackMode:Boolean=false,val handshakeBytes:Int=0,val ackSubmitted:Int=0,val ackCallbacks:Int=0,val handshakeComplete:Boolean=false)

/** Diagnostic records contain only the selected charger, not unrelated scan results. */
internal class ChargerDiagnosticLog(private val capacity:Int=1500){
    init { require(capacity>0) }
    private val entries=ArrayDeque<String>()
    var dropped=0;private set
    fun add(wall:Long,elapsed:Long,message:String){
        if(entries.size==capacity){entries.removeFirst();dropped++}
        entries.addLast(Instant.ofEpochMilli(wall).toString()+" +"+elapsed.coerceAtLeast(0)+"ms "+message)
    }
    fun recent(n:Int)=entries.toList().takeLast(n)
    fun report()=buildString{
        appendLine("MotoDash charger diagnostics "+BuildConfig.VERSION_NAME)
        appendLine("AE30/AE02 passive or explicit handshake transport ACK diagnostic; no application command writes; raw data unverified")
        appendLine("Contains selected device address and raw protocol bytes. Discarded oldest entries: "+dropped)
        entries.forEach{appendLine(it)}
    }
    companion object{
        fun hex(bytes:ByteArray)=bytes.joinToString(" "){String.format(Locale.ROOT,"%02X",it.toInt() and 255)}
    }
}

internal class ChargerRetryPolicy(private val maxRetries:Int=3){
    var used=0;private set
    fun reset(){used=0}
    fun nextDelay():Long?{
        if(used>=maxRetries)return null
        return 2500L*(1L shl used++)
    }
}
