package com.sockc.motodash

/**
 * Read-only wire codec boundary. The connection owner still owns GATT, polling,
 * generation fencing, asset admission and all persistence.
 * ANT remains unchanged; JBD is registered as an experimental read-only family.
 * Advertisement and GATT route are hints; complete validated responses establish identity.
 */
enum class BmsFamily(val title:String) { ANT("蚂蚁 ANT"), JBD("嘉佰达 JBD · 实验性"), JK("极空 JK · 未支持") }

internal sealed interface BmsReadOperation {
    data class Live(val extended:Boolean):BmsReadOperation
    data object Cells:BmsReadOperation
    data object DeviceInfo:BmsReadOperation
    data class History(val index:Int):BmsReadOperation
}

internal sealed interface BmsReadFrame {
    // RC1 preserves the existing ANT-compatible Battery projection. New drivers
    // must explicitly normalize status/units and represent missing data before
    // their live samples can be admitted to the existing accounting pipeline.
    data class Live(val battery:Battery?,val raw:ByteArray):BmsReadFrame
    data class AntHistory(val log:AntLog?):BmsReadFrame
    data class JbdInfo(val hardwareVersion:String):BmsReadFrame
}

internal interface BmsReadDriver {
    val family:BmsFamily
    fun matchesAdvertisement(name:String):Boolean
    /** Null means unsupported. There is no arbitrary command or register API. */
    fun request(operation:BmsReadOperation):ByteArray?
    fun receive(chunk:ByteArray):List<BmsReadFrame>
    fun clear()
}

internal object BmsReadDrivers {
    fun open(family:BmsFamily):BmsReadDriver?=when(family){
        BmsFamily.ANT -> AntReadDriver()
        BmsFamily.JBD -> JbdReadDriver()
        BmsFamily.JK -> null
    }
}

internal class AntReadDriver:BmsReadDriver {
    private val assembler=AntAssembler()
    override val family=BmsFamily.ANT
    override fun matchesAdvertisement(name:String)=
        name.startsWith("ANT@BLE",true)||name.startsWith("ANT-BLE",true)
    override fun request(operation:BmsReadOperation):ByteArray?=when(operation){
        is BmsReadOperation.Live -> AntProtocol.request(operation.extended)
        BmsReadOperation.DeviceInfo -> AntProtocol.deviceInfoRequest()
        BmsReadOperation.Cells -> null
        is BmsReadOperation.History -> if(operation.index in 1..65535)AntLogProtocol.request(operation.index) else null
    }
    override fun receive(chunk:ByteArray):List<BmsReadFrame> =
        assembler.feedFrames(chunk).map{frame->
            if(AntProtocol.u(frame,2)==0x13)BmsReadFrame.AntHistory(AntLogProtocol.decode(frame))
            else BmsReadFrame.Live(AntProtocol.decode(frame),frame)
        }
    override fun clear()=assembler.clear()
}

/** Exactly one expected register per request. A basic sample and cell sample
 * are paired only within the same transport epoch and sequential request cycle.
 * A timeout on either required register is handled by the transport by closing
 * the link, never by accepting a late response into the next cycle. */
internal class JbdReadDriver:BmsReadDriver {
    private val assembler=JbdAssembler()
    override val family=BmsFamily.JBD
    private var expected:Int?=null
    private var basic:JbdBasic?=null
    private var rawBasic:ByteArray?=null
    private var infoQueried=false
    private var paired=false
    val awaiting:Boolean get()=expected!=null
    val waitingForInfo:Boolean get()=expected==JbdProtocol.DEVICE_INFO_REGISTER
    override fun matchesAdvertisement(name:String):Boolean=
        name.startsWith("JBD",true)||name.startsWith("XIAOXIANG",true)||name.startsWith("XIAO XIANG",true)||name.startsWith("LLT",true)||name.contains("嘉佰达")||name.contains("小象")
    fun nextOperation():BmsReadOperation=
        if(basic!=null)BmsReadOperation.Cells
        else if(paired&&!infoQueried)BmsReadOperation.DeviceInfo
        else BmsReadOperation.Live(false)
    override fun request(operation:BmsReadOperation):ByteArray?{
        if(awaiting||operation!=nextOperation())return null
        return when(operation){
            is BmsReadOperation.Live->{
                expected=JbdProtocol.BASIC_REGISTER
                JbdProtocol.basicRequest()
            }
            BmsReadOperation.Cells->{
                expected=JbdProtocol.CELLS_REGISTER
                JbdProtocol.cellsRequest()
            }
            BmsReadOperation.DeviceInfo->{
                infoQueried=true;expected=JbdProtocol.DEVICE_INFO_REGISTER
                JbdProtocol.deviceInfoRequest()
            }
            is BmsReadOperation.History->null
        }
    }
    override fun receive(chunk:ByteArray):List<BmsReadFrame>{
        val output=mutableListOf<BmsReadFrame>()
        for(response in assembler.feed(chunk)){
            if(expected!=response.register)continue
            when(response.register){
                JbdProtocol.BASIC_REGISTER->{
                    val candidate=JbdProtocol.decodeBasic(response)?:continue
                    expected=null;assembler.clear();basic=candidate;rawBasic=response.payload.copyOf()
                }
                JbdProtocol.CELLS_REGISTER->{
                    val cells=JbdProtocol.decodeCells(response)?:continue
                    val b=basic?:continue
                    if(b.cellCount!=cells.millivolts.size)continue
                    val raw=(rawBasic?:byteArrayOf())+response.payload
                    expected=null;assembler.clear();basic=null;rawBasic=null
                    val sample=JbdBatteryFactory.from(b,cells)
                    if(sample!=null)paired=true
                    output+=BmsReadFrame.Live(sample,raw)
                }
                JbdProtocol.DEVICE_INFO_REGISTER->{
                    expected=null;assembler.clear()
                    JbdProtocol.decodeDeviceInfo(response)?.let{output+=BmsReadFrame.JbdInfo(it.hardwareVersion)}
                }
            }
        }
        return output
    }
    /** Optional info query may be unsupported. Its register is never reused
     * during this link; a delayed info response cannot satisfy a live request. */
    fun abandonInfo(){
        if(waitingForInfo){assembler.clear();expected=null}
    }
    override fun clear(){
        assembler.clear();expected=null;basic=null;rawBasic=null;infoQueried=false;paired=false
    }
}
