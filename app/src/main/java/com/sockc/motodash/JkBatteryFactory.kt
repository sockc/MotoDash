package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.roundToInt

/** Vendor-specific read-only metadata. Cycle capacity is a lifetime vendor
 * field, not a verified independent cumulative charge/discharge counter. */
data class JkBatteryInfo(val variant:String,val cellMask:Long,val cycleCount:Long?,val cycleCapacity:Double?,
    val balanceState:Int?,val balanceCurrent:Double?,val protectionMask:Long?,
    val temperatureDataComplete:Boolean,val observedTemperatures:List<Int>) {
    val balanceLabel get()=when(balanceState){0->"未均衡";1->"充入均衡";2->"放出均衡";else->"未知"}
    val ordinaryStatus get()=JkStatus.stateLabels(protectionMask?:0L)
    val unknownStatusMask get()=JkStatus.unknownMask(protectionMask?:0L)
}
internal object JkBatteryFactory {
    fun from(live:JkLive):Battery? {
        val soc=live.soc?:return null
        val capacity=live.capacity?:return null
        val remaining=live.remaining?:return null
        val cells=live.cells
        val maxCells=if(live.variant==JkVariant.JK02_24S)24 else 32
        if(cells.size !in 1..maxCells||cells.any{it !in 500..5000}||
            live.voltage !in 1.0..200.0||live.current !in -3276.8..3276.8||
            soc !in 0..100||capacity<=0||capacity !in 0.0..1000.0||remaining !in 0.0..1000.0)return null
        // The existing battery UI identifies each index as the physical cell
        // number. Sparse/ambiguous masks cannot be represented as a dense list.
        if(live.cellMask!=(1L shl cells.size)-1L)return null
        val cellTotal=cells.sum()/1000.0
        if(abs(cellTotal-live.voltage)>maxOf(5.0,cellTotal*0.25))return null
        val rawProtection=live.protectionMask
        val maxMask=if(live.variant==JkVariant.JK02_24S)0xffffL else 0xffffffffL
        if(rawProtection!=null&&rawProtection !in 0L..maxMask)return null
        val maxTemps=if(live.variant==JkVariant.JK02_24S)2 else 5
        val observed=live.temperatures.take(maxTemps).filter{it in -100.0..200.0}.map{it.roundToInt()}
        val complete=live.temperatureDataComplete&&live.temperatures.size<=maxTemps&&
            live.temperatures.size==observed.size
        val info=JkBatteryInfo(live.variant.name,live.cellMask,live.cycleCount?.takeIf{it in 0L..0xfffffffeL},
            live.cycleCapacity?.takeIf{it in 0.0..4294967.294},live.balanceState?.takeIf{it in 0..254},
            live.balanceCurrent?.takeIf{it in -32.768..32.767},rawProtection,complete,observed)
        val mos=live.mosTemperature?.takeIf{it in -100.0..200.0}?.roundToInt()?:BMS_UNKNOWN_TEMPERATURE
        fun fet(v:Boolean?)=when(v){true->1;false->0;null->-1}
        return Battery(live.voltage,live.current,soc,capacity,remaining,live.power.roundToInt(),cells.toList(),
            if(complete)observed else emptyList(),mos,BMS_UNKNOWN_TEMPERATURE,
            JkStatus.protectionBits(rawProtection?:0L),0L,-1,fet(live.chargeMos),fet(live.dischargeMos),
            BmsCounters(),BmsExtra(),BmsFamily.JK,jk=info)
    }
}

/** Independently normalized JK02 protection labels. Preserve non-fault and
 * ambiguous/unknown bits in metadata without fabricating protection events. */
internal object JkStatus {
    private val faults=mapOf(
        0 to "线阻异常",1 to "MOS 高温",2 to "电芯串数异常",
        5 to "总压过压",6 to "充电过流",7 to "充电短路",8 to "充电高温",9 to "充电低温",
        10 to "协处理器通信异常",11 to "单体欠压",12 to "总压欠压",13 to "放电过流",14 to "放电短路",15 to "放电高温",
        16 to "充电 MOS 异常",17 to "放电 MOS 异常",20 to "放电开启失败",21 to "电池高温",22 to "温度传感器异常",
        23 to "PL 模块异常",24 to "短路保护解除失败",25 to "二级放电过流",26 to "三级放电过流",27 to "放电低温",28 to "GPS 远程锁定")
    private val states=mapOf(4 to "报告充满",18 to "GPS 未连接",19 to "密码提醒")
    private val protectionMask=faults.keys.fold(0L){mask,bit->mask or (1L shl bit)}
    private val stateMask=states.keys.fold(0L){mask,bit->mask or (1L shl bit)}
    fun protectionBits(raw:Long)=raw and protectionMask
    fun unknownMask(raw:Long)=raw and (protectionMask or stateMask).inv()
    fun labels(raw:Long):List<String> = faults.filterKeys{raw and (1L shl it)!=0L}.values.toList()
    fun stateLabels(raw:Long):List<String> = states.filterKeys{raw and (1L shl it)!=0L}.values.toList()
}
