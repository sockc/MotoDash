package com.sockc.motodash

/** Optional protocol fields; unavailable bytes remain null. No control commands. */
data class BmsExtra(val balanceState:Int?=null,val bmsType:Int?=null,val runtimeMs:Long?=null,
    val balanceBits:Long?=null,val dsv:Double?=null,val dv:Double?=null,val cv:Double?=null,
    val batteryType:Int?=null,val chargeIntervalSeconds:Long?=null,val dischargeMinutes:Int?=null,val fastCurrent:Double?=null)

object BmsFlags {
    private val warnings=listOf("单体过压","总压过压","单体欠压","总压欠压","压差","充电高温","放电高温","充电低温","放电低温","MOS 高温","充电过流","放电过流","SOC 一级","SOC 二级","单体检测","总压检测","预充失败","充满","充电","放电","CAN 充电器","RS485 充电器","CUR 充电器","充电 MOS","放电 MOS","均衡","待机","均衡限制","均衡压差","自动均衡","均衡温度","电压保护","温度保护","系统异常","GPS 丢失","均衡检测","加热","强制输出","蓝牙关闭","继电器预充","MOS 预充","充电继电器","放电继电器","时钟","强制充电","调试","有效期","即将到期","防打火","低压关机","ANT 充电器","等待均衡","测试","通信不稳定","加热告警")
    private val protections=listOf("类型配置","单体过压","二级单体过压","总压过压","单体欠压","二级单体欠压","总压欠压","压差","充电高温","放电高温","MOS 高温","充电低温","放电低温","充电过流","放电过流","二级过流","短路","放电开关 1","放电开关 2","放电开关 3","放电开关 4","充电开关 1","充电开关 2","充电开关 3","充电开关 4","均衡线","电流异常","放电 MOS","充电 MOS","通信","预充","初始化","自检 1","自检 2","充电通信","GPS","防打火","自检 3","固件","继电器预充关闭","继电器粘连","放电保险","充电保险","模块丢失","有效期","预放电 MOS","预充 MOS","负载锁","接收模式","未知 49","启动模式","加热保护")
    // Only selected documented alarm/protection flags generate alarm transitions.
    val alarmMask=(0..16).fold(0L){a,i->a or (1L shl i)} or listOf(27,28,30,31,32,33,34,35,47,49,53,54).fold(0L){a,i->a or (1L shl i)}
    fun labels(bits:Long,protect:Boolean=false)= (0..63).filter{bits and (1L shl it)!=0L}.map{i->
        (if(protect)protections else warnings).getOrNull(i)?:"未知位 $i"
    }
    fun alarms(b:Battery):Set<String> = when(b.family){
        BmsFamily.JBD->JbdStatus.labels(b.protection).map{"保护·$it"}.toSet()
        BmsFamily.JK->JkStatus.labels(b.protection).map{"保护·$it"}.toSet()
        BmsFamily.ANT->(labels(b.warning and alarmMask).map{"告警·$it"}+labels(b.protection,true).map{"保护·$it"}).toSet()
    }
}
