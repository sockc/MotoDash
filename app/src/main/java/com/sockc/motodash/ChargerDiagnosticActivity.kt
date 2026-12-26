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
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class ChargerDiagnosticActivity:ComponentActivity(){
    private lateinit var probe:ChargerProbe
    private val rootReader=ChargerRootLogReader()
    private var bridgeEnabled by mutableStateOf(false)
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        probe=ChargerProbe(applicationContext)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent{
            val theme=getSharedPreferences("motodash",Context.MODE_PRIVATE).getString("phone_theme","auto")
            val dark=when(theme){"day"->false;"night"->true;else->isSystemInDarkTheme()}
            MaterialTheme(colorScheme=if(dark)darkColorScheme()else lightColorScheme()){
                Surface(Modifier.fillMaxSize()){ChargerDiagnosticScreen(probe,rootReader,bridgeEnabled,{bridgeEnabled=it;if(!it)rootReader.cancel()}){finish()}}
            }
        }
    }
    // A brief app switch is intentional for observing the official client. Five-minute
    // diagnostic deadline still applies. No new foreground service or wake lock.
    override fun onStop(){bridgeEnabled=false;rootReader.cancel();if(::probe.isInitialized&&probe.state.value.ackMode&&probe.state.value.active)probe.stop("握手测试离开前台，已停止");super.onStop()}
    override fun onDestroy(){rootReader.cancel();if(::probe.isInitialized)probe.close();super.onDestroy()}
}

