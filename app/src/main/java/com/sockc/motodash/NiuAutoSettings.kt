package com.sockc.motodash

import android.content.Context

/** Rolling wall-clock attempt budget survives process death/reboot. Clock rollback fails closed.
 * The existing SmartPolicy also keeps the monotonic per-link/4h policy in memory. */
internal object NiuInitBudget {
    const val WINDOW_MS=4*60*60*1000L
    const val COOLDOWN_MS=150000L
    const val MAX=3
    fun parse(raw:String?):List<Long>?{
        if(raw.isNullOrEmpty())return emptyList()
        val values=raw.split(",").map{it.toLongOrNull()?:return null}
        return values.takeIf{it.size<=MAX&&it.all{v->v>0}&&it.zipWithNext().all{(a,b)->a<=b}}
    }
    fun recent(times:List<Long>,now:Long)=times.filter{it<=now&&now-it<WINDOW_MS}
    fun remaining(times:List<Long>?,now:Long,cooldown:Long=COOLDOWN_MS):Long{
        if(times==null||now<=0||times.any{it>now})return WINDOW_MS
        val active=recent(times,now)
        val waitLast=active.lastOrNull()?.let{(cooldown-(now-it)).coerceAtLeast(0L)}?:0L
        val waitCount=if(active.size>=MAX)WINDOW_MS-(now-active.first()) else 0L
        return maxOf(waitLast,waitCount)
    }
    fun reserve(times:List<Long>?,now:Long,cooldown:Long=COOLDOWN_MS):List<Long>?{
        if(remaining(times,now,cooldown)>0||times==null)return null
        return recent(times,now)+now
    }
}

/** Local-only authorization is deliberately excluded from config/history exports.
 * Never infer consent from existing vehicle, root permission, or V0.26 runtime state. */
internal object NiuAutoSettings {
    const val FILE="niu_auto_init_local_v1"
    private const val KEY="authorized_vehicle"
    private const val PAUSED="manual_pause"
    private const val LAUNCHES="launch_window"
    private const val WAKES="wake_window"
    private const val TIMED_LAUNCHES="timed_launch_window"
    private const val STOP_SECONDS="timed_stop_seconds"
    private const val AA_LINK="timed_aa_link"
    fun stopSeconds(c:Context)=TimedInitPolicy.seconds(prefs(c).getInt(STOP_SECONDS,2))
    fun setStopSeconds(c:Context,value:Int)=prefs(c).edit().putInt(STOP_SECONDS,TimedInitPolicy.seconds(value)).commit()
    fun aaLinked(c:Context)=prefs(c).getBoolean(AA_LINK,true)
    fun setAaLinked(c:Context,value:Boolean)=prefs(c).edit().putBoolean(AA_LINK,value).commit()
    @Synchronized fun reserveTimed(c:Context,now:Long=System.currentTimeMillis()):Boolean{
        val times=NiuInitBudget.parse(prefs(c).getString(TIMED_LAUNCHES,null))?:return false
        if(now<=0||times.any{it>now})return false
        val recent=times.filter{now-it<TimedInitPolicy.WINDOW_MS}
        val legacy=attempts(c,LAUNCHES)?:return false
        if(legacy.any{it>now})return false
        val combined=(recent+legacy.filter{now-it<TimedInitPolicy.WINDOW_MS}).sorted()
        if(combined.size>=TimedInitPolicy.MAX_ATTEMPTS||combined.lastOrNull()?.let{now-it<TimedInitPolicy.COOLDOWN_MS}==true)return false
        if(recent.size>=TimedInitPolicy.MAX_ATTEMPTS||recent.lastOrNull()?.let{now-it<TimedInitPolicy.COOLDOWN_MS}==true)return false
        return prefs(c).edit().putString(TIMED_LAUNCHES,(recent+now).joinToString(",")).commit()
    }

    @Volatile private var suspendedForProcess=false
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    fun address(c:Context):String?=if(suspendedForProcess)null else prefs(c).getString(KEY,null)
    fun paused(c:Context)=prefs(c).getBoolean(PAUSED,false)
    fun authorizedSelection(c:Context)=matches(c,c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null),true)
    fun matches(c:Context,addr:String?,paired:Boolean)=paired&&addr!=null&&address(c)==addr&&!paused(c)
    fun pause(c:Context){if(address(c)!=null&&!prefs(c).edit().putBoolean(PAUSED,true).commit())suspendedForProcess=true}
    fun resume(c:Context,addr:String,paired:Boolean){if(paired&&address(c)==addr) prefs(c).edit().remove(PAUSED).commit()}
    fun enable(c:Context,addr:String):Boolean{
        val ok=prefs(c).edit().putString(KEY,addr).remove(PAUSED).commit()
        suspendedForProcess=!ok
        return ok
    }
    fun disable(c:Context):Boolean{
        suspendedForProcess=true // invalidate in-process even if storage is unavailable
        val ok=prefs(c).edit().remove(KEY).remove(PAUSED).commit()
        if(ok)suspendedForProcess=false
        return ok
    }
    private fun attempts(c:Context,key:String)=NiuInitBudget.parse(prefs(c).getString(key,null))
    fun launchRemaining(c:Context,now:Long=System.currentTimeMillis())=NiuInitBudget.remaining(attempts(c,LAUNCHES),now)
    @Synchronized private fun reserve(c:Context,key:String,now:Long,cooldown:Long):Boolean{
        val next=NiuInitBudget.reserve(attempts(c,key),now,cooldown)?:return false
        return prefs(c).edit().putString(key,next.joinToString(",")).commit()
    }
    @Synchronized fun reserveLaunch(c:Context):Boolean{
        val now=System.currentTimeMillis()
        val timed=attempts(c,TIMED_LAUNCHES)?:return false
        val legacy=attempts(c,LAUNCHES)?:return false
        if(timed.any{it>now}||legacy.any{it>now})return false
        val recent=(timed+legacy).filter{now-it<TimedInitPolicy.WINDOW_MS}.sorted()
        if(recent.size>=TimedInitPolicy.MAX_ATTEMPTS||recent.lastOrNull()?.let{now-it<TimedInitPolicy.COOLDOWN_MS}==true)return false
        return reserve(c,LAUNCHES,now,NiuInitBudget.COOLDOWN_MS)
    }
    fun reserveWake(c:Context)=reserve(c,WAKES,System.currentTimeMillis(),0L)
}

