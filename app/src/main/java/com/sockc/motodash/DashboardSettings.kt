package com.sockc.motodash

enum class DashMetric(val title:String) {
    RANGE("预计续航"), DELTA("电芯压差"), MOS("MOS 温度"),
    VOLTAGE("总电压"), CURRENT("电流"), CONSUMPTION("平均电耗"),
    DISTANCE("监控累计里程"), ENERGY("采集放电量")
}
data class DashboardSettings(
    val order:List<DashMetric> = DashMetric.entries.toList(),
    val hidden:Set<DashMetric> = emptySet(),
    val autoConnect:Boolean = true,
    val keepAwake:Boolean = true
) {
    val visible get() = order.filterNot { it in hidden }
    fun move(metric:DashMetric, direction:Int):DashboardSettings {
        val from=order.indexOf(metric)
        val to=from+direction
        if(from<0 || to !in order.indices)return this
        return copy(order=order.toMutableList().apply { add(to,removeAt(from)) })
    }
    fun toggle(metric:DashMetric):DashboardSettings =
        copy(hidden=if(metric in hidden) hidden-metric else hidden+metric)
    companion object {
        fun restore(order:String?,hidden:String?,autoConnect:Boolean,keepAwake:Boolean):DashboardSettings {
            fun parse(value:String?)=value.orEmpty().split(',').mapNotNull { name->DashMetric.entries.firstOrNull{it.name==name} }.distinct()
            val known=parse(order)
            return DashboardSettings(known+DashMetric.entries.filterNot{it in known},parse(hidden).toSet(),autoConnect,keepAwake)
        }
    }
}
data class LivePoint(val at:Long,val speed:Double?,val power:Double?,val voltage:Double?)
object LiveHistory {
    const val WINDOW_MS=120000L
    const val MAX_POINTS=121
    fun append(history:List<LivePoint>,point:LivePoint):List<LivePoint> {
        if(history.lastOrNull()?.at?.let{point.at<=it}==true)return history
        return (history.filter { it.at>=point.at-WINDOW_MS }+point).takeLast(MAX_POINTS)
    }
    fun fresh(t:Long,at:Long):Boolean = at>0 && t-at in 0..3000
    fun sample(d:Dashboard,t:Long):LivePoint {
        val battery=d.battery?.takeIf { fresh(t,d.batteryAt) }
        return LivePoint(t,d.speed?.takeIf{fresh(t,d.gpsAt)},battery?.power?.div(1000.0),battery?.voltage)
    }
}
