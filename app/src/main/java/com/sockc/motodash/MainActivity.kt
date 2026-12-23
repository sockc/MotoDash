package com.sockc.motodash

import android.Manifest
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.os.PersistableBundle
import android.widget.Toast
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

private val mint=Color(0xff39d5a0)
private val blue=Color(0xff64a8ff)
private val bg=Color(0xff101419)
private val panel=Color(0xff1b242d)
private val muted=Color(0xffa2b0bc)
private val amber=Color(0xffffb95c)

class MainActivity:ComponentActivity(){
    private var pendingAction:String?=null
    private var pendingAddress:String?=null
    private val prefs get()=getSharedPreferences("motodash",MODE_PRIVATE)
    private fun requiredBluetooth()=if(Build.VERSION.SDK_INT>=31)
        listOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun bluetoothGranted()=requiredBluetooth().all{checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED}
    private val permissions=registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val a=pendingAction; val addr=pendingAddress;pendingAction=null;pendingAddress=null
        if(a!=null&&bluetoothGranted())send(a,addr)
    }
    private fun start(action:String,address:String?=null){
        val required=mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        if(Build.VERSION.SDK_INT>=31)required+=requiredBluetooth()
        if(Build.VERSION.SDK_INT>=33)required+=Manifest.permission.POST_NOTIFICATIONS
        if(required.any{checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}){
            pendingAction=action;pendingAddress=address;permissions.launch(required.toTypedArray())
        }else send(action,address)
    }
    private fun send(action:String,address:String?=null){
        val vehicle=action.startsWith("vehicle.")
        val target=if(vehicle)VehicleProbeService::class.java else MonitorService::class.java
        val i=Intent(this,target).setAction(action).putExtra("address",address).putExtra("characteristic",address)
        val needsForeground=if(vehicle)action==VehicleProbeService.SCAN||action==VehicleProbeService.CONNECT
            else action !in listOf(MonitorService.STOP,MonitorService.RESET,MonitorService.LOG_READ,MonitorService.LOG_STOP)
        if(needsForeground)startForegroundService(i) else startService(i)
    }
    private fun loadSettings()=DashboardSettings.restore(prefs.getString("metric_order",null),prefs.getString("metric_hidden",null),prefs.getBoolean("auto_connect",true),prefs.getBoolean("stay_awake",true))
    private fun saveSettings(s:DashboardSettings){
        prefs.edit().putString("metric_order",s.order.joinToString(","){it.name}).putString("metric_hidden",s.hidden.joinToString(","){it.name}).putBoolean("auto_connect",s.autoConnect).putBoolean("stay_awake",s.keepAwake).apply()
        if(s.keepAwake)window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val initial=loadSettings()
        saveSettings(initial)
        val savedAddress=prefs.getString("address",null)
        MonitorService.data.value=MonitorService.data.value.copy(chosen=savedAddress)
        if(savedInstanceState==null&&initial.autoConnect&&savedAddress!=null&&!MonitorService.data.value.active&&bluetoothGranted()){
            send(MonitorService.CONNECT,savedAddress)
        }
        setContent {
            var settings by remember{mutableStateOf(initial)}
            MaterialTheme(colorScheme=darkColorScheme(primary=mint,background=bg,surface=panel,onSurface=Color.White)){
                val d by MonitorService.data.collectAsState()
                val vehicle by VehicleProbeService.state.collectAsState()
                DashboardScreen(d,vehicle,settings,{settings=it;saveSettings(it)},
                    {start(MonitorService.SCAN)},{start(MonitorService.CONNECT,it)},
                    {send(MonitorService.STOP)},{send(MonitorService.RESET)},
                    {send(MonitorService.LOG_READ,it.toString())},{send(MonitorService.LOG_STOP)},
                    {action,arg->if(action==VehicleProbeService.SCAN||action==VehicleProbeService.CONNECT)start(action,arg) else send(action,arg)},
                    {runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/sockc/MotoDash/releases/latest")))}})
            }
        }
    }
}
private fun fmt(v:Double?,digits:Int=1)=v?.let{String.format(Locale.US,"%."+digits+"f",it)}?:"—"
private fun batteryMode(b:Battery?)=when {
    b==null -> "未连接"
    b.power< -20 -> "充电"
    b.power>20 -> "放电"
    else -> "待机"
}
private data class Metrics(val b:Battery?,val speed:Double?,val d:Dashboard){
    val consumption=if(d.pairedKm>=0.5&&d.wh>0)d.wh/d.pairedKm else null
    val range=if(b!=null&&consumption!=null&&consumption>0)b.remaining*72*0.9/consumption else null
    fun display(metric:DashMetric)=when(metric){
        DashMetric.RANGE -> fmt(range,0)+" km"
        DashMetric.DELTA -> (b?.delta?.toString()?:"—")+" mV"
        DashMetric.MOS -> (b?.mos?.toString()?:"—")+" °C"
        DashMetric.VOLTAGE -> fmt(b?.voltage,2)+" V"
        DashMetric.CURRENT -> fmt(b?.current)+" A"
        DashMetric.CONSUMPTION -> fmt(consumption,0)+" Wh/km"
        DashMetric.DISTANCE -> fmt(d.km,2)+" km"
        DashMetric.ENERGY -> fmt(d.wh/1000,2)+" kWh"
    }
}
@Composable private fun Metric(name:String,value:String,modifier:Modifier=Modifier,color:Color=Color.White){
    Card(modifier=modifier,colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.padding(horizontal=10.dp,vertical=9.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(name,fontSize=12.sp,color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(value,fontSize=if(value.length>9)15.sp else 19.sp,fontWeight=FontWeight.SemiBold,color=color,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}
@Composable private fun Gauge(title:String,value:String,unit:String,ratio:Float?,color:Color,modifier:Modifier=Modifier,compact:Boolean=false){
    Card(modifier=modifier,colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally){
            Text(title,color=muted,fontSize=12.sp)
            Box(Modifier.fillMaxWidth().height(if(compact)88.dp else 110.dp),contentAlignment=Alignment.BottomCenter){
                Canvas(Modifier.fillMaxWidth().height(if(compact)82.dp else 104.dp)){
                    val w=size.width.coerceAtMost(size.height*1.85f)
                    val h=w
                    val top=(size.height-h/2f).coerceAtLeast(0f)
                    val l=(size.width-w)/2f
                    val inset=6.dp.toPx()
                    val origin=Offset(l+inset,top+inset)
                    val extent=Size(w-inset*2,h-inset*2)
                    val stroke=Stroke(5.dp.toPx(),cap=StrokeCap.Round)
                    drawArc(Color(0xff34434d),180f,180f,false,origin,extent,style=stroke)
                    if(ratio!=null)drawArc(color,180f,180f*ratio.coerceIn(0f,1f),false,origin,extent,style=stroke)
                }
                Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.padding(bottom=5.dp)){
                    Text(value,fontSize=if(compact)31.sp else 42.sp,fontWeight=FontWeight.Bold,color=color,maxLines=1)
                    Text(unit,fontSize=12.sp,color=muted)
                }
            }
        }
    }
}
@Composable private fun GaugePair(m:Metrics,compact:Boolean){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Gauge("实时速度 · GPS",fmt(m.speed,0),"km/h",m.speed?.div(120.0)?.toFloat(),Color.White,Modifier.weight(1f),compact)
        Gauge("电池功率 · "+batteryMode(m.b),fmt(m.b?.power?.div(1000.0),2),"kW",m.b?.let{abs(it.power)/10000f},mint,Modifier.weight(1f),compact)
    }
}
@Composable private fun BatteryStrip(b:Battery?){
    Card(colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                Text(b?.let{it.soc.toString()+"%"}?:"— %",fontSize=26.sp,fontWeight=FontWeight.Bold,color=mint)
                Text(b?.let{fmt(it.remaining)+" / "+fmt(it.capacity)+" Ah"}?:"— Ah",fontSize=14.sp)
            }
            if(b!=null)LinearProgressIndicator(progress={b.soc/100f},modifier=Modifier.fillMaxWidth(),color=mint,trackColor=bg)
            else Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0xff34434d)))
        }
    }
}
@Composable private fun MetricGrid(m:Metrics,settings:DashboardSettings,columns:Int){
    settings.visible.chunked(columns).forEach { metrics ->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            metrics.forEach{v->Metric(v.title,m.display(v),Modifier.weight(1f),if(v==DashMetric.DELTA&&m.b!=null)mint else Color.White)}
            repeat(columns-metrics.size){Spacer(Modifier.weight(1f))}
        }
    }
}
@Composable private fun DashboardPanel(m:Metrics,settings:DashboardSettings,wide:Boolean,onConnect:()->Unit){
    val b=m.b
    if(wide){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                GaugePair(m,true);BatteryStrip(b)
                if(!m.d.active)Button(onClick=onConnect,modifier=Modifier.fillMaxWidth()){Text("连接保护板")}
            }
            Column(Modifier.weight(1.08f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                MetricGrid(m,settings,2)
            }
        }
    }else{
        GaugePair(m,false);BatteryStrip(b);MetricGrid(m,settings,3)
        if(!m.d.active)Button(onClick=onConnect,modifier=Modifier.fillMaxWidth()){Text("连接保护板")}
    }
    if(b!=null && b.protection!=0L)Text("BMS 报告保护状态，请停车核对原始设备信息",color=amber,fontSize=13.sp)
    Text(if(m.range==null)"需累计有效 BMS + GPS 数据才能估算续航" else "预计续航仅供参考 · 以实际车辆状态为准",color=muted,fontSize=11.sp)
}
@Composable private fun BatteryPanel(b:Battery?,wide:Boolean){
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Metric("最高单体",b?.cells?.maxOrNull()?.let{fmt(it/1000.0,3)+" V"}?:"—",Modifier.weight(1f))
        Metric("最低单体",b?.cells?.minOrNull()?.let{fmt(it/1000.0,3)+" V"}?:"—",Modifier.weight(1f))
        Metric("压差",b?.let{it.delta.toString()+" mV"}?:"—",Modifier.weight(1f),mint)
    }
    if(b==null){Text("无实时数据，请连接保护板。",color=muted);return}
    val cols=if(wide)5 else 4
    b.cells.chunked(cols).forEachIndexed{row,cells->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            cells.forEachIndexed{col,mv->Metric("#"+(row*cols+col+1),fmt(mv/1000.0,3)+" V",Modifier.weight(1f),if(mv==b.cells.minOrNull())amber else if(mv==b.cells.maxOrNull())mint else Color.White)}
            repeat(cols-cells.size){Spacer(Modifier.weight(1f))}
        }
    }
    Text("MOS "+b.mos+"°C · 均衡 "+b.balanceTemp+"°C")
    Text(b.temperatures.mapIndexed{i,v->"T"+(i+1)+" "+v+"°C"}.joinToString(" · "))
    Text("充电MOS 状态 "+b.chargeMos+" · 放电MOS 状态 "+b.dischargeMos)
    Text("保护位：0x"+b.protection.toULong().toString(16)+" · 告警位：0x"+b.warning.toULong().toString(16),fontSize=12.sp,color=if(b.protection!=0L)amber else muted)
}
@Composable private fun TrendChart(title:String,unit:String,points:List<LivePoint>,value:(LivePoint)->Double?,color:Color,now:Long){
    val start=(now-LiveHistory.WINDOW_MS).coerceAtLeast(0)
    val data=points.filter{it.at in start..now}
    val vals=data.mapNotNull(value)
    val lowest=vals.minOrNull()
    val highest=vals.maxOrNull()
    Card(colors=CardDefaults.cardColors(containerColor=panel)){
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text(title,fontWeight=FontWeight.SemiBold)
                Text(fmt(data.lastOrNull()?.let(value),2)+" "+unit,color=color)
            }
            if(lowest==null||highest==null){Box(Modifier.fillMaxWidth().height(90.dp),contentAlignment=Alignment.Center){Text("等待实时数据",color=muted)}}
            else {
                val span=(highest-lowest).coerceAtLeast(0.1)
                val lo=lowest-span*0.10
                val hi=highest+span*0.10
                Text(fmt(highest,2)+" "+unit,color=muted,fontSize=11.sp)
                Canvas(Modifier.fillMaxWidth().height(90.dp)){
                    repeat(4){i->val y=size.height*i/3f;drawLine(Color(0xff34434d),Offset(0f,y),Offset(size.width,y),1.dp.toPx())}
                    fun xy(p:LivePoint,v:Double)=Offset(((p.at-start).toDouble()/LiveHistory.WINDOW_MS*size.width).toFloat(),((hi-v)/(hi-lo)*size.height).toFloat())
                    for(i in 1 until data.size){
                        val a=data[i-1];val b=data[i];val av=value(a);val bv=value(b)
                        if(av!=null&&bv!=null&&b.at-a.at<=2500L)drawLine(color,xy(a,av),xy(b,bv),2.dp.toPx(),cap=StrokeCap.Round)
                    }
                    data.lastOrNull()?.let{p->value(p)?.let{drawCircle(color,3.dp.toPx(),xy(p,it))}}
                }
                Text(fmt(lowest,2)+" "+unit,color=muted,fontSize=11.sp)
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("2 分钟前",fontSize=10.sp,color=muted);Text("现在",fontSize=10.sp,color=muted)}
        }
    }
}
@Composable private fun Trends(d:Dashboard,now:Long,wide:Boolean){
    Text("最近 2 分钟 · 实时数据，断开时留空",fontSize=12.sp,color=muted)
    if(wide){
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){TrendChart("速度","km/h",d.history,{it.speed},blue,now);TrendChart("电压","V",d.history,{it.voltage},amber,now)}
            Column(Modifier.weight(1f)){TrendChart("电池功率","kW",d.history,{it.power},mint,now)}
        }
    } else {
        TrendChart("速度","km/h",d.history,{it.speed},blue,now)
        TrendChart("电池功率","kW",d.history,{it.power},mint,now)
        TrendChart("电压","V",d.history,{it.voltage},amber,now)
    }
}
@Composable private fun SettingsPanel(s:DashboardSettings,update:(DashboardSettings)->Unit,openRelease:()->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("启动时自动连接");Text("仅已保存设备，需已有蓝牙权限",fontSize=12.sp,color=muted)};Switch(s.autoConnect,{update(s.copy(autoConnect=it))})}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("屏幕常亮",Modifier.weight(1f));Switch(s.keepAwake,{update(s.copy(keepAwake=it))})}
    HorizontalDivider()
    Text("仪表显示项目",fontWeight=FontWeight.Bold)
    Text("速度、功率、电量固定显示；其他项目可隐藏、排序。",fontSize=12.sp,color=muted)
    s.order.forEachIndexed{i,metric->
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Checkbox(metric !in s.hidden,{update(s.toggle(metric))})
            Text(metric.title,Modifier.weight(1f))
            TextButton({update(s.move(metric,-1))},enabled=i>0){Text("↑")}
            TextButton({update(s.move(metric,1))},enabled=i<s.order.lastIndex){Text("↓")}
        }
    }
    OutlinedButton({update(s.copy(order=DashMetric.entries.toList(),hidden=emptySet()))},modifier=Modifier.fillMaxWidth()){Text("恢复默认仪表布局")}
    OutlinedButton(openRelease,modifier=Modifier.fillMaxWidth()){Text("查看 GitHub 最新版本")}
    Text("MotoDash V0.4.0",fontSize=12.sp,color=muted)
}
@Composable private fun ConnectionPanel(d:Dashboard,onScan:()->Unit,onConnect:(String)->Unit,onStop:()->Unit,onReset:()->Unit){
    Text("蚂蚁 BMS · 只读连接",fontWeight=FontWeight.Bold)
    Button(onClick=onScan,modifier=Modifier.fillMaxWidth()){Text("扫描附近设备")}
    d.chosen?.let{addr->OutlinedButton(onClick={onConnect(addr)},modifier=Modifier.fillMaxWidth()){Text("连接上次设备")}}
    d.devices.forEach{device->OutlinedButton(onClick={onConnect(device.address)},modifier=Modifier.fillMaxWidth()){Text(device.name+"   "+device.rssi+" dBm")}}
    if(d.active){OutlinedButton(onClick=onStop,modifier=Modifier.fillMaxWidth()){Text("停止监控")};OutlinedButton(onClick=onReset,modifier=Modifier.fillMaxWidth()){Text("清空本次统计及曲线")}}
    Text("GPS："+d.gpsStatus)
    Text("速度来源：GPS（小牛车速尚未验证）")
    Text("仅发送实时及日志读请求，不修改 BMS 参数或控制车辆。首次连接请退出蚂蚁官方 App。",color=muted,fontSize=12.sp)
}
@Composable private fun VehiclePanel(v:VehicleState,action:(String,String?)->Unit){
    val context=LocalContext.current
    var expanded by rememberSaveable{mutableStateOf(false)}
    Text("小牛车辆 · BLE 只读诊断",fontWeight=FontWeight.Bold)
    Text(v.status,color=if(v.connected)mint else muted,fontSize=13.sp)
    Text("请在停车时操作。首次测试请暂时退出小牛官方 App；BMS 连接保持不变。",color=muted,fontSize=12.sp)
    Button(onClick={action(VehicleProbeService.SCAN,null)},modifier=Modifier.fillMaxWidth()){Text("扫描小牛车辆")}
    v.devices.forEach{d->
        OutlinedButton(onClick={action(VehicleProbeService.CONNECT,d.address)},enabled=!v.discovering,modifier=Modifier.fillMaxWidth()){
            Text(d.name+" · "+d.rssi+" dBm"+if(d.address==v.selectedAddress)" · 当前选择" else "")
        }
    }
    if(v.active)OutlinedButton(onClick={action(VehicleProbeService.STOP,null)},modifier=Modifier.fillMaxWidth()){Text("断开小牛（不停止 BMS）")}
    if(v.characteristics.isNotEmpty()){
        Text("发现 "+v.characteristics.size+" 个特征 · 车速仍使用 GPS",color=muted,fontSize=12.sp)
        TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起 GATT 详情" else "查看全部 GATT 特征")}
        val rows=if(expanded)v.characteristics else v.characteristics.filter{it.notify||it.indicate}
        rows.forEach{c->
            Card(colors=CardDefaults.cardColors(containerColor=panel)){
                Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Text(c.uuid,fontSize=11.sp,fontWeight=FontWeight.Medium)
                    Text("服务 "+c.service,fontSize=10.sp,color=muted)
                    Text(c.label,fontSize=11.sp,color=muted)
                    if(v.connected&&(c.notify||c.indicate)){
                        if(v.subscribed==c.key)OutlinedButton(onClick={action(VehicleProbeService.UNSUBSCRIBE,null)},enabled=!v.pending){Text("停止监听")}
                        else OutlinedButton(onClick={action(VehicleProbeService.SUBSCRIBE,c.key)},enabled=v.subscribed==null&&!v.pending){Text("被动监听")}
                    }
                }
            }
        }
        if(rows.isEmpty())Text("未发现可被动监听的特征，可展开全部 GATT 详情。",color=muted,fontSize=12.sp)
        Text("已接收 "+v.received+" 帧 · 保留最近 "+v.frames.size+" 帧",fontSize=13.sp)
        v.frames.takeLast(4).asReversed().forEach{f->
            Text("+"+f.elapsedMs+"ms · "+f.length+" B · GPS "+fmt(f.gpsKmh,1)+" km/h",fontSize=11.sp,color=muted)
            Text(f.hex.take(96)+if(f.hex.length>96)"…" else "",fontSize=12.sp)
        }
        OutlinedButton(onClick={
            val clip=ClipData.newPlainText("MotoDash 本地车辆诊断",VehicleDiagnostics.report(v))
            if(Build.VERSION.SDK_INT>=33)clip.description.extras=PersistableBundle().apply{putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true)}
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            Toast.makeText(context,"诊断已复制，请检查隐私信息后分享",Toast.LENGTH_SHORT).show()
        },modifier=Modifier.fillMaxWidth()){Text("复制诊断报告")}
        OutlinedButton(onClick={action(VehicleProbeService.CLEAR,null)},modifier=Modifier.fillMaxWidth()){Text("清空监听数据")}
        Text("仅建立连接、发现服务及订阅标准通知描述符。不会发送车辆数据写指令。原始通知可能含私人信息，仅在本机保存，复制前请检查。",color=muted,fontSize=11.sp)
    }
}

