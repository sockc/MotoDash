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
    var stopSeconds by remember{mutableStateOf(NiuAutoSettings.stopSeconds(c).toString())}
    var aaLinked by remember{mutableStateOf(NiuAutoSettings.aaLinked(c))}
    var settingMessage by remember{mutableStateOf("")}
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
    HorizontalDivider()
    Text("定时初始化（实验）",fontWeight=FontWeight.Medium)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){
            Text("关联 Android Auto")
            Text("连接期间按需恢复；关闭后每条连接最多尝试一次",fontSize=11.sp)
        }
        Switch(aaLinked,{v->if(NiuAutoSettings.setAaLinked(c,v)){aaLinked=v;settingMessage="已保存"}else settingMessage="保存失败"})
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        OutlinedTextField(stopSeconds,{v->if(v.length<=3&&v.all{it.isDigit()})stopSeconds=v},
            label={Text("官方运行秒数 (1–300)")},singleLine=true,
            keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Number),
            modifier=Modifier.weight(1f))
        TextButton(onClick={
            val n=stopSeconds.toIntOrNull()
            if(n!=null&&n in 1..300&&NiuAutoSettings.setStopSeconds(c,n))settingMessage="已保存 · 下次启动生效" else settingMessage="请输入1～300秒"
        }){Text("保存")}
    }
    if(settingMessage.isNotEmpty())Text(settingMessage,fontSize=11.sp)
    if(info.longEnabled&&info.manualPause)OutlinedButton(onClick={confirmMode="STABLE"},enabled=ready,modifier=Modifier.fillMaxWidth()){Text("恢复长期自动初始化")}
    if(info.authorized)Text("当前模式："+if(info.mode=="STABLE")"稳定模式" else "定时实验模式（本次4小时）",fontSize=12.sp)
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
            Text("启用定时初始化（实验）")
        }
    }
    Text("实验模式默认2秒停止；恢复窗口5分钟、最多3次，间隔至少60秒。长期稳定模式保持旧规则。Thanox 负责冻结。",fontSize=11.sp)
    TextButton(onClick={c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Smart BLE 诊断",info.report()+"\n"+v.events.joinToString("\n")))}){Text("复制自动初始化诊断")}
    confirmMode?.let{mode->
        val smart=mode=="SMART_EXPERIMENTAL"
        AlertDialog(onDismissRequest={confirmMode=null},title={Text(if(smart)"停车后授权一次智能实验" else "停车后开启长期自动初始化")},
            text={Text((if(smart)"本次定时实验最长4小时，不保存授权。允许锁屏及解锁时按需冷启动官方；立即尝试恢复原前台任务，达到设定时间停止仅本次启动的进程。停止后核验原车数据，Android Auto 连接时按需恢复。无法核验前台或归属时不执行危险操作。" else "一次授权后，Dash 在本机正常唤醒并连接这辆已配对小牛时可自动初始化，无需每次操作。长期启用稳定模式，随时可关闭。")+"\n\nRoot 仅启动与停止小牛官方 App。强制停止可能暂停官方后台通知；已有官方进程或归属不明时不停止。Thanox 配置不变。可能短暂闪屏，首次请停车测试。切换车辆必须重新确认。")},
            confirmButton={TextButton(onClick={confirmMode=null;action(if(smart)VehicleProbeService.AUTHORIZE_SMART else VehicleProbeService.AUTHORIZE_STABLE,null)}){Text("确认授权")}},
            dismissButton={TextButton(onClick={confirmMode=null}){Text("取消")}})
    }
}


