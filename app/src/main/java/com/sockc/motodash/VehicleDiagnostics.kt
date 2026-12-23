package com.sockc.motodash

data class VehicleDevice(val address:String,val name:String,val rssi:Int,val services:List<String>)
data class VehicleCharacteristic(val key:String,val service:String,val uuid:String,val flags:Int,val notify:Boolean,val indicate:Boolean,val read:Boolean){
    val label get()=listOfNotNull(if(read)"READ" else null,if(notify)"NOTIFY" else null,if(indicate)"INDICATE" else null,if(flags and 0x08 != 0)"WRITE" else null,if(flags and 0x04 != 0)"WRITE_NR" else null).joinToString(" · ").ifEmpty{"—"}
}
data class VehicleFrame(val elapsedMs:Long,val characteristic:String,val length:Int,val hex:String,val gpsKmh:Double?,val candidateKmh:Int?=null,val gpsAgeMs:Long?=null)
data class VehicleState(
    val active:Boolean=false,val status:String="未连接",
    val devices:List<VehicleDevice> = emptyList(),
    val selectedAddress:String?=null,val selectedName:String?=null,
    val connected:Boolean=false,val discovering:Boolean=false,
    val characteristics:List<VehicleCharacteristic> = emptyList(),
    val subscribed:String?=null,val pending:Boolean=false,
    val frames:List<VehicleFrame> = emptyList(),val received:Long=0,
    val startedAt:Long=0L,val candidate:CandidateSpeedStats=CandidateSpeedStats()
)
object VehicleDiagnostics {
    const val MAX_FRAMES=512
    const val MAX_BYTES=256
    fun candidate(name:String)=name.contains("NIU",ignoreCase=true)
    fun frame(elapsedMs:Long,uuid:String,data:ByteArray,gps:Double?,candidate:Int?=null,gpsAgeMs:Long?=null):VehicleFrame {
        val hex=data.take(MAX_BYTES).joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
        return VehicleFrame(elapsedMs.coerceAtLeast(0L),uuid,data.size,hex,gps?.takeIf{it.isFinite()&&it>=0},candidate,gpsAgeMs)
    }
    fun append(frames:List<VehicleFrame>,frame:VehicleFrame)=(frames+frame).takeLast(MAX_FRAMES)
    fun report(state:VehicleState):String=buildString {
        appendLine("MotoDash vehicle diagnostics RC4.1")
        appendLine("Vehicle speed decoder: NOT VERIFIED; shadow candidate only; never used for ride/range")
        appendLine("Vehicle device identifiers omitted. Raw payloads may contain private data; inspect before sharing.")
        appendLine("State: "+state.status)
        appendLine("Characteristics: "+state.characteristics.size)
        state.characteristics.forEach{appendLine(it.service+" / "+it.uuid+" / "+it.label)}
        val c=state.candidate
        appendLine("Candidate stats: valid="+c.valid+" rejected="+c.rejected+" other="+c.other+" zero="+c.zero+" max="+(c.max?:"—")+" paired="+c.pairs)
        appendLine("GPS mean absolute difference="+(c.mae?:"—")+" km/h; mean signed difference="+(c.bias?:"—")+" km/h; candidate mean interval="+(c.meanInterval?:"—")+" ms")
        appendLine("Notifications retained: "+state.frames.size+" / "+state.received)
        state.frames.forEach{f->appendLine("+"+f.elapsedMs+" ms | "+f.characteristic+" | len="+f.length+" | gps="+(f.gpsKmh?.toString()?:"—")+" km/h | gpsAge="+(f.gpsAgeMs?:"—")+" ms | candidate="+(f.candidateKmh?:"—")+" km/h | "+f.hex+(if(f.length>MAX_BYTES)" [truncated]" else ""))}
    }
}
