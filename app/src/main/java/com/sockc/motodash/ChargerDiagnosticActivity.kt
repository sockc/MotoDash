package com.sockc.motodash

import android.os.Bundle
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class ChargerDiagnosticActivity:ComponentActivity(){
    private lateinit var probe:ChargerProbe
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        probe=ChargerProbe(applicationContext)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent{
            val theme=getSharedPreferences("motodash",Context.MODE_PRIVATE).getString("phone_theme","auto")
            val dark=when(theme){"day"->false;"night"->true;else->isSystemInDarkTheme()}
            MaterialTheme(colorScheme=if(dark)darkColorScheme()else lightColorScheme()){
                Surface(Modifier.fillMaxSize()){ChargerDiagnosticScreen(probe){finish()}}
            }
        }
    }
    // A brief app switch is intentional for observing the official client. Five-minute
    // diagnostic deadline still applies. No new foreground service or wake lock.
    override fun onDestroy(){if(::probe.isInitialized)probe.close();super.onDestroy()}
}

@Composable private fun ChargerDiagnosticScreen(probe:ChargerProbe,onBack:()->Unit){
    val state by probe.state.collectAsState()
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var address by rememberSaveable{mutableStateOf("")}
    var retry by rememberSaveable{mutableStateOf(true)}
    var pending by remember{mutableStateOf<String?>(null)}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        if(!probe.permitted())Toast.makeText(context,"需要蓝牙权限才能诊断",Toast.LENGTH_SHORT).show()
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri->
        val report=pending;pending=null
        if(uri!=null&&report!=null)scope.launch{
            val ok=withContext(Dispatchers.IO){runCatching{context.contentResolver.openOutputStream(uri,"wt")?.bufferedWriter(Charsets.UTF_8)?.use{it.write(report)}?:error("no output")}.isSuccess}
            Toast.makeText(context,if(ok)"诊断报告已保存" else "导出失败",Toast.LENGTH_SHORT).show()
        }
    }
    fun withPermission(action:()->Unit){if(probe.permitted())action()else permission.launch(ChargerProbe.permissions)}
    val mac=address.trim().uppercase(Locale.ROOT)
    val direct=BluetoothAdapter.checkBluetoothAddress(mac)
    Scaffold{inset->
        Column(Modifier.fillMaxSize().padding(inset).verticalScroll(rememberScrollState()).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=onBack){Text("返回")}
                Text("充电器诊断",fontSize=22.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                Text("RC1",fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
            }
            Text("只读诊断 · AE30 / AE02",fontWeight=FontWeight.SemiBold)
            Text("仅启用标准通知订阅；不发送 AE01 或 AE10 业务指令，不修改充电参数。请停车操作。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(state.phase,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
                    state.target?.let{Text(it.name+" · "+it.address,fontSize=12.sp)}
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Column(Modifier.weight(1f)){Text(state.notifications.toString(),fontSize=24.sp);Text("通知次数",fontSize=11.sp)}
                        Column(Modifier.weight(1f)){Text(state.bytes.toString(),fontSize=24.sp);Text("接收字节",fontSize=11.sp)}
                        Column(Modifier.weight(1f)){Text(state.attempt.toString(),fontSize=24.sp);Text("连接尝试",fontSize=11.sp)}
                    }
                    state.lastDisconnect?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.error)}
                }
            }
            if(!state.active){
                OutlinedTextField(address,{address=it},label={Text("充电器 MAC（可空，按 MBJ_ 名称扫描）")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!state.scanning)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    Button(onClick={withPermission{probe.scan(address)}},enabled=!state.scanning,modifier=Modifier.weight(1f)){Text(if(state.scanning)"扫描中" else "扫描充电器")}
                    OutlinedButton(onClick={withPermission{probe.connect(ChargerDevice("指定充电器",mac,null),retry)}},enabled=direct&&!state.scanning,modifier=Modifier.weight(1f)){Text("按 MAC 连接")}
                }
                state.devices.forEach{device->
                    Card(Modifier.fillMaxWidth()){
                        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){Text(device.name,fontWeight=FontWeight.Bold);Text(device.address+" · "+(device.rssi?:"—")+" dBm",fontSize=12.sp)}
                            TextButton(onClick={withPermission{probe.connect(device,retry)}}){Text("连接")}
                        }
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(retry,{retry=it});Text("断开后最多重连 3 次")}
                if(state.scanning)OutlinedButton(onClick={probe.stop("用户停止扫描")}){Text("停止扫描")}
            }else{
                Button(onClick={probe.stop()},modifier=Modifier.fillMaxWidth()){Text("停止诊断")}
                Text("单次最多5分钟；可短暂切换微信观察。退出本页结束诊断。系统在后台可能暂停连接。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("最后一帧 · 原始十六进制",fontWeight=FontWeight.Bold)
            Text(state.lastHex.ifBlank{"尚未收到数据"},fontFamily=FontFamily.Monospace,fontSize=13.sp)
            OutlinedButton(onClick={pending=probe.report();export.launch("MotoDash-charger-"+System.currentTimeMillis()+".txt")},enabled=pending==null&&state.lines.isNotEmpty(),modifier=Modifier.fillMaxWidth()){Text("导出诊断报告")}
            Text("最近事件",fontWeight=FontWeight.Bold)
            state.lines.asReversed().forEach{Text(it,fontSize=11.sp,fontFamily=FontFamily.Monospace)}
            Text("报告只保留选中设备的地址、状态和原始通知，最多1500条记录；数据未解码，请勿公开分享。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
