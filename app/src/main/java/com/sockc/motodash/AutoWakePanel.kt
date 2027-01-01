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
@Composable internal fun DeviceCarWakeSwitch(){
    val c=LocalContext.current
    val prefs=remember(c){c.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    var enabled by remember(prefs){mutableStateOf(prefs.getBoolean("aa_auto_wake",true))}
    DeviceSwitch("车机启动自动连接",enabled,{enabled=it;prefs.edit().putBoolean("aa_auto_wake",it).apply()},
        tag="wake-car")
}

@Suppress("DEPRECATION")
@Composable internal fun DeviceAutoWakePanel(){
    val c=LocalContext.current
    val d by MonitorService.data.collectAsState()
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
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        DeviceSettingsGroup("BMS 后台蓝牙","wake-permission-bms"){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(if(address==null)"未保存保护板" else "已保存保护板 · "+d.antChannel.title,Modifier.weight(1f),fontSize=12.sp)
                DeviceStatus(DeviceBadge(if(linked)"已关联" else "未关联",if(linked)DeviceTone.ONLINE else DeviceTone.IDLE))
            }
            if(address==null)Text("先在 BMS 设置连接并保存保护板",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(!linked)OutlinedButton(onClick={associate()},enabled=address!=null,modifier=Modifier.fillMaxWidth()){Text("授权后台蓝牙")}
            else OutlinedButton(onClick={
                runCatching{
                    val manager=c.getSystemService(CompanionDeviceManager::class.java)
                    if(Build.VERSION.SDK_INT>=33)manager.myAssociations.filter{it.deviceMacAddress?.toString()?.equals(address,true)==true}.forEach{manager.disassociate(it.id)}
                    else address?.let{manager.disassociate(it)}
                }.onSuccess{message="已解除伴侣关联"}.onFailure{message="解除失败"}
                revision++
            },modifier=Modifier.fillMaxWidth()){Text("撤销后台蓝牙关联")}
            UiHelp("车机自动唤醒仅连接已保存 BMS，沿用上次通道和协议。不会绕过系统强行停止；若后台启动被拦截，停车后点击恢复通知。","自动连接说明")
            if(message.isNotEmpty())Text(message,fontSize=12.sp)
        }
        DeviceSettingsGroup("后台权限与定位","wake-permission-location"){
            if(Build.VERSION.SDK_INT>=29){
                val bg=c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)==PackageManager.PERMISSION_GRANTED
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("后台定位",Modifier.weight(1f),fontSize=13.sp)
                    DeviceStatus(DeviceBadge(if(bg)"已授权" else "未授权",if(bg)DeviceTone.ONLINE else DeviceTone.IDLE))
                }
                if(!bg)Text("GPS 可能受限，BMS 不受影响 · 可在系统权限中选择始终允许",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick={runCatching{c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+c.packageName))) }},modifier=Modifier.fillMaxWidth()){Text("系统权限设置")}
            }
            Text("定位 · "+d.gpsStatus+" / "+(d.speedSource?.label?:"等待有效速度"),fontSize=12.sp)
        }
        DeviceSettingsGroup("连接恢复","wake-permission-retry"){
            Text(d.status,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick={AutoWake.request(c,WakeSource.PHONE,true)},modifier=Modifier.fillMaxWidth()){Text("重试连接")}
        }
    }
}
internal fun deviceWakeReport(c:Context):String{
    val d=MonitorService.data.value
    return AutoWake.diagnostics.value.report()+"\nmonitor="+d.status+"\ngps="+d.gpsStatus+"\ncompanion="+associated(c,AutoWake.saved(c))+"\n"+SmartPresence.report(c)
}
@Composable internal fun DeviceWakeDiagnostics(){
    val c=LocalContext.current
    val d by MonitorService.data.collectAsState()
    val diag by AutoWake.diagnostics.collectAsState()
    val linked=associated(c,AutoWake.saved(c))
    val presenceStatus by SmartPresence.status.collectAsState()
    val report=diag.report()+"\nmonitor="+d.status+"\ngps="+d.gpsStatus+"\ncompanion="+linked+"\n"+SmartPresence.report(c)+"\n"+presenceStatus
    Text(report,fontSize=11.sp)
    OutlinedButton(onClick={copyDeviceReport(c,"MotoDash 唤醒诊断",UnifiedConnectionDiagnostics.wake()+"\n"+SmartPresence.diagnostic(c).toString())},modifier=Modifier.fillMaxWidth()){Text("复制唤醒诊断")}
}