@Composable private fun ChargerDiagnosticScreen(probe:ChargerProbe,rootReader:ChargerRootLogReader,bridgeEnabled:Boolean,onBridge:(Boolean)->Unit,onBack:()->Unit){
    val state by probe.state.collectAsState()
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var address by rememberSaveable{mutableStateOf("")}
    var retry by rememberSaveable{mutableStateOf(true)}
    var ackMode by remember{mutableStateOf(false)}
    var pending by remember{mutableStateOf<String?>(null)}
    var imported by remember{mutableStateOf<ChargerCaptureResult?>(null)}
    var selectedSession by remember{mutableStateOf<Long?>(null)}
    var importing by remember{mutableStateOf(false)}
    var importError by remember{mutableStateOf<String?>(null)}
    var bridgeSnapshot by remember{mutableStateOf<ChargerBridgeStatus.Snapshot?>(null)}
    var bridgeError by remember{mutableStateOf<String?>(null)}
    var bridgeNow by remember{mutableLongStateOf(System.currentTimeMillis())}
    var lastPollOk by remember{mutableStateOf(false)}
    var bridgeConfirm by remember{mutableStateOf(false)}
    LaunchedEffect(bridgeEnabled){
        bridgeSnapshot=null;bridgeError=null;lastPollOk=false
        if(bridgeEnabled){
            val start=android.os.SystemClock.elapsedRealtime()
            while(android.os.SystemClock.elapsedRealtime()-start<600_000L){
                try{
                    val value=withContext(Dispatchers.IO){
                        val raw=rootReader.poll()
                        ChargerBridgeStatus.parse(raw,System.currentTimeMillis())
                    }
                    bridgeSnapshot=value;bridgeError=null;lastPollOk=true
                }catch(e:CancellationException){throw e}
                catch(e:Exception){bridgeError="读取失败：检查 Root 授权与 LSPosed 日志";lastPollOk=false}
                delay(3000)
            }
            onBridge(false)
        }
    }
    LaunchedEffect(bridgeEnabled){
        while(bridgeEnabled){bridgeNow=System.currentTimeMillis();delay(1000)}
    }
    if(bridgeConfirm)AlertDialog(
        onDismissRequest={bridgeConfirm=false},
        title={Text("开启临时微信只读桥接？")},
        text={Text("需要 Root，仅筛选现有 BLE Capture 模块日志，不读取聊天内容、不发送充电指令。退出本页或切到后台即停止，最长10分钟。请先在采集模块开启本次会话并让官方小程序正常连接。")},
        confirmButton={TextButton(onClick={bridgeConfirm=false;onBridge(true)}){Text("开启")}},
        dismissButton={TextButton(onClick={bridgeConfirm=false}){Text("取消")}}
    )
    val importCapture=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)scope.launch{
            importing=true;importError=null;imported=null;selectedSession=null
            val result=withContext(Dispatchers.IO){
                runCatching{context.contentResolver.openInputStream(uri)?.use{ChargerCaptureImport.read(it)}?:error("无法打开文件")}
            }
            result.onSuccess{value->imported=value;selectedSession=value.sessions.firstOrNull()?.sessionMs}
                .onFailure{importError=if(it is IllegalArgumentException)it.message?:"文件格式错误" else "读取失败"}
            importing=false
        }
    }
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
                Text("RC5",fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
            }
            Text("微信实时只读桥接",fontWeight=FontWeight.SemiBold)
            Text("依赖官方小程序与 BLE Capture 采集模块，非独立蓝牙连接。停止更新后自动标记历史，不写入统计。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(bridgeEnabled){
                OutlinedButton(onClick={onBridge(false)},modifier=Modifier.fillMaxWidth()){Text("停止桥接")}
                val fresh=lastPollOk&&ChargerBridgeStatus.isFresh(bridgeSnapshot,bridgeNow)
                bridgeError?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
                Text(if(fresh)"实时 · 微信桥接" else "等待新状态 / 已停止更新",fontWeight=FontWeight.Bold)
                bridgeSnapshot?.reading?.let{r->ChargerReadingCard(r,if(fresh)"实时 · 微信桥接" else "最后快照 · 非实时")}
                bridgeSnapshot?.let{Text("当前日志窗口有效状态 ${it.count} 条",fontSize=12.sp)}
            }else{
                Button(onClick={bridgeConfirm=true},enabled=!state.active&&!state.scanning,modifier=Modifier.fillMaxWidth()){Text("启动微信只读桥接（Root）")}
            }
            HorizontalDivider()
            Text("充电器数据 · 抓包导入",fontWeight=FontWeight.SemiBold)
            Text("MLC-CS2600-PFC 已验证电压、电流、累计充入Ah、双温度及阶段。导入结果为历史快照，不是实时连接；不会保存至骑行或充电统计。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick={importCapture.launch(arrayOf("*/*"))},enabled=!importing,modifier=Modifier.fillMaxWidth()){Text(if(importing)"解析中..." else "导入 BLE Capture 日志")}
            importError?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            imported?.let{result->
                Text("会话 ${result.sessions.size} · 重复 ${result.duplicates} · 冲突 ${result.conflicts} · 无效行 ${result.malformed}",fontSize=12.sp)
                if(result.sessions.isEmpty())Text("未找到有效 BLE Capture 记录。",color=MaterialTheme.colorScheme.error)
                result.sessions.take(20).forEach{session->
                    TextButton(onClick={selectedSession=session.sessionMs}){
                        Text((if(selectedSession==session.sessionMs)"✓ " else "")+chargerTime(session.sessionMs)+" · 状态 ${session.statusCount} 条")
                    }
                }
                result.sessions.find{it.sessionMs==selectedSession}?.let{session->
                    Card(Modifier.fillMaxWidth()){
                        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            val h=session.handshake
                            Text("握手证据 · 历史记录",fontWeight=FontWeight.Bold)
                            Text("首段 136 B：${h.firstCompleted}/${h.starts} 次")
                            Text("官方客户端响应 100 B：${h.responseCompleted} 次")
                            Text("后续 1 B 报文（含传输确认）：${h.followupCompleted} 次")
                            Text("同一连续记录中后续有效状态：${h.statusAfterFollowup} 条")
                            Text("只确认报文结构和顺序，不代表认证算法已知；不显示、保存或重放不透明载荷。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("唯一报文 ${session.uniqueFrames} · CRC通过 ${session.crcOk} · 拒绝/不完整 ${session.rejected}",fontSize=12.sp)
                    session.recent.lastOrNull()?.let{ChargerReadingCard(it,"历史快照 · 非实时")}
                        ?:Text("该会话没有通过校验的完整实时状态。")
                    if(session.recent.isNotEmpty()){
                        Text("最近 ${session.recent.size} 条状态",fontWeight=FontWeight.Bold)
                        session.recent.asReversed().forEach{r->
                            Text(chargerTime(r.wallMs)+"  "+chargerFormat(r.voltageV,2)+" V · "+chargerFormat(r.currentA,2)+" A · "+chargerFormat(r.chargedAh,2)+" Ah",fontSize=12.sp)
                        }
                    }
                }
                TextButton(onClick={imported=null;selectedSession=null}){Text("清除导入结果")}
            }
            HorizontalDivider()
            Text("独立连接诊断 · AE30 / AE02",fontWeight=FontWeight.SemiBold)
            Text("默认仅订阅通知。可显式选择握手传输确认测试，最多发送两次固定 ACK，不发送业务指令、认证数据或充电参数。请停车、停止充电后测试。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(state.phase,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
                    state.target?.let{Text(it.name+" · "+it.address,fontSize=12.sp)}
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Column(Modifier.weight(1f)){Text(state.notifications.toString(),fontSize=24.sp);Text("通知次数",fontSize=11.sp)}
                        Column(Modifier.weight(1f)){Text(state.bytes.toString(),fontSize=24.sp);Text("接收字节",fontSize=11.sp)}
                        Column(Modifier.weight(1f)){Text(state.attempt.toString(),fontSize=24.sp);Text("连接尝试",fontSize=11.sp)}
                    }
                    if(state.ackMode){
                        Text("握手首段 ${state.handshakeBytes}/136 B · ACK 提交 ${state.ackSubmitted}/2 · 回调 ${state.ackCallbacks}",fontSize=13.sp)
                        Text(if(state.handshakeComplete)"首段接收完整 · 独立认证尚未完成" else "首段尚未完整",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    state.lastDisconnect?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.error)}
                }
            }
            if(!state.active){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(ackMode,{ackMode=it},enabled=!state.scanning&&!bridgeEnabled)
                    Text("握手传输确认（非认证）")
                }
                if(ackMode)Text("先退出微信充电器小程序，确认充电器停止输出充电并保持通电。单次最多30秒，无自动重连，退出前台即停止。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(address,{address=it},label={Text("充电器 MAC（可空，按 MBJ_ 名称扫描）")},singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!state.scanning)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    Button(onClick={withPermission{probe.scan(address)}},enabled=!state.scanning&&!bridgeEnabled,modifier=Modifier.weight(1f)){Text(if(state.scanning)"扫描中" else "扫描充电器")}
                    OutlinedButton(onClick={withPermission{probe.connect(ChargerDevice("指定充电器",mac,null),retry,ackMode)}},enabled=direct&&!state.scanning&&!bridgeEnabled,modifier=Modifier.weight(1f)){Text(if(ackMode)"按 MAC 测试握手" else "按 MAC 连接")}
                }
                state.devices.forEach{device->
                    Card(Modifier.fillMaxWidth()){
                        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f)){Text(device.name,fontWeight=FontWeight.Bold);Text(device.address+" · "+(device.rssi?:"—")+" dBm",fontSize=12.sp)}
                            TextButton(onClick={withPermission{probe.connect(device,retry,ackMode)}},enabled=!bridgeEnabled){Text(if(ackMode)"测试握手" else "连接")}
                        }
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(retry&&!ackMode,{retry=it},enabled=!ackMode);Text("断开后最多重连 3 次")}
                if(state.scanning)OutlinedButton(onClick={probe.stop("用户停止扫描")}){Text("停止扫描")}
            }else{
                Button(onClick={probe.stop()},modifier=Modifier.fillMaxWidth()){Text("停止诊断")}
                Text(if(state.ackMode)"握手测试最多30秒；退出前台立即结束。" else "单次最多5分钟；可短暂切换微信观察。退出本页结束诊断。系统在后台可能暂停连接。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.reading?.let{ChargerReadingCard(it,"最近收到 · 不保证实时")}
            Text("本次连接完整CRC通过 ${state.crcOk} · 拒绝 ${state.rejectedFrames}",fontSize=12.sp)
            Text("独立握手尚未实现；没有有效状态时不显示估算值。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if(state.ackMode)"最后一帧 · 握手诊断摘要" else "最后一帧 · 原始十六进制",fontWeight=FontWeight.Bold)
            Text(state.lastHex.ifBlank{"尚未收到数据"},fontFamily=FontFamily.Monospace,fontSize=13.sp)
            OutlinedButton(onClick={pending=probe.report();export.launch("MotoDash-charger-"+System.currentTimeMillis()+".txt")},enabled=pending==null&&state.lines.isNotEmpty(),modifier=Modifier.fillMaxWidth()){Text("导出诊断报告")}
            Text("最近事件",fontWeight=FontWeight.Bold)
            state.lines.asReversed().forEach{Text(it,fontSize=11.sp,fontFamily=FontFamily.Monospace)}
            Text("报告只保留选中设备的地址、状态和原始通知，最多1500条记录；包含原始协议数据，请勿公开分享。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun chargerTime(ms:Long):String=java.text.SimpleDateFormat("MM-dd HH:mm:ss",Locale.ROOT).format(java.util.Date(ms))
private fun chargerFormat(v:Double,digits:Int):String=String.format(Locale.ROOT,"%."+digits+"f",v)
@Composable private fun ChargerReadingCard(r:ChargerReading,label:String){
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(label,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
            Text(chargerTime(r.wallMs),fontSize=12.sp)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Column(Modifier.weight(1f)){Text("充电电压");Text(chargerFormat(r.voltageV,2)+" V",fontSize=24.sp,fontWeight=FontWeight.Bold)}
                Column(Modifier.weight(1f)){Text("充电电流");Text(chargerFormat(r.currentA,2)+" A",fontSize=24.sp,fontWeight=FontWeight.Bold)}
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Column(Modifier.weight(1f)){Text("计算功率");Text(chargerFormat(r.powerW,1)+" W",fontSize=20.sp)}
                Column(Modifier.weight(1f)){Text("累计充入");Text(chargerFormat(r.chargedAh,2)+" Ah",fontSize=20.sp)}
            }
            Text("设备温度 ${r.temperature1}/${r.temperature2} °C · 阶段 ${r.phase}/${r.phases}",fontSize=14.sp)
        }
    }
}
