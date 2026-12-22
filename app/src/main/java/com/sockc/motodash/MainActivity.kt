package com.sockc.motodash

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

private val mint=Color(0xff39d5a0)
private val bg=Color(0xff101419)
private val panel=Color(0xff1c252e)
class MainActivity:ComponentActivity(){
    private var pendingAction:String?=null;private var pendingAddress:String?=null
    private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val a=pendingAction;val addr=pendingAddress;pendingAction=null;pendingAddress=null
        if(a!=null)send(a,addr)
    }
    private fun start(action:String,address:String?=null){
        val required=mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        if(Build.VERSION.SDK_INT>=31)required+=listOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)
        if(Build.VERSION.SDK_INT>=33)required+=Manifest.permission.POST_NOTIFICATIONS
        if(required.any{checkSelfPermission(it)!=android.content.pm.PackageManager.PERMISSION_GRANTED}){
            pendingAction=action;pendingAddress=address;permissions.launch(required.toTypedArray())
        }else send(action,address)
    }
    private fun send(action:String,address:String?=null){
        val i=Intent(this,MonitorService::class.java).setAction(action).putExtra("address",address)
        if(action==MonitorService.STOP||action==MonitorService.RESET)startService(i) else startForegroundService(i)
    }
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { MaterialTheme(colorScheme=darkColorScheme(primary=mint,background=bg,surface=panel,onSurface=Color.White)){
            val d by MonitorService.data.collectAsState()
            DashboardScreen(d,{start(MonitorService.SCAN)},{start(MonitorService.CONNECT,it)},{send(MonitorService.STOP)},{send(MonitorService.RESET)}, { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) })
        }}
    }
}
private fun fmt(v:Double?,digits:Int=1)=v?.let{String.format(Locale.US,"%.${digits}f",it)}?:"—"
@Composable private fun Metric(name:String,value:String,modifier:Modifier=Modifier,color:Color=Color.White){
    Card(modifier=modifier,colors=CardDefaults.cardColors(containerColor=panel)){Column(Modifier.padding(10.dp)){Text(name,fontSize=12.sp,color=Color(0xffa2b0bc));Text(value,fontSize=21.sp,fontWeight=FontWeight.SemiBold,color=color)}}
}
@Composable private fun DashboardScreen(d:Dashboard,onScan:()->Unit,onConnect:(String)->Unit,onStop:()->Unit,onReset:()->Unit,keepAwake:()->Unit){
    var now by remember{mutableLongStateOf(SystemClock.elapsedRealtime())};LaunchedEffect(Unit){while(true){now=SystemClock.elapsedRealtime();delay(500)}}
    var tab by remember{mutableIntStateOf(0)}
    val b=d.battery?.takeIf{now-d.batteryAt in 0..3000}
    val speed=d.speed?.takeIf{now-d.gpsAt in 0..3000}
    val consumption=if(d.pairedKm>=0.5&&d.wh>0)d.wh/d.pairedKm else null
    val range=if(b!=null&&consumption!=null&&consumption>0) (b.remaining*72*0.9/consumption) else null
    Scaffold(containerColor=bg, bottomBar={NavigationBar(containerColor=panel){
        listOf("仪表","电池","连接").forEachIndexed{i,label->NavigationBarItem(selected=tab==i,onClick={tab=i},icon={Text(listOf("◉","▥","⌁")[i],fontSize=20.sp)},label={Text(label)})}
    }}){inset->
        Column(Modifier.fillMaxSize().padding(inset).padding(12.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){Text("MotoDash",fontSize=23.sp,fontWeight=FontWeight.Bold);Text(if(b!=null)"● BMS 在线" else d.status,color=if(b!=null)mint else Color(0xffe8b775),fontSize=12.sp)}
            if(tab==0){
                Card(colors=CardDefaults.cardColors(containerColor=panel)){Column(Modifier.fillMaxWidth().padding(14.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Text(fmt(speed,0),fontSize=76.sp,fontWeight=FontWeight.Bold)
                    Text("km/h · ${if(speed!=null)"GPS" else d.gpsStatus}",color=Color(0xffa2b0bc))
                    Text(b?.let{fmt(it.power/1000.0,2)+" kW"}?:"— kW",fontSize=36.sp,color=mint,fontWeight=FontWeight.Bold)
                    Text("电池功率 · 正放电 / 负充电",fontSize=12.sp)
                }}
                Card(colors=CardDefaults.cardColors(containerColor=panel)){Column(Modifier.fillMaxWidth().padding(12.dp)){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(b?.let{"${it.soc}%"}?:"— %",fontSize=28.sp,color=mint);Text(b?.let{"${fmt(it.remaining)} / ${fmt(it.capacity)} Ah"}?:"— Ah")}
                    LinearProgressIndicator(progress={((b?.soc?:0)/100f).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth(),color=mint,trackColor=bg)
                }}
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Metric("预计续航",fmt(range,0)+" km",Modifier.weight(1f));Metric("压差",b?.let{"${it.delta} mV"}?:"— mV",Modifier.weight(1f));Metric("MOS 温度",b?.let{"${it.mos} °C"}?:"— °C",Modifier.weight(1f))}
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Metric("总电压",fmt(b?.voltage)+" V",Modifier.weight(1f));Metric("电流",fmt(b?.current)+" A",Modifier.weight(1f));Metric("电耗",fmt(consumption,0)+" Wh/km",Modifier.weight(1f))}
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Metric("本次里程",fmt(d.km,2)+" km",Modifier.weight(1f));Metric("采集放电量",fmt(d.wh/1000,2)+" kWh",Modifier.weight(1f))}
                Text(if(range==null)"累计有效 BMS + GPS 采样之后显示续航" else "续航为估算，仅供参考",fontSize=12.sp,color=Color.Gray)
                if(!d.active)Button(onClick=onScan,modifier=Modifier.fillMaxWidth()){Text("连接蚂蚁保护板")}
            } else if(tab==1){
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Metric("最高单体",b?.cells?.maxOrNull()?.let{"${it} mV"}?:"—",Modifier.weight(1f));Metric("最低单体",b?.cells?.minOrNull()?.let{"${it} mV"}?:"—",Modifier.weight(1f))}
                b?.let{battery->
                    battery.cells.chunked(4).forEachIndexed{row,cells->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){cells.forEachIndexed{col,mv->Metric("#${row*4+col+1}",fmt(mv/1000.0,3)+" V",Modifier.weight(1f),if(mv==battery.cells.minOrNull())Color(0xffffb95c) else if(mv==battery.cells.maxOrNull())mint else Color.White)};repeat(4-cells.size){Spacer(Modifier.weight(1f))}}}
                    Text("温度：MOS ${battery.mos}°C · 均衡 ${battery.balanceTemp}°C")
                    Text(battery.temperatures.mapIndexed{i,v->"T${i+1} ${v}°C"}.joinToString(" · "))
                    Text("充电MOS 状态 ${battery.chargeMos} · 放电MOS 状态 ${battery.dischargeMos}")
                    Text("保护位：0x${battery.protection.toULong().toString(16)} · 告警位：0x${battery.warning.toULong().toString(16)}")
                }?:Text("无实时数据，请连接保护板。")
            }else{
                Text("蚂蚁 BMS · 只读连接",fontWeight=FontWeight.Bold)
                Button(onClick=onScan,modifier=Modifier.fillMaxWidth()){Text("扫描附近设备")}
                d.chosen?.let{addr->OutlinedButton(onClick={onConnect(addr)},modifier=Modifier.fillMaxWidth()){Text("连接上次设备")}}
                d.devices.forEach{device->OutlinedButton(onClick={onConnect(device.address)},modifier=Modifier.fillMaxWidth()){Text("${device.name}   ${device.rssi} dBm")}}
                if(d.active){OutlinedButton(onClick=onStop,modifier=Modifier.fillMaxWidth()){Text("停止监控")};OutlinedButton(onClick=onReset,modifier=Modifier.fillMaxWidth()){Text("清空本次统计")}}
                Text("GPS：${d.gpsStatus}");Text("小牛车速：未接入（当前使用 GPS）")
                Text("仅发送实时读请求，不修改 BMS 参数或控制车辆。首次连接请退出蚂蚁官方 App。",color=Color.Gray,fontSize=12.sp)
                Text("MotoDash V0.1.0 · 固定包名 com.sockc.motodash",fontSize=12.sp,color=Color.Gray)
            }
        }
    }
}
