package com.sockc.motodash

import android.Manifest
import android.app.Activity
import android.bluetooth.le.ScanFilter
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Suppress("DEPRECATION")
private fun associated(c:Context,address:String?):Boolean{
    if(address==null)return false
    val manager=c.getSystemService(CompanionDeviceManager::class.java)?:return false
    return runCatching{
        if(Build.VERSION.SDK_INT>=33)manager.myAssociations.any{it.deviceMacAddress?.toString()?.equals(address,true)==true}
        else manager.associations.any{it.equals(address,true)}
    }.getOrDefault(false)
}
@Suppress("DEPRECATION")
@Composable fun AutoWakePanel(){
    val c=LocalContext.current
    val prefs=remember(c){c.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    val d by MonitorService.data.collectAsState()
    val diag by AutoWake.diagnostics.collectAsState()
    var enabled by remember{mutableStateOf(prefs.getBoolean("aa_auto_wake",true))}
    var message by remember{mutableStateOf("")}
    var revision by remember{mutableStateOf(0)}
    val address=AutoWake.saved(c)
    val linked=remember(address,revision){associated(c,address)}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){
        revision++;message=if(it.resultCode==Activity.RESULT_OK)"已确认关联；请返回车机测试" else "未完成关联"
    }
    fun associate(){
        val mac=address?:return
        val manager=c.getSystemService(CompanionDeviceManager::class.java)
        if(manager==null){message="系统不支持伴侣设备关联";return}
        if(!AutoWake.bluetoothPermission(c)){message="请先授权蓝牙并连接保护板";return}
        try{
            val filter=BluetoothLeDeviceFilter.Builder().setScanFilter(ScanFilter.Builder().setDeviceAddress(mac).build()).build()
            val request=AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
            message="正在查找已保存保护板，请确保保护板在附近"
            manager.associate(request,object:CompanionDeviceManager.Callback(){
                override fun onDeviceFound(sender:IntentSender){
                    runCatching{launcher.launch(IntentSenderRequest.Builder(sender).build())}.onFailure{message="无法显示系统授权窗口，请重试"}
                }
                override fun onFailure(error:CharSequence?){message="未能关联，请确认蓝牙设备可见后重试"}
            },Handler(Looper.getMainLooper()))
        }catch(ex:Exception){message="关联启动失败 · "+ex.javaClass.simpleName}
    }
    Text("车机自动唤醒",fontWeight=FontWeight.Bold)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text("打开车机 MotoDash 自动连接");Text("只连接已保存 BMS，沿用上次通道和协议",fontSize=12.sp)}
        Switch(enabled,{enabled=it;prefs.edit().putBoolean("aa_auto_wake",it).apply()})
    }
    Text(if(address==null)"未保存保护板，请先手动连接一次" else "已保存保护板 · "+d.antChannel.title,fontSize=12.sp)
    Text("后台蓝牙关联："+if(linked)"已关联" else "未关联（建议一次性授权）",fontSize=12.sp)
    OutlinedButton(onClick={associate()},enabled=address!=null&&!linked,modifier=Modifier.fillMaxWidth()){Text("关联已保存保护板")}
    if(linked)OutlinedButton(onClick={
        runCatching{
            val manager=c.getSystemService(CompanionDeviceManager::class.java)
            if(Build.VERSION.SDK_INT>=33)manager.myAssociations.filter{it.deviceMacAddress?.toString()?.equals(address,true)==true}.forEach{manager.disassociate(it.id)}
            else address?.let{manager.disassociate(it)}
        }.onSuccess{message="已解除伴侣关联"}.onFailure{message="解除失败"}
        revision++
    },modifier=Modifier.fillMaxWidth()){Text("解除伴侣关联")}
    if(Build.VERSION.SDK_INT>=29){
        val bg=c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)==PackageManager.PERMISSION_GRANTED
        Text(if(bg)"后台定位：已授权" else "后台定位：未授权 · 不影响 BMS 数据；车机冷启动 GPS 可能受限",fontSize=12.sp)
        OutlinedButton(onClick={runCatching{c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+c.packageName))) }},modifier=Modifier.fillMaxWidth()){Text("系统权限设置 · 可选始终允许定位")}
    }
    Text("仅自动唤醒，不绕过系统强行停止。若后台启动被拦截，停车后点击手机恢复通知。",fontSize=12.sp)
    var showDetails by remember{mutableStateOf(false)}
    TextButton(onClick={showDetails=!showDetails}){Text(if(showDetails)"收起唤醒诊断" else "展开唤醒诊断")}
    if(showDetails)Text(diag.report()+"\nmonitor="+d.status+"\ngps="+d.gpsStatus,fontSize=12.sp)
    if(message.isNotEmpty())Text(message,fontSize=12.sp)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedButton(onClick={AutoWake.request(c,WakeSource.PHONE,true)},modifier=Modifier.weight(1f)){Text("重试连接")}
        OutlinedButton(onClick={
            c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MotoDash 唤醒诊断",diag.report()+"\nmonitor="+d.status+"\ngps="+d.gpsStatus+"\ncompanion="+linked))
        },modifier=Modifier.weight(1f)){Text("复制诊断")}
    }
}
