package com.sockc.motodash

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun NiuSmartInitPanel(v:VehicleState, action:(String,String?)->Unit){
    val c=LocalContext.current
    val info by NiuAutoSession.ui.collectAsState()
    var confirm by remember{mutableStateOf(false)}
    var aaLinked by remember{mutableStateOf(NiuAutoSettings.aaLinked(c))}
    var settingMessage by remember{mutableStateOf("")}
    val ready=v.connected&&!v.discovering&&v.subscriptions.any{it.startsWith(NiuSpeedCandidate.SERVICE+"/")&&it.contains("/"+NiuSpeedCandidate.CHARACTERISTIC+"/")}
    LaunchedEffect(c,v.active,v.selectedAddress){NiuAutoSession.refresh(c)}
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text("自动初始化",fontSize=13.sp,fontWeight=FontWeight.Medium)
                Text(if(info.manualPause)"已暂停" else if(info.longEnabled)"已授权此车辆 · 重启后自动恢复" else "仅当前已配对车辆",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(info.longEnabled,{enabled->
                if(enabled)confirm=true
                else{
                    NiuAutoSession.disable(c,"已关闭自动初始化")
                    if(v.active)action(VehicleProbeService.REVOKE_INIT,null)
                }
            },enabled=info.longEnabled||ready)
        }
        DeviceDisclosure("初始化设置",if(aaLinked)"车机关联" else "单连接初始化","device-init-settings"){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text("关联 Android Auto")
                Text("连接车机按需恢复；未连接时锁屏初始化，启动后恢复原前台",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(aaLinked,{enabled->
                if(NiuAutoSettings.setAaLinked(c,enabled)){aaLinked=enabled;settingMessage="已保存"}else settingMessage="保存失败"
            })
        }
        Text("启动后仅恢复原前台，不结束小牛后台进程。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(settingMessage.isNotEmpty())Text(settingMessage,fontSize=11.sp)
        if(info.longEnabled&&info.manualPause)TextButton(onClick={confirm=true},enabled=ready){Text("恢复自动初始化")}
        HorizontalDivider()
        val summary=info.status.substringBefore(" · restore=").substringBefore(" · su=")
        Text(summary,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        val restored=info.restore=="ORIGINAL_TASK"||info.restore=="LOCKED_ORIGINAL_TASK"
        if(restored||info.launches>0||info.postInitObserved){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Text("启动 ${info.launches} 次",fontSize=11.sp,modifier=Modifier.weight(1f))
                if(restored)Text("前台已恢复",fontSize=11.sp,color=MaterialTheme.colorScheme.primary)
                if(!restored)Text("未确认原前台恢复",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if(info.postInitObserved)Text(when(info.postState){
            "SPEED_CONFIRMED"->"原车速度已核验"
            "TELEMETRY_CONFIRMED"->"停车遥测已核验，车速待验证"
            "WAITING_FOR_RIDE"->"暂无充分数据，继续监听"
            "LINK_ENDED"->"原链路已结束"
            else->"等待原车数据"
        }+" · 车速 ${info.postSpeed} / 遥测 ${info.postOther}",fontSize=11.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton(onClick={action(VehicleProbeService.INIT_NOW,null)},enabled=ready&&info.authorized&&!info.manualPause){Text("立即初始化")}
            Text("停车后操作",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.align(Alignment.CenterVertically))
        }
        Text("停车后可手动使用官方 App；断开小牛不会停止 BMS。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("开启自动初始化")},
        text={Text("仅授权本机当前已配对车辆，重启后自动恢复。锁屏和解锁共用受保护的初始化及前台恢复。关联车机时按需恢复，无车机时锁屏初始化。关闭关联后每条连接最多尝试一次。行驶中不在亮屏手机上主动弹出官方 App。\n\nRoot 仅按需启动小牛官方 App 并安全恢复原前台，已有官方进程或用户正在使用时不接管。不会终止小牛进程、服务或修改小牛配置，后台清理由系统或用户自己的工具负责。首次请停车测试。切换车辆必须重新确认。")},
        confirmButton={TextButton(onClick={confirm=false;action(VehicleProbeService.AUTHORIZE_STABLE,null)}){Text("确认授权")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}

@Composable internal fun NiuInitializationDiagnostics(v:VehicleState){
    val c=LocalContext.current
    val info by NiuAutoSession.ui.collectAsState()
    val report=info.report()+"\n"+v.events.joinToString("\n")
    Text(report,fontSize=11.sp)
    OutlinedButton(onClick={copyDeviceReport(c,"Smart BLE 诊断",report)},modifier=Modifier.fillMaxWidth()){Text("复制自动初始化诊断")}
}


