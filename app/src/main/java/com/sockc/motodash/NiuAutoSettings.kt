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
    private const val SCOPE="authorized_binding"
    private const val LAUNCHES="launch_window"
    private const val WAKES="wake_window"
    private const val TIMED_LAUNCHES="timed_launch_window"
    private const val STOP_SECONDS="timed_stop_seconds"
    private const val AA_LINK="timed_aa_link"
    private fun key(scope:NiuVehicleScope.Scope,k:String)=if(scope.profile==NiuVehicleScope.LEGACY)k else "vehicle_"+scope.profile+"_"+k
    fun stopSeconds(c:Context):Int{
        val scope=NiuVehicleScope.selected(c)?:return 2
        return TimedInitPolicy.seconds(prefs(c).getInt(key(scope,STOP_SECONDS),2))
    }
    fun setStopSeconds(c:Context,value:Int):Boolean{
        val scope=NiuVehicleScope.selected(c)?:return false
        return prefs(c).edit().putInt(key(scope,STOP_SECONDS),TimedInitPolicy.seconds(value)).commit()
    }
    fun aaLinked(c:Context):Boolean{
        val scope=NiuVehicleScope.selected(c)?:return true
        return prefs(c).getBoolean(key(scope,AA_LINK),true)
    }
    fun setAaLinked(c:Context,value:Boolean):Boolean{
        val scope=NiuVehicleScope.selected(c)?:return false
        return prefs(c).edit().putBoolean(key(scope,AA_LINK),value).commit()
    }
    /** A preflight check never spends launch quota. Only the command boundary
     * records a durable reservation; only an explicit guarded-no-launch result
     * can remove that exact reservation. Ambiguous failures remain counted. */
    @Synchronized fun timedRemaining(c:Context,now:Long=System.currentTimeMillis()):Long{
        val times=NiuInitBudget.parse(prefs(c).getString(TIMED_LAUNCHES,null))?:return TimedInitPolicy.WINDOW_MS
        val legacy=attempts(c,LAUNCHES)?:return TimedInitPolicy.WINDOW_MS
        if(now<=0||times.any{it>now}||legacy.any{it>now})return TimedInitPolicy.WINDOW_MS
        val combined=(times+legacy).filter{now-it<TimedInitPolicy.WINDOW_MS}.sorted()
        val waitLast=combined.lastOrNull()?.let{(TimedInitPolicy.COOLDOWN_MS-(now-it)).coerceAtLeast(0L)}?:0L
        val waitCount=if(combined.size>=TimedInitPolicy.MAX_ATTEMPTS)
            (TimedInitPolicy.WINDOW_MS-(now-combined[combined.size-TimedInitPolicy.MAX_ATTEMPTS])).coerceAtLeast(0L) else 0L
        return maxOf(waitLast,waitCount)
    }
    @Synchronized fun reserveTimedToken(c:Context,now:Long=System.currentTimeMillis()):Long?{
        if(timedRemaining(c,now)>0)return null
        val times=attempts(c,TIMED_LAUNCHES)?:return null
        val recent=times.filter{now-it<TimedInitPolicy.WINDOW_MS}
        return now.takeIf{prefs(c).edit().putString(TIMED_LAUNCHES,(recent+now).joinToString(",")).commit()}
    }
    @Synchronized fun refundRejectedTimed(c:Context,token:Long):Boolean{
        val times=attempts(c,TIMED_LAUNCHES)?:return false
        if(times.lastOrNull()!=token)return false
        return prefs(c).edit().putString(TIMED_LAUNCHES,times.dropLast(1).joinToString(",")).commit()
    }
    fun reserveTimed(c:Context,now:Long=System.currentTimeMillis())=reserveTimedToken(c,now)!=null


    @Volatile private var suspendedForProcess=false
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    fun address(c:Context):String?{
        if(suspendedForProcess)return null
        val scope=NiuVehicleScope.selected(c)?:return null
        val saved=prefs(c).getString(key(scope,KEY),null)
        return saved.takeIf{bindingMatches(c,scope)}
    }
    private fun bindingMatches(c:Context,s:NiuVehicleScope.Scope)=
        prefs(c).getString(key(s,SCOPE),if(s.profile==NiuVehicleScope.LEGACY)NiuVehicleScope.LEGACY else null)==s.binding
    fun paused(c:Context):Boolean{
        val scope=NiuVehicleScope.selected(c)?:return false
        return prefs(c).getBoolean(key(scope,PAUSED),false)
    }
    fun authorizedSelection(c:Context)=matches(c,c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null),true)
    fun matches(c:Context,addr:String?,paired:Boolean):Boolean{
        if(suspendedForProcess||!paired||addr==null)return false
        val scope=NiuVehicleScope.resolve(c,addr)?:return false
        return scope==NiuVehicleScope.selected(c)&&prefs(c).getString(key(scope,KEY),null)==addr&&bindingMatches(c,scope)&&!prefs(c).getBoolean(key(scope,PAUSED),false)
    }
    fun pause(c:Context){
        val scope=NiuVehicleScope.selected(c)?:return
        if(address(c)!=null&&!prefs(c).edit().putBoolean(key(scope,PAUSED),true).commit())suspendedForProcess=true
    }
    fun resume(c:Context,addr:String,paired:Boolean){
        val scope=NiuVehicleScope.resolve(c,addr)?:return
        if(paired&&scope==NiuVehicleScope.selected(c)&&address(c)==addr) prefs(c).edit().remove(key(scope,PAUSED)).commit()
    }
    fun enable(c:Context,addr:String):Boolean{
        val scope=NiuVehicleScope.resolve(c,addr)?:return false
        if(scope!=NiuVehicleScope.selected(c))return false
        val ok=prefs(c).edit().putString(key(scope,KEY),addr).putString(key(scope,SCOPE),scope.binding).remove(key(scope,PAUSED)).commit()
        suspendedForProcess=!ok
        return ok
    }
    fun disable(c:Context):Boolean{
        suspendedForProcess=true // invalidate in-process even if storage is unavailable
        val scope=NiuVehicleScope.selected(c)?:return false
        val ok=prefs(c).edit().remove(key(scope,KEY)).remove(key(scope,SCOPE)).remove(key(scope,PAUSED)).commit()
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
    /** Explicit cutover-only promotion; never called by legacy connection or
     * backup restore. Preserve the global rolling budgets verbatim. */
    @android.annotation.SuppressLint("MissingPermission")
    internal fun promoteVerifiedLegacy(c:Context,receipt:AssetMigrationReceipt,address:String,paired:Boolean):Boolean{
        if(!AssetActivationPolicy.READY||!AssetCaptureRuntime.ENABLED||!AssetMigration.RUNTIME_ENABLED)return false
        val scope=NiuVehicleScope.resolve(c,address)?:return false
        val actualBond=runCatching{c.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter.getRemoteDevice(address).bondState==android.bluetooth.BluetoothDevice.BOND_BONDED}.getOrDefault(false)
        val verifiedBinding=SessionStore.backupAccess(c){db->
            db.rawQuery("""SELECT b.id FROM asset_migration_run r JOIN asset_bindings b
                ON b.device_id=r.vehicle_device_id AND b.vehicle_id=r.vehicle_id AND b.from_ms=r.created_ms AND b.until_ms IS NULL AND b.slot='main'
                WHERE r.id=1 AND r.run_id=? AND r.state='VERIFIED' AND r.vehicle_id=? AND r.vehicle_device_id=? AND r.local_grant_ref=1""",
                arrayOf(receipt.run.value,receipt.vehicle?.value?:"",receipt.vehicleDevice?.value?:"")).use{q->
                    if(q.moveToFirst())AssetId.parse(q.getString(0))else null
                }
        }
        val device=SessionStore.backupAccess(c){db->CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis()).vehicle?.scope?.device}
        val p=prefs(c)
        if(!NiuGrantMigration.eligible(receipt,scope,device,verifiedBinding,p.getString(KEY,null),address,paired&&actualBond,p.getBoolean(PAUSED,false)))return false
        if(scope!=NiuVehicleScope.selected(c)||p.getString(key(scope,KEY),null)?.let{it!=address}==true)return false
        if(p.getString(key(scope,SCOPE),null)?.let{it!=scope.binding}==true)return false
        if(p.getString(key(scope,KEY),null)==address&&bindingMatches(c,scope))return true
        val edit=p.edit().putString(key(scope,KEY),address).putString(key(scope,SCOPE),scope.binding)
        if(!p.contains(key(scope,STOP_SECONDS)))edit.putInt(key(scope,STOP_SECONDS),TimedInitPolicy.seconds(p.getInt(STOP_SECONDS,2)))
        if(!p.contains(key(scope,AA_LINK)))edit.putBoolean(key(scope,AA_LINK),p.getBoolean(AA_LINK,true))
        return edit.commit()
    }
    fun reserveWake(c:Context)=reserve(c,WAKES,System.currentTimeMillis(),0L)
}


