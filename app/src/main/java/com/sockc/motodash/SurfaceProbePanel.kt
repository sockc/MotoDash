package com.sockc.motodash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private object AaMode{
    fun state(context:Context):String{
        val pm=context.packageManager
        fun enabled(clazz:Class<*>,default:Boolean)=when(pm.getComponentEnabledSetting(ComponentName(context,clazz))){
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT->default
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED->true
            else->false
        }
        val native=enabled(MotoSurfaceCarService::class.java,true)
        val classic=enabled(MotoCarAppService::class.java,false)
        return when{native&&!classic->"native";classic&&!native->"classic";else->"conflict"}
    }
    fun set(context:Context,native:Boolean){
        val pm=context.packageManager
        val target=ComponentName(context,if(native)MotoSurfaceCarService::class.java else MotoCarAppService::class.java)
        val other=ComponentName(context,if(native)MotoCarAppService::class.java else MotoSurfaceCarService::class.java)
        val on=PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val off=PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val flags=PackageManager.DONT_KILL_APP
        if(Build.VERSION.SDK_INT>=33){
            pm.setComponentEnabledSettings(listOf(PackageManager.ComponentEnabledSetting(target,on,flags),PackageManager.ComponentEnabledSetting(other,off,flags)))
        }else{
            val prior=pm.getComponentEnabledSetting(target)
            pm.setComponentEnabledSetting(target,on,flags)
            try{pm.setComponentEnabledSetting(other,off,flags)}catch(e:Exception){runCatching{pm.setComponentEnabledSetting(target,prior,flags)};throw e}
        }
        check(state(context)==(if(native)"native" else "classic"))
    }
}

@Composable fun SurfaceProbePanel(){
    val context=LocalContext.current
    val prefs=remember(context){context.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    var mode by remember(context){mutableStateOf(AaMode.state(context))}
    var theme by remember(context){mutableStateOf(prefs.getString("aa_surface_theme","auto")?:"auto")}
    var nativeTabs by remember(context){mutableStateOf(prefs.getBoolean("aa_native_tabs",true))}
    var expandTop by remember(context){mutableStateOf(prefs.getBoolean("aa_expand_top_calibrated",true))}
    var error by remember{mutableStateOf(false)}
    fun switch(native:Boolean){
        error=runCatching{AaMode.set(context,native)}.isFailure
        mode=AaMode.state(context)
    }
    Text("Android Auto 原生仪表",fontWeight=FontWeight.Bold)
    Text("默认原生仪表；两个入口互斥。停车切换后断开并重连 Android Auto。",fontSize=12.sp)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FilterChip(selected=mode=="native",onClick={switch(true)},label={Text("原生仪表")})
        FilterChip(selected=mode=="classic",onClick={switch(false)},label={Text("经典兼容")})
    }
    if(error||mode=="conflict")Text("入口状态未正常互斥，请重新选择一种模式",fontSize=12.sp)
    Text("车机配色",fontWeight=FontWeight.Medium)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        listOf("auto" to "自动","night" to "深色","day" to "浅色").forEach{(key,label)->
            FilterChip(selected=theme==key,onClick={theme=key;prefs.edit().putString("aa_surface_theme",key).apply()},label={Text(label)})
        }
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text("车机原生顶部标签");Text("Car API 7+ 实验功能；关闭恢复兼容布局，断开重连后生效",fontSize=12.sp)}
        Switch(nativeTabs,{nativeTabs=it;prefs.edit().putBoolean("aa_native_tabs",it).apply()})
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text("顶部扩展（实测车机）");Text("仅匹配 640×410 / 140dpi / API 7 的已测布局；可能被系统遮挡，停车核对，不合适可关闭。",fontSize=12.sp)}
        Switch(expandTop,{expandTop=it;prefs.edit().putBoolean("aa_expand_top_calibrated",it).apply()})
    }
    Text("全屏放大原有四页；分屏行程数据优先在顶部，保留独立诊断。",fontSize=12.sp)
}
@Composable fun SurfaceDiagnosticsPanel(){
    val context=LocalContext.current
    val diag by SurfaceProbeDiagnostics.state.collectAsState()
    val saved by SurfaceProbeDiagnostics.saved.collectAsState()
    LaunchedEffect(context){SurfaceProbeDiagnostics.load(context)}
    Text("原生车机诊断 · V0.15.1",fontWeight=FontWeight.Bold)
    Text(diag.report(),fontSize=12.sp)
    Text(saved.report(),fontSize=12.sp)
    OutlinedButton(onClick={
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MotoDash Surface V0.15.1",diag.report()+"\n\n"+saved.report()))
    },modifier=Modifier.fillMaxWidth()){Text("复制全部车机诊断")}
}

