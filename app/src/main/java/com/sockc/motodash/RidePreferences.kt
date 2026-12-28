package com.sockc.motodash

import android.content.Context
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.roundToInt

data class RidePreferences(
    val nominalV:Double=72.0,val ratedAh:Double=135.0,val reserve:Int=10,val day:Boolean=false,
    val alerts:Boolean=false,val deltaMv:Int=100,val temperatureC:Int=60,val lowSoc:Int=20
){
    fun normalized()=copy(nominalV=nominalV.takeIf{it.isFinite()&&it in 12.0..150.0}?:72.0,ratedAh=ratedAh.takeIf{it.isFinite()&&it in 1.0..1000.0}?:135.0,reserve=reserve.coerceIn(0,40),deltaMv=deltaMv.coerceIn(5,1000),temperatureC=temperatureC.coerceIn(20,100),lowSoc=lowSoc.coerceIn(1,50))
    companion object{
        fun profileKey(pack:String?,name:String)=if(pack!=null&&pack.matches(Regex("[0-9a-f]{64}")))"pack_"+pack+"_"+name else name
        fun read(context:Context,pack:String?=null):RidePreferences{
            val p=context.getSharedPreferences("motodash",Context.MODE_PRIVATE)
            fun fl(k:String,d:Float)=p.getFloat(profileKey(pack,k),p.getFloat(k,d))
            fun i(k:String,d:Int)=p.getInt(profileKey(pack,k),p.getInt(k,d))
            fun flag(k:String,d:Boolean)=p.getBoolean(profileKey(pack,k),p.getBoolean(k,d))
            return RidePreferences(fl("nominal_v",72f).toDouble(),fl("rated_ah",135f).toDouble(),i("reserve",10),p.getBoolean("day_theme",false),flag("alerts",false),i("alert_delta",100),i("alert_temp",60),i("alert_soc",20)).normalized()
        }
    }
    fun save(context:Context,pack:String?=null){
        val v=normalized()
        fun k(name:String)=profileKey(pack,name)
        context.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit().putFloat(k("nominal_v"),v.nominalV.toFloat()).putFloat(k("rated_ah"),v.ratedAh.toFloat()).putInt(k("reserve"),v.reserve).putBoolean("day_theme",v.day).putBoolean(k("alerts"),v.alerts).putInt(k("alert_delta"),v.deltaMv).putInt(k("alert_temp"),v.temperatureC).putInt(k("alert_soc"),v.lowSoc).apply()
    }
}
enum class Reminder(val label:String){DELTA("电芯压差提醒"),TEMP("温度提醒"),SOC("低电量提醒")}
data class ReminderResult(val active:Set<Reminder>,val raised:Set<Reminder>)
/** Advisory notifications only. No BMS write, charge/discharge action, or safety guarantees. */
class ReminderEngine{
    private val since=mutableMapOf<Reminder,Long>()
    private val lastRaised=mutableMapOf<Reminder,Long>()
    private var active=emptySet<Reminder>()
    private var lastAt:Long?=null
    private var previousPreferences:RidePreferences?=null
    private var previousDurations:Map<Reminder,Long> = emptyMap()
    companion object{
        fun conditions(b:Battery,p:RidePreferences):Set<Reminder>{
            val temp=(b.temperatures+listOf(b.mos,b.balanceTemp)).maxOrNull()
            return buildSet{
                if(b.delta>=p.deltaMv)add(Reminder.DELTA)
                if(temp!=null&&temp>=p.temperatureC)add(Reminder.TEMP)
                if(b.soc<=p.lowSoc)add(Reminder.SOC)
            }
        }
    }
    fun step(at:Long,b:Battery?,prefs:RidePreferences,durations:Map<Reminder,Long> = emptyMap()):ReminderResult{
        val p=prefs.normalized()
        if(previousPreferences!=p||previousDurations!=durations||lastAt?.let{at-it !in 0..2500}==true){since.clear();active=emptySet()}
        previousPreferences=p;previousDurations=durations;lastAt=at
        if(b==null||!p.alerts){since.clear();active=emptySet();return ReminderResult(emptySet(),emptySet())}
        val conditions=conditions(b,p)
        since.keys.retainAll(conditions)
        conditions.forEach{since.putIfAbsent(it,at)}
        val ready=conditions.filter{at-(since[it]?:at)>=(durations[it]?:5000L).coerceIn(1000L,120000L)}.toSet()
        val raised=(ready-active).filter{lastRaised[it]?.let{last->at-last>=60000}!=false}.toSet()
        raised.forEach{lastRaised[it]=at}
        active=ready
        return ReminderResult(active,raised)
    }
    fun reset(){since.clear();active=emptySet();lastAt=null}
}
enum class DemoScene(val label:String){CRUISE("巡航"),CHARGE("充电"),LOW("低电量"),IMBALANCE("压差／温度")}
data class DemoSample(val battery:Battery,val speed:Double,val consumption:Double)
object DemoEngine{
    /** Pure synthetic data. Never fed to the BLE service, GPS or persistence layer. */
    fun sample(scene:DemoScene,seconds:Int,settings:RidePreferences):DemoSample{
        val p=settings.normalized();val wave=sin(seconds/4.0)
        val soc=when(scene){DemoScene.CRUISE->76;DemoScene.CHARGE->65;DemoScene.LOW->12;DemoScene.IMBALANCE->55}
        val speed=when(scene){DemoScene.CRUISE->(48+wave*12);DemoScene.CHARGE->0.0;DemoScene.LOW->25.0;DemoScene.IMBALANCE->35.0}
        val voltage=p.nominalV+when(scene){DemoScene.CRUISE->5.0;DemoScene.CHARGE->8.0;DemoScene.LOW-> -5.0;DemoScene.IMBALANCE->0.0}
        val current=when(scene){DemoScene.CRUISE->36.0+10*wave;DemoScene.CHARGE-> -20.0;DemoScene.LOW->13.0;DemoScene.IMBALANCE->40.0}
        val n=(p.nominalV/3.6).roundToInt().coerceIn(4,32)
        val base=(voltage/n*1000).roundToInt().coerceIn(600,4900)
        val cells=List(n){i->(base+(i%5)-2-if(scene==DemoScene.IMBALANCE&&i==12.coerceAtMost(n-1))p.deltaMv+10 else 0).coerceIn(500,5000)}
        val temp=if(scene==DemoScene.IMBALANCE)p.temperatureC+5 else 28
        val b=Battery(voltage,current,soc,p.ratedAh,p.ratedAh*soc/100,(voltage*current).roundToInt(),cells,listOf(temp-2,temp-1,temp,temp),temp,temp-1,0,0,4,1,1,BmsCounters(98,253.5,320.0,345.0,36000,42000,1200))
        return DemoSample(b,speed,42.0)
    }
}
