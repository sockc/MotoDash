package com.sockc.motodash

import android.app.Activity
import android.bluetooth.le.ScanFilter
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.IntentSender
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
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
import kotlin.math.roundToInt

/** Overview master toggle only; the detailed controls live on their own page.
 * Opening the label is navigation, not permission or consent. */
@Composable internal fun SmartPresenceQuickSwitch(onOpen:()->Unit){
    val c=LocalContext.current
    val statusSignal by SmartPresence.status.collectAsState()
    val v by VehicleProbeService.state.collectAsState()
    var revision by remember{mutableStateOf(0)}
    val current=remember(revision,statusSignal,v.selectedAddress){SmartPresence.settings(c)}
    val target=SmartPresence.target(c)
    DeviceSwitch("Smart Presence 智能靠近唤醒",current.enabled,{value->
        // Re-use exactly the existing opt-in/revocation operations; persisted
        // threshold/delay/reboot/AA settings are not reset by this switch.
        if(value)SmartPresence.manualRearm(c) else SmartPresence.disable(c)
        revision++
    },enabled=SmartPresence.supported()&&(current.enabled||target!=null),onOpen=onOpen,tag="wake-presence")
}

/** Detailed Smart Presence settings, distinct from the compact overview. */
@Suppress("DEPRECATION")
@Composable internal fun SmartPresencePanel(){
    val c=LocalContext.current
    val statusSignal by SmartPresence.status.collectAsState()
    val vehicle by VehicleProbeService.state.collectAsState()
    var revision by remember{mutableStateOf(0)}
    val current=remember(revision,statusSignal,vehicle.selectedAddress){SmartPresence.settings(c)}
    val target=SmartPresence.target(c)
    val savedVehicleName=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        .getString(VehicleProbeService.SAVED_NAME,null)?.takeIf{it.isNotBlank()}
    val linked=remember(revision,statusSignal,target){SmartPresence.associated(c)}
    var threshold by remember(current.threshold){mutableStateOf(current.threshold.toFloat())}
    var seconds by remember(current.seconds){mutableStateOf(current.seconds.toFloat())}
    var message by remember{mutableStateOf("")}
    fun save(t:Int=threshold.roundToInt(),s:Int=seconds.roundToInt(),reboot:Boolean=current.reboot,aa:Boolean=current.aa){
        SmartPresence.update(c,t,s,reboot,aa);revision++
    }
    val association=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){
        revision++
        message=if(it.resultCode==Activity.RESULT_OK&&SmartPresence.associated(c)){
            if(SmartPresence.observe(c))"系统伴侣观察已申请" else "已关联 · 可重新布防"
        }else "未完成当前车辆关联"
    }
    fun associate(){
        val mac=SmartPresence.target(c)?:return
        val manager=c.getSystemService(CompanionDeviceManager::class.java)?:run{message="系统不支持伴侣设备";return}
        try{
            val filter=BluetoothLeDeviceFilter.Builder().setScanFilter(ScanFilter.Builder().setDeviceAddress(mac).build()).build()
            val request=AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
            manager.associate(request,object:CompanionDeviceManager.Callback(){
                override fun onDeviceFound(sender:IntentSender){
                    runCatching{association.launch(IntentSenderRequest.Builder(sender).build())}
                        .onFailure{message="无法显示系统关联窗口"}
                }
                override fun onFailure(error:CharSequence?){message="当前车辆关联未完成"}
            },Handler(Looper.getMainLooper()))
        }catch(e:Exception){message="系统关联失败 · "+e.javaClass.simpleName}
    }
    Surface(color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.38f),shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth()){
        Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                Column(Modifier.weight(1f)){
                    Text("Smart Presence 智能靠近唤醒",fontWeight=FontWeight.SemiBold)
                    Text("靠近已配对原车时唤醒",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(current.enabled,{value->
                    if(value){save();SmartPresence.manualRearm(c)}else SmartPresence.disable(c)
                    revision++
                },enabled=SmartPresence.supported()&&(current.enabled||target!=null))
            }
            if(!SmartPresence.supported())Text("需要 Android 12 或更高版本",fontSize=11.sp)
            else if(target==null)Text(if(SmartPresence.savedVehicle(c))"等待原车配对、BMS 或蓝牙权限" else "请先保存并配对原车蓝牙",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text("靠近信号阈值",fontSize=13.sp);Text("${threshold.roundToInt()} dBm",fontSize=13.sp)
            }
            Slider(threshold,{threshold=it},modifier=Modifier.fillMaxWidth().height(32.dp),valueRange=-90f..-45f,steps=44,onValueChangeFinished={save()})
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text("靠近确认时间",fontSize=13.sp);Text("${seconds.roundToInt()} 秒",fontSize=13.sp)
            }
            Slider(seconds,{seconds=it},modifier=Modifier.fillMaxWidth().height(32.dp),valueRange=1f..15f,steps=13,onValueChangeFinished={save()})
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("离开确认时间",fontSize=13.sp);Text("30 秒",fontSize=13.sp)}
            DeviceSwitch("重启自动恢复",current.reboot,{save(reboot=it)})
            DeviceSwitch("Android Auto 协同",current.aa,{save(aa=it)})
            if(current.enabled){
                savedVehicleName?.let{Text("当前原车 · "+it,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                Text(SmartPresence.latestStatus(c),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text(SmartPresence.registrationSummary(c),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    if(!linked)OutlinedButton(onClick={associate()},enabled=target!=null,modifier=Modifier.weight(1f)){Text("关联当前原车",fontSize=11.sp)}
                    else TextButton(onClick={SmartPresence.observe(c);revision++},modifier=Modifier.weight(1f)){Text("伴侣观察",fontSize=11.sp)}
                    OutlinedButton(onClick={SmartPresence.manualRearm(c);revision++},enabled=target!=null,modifier=Modifier.weight(1f)){Text("重新布防",fontSize=11.sp)}
                }
                UiHelp("不按信号强度自动换车。系统拒绝后台启动时，可停车后手动连接。","靠近唤醒说明")
            }
            TextButton(onClick={c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Smart Presence",SmartPresence.report(c)));message="已复制诊断"}){Text("复制靠近唤醒诊断")}
            if(message.isNotEmpty())Text(message,fontSize=11.sp)
        }
    }
}
