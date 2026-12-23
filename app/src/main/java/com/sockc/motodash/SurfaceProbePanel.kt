package com.sockc.motodash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

@Composable fun SurfaceProbePanel(){
    val context=LocalContext.current
    val pm=context.packageManager
    val component=remember(context){ComponentName(context,MotoSurfaceCarService::class.java)}
    var enabled by remember(component){mutableStateOf(pm.getComponentEnabledSetting(component)!=PackageManager.COMPONENT_ENABLED_STATE_DISABLED)}
    var error by remember{mutableStateOf(false)}
    val diag by SurfaceProbeDiagnostics.state.collectAsState()
    Text("原生车机诊断 · RC1",fontWeight=FontWeight.Bold)
    Text("停车测试：重连 Android Auto，打开 MotoDash 仪表 RC1，尝试系统分屏。原生入口不保证所有主机识别；关闭后重连恢复旧入口。",fontSize=12.sp)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text("实验仪表入口",Modifier.weight(1f))
        Switch(checked=enabled,onCheckedChange={on->
            error=runCatching{
                pm.setComponentEnabledSetting(component,
                    if(on)PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP)
                enabled=on
            }.isFailure
        })
    }
    if(error)Text("切换失败，请重试",fontSize=12.sp)
    Text(diag.report(),fontSize=12.sp)
    OutlinedButton(onClick={
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MotoDash Surface RC1",diag.report()))
    },modifier=Modifier.fillMaxWidth()){Text("复制原生仪表诊断")}
}
