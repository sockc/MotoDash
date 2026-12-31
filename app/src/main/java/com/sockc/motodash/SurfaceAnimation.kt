package com.sockc.motodash

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

enum class StandbyAnimationTheme(val label:String){ HALO("幻彩光环"), MECHANICAL("机械仪表"), PULSE("能量脉冲"), DIGITAL("极简数字") }
enum class ChargeAnimationTheme(val label:String){ LIQUID("能量液面"), RING("环形充能"), MATRIX("矩阵电芯"), BAR("极简进度") }
enum class SurfaceAnimationRate(val label:String,val interval:Long){ STANDARD("标准",100), LOW("低功耗",250), STATIC("静态",400) }
data class SurfaceAnimationOptions(val boot:Boolean=true,val standby:Boolean=true,val charge:Boolean=true,
    val standbyTheme:StandbyAnimationTheme=StandbyAnimationTheme.HALO,val chargeTheme:ChargeAnimationTheme=ChargeAnimationTheme.LIQUID,
    val rate:SurfaceAnimationRate=SurfaceAnimationRate.STANDARD,val wallpaper:Boolean=true,val random:Boolean=false){
    companion object{
        fun read(c:Context):SurfaceAnimationOptions{
            val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
            return SurfaceAnimationOptions(p.getBoolean("aa_anim_boot",true),p.getBoolean("aa_anim_standby",true),p.getBoolean("aa_anim_charge",true),
                StandbyAnimationTheme.entries.firstOrNull{it.name==p.getString("aa_anim_standby_theme",null)}?:StandbyAnimationTheme.HALO,
                ChargeAnimationTheme.entries.firstOrNull{it.name==p.getString("aa_anim_charge_theme",null)}?:ChargeAnimationTheme.LIQUID,
                SurfaceAnimationRate.entries.firstOrNull{it.name==p.getString("aa_anim_rate",null)}?:SurfaceAnimationRate.STANDARD,
                p.getBoolean("aa_anim_wallpaper",true),p.getBoolean("aa_anim_random",false))
        }
    }
    fun save(c:Context){c.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit()
        .putBoolean("aa_anim_boot",boot).putBoolean("aa_anim_standby",standby).putBoolean("aa_anim_charge",charge)
        .putString("aa_anim_standby_theme",standbyTheme.name).putString("aa_anim_charge_theme",chargeTheme.name)
        .putString("aa_anim_rate",rate.name).putBoolean("aa_anim_wallpaper",wallpaper).putBoolean("aa_anim_random",random).apply()}
}
enum class SurfaceAnimationScene { BOOT, STANDBY, CHARGING, PAUSED, COMPLETE }
data class SurfaceAnimationFrame(val scene:SurfaceAnimationScene,val options:SurfaceAnimationOptions,
    val phaseMs:Long=0,val startWall:Long?=null,val elapsedSeconds:Long?=null,val etaMinutes:Int?=null,
    val finishWall:Long?=null,val etaSource:String?=null,val chargeAh:Double?=null,val chargeWh:Double?=null,
    val full:Boolean=false){
    val isCharge get()=scene in setOf(SurfaceAnimationScene.CHARGING,SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.COMPLETE)
    val movingArt get()=options.rate!=SurfaceAnimationRate.STATIC&&scene in setOf(SurfaceAnimationScene.BOOT,SurfaceAnimationScene.STANDBY,SurfaceAnimationScene.CHARGING)
    companion object{
        fun timestamp(at:Long?):String=at?.takeIf{it>0}?.let{DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it))}?:"—"
        fun duration(minutes:Int?):String=minutes?.takeIf{it>=0}?.let{"${it/60}h ${it%60}m"}?:"—"
    }
}
internal object SurfaceAnimationPolicy{
    fun chargeScene(phase:ChargePhase?,live:Boolean,flow:Boolean,motion:SmartHomeMotion,ride:Boolean,enabled:Boolean):SurfaceAnimationScene?{
        if(!enabled||ride||motion==SmartHomeMotion.MOVING||motion==SmartHomeMotion.POSSIBLE_MOVING)return null
        return when(phase){
            ChargePhase.CHARGING->if(live&&flow)SurfaceAnimationScene.CHARGING else SurfaceAnimationScene.PAUSED
            ChargePhase.PAUSED->SurfaceAnimationScene.PAUSED
            ChargePhase.COMPLETE->if(live)SurfaceAnimationScene.COMPLETE else null
            else->null
        }
    }
    fun estimateFinish(wall:Long,minutes:Int?):Long?=minutes?.takeIf{it in 1..1440&&wall>0&&wall<=Long.MAX_VALUE-it*60_000L}?.let{wall+it*60_000L}
}
/** Presentation only. Never starts a monitor, changes the session or infers a charge from current. */
internal class SurfaceAnimationController {
    private var scope:String?=null
    private var bootAt:Long?=null
    private var consumed=false
    private var rideSeen=false
    private val random=Random.Default
    private val randomStandby=StandbyAnimationTheme.entries.random(random)
    private val randomCharge=ChargeAnimationTheme.entries.random(random)
    fun resetScope(key:String?){if(scope!=key){scope=key;bootAt=null;consumed=false;rideSeen=false}}
    fun project(d:Dashboard,pack:String?,raw:Battery?,selected:BatteryDisplay?,latest:SessionRecord?,
        historyLoaded:Boolean,billed:Set<String>,motion:SmartHomeMotion,now:Long,wall:Long,options:SurfaceAnimationOptions):SurfaceAnimationFrame?{
        resetScope(pack)
        val o=if(options.random)options.copy(standbyTheme=randomStandby,chargeTheme=randomCharge)else options
        if(pack==null||!d.active){return null}
        val ride=(d.recording&&d.pack==pack)||d.tripLive?.let{it.kind==SessionKind.RIDE&&it.pack==pack}==true||
            d.session?.let{it.kind==SessionKind.RIDE&&it.pack==pack}==true
        if(ride||motion==SmartHomeMotion.MOVING||motion==SmartHomeMotion.POSSIBLE_MOVING){rideSeen=true;consumed=true;bootAt=null;return null}
        val live=raw!=null&&d.pack==pack&&LiveHistory.fresh(now,d.batteryAt)
        val active=d.session?.takeIf{it.pack==pack&&it.kind==SessionKind.CHARGE&&it.qualified&&it.evidence?.chargeProof?.open==true}
        val last=latest?.takeIf{active==null&&historyLoaded&&it.pack==pack&&it.qualified}
        val awaiting=last?.takeIf{!live&&it.kind==SessionKind.CHARGE&&it.id !in billed&&it.evidence?.chargeProof?.open==true}
        val completed=last?.takeIf{live&&it.kind==SessionKind.CHARGE&&it.evidence?.chargeProof?.phase==ChargePhase.COMPLETE&&wall-it.end in 0..60_000L}
        val r=active?:awaiting?:completed
        val phase=if(awaiting!=null)ChargePhase.PAUSED else r?.evidence?.chargeProof?.phase
        val flow=live&&raw!=null&&raw.current< -.1&&raw.power< -10
        val charge=SurfaceAnimationPolicy.chargeScene(phase,live,flow,motion,ride,o.charge)
        if(r!=null){
            consumed=true;bootAt=null
            if(charge==null)return null
            val est=if(charge==SurfaceAnimationScene.CHARGING)ChargingEstimate.compute(raw,d.speed,selected)else null
            val bms=est?.bmsMinutes
            val eta=(bms?:est?.constantCurrentMinutes)?.takeIf{it in 1..1440}
            val source=if(eta==null)null else if(bms!=null)"BMS 估算" else "恒流参考"
            return SurfaceAnimationFrame(charge,o,now,r.start,((wall-r.start)/1000).takeIf{wall>=r.start},
                eta,SurfaceAnimationPolicy.estimateFinish(wall,eta),source,r.chargeAh,r.chargeWh,
                charge==SurfaceAnimationScene.COMPLETE&&r.endSoc>=100&&raw?.soc==100)
        }
        // Never use an absent/estimated speed as stationary, and never re-play at a traffic light.
        if(rideSeen||motion!=SmartHomeMotion.STATIONARY||!live)return null
        if(!consumed){
            consumed=true
            if(o.boot)bootAt=now
        }
        val since=bootAt
        if(o.boot&&since!=null&&now-since in 0 until 1800)return SurfaceAnimationFrame(SurfaceAnimationScene.BOOT,o,now-since)
        bootAt=null
        return if(o.standby)SurfaceAnimationFrame(SurfaceAnimationScene.STANDBY,o,now)else null
    }
}
