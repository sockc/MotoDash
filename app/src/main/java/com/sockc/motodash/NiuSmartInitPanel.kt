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
    var confirmMode by remember{mutableStateOf<String?>(null)}
    val ready=v.connected&&!v.discovering&&v.subscriptions.any{it.startsWith(NiuSpeedCandidate.SERVICE+"/")&&it.contains("/"+NiuSpeedCandidate.CHARACTERISTIC+"/")}
    LaunchedEffect(c,v.active,v.selectedAddress){NiuAutoSession.refresh(c)}
    Text("原车自动初始化 · Smart BLE",fontWeight=FontWeight.Bold)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){
            Text("长期自动初始化",fontWeight=FontWeight.Medium)
            Text("仅本机已配对的当前车辆，重启后自动恢复",fontSize=12.sp)
        }
        Switch(info.longEnabled,{enabled->
            if(enabled)confirmMode="STABLE"
            else{
                NiuAutoSession.disable(c,"已关闭长期自动初始化")
                if(v.active)action(VehicleProbeService.REVOKE_INIT,null)
            }
        },enabled=info.longEnabled||ready)
    }
    Text(info.status,fontSize=12.sp)
    if(info.longEnabled&&info.manualPause)OutlinedButton(onClick={confirmMode="STABLE"},enabled=ready,modifier=Modifier.fillMaxWidth()){Text("恢复长期自动初始化")}
    if(info.authorized)Text("当前模式："+if(info.mode=="STABLE")"稳定模式" else "智能实验模式（本次4小时）",fontSize=12.sp)
    if(info.verified)Text("官方已核验停止 · 后续车速 ${info.postSpeed} 帧 / 遥测 ${info.postOther} 帧 · ${when(info.postState){
        "SPEED_CONFIRMED"->"原车速度已核验"
        "TELEMETRY_CONFIRMED"->"停车遥测已核验，车速待验证"
        "WAITING_FOR_RIDE"->"暂无充分数据，继续被动监听"
        "USER_RESUMED"->"已解锁，结束独立性核验"
        "LINK_ENDED"->"原链路已结束"
        else->"等待后续数据"
    }}",fontSize=12.sp)
    if(info.authorized&&info.mode!="STABLE"){
        OutlinedButton(onClick={
            NiuAutoSession.disable(c,"已关闭本次实验及长期初始化")
            if(v.active)action(VehicleProbeService.REVOKE_INIT,null)
        },modifier=Modifier.fillMaxWidth()){Text("停止自动初始化")}
    }else{
        OutlinedButton(onClick={confirmMode="SMART_EXPERIMENTAL"},enabled=ready,modifier=Modifier.fillMaxWidth()){
            Text("单次智能提前停止（实验）")
        }
    }
    Text("每滚动4小时最多3次启动，间隔至少150秒，单次等待5分钟；实验超时最多额外30秒核验清理。不因静默重连。长期开关不随备份迁移。",fontSize=11.sp)
    TextButton(onClick={c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Smart BLE 诊断",info.report()+"\n"+v.events.joinToString("\n")))}){Text("复制自动初始化诊断")}
    confirmMode?.let{mode->
        val smart=mode=="SMART_EXPERIMENTAL"
        AlertDialog(onDismissRequest={confirmMode=null},title={Text(if(smart)"停车后授权一次智能实验" else "停车后开启长期自动初始化")},
            text={Text((if(smart)"本次智能实验最长4小时，不保存实验模式。停车时尝试由有效遥测提前停止；5分钟仍无证据时，仅在锁屏且确认本次冷启动进程未变化的情况下尝试一次清理。超时清理不等于初始化成功。停止后在原链路被动核验，不自动重启官方。" else "一次授权后，Dash 在本机正常唤醒并连接这辆已配对小牛时可自动初始化，无需每次操作。长期启用稳定模式，随时可关闭。")+"\n\n锁屏时可用 Root 启动小牛官方 App，确认本次启动及原车数据后停止它。停止官方 App 可能影响官方通知及后台功能，重新打开官方才可能恢复；解锁会取消待执行的停止。已有官方进程或归属不明时不停止。切换车辆必须重新确认。")},
            confirmButton={TextButton(onClick={confirmMode=null;action(if(smart)VehicleProbeService.AUTHORIZE_SMART else VehicleProbeService.AUTHORIZE_STABLE,null)}){Text("确认授权")}},
            dismissButton={TextButton(onClick={confirmMode=null}){Text("取消")}})
    }
}