@Composable private fun DashboardScreen(d:Dashboard,vehicle:VehicleState,settings:DashboardSettings,update:(DashboardSettings)->Unit,onScan:()->Unit,onConnect:(String)->Unit,onStop:()->Unit,onReset:()->Unit,onReadLogs:(Int)->Unit,onStopLogs:()->Unit,onVehicle:(String,String?)->Unit,openRelease:()->Unit){
    var now by remember{mutableLongStateOf(SystemClock.elapsedRealtime())}
    LaunchedEffect(Unit){while(true){now=SystemClock.elapsedRealtime();delay(500)}}
    var tab by rememberSaveable{mutableIntStateOf(0)}
    val displayNow=maxOf(now,SystemClock.elapsedRealtime())
    val b=d.battery?.takeIf{LiveHistory.fresh(displayNow,d.batteryAt)}
    val speed=d.speed?.takeIf{LiveHistory.fresh(displayNow,d.gpsAt)}
    val m=Metrics(b,speed,d)
    val conf=LocalConfiguration.current
    val wide=conf.screenWidthDp>=600&&conf.screenWidthDp>conf.screenHeightDp
    val labels=listOf("仪表","电池","曲线","连接","设置")
    var logTab by rememberSaveable{mutableStateOf(false)}
    val symbols=listOf("◉","▥","∿","⌁","⚙")
    Scaffold(containerColor=bg,bottomBar={if(!wide)NavigationBar(containerColor=panel){
        labels.forEachIndexed{i,label->NavigationBarItem(selected=tab==i,onClick={tab=i},icon={Text(symbols[i],fontSize=20.sp)},label={Text(label,fontSize=11.sp)})}
    }}){inset->
        Row(Modifier.fillMaxSize().padding(inset)){
            if(wide)NavigationRail(containerColor=panel){labels.forEachIndexed{i,label->NavigationRailItem(selected=tab==i,onClick={tab=i},icon={Text(symbols[i],fontSize=18.sp)},label={Text(label,fontSize=10.sp)})}}
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal=12.dp,vertical=8.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                    Text("MotoDash",fontSize=21.sp,fontWeight=FontWeight.Bold)
                    Text(if(b!=null)"● BMS 在线 · "+batteryMode(b) else d.status,color=if(b!=null)mint else amber,fontSize=12.sp)
                }
                when(tab){
                    0->DashboardPanel(m,settings,wide,{tab=3;onScan()})
                    1->{
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            FilterChip(selected=!logTab,onClick={logTab=false},label={Text("实时电池")})
                            FilterChip(selected=logTab,onClick={logTab=true},label={Text("BMS 历史")})
                        }
                        if(logTab)AntLogPanel(d.logs,b!=null,onReadLogs,onStopLogs) else BatteryPanel(b,wide)
                    }
                    2->Trends(d,displayNow,wide)
                    3->{ConnectionPanel(d,onScan,onConnect,onStop,onReset);HorizontalDivider();VehiclePanel(vehicle,onVehicle)}
                    4->SettingsPanel(settings,update,openRelease)
                }
            }
        }
    }
}

