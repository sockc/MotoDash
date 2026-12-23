package com.sockc.motodash

/** ANT system log read command 0x03, response 0x13. No write/config commands. */
data class AntLogValue(val code:Int,val raw:Int) {
    val label get()=when(code){
        1->"总压";2->"电流";3->"SOC";4->"MOS 温度";5->"均衡温度";6->"最高电池温度";7->"最低电池温度"
        8->"最高温度位置";9->"最低温度位置";10->"最高单体";11->"最高单体位置";12->"最低单体";13->"最低单体位置"
        14->"平均单体";15->"压差";16->"有效串数";17->"CV";18->"DV";19->"DSV";20->"充电 MOS";21->"放电 MOS"
        22->"数值 1";23->"数值 2";24->"短路次数";25->"关机原因";26->"重启原因";27->"充电时长";28->"最大充电电流"
        29->"模组标记";30->"关键数据";31->"时间";32->"电池类型";33->"均衡串数（前）";34->"均衡串数（后）"
        35->"均衡故障码";36->"加热 MOS";37->"HDSV";else->"数据项 #$code"
    }
    fun display():String=when(code){
        1->format(10.0,1)+" V"
        2,28->format(10.0,1)+" A"
        3->"$raw%"
        in 4..7->"$raw °C"
        10,12,14->format(1000.0,3)+" V"
        15->"$raw mV"
        27->"$raw min"
        else->raw.toString()
    }
    private fun format(div:Double,digits:Int)=String.format(java.util.Locale.US,"%."+digits+"f",raw/div)
}
data class AntLog(val index:Int,val event:Int,val runtimeSeconds:Long,val values:List<AntLogValue>){
    val title get()=when(event){
        1->"电池类型未配置";2->"单体电压过高保护";3->"单体过压恢复";4->"单体二级过压保护";5->"单体二级过压恢复"
        6->"总压过高保护";7->"总压过压恢复";8->"单体电压过低保护";9->"单体欠压恢复";10->"单体二级欠压保护";11->"单体二级欠压恢复"
        12->"总压过低保护";13->"总压欠压恢复";14->"压差保护";15->"压差恢复";16->"充电高温保护";17->"充电高温恢复"
        18->"放电高温保护";19->"放电高温恢复";20->"MOS 高温保护";21->"MOS 高温恢复";22->"充电低温保护";23->"充电低温恢复"
        24->"放电低温保护";25->"放电低温恢复";26->"充电过流保护";27->"充电过流恢复";28->"放电过流保护";29->"放电过流恢复"
        30->"二级放电过流保护";31->"二级放电过流恢复";32->"短路保护";33->"短路恢复"
        in 34..37->"放电开关事件";in 38..41->"充电开关事件";42->"均衡线异常";43->"电流异常";44->"放电 MOS 异常";45->"充电 MOS 异常";46->"通信异常"
        47->"单体过压告警";48->"单体欠压告警";49->"压差告警";50->"总压过压告警";51->"总压欠压告警";52->"充电高温告警";53->"放电高温告警"
        54->"充电低温告警";55->"放电低温告警";56->"MOS 高温告警";57->"充电过流告警";58->"放电过流告警";59->"SOC 一级告警";60->"SOC 二级告警"
        61->"单体校验异常";62->"总压与单体异常";63->"预充失败";64->"电池充满";65->"进入充电";66->"进入放电"
        in 67..69->"充电器连接";70->"充电 MOS 开启";71->"放电 MOS 开启";72->"均衡开启";73->"进入待机";74->"均衡极限";75->"均衡压差"
        76->"自动均衡";77->"均衡过温";78->"BMS 复位";79->"APP 升级";80->"BOOT 升级";81->"电源关闭";82->"BMS 启动";83->"充电结束"
        84->"模组失联";85->"权限验证";86->"可用时间验证";87->"恢复参数";88->"恢复厂家参数";89->"保存参数"
        91->"均衡故障";92->"预放电 MOS 异常";93->"预充电 MOS 异常";94->"加热保护";else->"未知事件"
    }
    val runtime get()="${runtimeSeconds/86400}天 ${runtimeSeconds/3600%24}时 ${runtimeSeconds/60%60}分 ${runtimeSeconds%60}秒"
    fun report()="#$index $title (事件 $event) · 运行时间 $runtime\n"+values.joinToString(" · "){"${it.label} ${it.display()}"}
}
object AntLogProtocol{
    fun request(index:Int):ByteArray{
        require(index in 1..65535)
        val a=byteArrayOf(0x7e,0xa1.toByte(),0x03,index.toByte(),(index shr 8).toByte(),0,0,0,0xaa.toByte(),0x55)
        val crc=AntProtocol.crc(a,1,6);a[6]=crc.toByte();a[7]=(crc shr 8).toByte()
        return a
    }
    fun decode(a:ByteArray):AntLog?=runCatching{
        fun u(i:Int)=AntProtocol.u(a,i)
        fun w(i:Int)=u(i) or (u(i+1) shl 8)
        require(a.size>=18 && u(0)==0x7e && u(1)==0xa1 && u(2)==0x13)
        val end=6+u(5)
        require(a.size==end+4 && u(end+2)==0xaa && u(end+3)==0x55 && AntProtocol.validCrc(a,1,end))
        val index=w(3);require(index>0 && u(6)==0xdc && u(7)==0xfe)
        val count=u(8);require(u(5)==8+4*count)
        val seconds=w(10).toLong() or (w(12).toLong() shl 16)
        val values=List(count){i->val p=14+4*i;val raw=w(p+2);AntLogValue(u(p),if(u(p+1)==0x80)raw.toShort().toInt() else raw)}
        AntLog(index,u(9),seconds,values)
    }.getOrNull()
}

/** A bounded user-initiated page. Missing reply never proves the device is empty. */
data class AntLogPage(val start:Int=1,val rows:List<AntLog> = emptyList(),val running:Boolean=false,val status:String="连接后手动读取",val batchSize:Int=20){
    val next get()=start+rows.size
    val limit get()=minOf(65535,start+batchSize-1)
    fun begin(index:Int,count:Int=20)=AntLogPage(index.coerceIn(1,65535),running=true,status="读取中",batchSize=count.coerceIn(1,100))
    fun accept(log:AntLog):AntLogPage{
        if(!running||log.index!=next)return this
        val done=log.index>=limit
        return copy(rows=rows+log,running=!done,status=if(done)"本页读取完成（不代表全部日志）" else "读取中")
    }
    fun stop(message:String)=if(running)copy(running=false,status=message) else this
}
