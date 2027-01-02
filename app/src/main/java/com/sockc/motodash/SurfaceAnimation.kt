package com.sockc.motodash

import android.content.Context
import android.graphics.Bitmap
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

enum class StandbyAnimationTheme(val label:String){ HALO("幻彩光环"), MECHANICAL("机械仪表"), PULSE("能量脉冲"), DIGITAL("极简数字"), FX("FX 待出发") }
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
enum class SurfaceAnimationScene { BOOT, STANDBY, CHARGING, PAUSED, AWAITING, COMPLETE }
data class SurfaceAnimationFrame(val scene:SurfaceAnimationScene,val options:SurfaceAnimationOptions,
    val phaseMs:Long=0,val startWall:Long?=null,val elapsedSeconds:Long?=null,val etaMinutes:Int?=null,
    val finishWall:Long?=null,val etaSource:String?=null,val chargeAh:Double?=null,val chargeWh:Double?=null,
    val full:Boolean=false,val liveData:Boolean=true,val effectiveSeconds:Long?=null,val observedWall:Long?=null,
    val ringVehicle:Bitmap?=null){
    val isCharge get()=scene in setOf(SurfaceAnimationScene.CHARGING,SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.AWAITING,SurfaceAnimationScene.COMPLETE)
    val fxArt get()=if(isCharge)options.chargeTheme==ChargeAnimationTheme.RING else options.standbyTheme==StandbyAnimationTheme.FX
    val movingArt get()=options.rate!=SurfaceAnimationRate.STATIC&&scene in setOf(SurfaceAnimationScene.BOOT,SurfaceAnimationScene.STANDBY,SurfaceAnimationScene.CHARGING)
    companion object{
        fun timestamp(at:Long?):String=at?.takeIf{it>0}?.let{DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it))}?:"—"
        fun duration(minutes:Int?):String=minutes?.takeIf{it>=0}?.let{"${it/60}h ${it%60}m"}?:"—"
    }
}
internal object SurfaceAnimationPolicy{
    /** Common evidence predicates for all three renderers; no new observations. */
    fun motionConflicts(motion:SmartHomeMotion)=motion==SmartHomeMotion.MOVING||motion==SmartHomeMotion.POSSIBLE_MOVING
    fun chargeFlow(current:Double?,power:Double?)=current!=null&&power!=null&&current.isFinite()&&power.isFinite()&&current<-.1&&power< -10
    fun chargeScene(phase:ChargePhase?,live:Boolean,flow:Boolean,motion:SmartHomeMotion,ride:Boolean,enabled:Boolean):SurfaceAnimationScene?{
        if(!enabled||ride||motionConflicts(motion))return null
        return when(phase){
            ChargePhase.CHARGING->if(live&&flow)SurfaceAnimationScene.CHARGING else SurfaceAnimationScene.AWAITING
            ChargePhase.PAUSED->if(live&&!flow)SurfaceAnimationScene.PAUSED else SurfaceAnimationScene.AWAITING
            ChargePhase.COMPLETE->if(live&&!flow)SurfaceAnimationScene.COMPLETE else null
            else->null
        }
    }
    fun estimateFinish(wall:Long,minutes:Int?):Long?=minutes?.takeIf{it in 1..1440&&wall>0&&wall<=Long.MAX_VALUE-it*60_000L}?.let{wall+it*60_000L}
}
/** Presentation only. Never starts a monitor, changes the session or infers a charge from current. */
internal class SurfaceAnimationController {
    private var scope:String?=null
    private var scopeSeen=false
    private var bootAt:Long?=null
    private var consumed=false
    private var rideSeen=false
    @Volatile private var rideVeto=false
    // Signal from the display worker only; no lock or projection work on riding frames.
    fun noteRide(){rideVeto=true}
    private val random=Random.Default
    private val randomStandby=StandbyAnimationTheme.entries.random(random)
    private val randomCharge=ChargeAnimationTheme.entries.random(random)
    fun resetScope(key:String?){
        if(key==null)return
        if(!scopeSeen){scope=key;scopeSeen=true;return}
        if(scope!=key){scope=key;bootAt=null;consumed=true;rideSeen=false;rideVeto=false}
    }
    @Synchronized fun project(d:Dashboard,pack:String?,raw:Battery?,selected:BatteryDisplay?,latest:SessionRecord?,
        historyLoaded:Boolean,billed:Set<String>,motion:SmartHomeMotion,now:Long,wall:Long,options:SurfaceAnimationOptions,allowBoot:Boolean=true):SurfaceAnimationFrame?{
        resetScope(pack)
        if(rideVeto){rideSeen=true;consumed=true;bootAt=null}
        val o=if(options.random)options.copy(standbyTheme=randomStandby,chargeTheme=randomCharge)else options
        if(!options.boot||!allowBoot){consumed=true;bootAt=null}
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
        val phase=r?.evidence?.chargeProof?.phase
        val flow=live&&SurfaceAnimationPolicy.chargeFlow(raw?.current,raw?.power?.toDouble())
        val charge=SurfaceAnimationPolicy.chargeScene(phase,live,flow,motion,ride,o.charge)
        if(r!=null){
            consumed=true;bootAt=null
            if(charge==null)return null
            // Shared scoped raw-BMS ETA; the selected Dash estimate is display-only.
            val eta=if(charge==SurfaceAnimationScene.CHARGING)ChargeEtaProjection.project(d,pack,motion,now,wall)else null
            val totalEnd=if(charge==SurfaceAnimationScene.COMPLETE)r.end else wall
            return SurfaceAnimationFrame(charge,o,now,r.start,((totalEnd-r.start)/1000).takeIf{totalEnd>=r.start},
                eta?.minutes,eta?.finishWall,eta?.source,r.chargeAh,r.chargeWh,
                charge==SurfaceAnimationScene.COMPLETE&&r.endSoc>=100&&raw?.soc==100,
                liveData=live,effectiveSeconds=r.seconds.takeIf{it.isFinite()&&it>=0}?.toLong(),observedWall=wall)
        }
        // Never use an absent/estimated speed as stationary, and never re-play at a traffic light.
        if(rideSeen||motion!=SmartHomeMotion.STATIONARY||!live){bootAt=null;return null}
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

// Per physical Surface: successful posting of a plain dashboard grants optional
// animation. A failed enhancement is quarantined until a new Surface generation.
internal class SurfaceAnimationRenderGate {
    var normalPosted=false
        private set
    var failure:String?=null
        private set
    val mayAnimate get()=normalPosted&&failure==null
    private var normalAt:Long?=null
    private var lastNormalAt:Long?=null
    fun normalPostSucceeded(now:Long=0L){normalPosted=true;if(normalAt==null)normalAt=now;lastNormalAt=now}
    fun readyAt(now:Long)=mayAnimate&&normalAt?.let{first->now-first>=2500L&&(lastNormalAt?:first)-first>=2000L}==true
    fun fail(reason:String){failure=reason}
    fun reset(){normalPosted=false;failure=null;normalAt=null;lastNormalAt=null}
    /** Shared surface entry point; the caller reclaims partial canvas state in onFailure. */
    fun render(enhanced:(()->Unit)?,plain:()->Unit,onFailure:(Throwable)->Unit):Boolean{
        if(!mayAnimate||enhanced==null){plain();return false}
        return try{enhanced();true}catch(t:Throwable){onFailure(t);plain();false}
    }
}


/** Main-thread registration generation; worker callbacks are accepted only while
 * their exact registration is the active one. Stop invalidates synchronously. */
internal class SurfaceCallbackEpoch {
    @Volatile private var generation=0L
    @Synchronized fun next():Long=++generation
    fun accepts(callback:Long,worker:Long,running:Boolean)=running&&callback==generation&&callback==worker
}

/** Surface-worker confined single-flight gate. Invalidation never permits another
 * queued job while the old generation is still running; the dash never waits. */
internal class SurfaceAnimationWorkGate {
    companion object { const val DEADLINE_MS=1500L }
    data class Ticket(val generation:Long,val started:Long)
    private var generation=0L
    private var active:Ticket?=null
    fun invalidate(){generation++}
    fun begin(now:Long):Ticket? {
        if(active!=null)return null
        return Ticket(generation,now).also{active=it}
    }
    fun overdue(now:Long)=active?.let{it.generation==generation&&now-it.started>DEADLINE_MS}==true
    fun complete(ticket:Ticket):Boolean {
        if(active!==ticket)return false
        active=null
        return ticket.generation==generation
    }
}
