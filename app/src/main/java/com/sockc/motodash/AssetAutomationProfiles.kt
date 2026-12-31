package com.sockc.motodash

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** Display-independent, portable choices only. No association address, scope,
 * Android registration/generation, armed consent or Root grant may enter a
 * vehicle profile. An actual switch requires the existing closed cutover gates
 * and a maintenance fence; the old application's preferences are untouched. */
internal data class AssetAutomationSettings(
    val phoneAuto:Boolean=true,val carAuto:Boolean=true,
    val phoneMode:BmsPhoneMode=BmsPhoneMode.SMART,
    val presenceThreshold:Int=-70,val presenceConfirm:Int=3,
    val presenceReboot:Boolean=true,val presenceAa:Boolean=true
){
    init{require(presenceThreshold in -90..-45&&presenceConfirm in 1..15)}
    fun encode()=JSONObject().put("phone_auto",phoneAuto).put("car_auto",carAuto)
        .put("phone_mode",phoneMode.name).put("presence_threshold",presenceThreshold)
        .put("presence_confirm",presenceConfirm).put("presence_reboot",presenceReboot)
        .put("presence_aa",presenceAa)
    companion object{
        fun decode(o:JSONObject):AssetAutomationSettings{
            require(o.keys().asSequence().toSet()==setOf("phone_auto","car_auto","phone_mode","presence_threshold","presence_confirm","presence_reboot","presence_aa"))
            fun bool(k:String)=o.get(k) as? Boolean?:error("Invalid automatic setting")
            fun integer(k:String):Int{
                val n=o.get(k) as? Number?:error("Invalid automatic integer")
                require(n.toDouble()==n.toInt().toDouble())
                return n.toInt()
            }
            return AssetAutomationSettings(bool("phone_auto"),bool("car_auto"),
                BmsPhoneMode.valueOf(o.get("phone_mode") as? String?:error("Invalid mode")),
                integer("presence_threshold"),integer("presence_confirm"),bool("presence_reboot"),bool("presence_aa"))
        }
    }
}

internal object AssetAutomationProfiles{
    internal const val PRESENCE_FILE="smart_presence_local_v1"
    internal const val MODE_CACHE="asset_vehicle_phone_mode_cache"
    private const val CACHE_ID="asset_automation_cache_vehicle"
    private fun prefs(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    private fun presence(c:Context)=c.getSharedPreferences(PRESENCE_FILE,Context.MODE_PRIVATE)
    fun cacheId(c:Context):AssetId?=prefs(c).getString(CACHE_ID,null)?.let{runCatching{AssetId.parse(it)}.getOrNull()}
    /** A vehicle choice can be used only with two coherent local cache markers
     * and a verified selected asset. Never silently fall back to the old
     * address keyed mode when asset capture has been opened. */
    fun modeCacheKey(selected:AssetId?,display:AssetId?,automation:AssetId?):String?=
        MODE_CACHE.takeIf{selected!=null&&selected==display&&selected==automation}
    fun modeCacheKey(c:Context):String?{
        if(!AssetActivationPolicy.READY||!AssetMigration.RUNTIME_ENABLED||!AssetCaptureRuntime.ENABLED)return null
        return modeCacheKey(AssetProjectionCache.current()?.selectedVehicle,AssetVehicleProfiles.cacheId(c),cacheId(c))
    }
    /** Capture local choices, not the identity/consent data alongside them.
     * Legacy mode is read from its existing per-BMS key only for the initial
     * default vehicle/profile or a read-only rehearsal. */
    fun capture(c:Context):AssetAutomationSettings{
        val main=prefs(c);val near=presence(c)
        val display=AssetVehicleProfiles.cacheId(c)
        val modeRaw=if(AssetCaptureRuntime.ENABLED&&display!=null){
            val key=checkNotNull(modeCacheKey(c)){"车辆自动连接配置尚未核验"}
            main.getString(key,null)
        }else{
            val bms=main.getString("address",null)
            bms?.let{main.getString("phone_bms_mode_"+it.uppercase(java.util.Locale.ROOT),null)}
        }
        return AssetAutomationSettings(main.getBoolean("auto_connect",true),main.getBoolean("aa_auto_wake",true),
            BmsPhoneMode.entries.firstOrNull{it.name==modeRaw}?:BmsPhoneMode.SMART,
            near.getInt("threshold",-70).coerceIn(-90,-45),near.getInt("seconds",3).coerceIn(1,15),
            near.getBoolean("reboot",true),near.getBoolean("aa_coop",true))
    }
    private fun matches(p:SharedPreferences,s:AssetAutomationSettings)=
        p.getInt("threshold",-70)==s.presenceThreshold&&p.getInt("seconds",3)==s.presenceConfirm&&
        p.getBoolean("reboot",true)==s.presenceReboot&&p.getBoolean("aa_coop",true)==s.presenceAa
    /** Low-level codec/replay, used in the fenced production wrapper or an
     * isolated instrumentation namespace. Mark complete only after presence
     * choices and main preferences are verified. No consent setters here. */
    internal fun writeCache(c:Context,vehicle:AssetId?,settings:AssetAutomationSettings,applyPresence:(AssetAutomationSettings)->Unit){
        applyPresence(settings)
        check(matches(presence(c),settings)){"智能靠近参数保存未核验"}
        val edit=prefs(c).edit().putBoolean("auto_connect",settings.phoneAuto)
            .putBoolean("aa_auto_wake",settings.carAuto).putString(MODE_CACHE,settings.phoneMode.name)
        if(vehicle==null)edit.remove(CACHE_ID)else edit.putString(CACHE_ID,vehicle.value)
        check(edit.commit())
    }
    fun applyVerifiedCache(c:Context,vehicle:AssetId?,settings:AssetAutomationSettings?){
        check(AssetActivationPolicy.READY&&AssetMigration.RUNTIME_ENABLED&&AssetCaptureRuntime.ENABLED)
        check(AssetOperationFence.held()&&AssetOperationFence.quiescent())
        writeCache(c,vehicle,settings?:AssetAutomationSettings()){s->
            SmartPresence.update(c,s.presenceThreshold,s.presenceConfirm,s.presenceReboot,s.presenceAa)
        }
    }
}
