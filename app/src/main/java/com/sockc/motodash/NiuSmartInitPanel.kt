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
    var experimental by remember{mutableStateOf(false)}
    var confirm by remember{mutableStateOf(false)}
    Text("原车自动初始化 · Smart BLE",fontWeight=FontWeight.Bold)
    Text(info.status,fontSize=12.sp)
    if(info.authorized){
        Text("本次授权 "+if(info.mode=="STABLE")"稳定模式" else "智能实验模式",fontSize=12.sp)
        if(info.verified)Text("官方已核验停止 · 后续车速 ${info.postSpeed} 帧 · ${info.postState}",fontSize=12.sp)
        OutlinedButton(onClick={
            if(v.active)action(VehicleProbeService.REVOKE_INIT,null)
            else NiuAutoSession.revoke("用户撤销自动初始化")
        },modifier=Modifier.fillMaxWidth()){Text("撤销本次授权")}
    }else{
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){Text("智能提前停止（实验）");Text("默认使用实车验证的速度帧稳定模式",fontSize=12.sp)}
            Switch(experimental,{experimental=it})
        }
        OutlinedButton(onClick={confirm=true},enabled=v.connected&&!v.discovering,modifier=Modifier.fillMaxWidth()){Text("授权锁屏自动初始化（4小时）")}
    }
    Text("仅已配对的当前车辆；最多3次，等待有效数据最多5分钟。不会修改车辆或保护板，不会为静默而重连。",fontSize=11.sp)
    TextButton(onClick={c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Smart BLE 诊断",info.report()+"\n"+v.events.joinToString("\n")))}){Text("复制自动初始化诊断")}
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("停车后授权 Smart BLE")},
        text={Text("仅本次4小时，最多3次初始化。锁屏时可用 Root 启动小牛官方 App，确认本次启动及原车数据后停止它。停止官方 App 可能影响官方通知及后台功能；解锁会取消待执行的停止。主动断开、撤销或进程结束后授权失效。\n\n模式："+if(experimental)"智能提前停止（尚未通过实车提前停止验证）" else "稳定模式（已验证）")},
        confirmButton={TextButton(onClick={confirm=false;action(if(experimental)VehicleProbeService.AUTHORIZE_SMART else VehicleProbeService.AUTHORIZE_STABLE,null)}){Text("确认授权")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}