@Composable private fun AntLogPanel(page:AntLogPage,online:Boolean,read:(Int)->Unit,stop:()->Unit){
    val context=LocalContext.current
    var indexText by rememberSaveable{mutableStateOf("1")}
    val index=indexText.toIntOrNull()?.takeIf{it in 1..65535}
    Text("保护板系统日志",fontWeight=FontWeight.Bold)
    Text("停车后读取。每次最多 20 条，按 BMS 序号显示；历史时间为累计运行时间。",fontSize=12.sp,color=muted)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedTextField(value=indexText,onValueChange={if(it.length<=5&&it.all{c->c.isDigit()})indexText=it},label={Text("起始序号")},singleLine=true,enabled=!page.running,modifier=Modifier.weight(1f))
        if(page.running)OutlinedButton(onClick=stop){Text("停止")}
        else Button(onClick={index?.let(read)},enabled=online&&index!=null){Text("读取")}
    }
    Text(page.status+" · 已读取 "+page.rows.size+" / "+(page.limit-page.start+1),fontSize=12.sp,color=if(page.running)mint else muted)
    if(!online)Text("尚无实时连接，当前页面只显示已读取记录。",fontSize=12.sp,color=amber)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedButton(onClick={val n=(page.start-20).coerceAtLeast(1);indexText=n.toString();read(n)},enabled=online&&!page.running&&page.start>1,modifier=Modifier.weight(1f)){Text("上一页")}
        OutlinedButton(onClick={indexText=page.next.toString();read(page.next)},enabled=online&&!page.running&&page.rows.isNotEmpty()&&page.next<=65535,modifier=Modifier.weight(1f)){Text("继续读取")}
    }
    if(page.rows.isNotEmpty()){
        OutlinedButton(onClick={
            val clip=ClipData.newPlainText("MotoDash BMS 历史",page.rows.joinToString("\n\n"){it.report()})
            if(Build.VERSION.SDK_INT>=33)clip.description.extras=PersistableBundle().apply{putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true)}
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            Toast.makeText(context,"已复制本页日志",Toast.LENGTH_SHORT).show()
        },modifier=Modifier.fillMaxWidth()){Text("复制本页日志")}
    }
    page.rows.forEach{log->
        Card(colors=CardDefaults.cardColors(containerColor=panel)){
            Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text("#"+log.index+"  "+log.title,fontWeight=FontWeight.SemiBold)
                Text("运行 "+log.runtime+" · 事件 "+log.event,fontSize=11.sp,color=muted)
                log.values.chunked(2).forEach{pair->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        pair.forEach{v->Text(v.label+" "+v.display(),modifier=Modifier.weight(1f),fontSize=13.sp)}
                        if(pair.size==1)Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
    Text("当前仅本机内存保留本页；切换页前可复制，不上传、不清除保护板记录。固件兼容性待真机验证。",fontSize=11.sp,color=muted)
}
