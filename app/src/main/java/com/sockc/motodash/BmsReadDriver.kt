package com.sockc.motodash

/**
 * Read-only wire codec boundary. The connection owner still owns GATT, polling,
 * generation fencing, asset admission and all persistence.
 * RC1 deliberately registers only ANT; a matching UUID is not a protocol identity.
 */
internal enum class BmsFamily { ANT, JBD, JK }

internal sealed interface BmsReadOperation {
    data class Live(val extended:Boolean):BmsReadOperation
    data object DeviceInfo:BmsReadOperation
    data class History(val index:Int):BmsReadOperation
}

internal sealed interface BmsReadFrame {
    // RC1 preserves the existing ANT-compatible Battery projection. New drivers
    // must explicitly normalize status/units and represent missing data before
    // their live samples can be admitted to the existing accounting pipeline.
    data class Live(val battery:Battery?,val raw:ByteArray):BmsReadFrame
    data class AntHistory(val log:AntLog?):BmsReadFrame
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
        BmsFamily.JBD, BmsFamily.JK -> null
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
        is BmsReadOperation.History -> if(operation.index in 1..65535)AntLogProtocol.request(operation.index) else null
    }
    override fun receive(chunk:ByteArray):List<BmsReadFrame> =
        assembler.feedFrames(chunk).map{frame->
            if(AntProtocol.u(frame,2)==0x13)BmsReadFrame.AntHistory(AntLogProtocol.decode(frame))
            else BmsReadFrame.Live(AntProtocol.decode(frame),frame)
        }
    override fun clear()=assembler.clear()
}
