package com.sockc.motodash

import kotlin.math.abs
import kotlin.math.roundToInt

/** Reserved outside the legacy ANT signed 16-bit wire range. DB storage is
 * unchanged; only this sentinel denotes an unavailable temperature. */
const val BMS_UNKNOWN_TEMPERATURE=Int.MIN_VALUE
fun Int.knownBmsTemperature():Int?=takeUnless{it==BMS_UNKNOWN_TEMPERATURE}
fun Int.bmsTemperatureText():String=knownBmsTemperature()?.let{"$it °C"}?:"—"

/** Display-only metadata from independent JBD fields. No ANT meanings. */
data class JbdBatteryInfo(val cycleCount:Int?,val balanceMask:Long?,val protectionMask:Int?,
    val temperatureSensorCount:Int,val temperatureDataComplete:Boolean,val softwareVersionRaw:Int,
    val rawFetStatus:Int,val observedTemperatures:List<Int> = emptyList()) {
    val balanceLabel get()=balanceMask?.let{if(it==0L)"未报告均衡" else "BMS 报告均衡"}?:"未知"
}
internal object JbdBatteryFactory {
    fun from(basic:JbdBasic,cells:JbdCells):Battery? {
        val soc=basic.soc?:return null
        val capacity=basic.capacity?:return null
        val remaining=basic.remaining?:return null
        val values=cells.millivolts
        if(basic.cellCount !in 1..32||values.size!=basic.cellCount||values.any{it !in 500..5000}||
            basic.voltage !in 1.0..200.0||basic.current !in -3276.8..3276.8||
            soc !in 0..100||capacity<=0||capacity !in 0.0..1000.0||remaining !in 0.0..1000.0)return null
        // Generous consistency guard: pack and cells are polled separately;
        // allow real voltage sag but refuse a likely wrong/mismatched packet.
        val cellTotal=values.sum()/1000.0
        if(abs(cellTotal-basic.voltage)>maxOf(5.0,cellTotal*0.25))return null
        val complete=basic.temperatureDataComplete&&basic.temperatureSensorCount==basic.temperatures.size&&
            basic.temperatureSensorCount in 0..6&&basic.temperatures.all{it in -100.0..200.0}
        // If a sensor was omitted, the protocol list no longer identifies indexes.
        // Do not claim an incomplete set is the battery's true maximum.
        val temperatures=if(complete)basic.temperatures.map{it.roundToInt()}else emptyList()
        val info=JbdBatteryInfo(basic.cycleCount,basic.balanceMask,basic.protectionMask,basic.temperatureSensorCount,
            complete,basic.softwareVersionRaw,basic.rawFetStatus,basic.temperatures.filter{it in -100.0..200.0}.map{it.roundToInt()})
        fun fet(v:Boolean?)=when(v){true->1;false->0;null->-1}
        return Battery(basic.voltage,basic.current,soc,capacity,remaining,basic.power.roundToInt(),values.toList(),temperatures,
            BMS_UNKNOWN_TEMPERATURE,BMS_UNKNOWN_TEMPERATURE,basic.protectionMask?.toLong()?:0L,0L,-1,
            fet(basic.chargeMos),fet(basic.dischargeMos),BmsCounters(),BmsExtra(),BmsFamily.JBD,info)
    }
}
internal object JbdStatus {
    private val protection=listOf("单体过压","单体欠压","总压过压","总压欠压","充电高温","充电低温",
        "放电高温","放电低温","充电过流","放电过流","短路","前端检测错误","软件锁定")
    fun labels(bits:Long):List<String> = (0..15).filter{bits and (1L shl it)!=0L}.map{protection.getOrNull(it)?:"JBD 未知保护位 $it"}
}
