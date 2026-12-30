package com.sockc.motodash

data class VehicleDevice(val address:String,val name:String,val rssi:Int,val services:List<String>)
data class VehicleCharacteristic(val key:String,val service:String,val uuid:String,val flags:Int,val notify:Boolean,val indicate:Boolean,val read:Boolean){
    val label get()=listOfNotNull(if(read)"READ" else null,if(notify)"NOTIFY" else null,if(indicate)"INDICATE" else null,if(flags and 0x08 != 0)"WRITE" else null,if(flags and 0x04 != 0)"WRITE_NR" else null).joinToString(" · ").ifEmpty{"—"}
}
data class VehicleFrame(val elapsedMs:Long,val characteristic:String,val length:Int,val hex:String,val gpsKmh:Double?,val candidateKmh:Int?=null,val gpsAgeMs:Long?=null,val bmsVoltage:Double?=null,val bmsCurrent:Double?=null,val bmsPower:Int?=null,val bmsAgeMs:Long?=null)
data class VehicleState(
    val active:Boolean=false,val status:String="未连接",
    val devices:List<VehicleDevice> = emptyList(),
    val selectedAddress:String?=null,val selectedName:String?=null,
    val connected:Boolean=false,val discovering:Boolean=false,
    val characteristics:List<VehicleCharacteristic> = emptyList(),
    val subscriptions:Set<String> = emptySet(),val pending:Boolean=false,
    val frames:List<VehicleFrame> = emptyList(),val received:Long=0,
    val startedAt:Long=0L,val candidate:CandidateSpeedStats=CandidateSpeedStats(),
    val events:List<String> = emptyList(),val channels:Map<String,VehicleRxStats> = emptyMap(),
    val ingress:Long=0,val rxReasons:Map<String,Long> = emptyMap(),
    val callbackModern:Long=0,val callbackLegacy:Long=0,val transportSession:Long=0,val continuity:FrameContinuity=FrameContinuity()
)
data class VehicleRxStats(val modern:Long=0,val legacy:Long=0,val accepted:Long=0,val firstMs:Long?=null,val lastMs:Long?=null){
    fun step(isModern:Boolean,keep:Boolean,elapsed:Long)=copy(
        modern=modern+if(isModern)1 else 0, legacy=legacy+if(isModern)0 else 1,
        accepted=accepted+if(keep)1 else 0, firstMs=firstMs?:elapsed.coerceAtLeast(0),lastMs=elapsed.coerceAtLeast(0))
}
object VehicleDiagnostics {
    private val dual=setOf("8ec94e30-f315-4f60-9fb8-838830daea52/8ec94e31-f315-4f60-9fb8-838830daea52","61751276-fdd6-11ed-be56-0242ac120002/7ee484ea-fbc4-11ed-be56-0242ac120002")
    private fun pair(key:String)=key.split('/').let{if(it.size==4)it[0]+"/"+it[2] else ""}
    fun canSubscribe(key:String,active:Set<String>):Boolean=active.isEmpty()||
        (active.size==1&&pair(key) in dual&&active.all{pair(it) in dual&&pair(it)!=pair(key)})
    /** Refresh is not an additional subscription. Only the exact active speed
     * characteristic may be refreshed, preserving any other permitted channel. */
    fun canRefresh(key:String,active:Set<String>):Boolean{
        if(key !in active||active.size !in 1..2)return false
        val fields=key.split('/')
        return fields.size==4&&NiuSpeedCandidate.matches(fields[0],fields[2])&&
            active.all{pair(it) in dual}&&active.map(::pair).distinct().size==active.size
    }
    fun subscriptionAllowed(key:String,active:Set<String>,enable:Boolean,refresh:Boolean):Boolean=
        if(refresh)enable&&canRefresh(key,active)
        else if(enable)key !in active&&canSubscribe(key,active)
        else key in active
    const val MAX_FRAMES=512
    const val MAX_BYTES=256
    fun candidate(name:String)=name.contains("NIU",ignoreCase=true)
    fun frame(elapsedMs:Long,uuid:String,data:ByteArray,gps:Double?,candidate:Int?=null,gpsAgeMs:Long?=null):VehicleFrame {
        val hex=data.take(MAX_BYTES).joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
        return VehicleFrame(elapsedMs.coerceAtLeast(0L),uuid,data.size,hex,gps?.takeIf{it.isFinite()&&it>=0},candidate,gpsAgeMs)
    }
    fun append(frames:List<VehicleFrame>,frame:VehicleFrame)=(frames+frame).takeLast(MAX_FRAMES)
    fun report(state:VehicleState):String=buildString {
        appendLine("MotoDash vehicle diagnostics V${BuildConfig.VERSION_NAME}")
        appendLine("Vehicle speed decoder: FX low-speed field user-verified (0–25 km/h); higher speeds experimental; selected source may use this reading")
        appendLine("Vehicle device identifiers omitted. Raw payloads may contain private data; inspect before sharing.")
        appendLine("State: "+state.status)
        appendLine("Subscribed: "+state.subscriptions.joinToString().ifEmpty{"—"}+"; pending="+state.pending)
        appendLine("Transport: RC8.4 direct LE / isolated callback · session="+state.transportSession+" callbackModern="+state.callbackModern+" callbackLegacy="+state.callbackLegacy+" (counts since connection)")
        appendLine("RX ingress="+state.ingress+" admission="+state.rxReasons.entries.joinToString(" "){it.key+"="+it.value}.ifEmpty{"—"})
        state.channels.forEach{(id,rx)->appendLine("RX $id modern=${rx.modern} legacy=${rx.legacy} accepted=${rx.accepted} first=${rx.firstMs} last=${rx.lastMs}")}
        state.events.forEach{appendLine(it)}
        appendLine("Characteristics: "+state.characteristics.size)
        state.characteristics.forEach{appendLine(it.service+" / "+it.uuid+" / "+it.label)}
        val c=state.candidate
        appendLine("Candidate stats: valid="+c.valid+" rejected="+c.rejected+" other="+c.other+" zero="+c.zero+" max="+(c.max?:"—")+" paired="+c.pairs)
        appendLine("GPS mean absolute difference="+(c.mae?:"—")+" km/h; mean signed difference="+(c.bias?:"—")+" km/h; candidate mean interval="+(c.meanInterval?:"—")+" ms")
        appendLine(state.continuity.report())
        appendLine("Notifications retained: "+state.frames.size+" / "+state.received)
        state.frames.forEach{f->appendLine("+"+f.elapsedMs+" ms | "+f.characteristic+" | len="+f.length+" | gps="+(f.gpsKmh?.toString()?:"—")+" km/h | gpsAge="+(f.gpsAgeMs?:"—")+" ms | candidate="+(f.candidateKmh?:"—")+" km/h | bmsV=${f.bmsVoltage?:"—"} bmsA=${f.bmsCurrent?:"—"} bmsW=${f.bmsPower?:"—"} bmsAge=${f.bmsAgeMs?:"—"} ms | "+f.hex+(if(f.length>MAX_BYTES)" [truncated]" else ""))}
    }
}


