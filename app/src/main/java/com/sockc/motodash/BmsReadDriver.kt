package com.sockc.motodash

/**
 * Read-only wire codec boundary. The connection owner still owns GATT, polling,
 * generation fencing, asset admission and all persistence.
 * ANT remains unchanged; JBD and JK02 are experimental read-only families.
 * Advertisement and GATT route are hints; complete validated responses establish identity.
 */
enum class BmsFamily(val title:String) { ANT("蚂蚁 ANT"), JBD("嘉佰达 JBD · 实验性"), JK("极空 JK · 实验性") }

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
    data class JkInfo(val info:JkDeviceInfo):BmsReadFrame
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
    fun open(family:BmsFamily,jkVariant:JkVariant?=null):BmsReadDriver?=when(family){
        BmsFamily.ANT -> AntReadDriver()
        BmsFamily.JBD -> JbdReadDriver()
        BmsFamily.JK -> JkReadDriver(jkVariant)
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

/** A JK02 link first requests verified device info, then issues exactly one
 * 0x96 read request to start its push telemetry. Unsolicited or old notifications
 * cannot establish an epoch. A manual variant is a compatibility constraint,
 * not permission to guess a layout for an unrecognized firmware/model. */
internal class JkReadDriver(private val requestedVariant:JkVariant?=null):BmsReadDriver {
    private val assembler=JkAssembler()
    override val family=BmsFamily.JK
    private var infoRequested=false
    var info:JkDeviceInfo?=null;private set
    var streaming=false;private set
    var rejection:String?=null;private set
    override fun matchesAdvertisement(name:String):Boolean=
        name.startsWith("JK-",true)||name.startsWith("JK_",true)||name.startsWith("JK BMS",true)||name.startsWith("JIKONG",true)||name.contains("极空")
    val awaitingInfo get()=infoRequested&&info==null&&rejection==null
    fun nextOperation():BmsReadOperation?=when{
        rejection!=null->null
        !infoRequested->BmsReadOperation.DeviceInfo
        info!=null&&!streaming->BmsReadOperation.Live(false)
        else->null
    }
    override fun request(operation:BmsReadOperation):ByteArray?{
        if(operation!=nextOperation())return null
        return when(operation){
            BmsReadOperation.DeviceInfo->{infoRequested=true;JkProtocol.deviceInfoRequest()}
            is BmsReadOperation.Live->{streaming=true;assembler.clear();JkProtocol.liveRequest()}
            else->null
        }
    }
    override fun receive(chunk:ByteArray):List<BmsReadFrame>{
        if(!infoRequested||rejection!=null)return emptyList()
        val out=mutableListOf<BmsReadFrame>()
        for(response in assembler.feed(chunk)){
            if(rejection!=null)break
            if(awaitingInfo&&response.type==JkProtocol.DEVICE_INFO_TYPE){
                val reported=JkProtocol.decodeDeviceInfo(response)
                if(reported==null){rejection=JkIdentityRefusal.UNSUPPORTED;break}
                if(requestedVariant!=null&&requestedVariant!=reported.variant){
                    rejection=JkIdentityRefusal.VARIANT_MISMATCH;break
                }
                info=reported;assembler.clear();out+=BmsReadFrame.JkInfo(reported)
                // Information responses include private fields; never expose raw info frames.
            }else if(info!=null&&response.type==JkProtocol.DEVICE_INFO_TYPE){
                val reported=JkProtocol.decodeDeviceInfo(response)
                if(reported!=info){rejection=JkIdentityRefusal.CHANGED;out.clear();break}
            }else if(streaming&&response.type==JkProtocol.LIVE_TYPE){
                val variant=info?.variant?:continue
                val decoded=JkProtocol.decodeLive(response,variant)
                out+=BmsReadFrame.Live(decoded?.let(JkBatteryFactory::from),response.raw)
            }
        }
        return out
    }
    override fun clear(){assembler.clear();infoRequested=false;info=null;streaming=false;rejection=null}
}

/** Property and instance based selection for JK FFE1. The same UUID appears
 * twice on newer adapters. No first-characteristic/UUID-only fallback. */
internal data class JkGattFeature(val instance:Int,val write:Boolean,val notify:Boolean,val ccc:Boolean)
internal data class JkGattRoute(val tx:Int,val rx:Int)
internal object JkGattRoutePlan{
    fun select(features:List<JkGattFeature>):JkGattRoute?{
        if(features.map{it.instance}.distinct().size!=features.size)return null
        val tx=features.filter{it.write}
        val rx=features.filter{it.notify&&it.ccc}
        if(tx.size!=1||rx.size!=1)return null
        return JkGattRoute(tx.single().instance,rx.single().instance)
    }
}

internal data class JkGattIdentity(val service:java.util.UUID,val serviceInstance:Int,val characteristic:java.util.UUID,val characteristicInstance:Int)
internal enum class JkLinkTimeout { NO_LIVE, WRITE_CALLBACK, DEVICE_INFO }
internal object JkLinkPolicy{
    fun timeout(now:Long,subscribedAt:Long,lastBatteryAt:Long,pending:Boolean,pendingAt:Long,awaitingInfo:Boolean,requestAt:Long):JkLinkTimeout?=when{
        lastBatteryAt==0L&&now-subscribedAt>12000L||lastBatteryAt>0L&&now-lastBatteryAt>6000L->JkLinkTimeout.NO_LIVE
        pending&&now-pendingAt>=2500L->JkLinkTimeout.WRITE_CALLBACK
        awaitingInfo&&now-requestAt>=4000L->JkLinkTimeout.DEVICE_INFO
        else->null
    }
}

/** Only constant, sanitized reasons may be persisted for a blocked JK source. */
internal object JkIdentityRefusal{
    const val UNSUPPORTED="JK 型号或固件未核实，拒绝遥测解码"
    const val VARIANT_MISMATCH="JK 手动协议版本与已核验固件不符"
    const val CHANGED="JK 连接期间设备身份响应冲突"
    const val BINDING_MISMATCH="JK 已核验设备身份与当前绑定不符"
    fun recognized(reason:String)=reason in setOf(UNSUPPORTED,VARIANT_MISMATCH,CHANGED,BINDING_MISMATCH)
}
