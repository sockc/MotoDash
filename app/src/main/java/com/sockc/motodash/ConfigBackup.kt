package com.sockc.motodash

import android.content.Context
import android.net.Uri
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import org.json.JSONObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** Explicit allowlist. No Bluetooth address, auth secret or runtime handle is imported; restoring preferences never starts a connection. */
internal object ConfigBackup{
    private val ints=setOf("reserve","alert_delta","alert_temp","alert_soc","aa_wall_brightness","aa_wall_opacity","aa_speed_scale","aa_power_scale","aa_gt_regen_limit","aa_gt_accent_mode","aa_gt_speed_alert","aa_curve_seconds")+NoticePrefs.intKeys
    private val floats=setOf("nominal_v","rated_ah")
    private val bools=setOf("alerts","day_theme","stay_awake","auto_connect","record_gps_route","aa_grid","aa_native_tabs","aa_expand_top_calibrated","aa_curve_wide","aa_curve_compact","aa_dynamic_colors","aa_curve_area","aa_curve_fixed","aa_curve_swap_colors","aa_anim_boot","aa_anim_standby","aa_anim_charge","aa_anim_wallpaper","aa_anim_random")+NoticePrefs.booleanKeys
    private val strings=setOf("metric_order","metric_hidden","phone_theme","aa_surface_theme","gps_mode","speed_mode","record_mode","electricity_price","aa_dashboard_theme","aa_curve_primary","aa_curve_secondary","aa_curve_wide_fields","aa_curve_compact_fields","aa_curve_top_fields","aa_gauge_palette","aa_anim_standby_theme","aa_anim_charge_theme","aa_anim_rate",SmartHomeLayoutStore.KEY)
    private val fields=Regex("aa_(theme_(GT|CYBER|RACE|MINIMAL)_)?(compact_metrics|wide_primary_metrics|wide_metrics|top_metrics|bottom_metric|styled_wide|styled_compact)")
    private val pages=Regex("aa_(views|view)_(DASH(_v18)?|RANGE|TRIP|BATTERY)")
    private val pack=Regex("pack_[a-f0-9]{64}_(nominal_v|rated_ah|reserve|alerts|alert_delta|alert_temp|alert_soc|notice_correction_mah|notice_correction_soc)")
    private val channel=Regex("ant_channel_[a-f0-9]{64}")
    private val wallpapers=listOf("aa_wall_day.jpg","aa_wall_night.jpg")
    private fun type(key:String):String?{
        val k=if(pack.matches(key))key.substring(70) else key
        return when{ k in ints->"i";k in floats->"f";k in bools->"b";k in strings||fields.matches(key)||pages.matches(key)||channel.matches(key)||HomeAppearanceStore.isProfileKey(key)||HomeFxSettings.matches(key)||NiuCloudDraft.matches(key)->"s";else->null }
    }
    private fun normalize(key:String,value:Any):Any{
        val k=if(pack.matches(key))key.substring(70)else key
        return when(type(key)){
            "i"->{require(value is Number&&value.toDouble()==value.toInt().toDouble());val n=value.toInt()
                require(when(k){"reserve"->n in 0..40;"alert_delta"->n in 5..1000;"alert_temp"->n in 20..100;"alert_soc"->n in 1..50;"aa_wall_brightness"->n in 0..40;"aa_wall_opacity"->n in 75..100;"aa_speed_scale"->n in 20..200;"aa_power_scale"->n in 1..40;"aa_gt_regen_limit"->n in 1..10;"aa_gt_accent_mode"->n in 0..9;"aa_gt_speed_alert"->n==0||n in 20..200;"aa_curve_seconds"->n in listOf(30,60,180,300);else->NoticePrefs.allowedInt(k,n)});n}
            "f"->{require(value is Number);val n=value.toFloat();require(n.isFinite()&&if(k=="nominal_v")n in 12f..150f else n in 1f..1000f);n}
            "b"->{require(value is Boolean);value}
            "s"->{require(value is String&&value.length<=2048);if(k=="aa_gauge_palette")require(GaugeColors.decode(value)!=null);if(k==SmartHomeLayoutStore.KEY)require(SmartHomeLayout.decode(value)!=null);if(NiuCloudDraft.matches(key))require(NiuCloudDraft.normalized(value)!=null);if(HomeAppearanceStore.isProfileKey(key))require(HomeVehicleAppearance.decode(value)!=null);if(HomeFxSettings.matches(key))require(HomeFxTheme.entries.any{it.name==value});if(k=="aa_anim_standby_theme")require(StandbyAnimationTheme.entries.any{it.name==value});if(k=="aa_anim_charge_theme")require(ChargeAnimationTheme.entries.any{it.name==value});if(k=="aa_anim_rate")require(SurfaceAnimationRate.entries.any{it.name==value});value}
            else->error("Unsupported configuration")
        }
    }
    internal fun instrumentKey(key:String)=(key.startsWith("aa_")||key in setOf("metric_order","metric_hidden"))&&type(key)!=null
    internal fun instrumentValue(key:String,value:Any):Any{require(instrumentKey(key));return normalize(key,value)}
    data class Preview(val added:Int,val conflicts:Int,val same:Int,val wallpapers:Int,val wallpaperConflicts:Int)
    data class Status(val busy:Boolean=false,val message:String="",val preview:Preview?=null)
    private data class Payload(val settings:Map<String,Any>,val images:Map<String,ByteArray>)
    val state=MutableStateFlow(Status())
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    @Volatile private var pending:Payload?=null
    private fun stopped()=AssetOperationFence.quiescent()&&!LocalBackup.state.value.busy&&!AssetPreflightRunner.state.value.running
    private fun prefs(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    private fun validPicture(name:String,bytes:ByteArray):Boolean{
        if(HomeAppearanceStore.isImageName(name))return HomeAppearanceStore.validImage(bytes)
        if(name !in wallpapers||bytes.size !in 1..4*1024*1024)return false
        val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
        return opts.outWidth in 1..2560&&opts.outHeight in 1..2560&&opts.outMimeType=="image/jpeg"
    }
    private fun sha(s:String)=java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    @Synchronized fun start(c:Context,uri:Uri,read:Boolean){
        if(state.value.busy||pending!=null||AssetRestoreGuard.pending(c)!=null)return
        if(read&&AssetControlledMigration.connectionBlocked(c)){state.value=Status(message="受控资产迁移验收期间不可恢复配置");return}
        val owner=if(read)AssetOperationFence.Owner.CONFIG_BACKUP else AssetOperationFence.Owner.CONFIG_EXPORT
        if(read&&!stopped()){state.value=Status(message="请先停止 BMS 与原车监控");return}
        if(!AssetOperationFence.tryEnter(owner))return
        if(read&&!stopped()){AssetOperationFence.leave(owner);return}
        pending=null;state.value=Status(true)
        scope.launch{
            var awaiting=false
            runCatching{
                if(read){
                    val bytes=c.contentResolver.openInputStream(uri)!!.use{input->
                        val out=java.io.ByteArrayOutputStream();val b=ByteArray(8192)
                        while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=12*1024*1024);out.write(b,0,n)}
                        out.toByteArray()
                    }
                    val root=JSONObject(String(bytes,Charsets.UTF_8));require(root.getString("format")=="MotoDashConfig"&&root.getInt("version")==1)
                    val body=root.getString("payload");require(sha(body)==root.getString("sha256"))
                    val o=JSONObject(body);val settings=o.getJSONObject("settings");val images=o.getJSONObject("images")
                    val values=settings.keys().asSequence().associateWith{normalize(it,settings.get(it))}
                    val pics=images.keys().asSequence().associateWith{k->
                        require(k in wallpapers||HomeAppearanceStore.isImageName(k))
                        val data=Base64.decode(images.getString(k),Base64.NO_WRAP)
                        require(validPicture(k,data));data
                    }
                    val payload=Payload(values,pics);pending=payload;awaiting=true
                    val old=prefs(c).all
                    state.value=Status(preview=Preview(values.count{it.key !in old},values.count{it.key in old&&old[it.key]!=it.value},values.count{old[it.key]==it.value},pics.size,pics.count{(k,v)->val f=File(c.filesDir,k);f.exists()&&(f.length()!=v.size.toLong()||!f.readBytes().contentEquals(v))}))
                }else{
                    val settings=JSONObject();prefs(c).all.forEach{(k,v)->if(type(k)!=null&&v!=null)runCatching{settings.put(k,normalize(k,v))}}
                    val images=JSONObject()
                    val pictureNames=wallpapers+(c.filesDir.listFiles()?.map{it.name}?.filter(HomeAppearanceStore::isImageName)?:emptyList())
                    pictureNames.distinct().forEach{k->
                        val file=File(c.filesDir,k)
                        if(file.isFile){
                            require(file.length() in 1..4L*1024*1024)
                            val bytes=AtomicFile(file).readFully()
                            require(validPicture(k,bytes));images.put(k,Base64.encodeToString(bytes,Base64.NO_WRAP))
                        }
                    }
                    val body=JSONObject().put("settings",settings).put("images",images).toString()
                    val output=JSONObject().put("format","MotoDashConfig").put("version",1).put("payload",body).put("sha256",sha(body)).toString()
                    require(output.toByteArray(Charsets.UTF_8).size<=12*1024*1024)
                    c.contentResolver.openOutputStream(uri,"wt")!!.bufferedWriter(Charsets.UTF_8).use{it.write(output)}
                    state.value=Status(busy=true,message="配置备份完成 · "+settings.length()+" 项 · "+images.length()+" 张图片")
                }
            }.onFailure{awaiting=false;pending=null;state.value=Status(busy=true,message="配置文件校验/导出失败，未恢复设置")}
            if(!awaiting){AssetOperationFence.leave(owner);state.value=state.value.copy(busy=false)}
        }
    }
    @Synchronized fun finish(c:Context,replace:Boolean?){
        val payload=pending?:return;pending=null
        if(replace==null||!stopped()||AssetRestoreGuard.pending(c)!=null||AssetControlledMigration.connectionBlocked(c)){AssetOperationFence.leave(AssetOperationFence.Owner.CONFIG_BACKUP);state.value=Status(message="已取消配置恢复");return}
        state.value=Status(true)
        scope.launch{
            runCatching{
                val p=prefs(c);val editor=p.edit();var count=0
                payload.settings.forEach{(k,v)->if(replace||!p.contains(k)){when(v){is Int->editor.putInt(k,v);is Float->editor.putFloat(k,v);is Boolean->editor.putBoolean(k,v);is String->editor.putString(k,v)};count++}}
                var images=0
                payload.images.forEach{(k,bytes)->
                    val f=File(c.filesDir,k);if(replace||!f.exists()){
                        val target=AtomicFile(f);val stream=target.startWrite()
                        try{stream.write(bytes);target.finishWrite(stream)}catch(t:Throwable){target.failWrite(stream);throw t}
                        editor.putLong(if(HomeAppearanceStore.isImageName(k))HomeAppearanceStore.imageRevisionKey(k)else if(k.contains("day"))"aa_wall_day_revision"else "aa_wall_night_revision",System.nanoTime());images++
                    }
                }
                check(editor.commit());state.value=Status(busy=true,message="恢复 "+count+" 项配置、"+images+" 张图片；请重新打开 App 与车机使设置生效")
            }.onFailure{state.value=Status(busy=true,message="配置恢复未完整完成，请重新导入；历史记录未修改")}
            AssetOperationFence.leave(AssetOperationFence.Owner.CONFIG_BACKUP)
            state.value=state.value.copy(busy=false)
        }
    }
}


