package com.sockc.motodash

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable fun Rc4RideSettings(){
    val c=LocalContext.current
    val p=remember(c){c.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    var speed by remember{mutableStateOf(SpeedMode.parse(p.getString("speed_mode",null)))}
    var mode by remember{mutableStateOf(RecordMode.parse(p.getString("record_mode",null)))}
    var gps by remember{mutableStateOf(GpsMode.parse(p.getString("gps_mode",null)))}
    val d by MonitorService.data.collectAsState()
    val manual by MonitorService.manualRide.collectAsState()
    Text("定位与省电",fontWeight=FontWeight.Bold)
    GpsMode.entries.chunked(2).forEach{modes->
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
            modes.forEach{m->FilterChip(selected=gps==m,onClick={gps=m;p.edit().putString("gps_mode",m.name).apply()},label={Text(m.label)})}
        }
    }
    UiHelp(when(gps){
        GpsMode.SMART->"车机或有效 BMS 连接时按需定位，原车速度优先；仅打开手机查看离线数据不启动定位。停车及确认充电时休眠。"
        GpsMode.AA_ONLY->"仅 Android Auto 连接时定位；无车机时不记录 GPS 骑行里程。"
        GpsMode.CONTINUOUS->"监控期间持续请求定位，耗电较高。"
        GpsMode.BATTERY_ONLY->"停止定位；原车速度可用时仍可计算骑行里程，BMS 和充电记录保留。"
    },"定位模式说明")
    Text("当前："+d.gpsStatus+"。保留后台蓝牙唤醒；系统强制停止后须重新打开。",fontSize=12.sp)
    Text("车速来源",fontWeight=FontWeight.Bold)
    Column{
        listOf(SpeedMode.AUTO to "智能省电",SpeedMode.VEHICLE to "仅原车",SpeedMode.GPS to "仅 GPS",SpeedMode.DUAL to "双源校验").chunked(2).forEach{items->
      Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){items.forEach{(m,label)->
            FilterChip(selected=speed==m,onClick={speed=m;p.edit().putString("speed_mode",m.name).apply()},label={Text(label)})
        }
    }
    }
    }
    Text("原车数据仍需官方 App 激活。",fontSize=12.sp)
    UiHelp("原车优先，短时缺失不重启 GPS；持续缺失才按需备用，原车恢复稳定后休眠。双源校验同时定位。","速度来源说明")
    Text("骑行记录",fontWeight=FontWeight.Bold)
    var route by remember{mutableStateOf(p.getBoolean("record_gps_route",false))}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text("保存 GPS 轨迹");Text("默认关闭，仅本机保存；启用后骑行期间按需定位。",fontSize=11.sp)}
        Switch(checked=route,onCheckedChange={route=it;p.edit().putBoolean("record_gps_route",it).apply()})
    }
    UiHelp("轨迹只用于本地行程分析，无在线地图或上传。备份包含已保存轨迹；关闭后停止采集，不清除历史。仅电池模式或仅车机未连接时不额外启动定位。","轨迹隐私")
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
        listOf(RecordMode.SMART to "智能",RecordMode.AA_ONLY to "仅车机",RecordMode.MANUAL to "手动").forEach{(m,label)->
            FilterChip(selected=mode==m,onClick={mode=m;MonitorService.manualRide.value=false;p.edit().putString("record_mode",m.name).apply()},label={Text(label)})
        }
    }
    Text("车机 "+(if(d.aaConnected)"已连接" else "未确认连接")+" · "+(if(d.recording)"骑行记录中" else "等待骑行")+" · "+d.gpsStatus,fontSize=12.sp)
    if(mode==RecordMode.MANUAL)OutlinedButton(enabled=d.active,onClick={MonitorService.manualRide.value=!manual}){Text(if(manual)"结束手动记录" else "开始手动记录")}
    UiHelp("最近结束原因："+(d.rideEndReason?:"—")+"。有效 BMS 和速度连续约3秒有负载的移动才开始记录；5分钟无有效骑行速度或 BMS 断流超过90秒结束。断流不补算里程/电量。充电和电池健康独立。","行程记录说明")
}
@Composable fun Rc4SurfaceSettings(){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var options by remember{mutableStateOf(SurfaceOptions.read(c))}
    fun update(next:SurfaceOptions){options=next;next.save(c)}
    var day by remember{mutableStateOf(false)}
    var revision by remember{mutableLongStateOf(0L)}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf<android.graphics.Bitmap?>(null)}
    LaunchedEffect(day,revision){preview=withContext(Dispatchers.IO){SurfaceWallpaper.load(c,day)}}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){
            val targetDay=day;busy=true
            scope.launch{
                val result=withContext(Dispatchers.IO){runCatching{SurfaceWallpaper.importImage(c,uri,targetDay)}}
                message=if(result.isSuccess)"壁纸已保存" else "图片读取失败，原壁纸保留"
                busy=false;revision++
            }
        }
    }
    Text("车机自定义壁纸",fontWeight=FontWeight.Bold)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FilterChip(selected=!day,enabled=!busy,onClick={day=false},label={Text("夜间")})
        FilterChip(selected=day,enabled=!busy,onClick={day=true},label={Text("白天")})
        OutlinedButton(enabled=!busy,onClick={pick.launch(arrayOf("image/*"))}){Text("选择图片")}
    }
    preview?.let{Image(it.asImageBitmap(),contentDescription="壁纸原图预览",modifier=Modifier.fillMaxWidth().height(100.dp),contentScale=ContentScale.Crop)}
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedButton(enabled=!busy,onClick={SurfaceWallpaper.remove(c,day);revision++;message="已恢复默认"}){Text("恢复默认壁纸")}
        if(message.isNotEmpty())Text(message,fontSize=12.sp)
    }
    Text("壁纸亮度 "+options.brightness+"%",fontSize=12.sp)
    Slider(value=options.brightness.toFloat(),onValueChange={update(options.copy(brightness=it.toInt()))},valueRange=0f..40f)
    Text("卡片不透明度 "+options.opacity+"%",fontSize=12.sp)
    Slider(value=options.opacity.toFloat(),onValueChange={update(options.copy(opacity=it.toInt()))},valueRange=75f..100f)
    Text("分屏与全屏字段",fontWeight=FontWeight.Bold)
    var wide by remember{mutableStateOf(false)}
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        FilterChip(selected=!wide,onClick={wide=false},label={Text("主仪表 3 项")})
        FilterChip(selected=wide,onClick={wide=true},label={Text("全屏右侧 8 项")})
    }
    val list=if(wide)options.wide else options.compact
    list.chunked(if(wide)2 else 3).forEachIndexed{row,items->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){items.forEachIndexed{col,v->
        val i=row*(if(wide)2 else 3)+col
        var open by remember(wide,i){mutableStateOf(false)}
        Box(Modifier.weight(1f)){
            Surface(Modifier.fillMaxWidth().clickable{open=true},shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceVariant){Column(Modifier.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally){Text(v.label,fontSize=12.sp);Text("—",fontWeight=FontWeight.Bold)}}
            DropdownMenu(expanded=open,onDismissRequest={open=false}){
                SurfaceMetric.entries.forEach{item->
                    DropdownMenuItem(text={Text(item.label)},onClick={
                        val next=list.toMutableList();val existing=next.indexOf(item)
                        if(existing>=0)next[existing]=v
                        next[i]=item
                        update(if(wide)options.copy(wide=next)else options.copy(compact=next));open=false
                    })
                }
            }
        }
    }
    }}
    Text("分屏顶部 / 底部字段",fontSize=12.sp)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){(options.topMetrics+options.bottomMetric).forEachIndexed{i,v->
        var open by remember(i){mutableStateOf(false)}
        Box(Modifier.weight(1f)){
            Surface(Modifier.fillMaxWidth().clickable{open=true},shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceVariant){Column(Modifier.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally){Text(if(i<2)"顶部 "+(i+1) else "底部",fontSize=10.sp);Text(v.label,fontSize=12.sp)}}
            DropdownMenu(expanded=open,onDismissRequest={open=false}){
                SurfaceMetric.entries.forEach{item->DropdownMenuItem(text={Text(item.label)},onClick={
                    if(i==2)update(options.copy(bottomMetric=item))else{
                        val next=options.topMetrics.toMutableList();val existing=next.indexOf(item)
                        if(existing>=0)next[existing]=v;next[i]=item;update(options.copy(topMetrics=next))
                    };open=false
                })}
            }
        }
    }
    }
    Text("时速表量程",fontSize=12.sp)
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
        listOf(80,100,120,160).forEach{n->FilterChip(selected=options.speedLimit==n,onClick={update(options.copy(speedLimit=n))},label={Text(n.toString())})}
    }
    Text("功率表量程 kW",fontSize=12.sp)
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
        listOf(5,10,15,20).forEach{n->FilterChip(selected=options.powerLimit==n,onClick={update(options.copy(powerLimit=n))},label={Text(n.toString())})}
    }
    OutlinedButton(onClick={update(SurfaceOptions())}){Text("恢复默认仪表字段与量程")}
}
@Composable fun Rc4RangePanel(d:Dashboard,prefs:RidePreferences){
    val model by RangeLearningStore.state.collectAsState()
    val history by SessionStore.state.collectAsState()
    val now=android.os.SystemClock.elapsedRealtime()
    val b=d.battery?.takeIf{d.active&&LiveHistory.fresh(now,d.batteryAt)}
    val profile=model.profile.takeIf{model.pack!=null&&model.pack==d.pack}
    fun fmt(n:Double?,digits:Int=0)=n?.let{String.format(Locale.ROOT,"%."+digits+"f",it)}?:"—"
    fun range(consumption:Double?)=SessionStats.range(b?.remaining,consumption,prefs.nominalV,prefs.reserve)
    val combined=SessionStats.recentConsumption(SessionStats.combined(history.rows,d.session),d.pack)
    Text("续航预测",fontWeight=FontWeight.Bold)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        listOf("综合续航" to combined,"动态续航" to profile?.recentConsumption).forEach{(label,consumption)->
            Card(Modifier.weight(1f)){Column(Modifier.padding(10.dp)){
                Text(label,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text(fmt(range(consumption))+" km",fontSize=24.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
                Text(fmt(consumption,1)+" Wh/km · 估算",fontSize=11.sp)
            }}
        }
    }
    Text("剩余能量 "+fmt(b?.remaining?.times(prefs.nominalV)?.div(1000),2)+" kWh · 预留 "+prefs.reserve+"% · 动态有效 "+fmt(profile?.recentKm,1)+" km",fontSize=12.sp)
    Text("定速续航 · "+model.source.label,fontWeight=FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth()){Text("时速",Modifier.weight(1f),fontSize=11.sp);Text("电耗 / 学习",Modifier.weight(1.5f),fontSize=11.sp);Text("预测",Modifier.weight(1f),fontSize=11.sp)}
    for(n in 20..80 step 10){
        val bin=profile?.bin(n,System.currentTimeMillis())
        Row(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.SpaceBetween){
            Text("$n km/h",modifier=Modifier.weight(1f))
            Column(Modifier.weight(1.5f)){
                Text(if(bin?.consumption==null)"学习 "+fmt(bin?.km?:0.0,1)+" / 5 km" else fmt(bin.consumption,1)+" Wh/km",fontSize=12.sp)
                LinearProgressIndicator(progress={((bin?.km?:0.0)/5).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth().padding(end=10.dp))
            }
            Text(fmt(range(bin?.consumption))+" km",modifier=Modifier.weight(1f))
        }
    }
    UiHelp("剩余能量为剩余Ah × 标称电压估算，续航按预留比例扣减。定速模型 5km有效加权样本起算；不保证实际行驶距离。","预测口径")
}
