package com.sockc.motodash

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    Text("当前："+d.gpsStatus,fontSize=12.sp)
    UiHelp("保留后台蓝牙唤醒；系统强制停止后须重新打开。","后台说明")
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
        Column(Modifier.weight(1f)){Text("保存 GPS 轨迹");Text("仅本机保存 · 按需定位",fontSize=11.sp)}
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
@Composable internal fun <T> SurfaceChoice(label:String,value:T,choices:List<T>,name:(T)->String,modifier:Modifier=Modifier,onChange:(T)->Unit){
    var open by remember{mutableStateOf(false)}
    Box(modifier){
        Surface(Modifier.fillMaxWidth().clickable{open=true},shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.surfaceVariant){
            Row(Modifier.padding(horizontal=9.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text(label,fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(name(value),fontSize=13.sp,maxLines=2)}
                Text("⌄",fontSize=13.sp)
            }
        }
        DropdownMenu(expanded=open,onDismissRequest={open=false}){
            choices.forEach{item->DropdownMenuItem(text={Text(name(item),fontSize=13.sp)},onClick={open=false;onChange(item)})}
        }
    }
}
// One optional phone-preview render at a time, never on the AA/Compose main thread.
// Each key owns its result; a superseded job cannot publish into a newer selection.
private val phoneInstrumentPreviewLock=Mutex()
@Composable private fun rememberInstrumentPreview(
    wide:Boolean,options:SurfaceOptions,day:Boolean,wallpaper:android.graphics.Bitmap?,scene:Int,
    geometry:SurfaceGeometry,view:SurfaceView=SurfaceView.POINTER
):SurfaceThemePreview.Result?{
    val result=remember(wide,options,day,wallpaper,scene,geometry,view){mutableStateOf<SurfaceThemePreview.Result?>(null)}
    LaunchedEffect(result){
        result.value=withContext(Dispatchers.Default){
            phoneInstrumentPreviewLock.withLock{
                runCatching{SurfaceThemePreview.render(wide,options,day,wallpaper,scene,geometry,view)}.getOrNull()
            }
        }
    }
    return result.value
}

@Composable fun Rc4SurfaceSettings(){
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var options by remember{mutableStateOf(SurfaceOptions.read(c))}
    val prefs=remember(c){c.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    DisposableEffect(prefs){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->
            if(k?.startsWith("aa_")==true)options=SurfaceOptions.read(c)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    fun update(next:SurfaceOptions){
        // A vehicle-side theme change must not be overwritten by a field edit.
        val fresh=SurfaceOptions.read(c)
        if(fresh.theme!=next.theme){options=fresh;return}
        options=next;next.save(c)
    }
    var wide by remember{mutableStateOf(false)}
    var previewSize by rememberSaveable{mutableIntStateOf(0)}
    val reports by SurfaceProbeDiagnostics.saved.collectAsState()
    LaunchedEffect(Unit){SurfaceProbeDiagnostics.load(c)}
    val calibrated=prefs.getBoolean("aa_expand_top_calibrated",true)
    val preferNativeTabs=prefs.getBoolean("aa_native_tabs",true)
    fun recordedGeometry(full:Boolean)=SurfaceGeometry.recorded(if(full)reports.wide else reports.compact,full,calibrated)
    val geometry=SurfaceSettingsGeometry.resolve(wide,previewSize,recordedGeometry(wide),calibrated,preferNativeTabs)
    val fullGeometry=SurfaceSettingsGeometry.resolve(true,previewSize,recordedGeometry(true),calibrated,preferNativeTabs)
    val curve=options.isCurve(wide)
    val styled=options.theme!=SurfaceView.POINTER&&!curve
    var day by remember{mutableStateOf(false)}
    var revision by remember{mutableLongStateOf(0L)}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var wallpaper by remember{mutableStateOf<android.graphics.Bitmap?>(null)}
    LaunchedEffect(day,revision){wallpaper=withContext(Dispatchers.IO){SurfaceWallpaper.load(c,day)}}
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
    var edit by remember(wide,options.theme){mutableStateOf<SurfaceFieldSlot?>(null)}
    var zoom by remember{mutableStateOf(false)}
    fun fields(group:SurfaceFieldGroup)=when(group){
        SurfaceFieldGroup.PRIMARY->if(wide)options.widePrimary else options.compact;SurfaceFieldGroup.SIDE->options.wide
        SurfaceFieldGroup.TOP->options.topMetrics;SurfaceFieldGroup.BOTTOM->listOf(options.bottomMetric)
        SurfaceFieldGroup.CURVE_WIDE->options.curveWideFields;SurfaceFieldGroup.CURVE_COMPACT->options.curveCompactFields
        SurfaceFieldGroup.CURVE_TOP->options.curveTopFields
        SurfaceFieldGroup.STYLED_WIDE->options.styledWideFields;SurfaceFieldGroup.STYLED_COMPACT->options.styledCompactFields
    }
    fun change(slot:SurfaceFieldSlot,m:SurfaceMetric){
        val list=fields(slot.group).toMutableList();if(slot.index !in list.indices)return
        val old=list.indexOf(m);if(old>=0)list[old]=list[slot.index];list[slot.index]=m
        update(when(slot.group){
            SurfaceFieldGroup.PRIMARY->if(wide)options.copy(widePrimary=list)else options.copy(compact=list);SurfaceFieldGroup.SIDE->options.copy(wide=list)
            SurfaceFieldGroup.TOP->options.copy(topMetrics=list);SurfaceFieldGroup.BOTTOM->options.copy(bottomMetric=m)
            SurfaceFieldGroup.CURVE_WIDE->options.copy(curveWideFields=list);SurfaceFieldGroup.CURVE_COMPACT->options.copy(curveCompactFields=list)
            SurfaceFieldGroup.CURVE_TOP->options.copy(curveTopFields=list)
            SurfaceFieldGroup.STYLED_WIDE->options.copy(styledWideFields=list);SurfaceFieldGroup.STYLED_COMPACT->options.copy(styledCompactFields=list)
        })
    }
    fun label(slot:SurfaceFieldSlot)=when(slot.group){
        SurfaceFieldGroup.PRIMARY->"主仪表 "+(slot.index+1);SurfaceFieldGroup.SIDE->"右侧 "+(slot.index+1)
        SurfaceFieldGroup.TOP,SurfaceFieldGroup.CURVE_TOP->"顶部 "+(slot.index+1)
        SurfaceFieldGroup.BOTTOM->"底部";else->"底部 "+(slot.index+1)
    }
    val groups=if(curve){if(wide)listOf(SurfaceFieldGroup.CURVE_WIDE)else listOf(SurfaceFieldGroup.CURVE_TOP,SurfaceFieldGroup.CURVE_COMPACT)}
        else if(styled){if(wide)listOf(SurfaceFieldGroup.STYLED_WIDE)else listOf(SurfaceFieldGroup.TOP,SurfaceFieldGroup.STYLED_COMPACT)}
        else if(wide)listOf(SurfaceFieldGroup.PRIMARY,SurfaceFieldGroup.SIDE)else listOf(SurfaceFieldGroup.TOP,SurfaceFieldGroup.PRIMARY,SurfaceFieldGroup.BOTTOM)
    Text("仪表主题与实时预览",fontWeight=FontWeight.Bold)
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)){
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
            listOf(true,false).forEach{v->FilterChip(selected=wide==v,onClick={wide=v},label={Text(if(v)"全屏" else "分屏")},modifier=Modifier.weight(1f))}
        }
        SurfacePreviewSize(previewSize,recordedGeometry(wide)){previewSize=it}
        SurfaceView.choices(SurfacePage.DASH).chunked(3).forEach{themes->
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                themes.forEach{target->
                    val preview=rememberInstrumentPreview(wide,SurfaceOptions().withTheme(target).copy(gaugeColors=options.gaugeColors,dynamicColors=options.dynamicColors,speedLimit=options.speedLimit,powerLimit=options.powerLimit),day,null,0,geometry)
                    Column(Modifier.weight(1f).clickable{SurfaceViewOptions.selectTheme(c,target);options=SurfaceOptions.read(c)}){
                        SurfacePreviewImage(preview,Modifier.fillMaxWidth(),65.dp){SurfaceViewOptions.selectTheme(c,target);options=SurfaceOptions.read(c)}
                        FilterChip(selected=options.theme==target,onClick={SurfaceViewOptions.selectTheme(c,target);options=SurfaceOptions.read(c)},label={Text(target.label,fontSize=10.sp)},modifier=Modifier.fillMaxWidth())
                    }
                }
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("共享主题 · 模拟数据",fontSize=12.sp,modifier=Modifier.weight(1f))
            TextButton(onClick={zoom=true},contentPadding=PaddingValues(horizontal=6.dp)){Text("放大",fontSize=12.sp)}
        }
        var scene by remember{mutableIntStateOf(0)}
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(3.dp)){
            (listOf("正常","高负载","低电量","回收","无数据","预估")+if(options.theme==SurfaceView.GT)listOf("无车速","充电","保护")else emptyList()).forEachIndexed{i,name->FilterChip(selected=scene==i,onClick={scene=i},label={Text(name,fontSize=11.sp)})}
        }
        val rendered=rememberInstrumentPreview(wide,options,day,wallpaper,scene,geometry)
        SurfacePreviewImage(rendered,Modifier.fillMaxWidth(),if(wide)180.dp else 210.dp){edit=it}
        if(zoom)androidx.compose.ui.window.Dialog(onDismissRequest={zoom=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
            Card(Modifier.fillMaxWidth().padding(12.dp)){Column(Modifier.padding(8.dp)){
                SurfacePreviewImage(rendered,Modifier.fillMaxWidth()){edit=it;zoom=false}
                TextButton(onClick={zoom=false}){Text("关闭预览")}
            }}
        }
        Text("显示字段",fontWeight=FontWeight.Bold,fontSize=13.sp)
        groups.flatMap{g->fields(g).indices.map{SurfaceFieldSlot(g,it)}}.chunked(2).forEach{row->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                row.forEach{slot->
                    SurfaceChoice(label(slot),fields(slot.group)[slot.index],SurfaceMetric.entries,{it.label},Modifier.weight(1f)){change(slot,it)}
                }
                if(row.size==1)Spacer(Modifier.weight(1f))
            }
        }
        edit?.let{slot->
            AlertDialog(onDismissRequest={edit=null},title={Text(label(slot))},text={
                Column(Modifier.heightIn(max=380.dp).verticalScroll(rememberScrollState())){
                    SurfaceMetric.entries.forEach{m->DropdownMenuItem(text={Text(m.label)},onClick={change(slot,m);edit=null})}
                }
            },confirmButton={TextButton(onClick={edit=null}){Text("取消")}})
        }
        if(curve){
            Text("曲线参数",fontWeight=FontWeight.Bold,fontSize=13.sp)
            Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                SurfaceChoice("主曲线",options.curvePrimary,LiveMetric.entries,{it.label},Modifier.weight(1f)){m->update(options.copy(curvePrimary=m,curveSecondary=options.curveSecondary.takeUnless{it==m}))}
                SurfaceChoice<LiveMetric?>("副曲线",options.curveSecondary,listOf(null)+LiveMetric.entries.filter{it!=options.curvePrimary},{it?.label?:"关闭"},Modifier.weight(1f)){update(options.copy(curveSecondary=it))}
            }
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf(30,60,180,300).forEach{n->FilterChip(selected=options.curveSeconds==n,onClick={update(options.copy(curveSeconds=n))},label={Text("${n}s",fontSize=11.sp)},modifier=Modifier.weight(1f))}}
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                listOf(Triple("面积填充",options.curveArea,{v:Boolean->update(options.copy(curveArea=v))}),Triple("交换颜色",options.curveSwapColors,{v:Boolean->update(options.copy(curveSwapColors=v))}),Triple("固定量程",options.curveFixed,{v:Boolean->update(options.copy(curveFixed=v))})).forEach{(n,v,action)->
                    FilterChip(selected=v,onClick={action(!v)},label={Text(n,fontSize=11.sp)},modifier=Modifier.weight(1f))
                }
            }
        }
        if(options.theme==SurfaceView.GT){
            Text("GT 运动仪表 · 仅显示",fontWeight=FontWeight.Bold,fontSize=13.sp)
            SurfaceChoice("能量回收量程",options.gtRegenLimit,(1..10).toList(),{n->"-$n kW"},Modifier.fillMaxWidth()){update(options.copy(gtRegenLimit=it))}
            SurfaceChoice("外圈配色",options.gtAccentMode,(0..9).toList(),{n->when(n){0->"关闭动态 · 原色";1->"8色随机 · 5秒";else->GtDecorColors.names[n-2]}},Modifier.fillMaxWidth()){update(options.copy(gtAccentMode=it))}
            SurfaceChoice("车速提醒（非道路限速）",options.gtSpeedAlert,listOf(0)+(20..200 step 10).toList(),{n->if(n==0)"关闭" else "$n km/h"},Modifier.fillMaxWidth()){update(options.copy(gtSpeedAlert=it))}
        }
        GaugeColorEditor(options,::update)
        TextButton(onClick={update(when{
            curve&&wide->options.copy(curveWideFields=SurfaceOptions.curveWideDefault)
            curve->options.copy(curveCompactFields=SurfaceOptions.curveCompactDefault,curveTopFields=SurfaceOptions.curveTopDefault)
            styled&&wide->options.copy(styledWideFields=if(options.theme==SurfaceView.GT)SurfaceOptions.gtWideDefault else SurfaceOptions.styledDefault)
            styled->options.copy(styledCompactFields=SurfaceOptions.styledCompactDefault,topMetrics=SurfaceOptions.topDefault)
            wide->options.copy(widePrimary=SurfaceOptions.compactDefault,wide=SurfaceOptions.wideDefault)
            else->options.copy(compact=SurfaceOptions.compactDefault,topMetrics=SurfaceOptions.topDefault,bottomMetric=SurfaceMetric.REMAIN)
        })}){Text("恢复当前布局默认字段",fontSize=12.sp)}
        HorizontalDivider()
        var navExpanded by rememberSaveable{mutableStateOf(false)}
        Row(Modifier.fillMaxWidth().clickable{navExpanded=!navExpanded}.padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){Text("全屏导航切换",modifier=Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=13.sp);Text(if(navExpanded)"⌃" else "⌄")}
        if(navExpanded)SurfaceViewEditor(c,fullGeometry,options,day,wallpaper)
        HorizontalDivider()
        Text("公共外观",fontWeight=FontWeight.Bold,fontSize=13.sp)
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
            FilterChip(selected=!day,enabled=!busy,onClick={day=false},label={Text("夜间",fontSize=12.sp)})
            FilterChip(selected=day,enabled=!busy,onClick={day=true},label={Text("白天",fontSize=12.sp)})
            TextButton(enabled=!busy,onClick={pick.launch(arrayOf("image/*"))},modifier=Modifier.weight(1f),contentPadding=PaddingValues(0.dp)){Text("选择壁纸",fontSize=12.sp)}
            TextButton(enabled=!busy,onClick={SurfaceWallpaper.remove(c,day);revision++;message="已恢复默认"},contentPadding=PaddingValues(0.dp)){Text("恢复",fontSize=12.sp)}
        }
        if(message.isNotEmpty())Text(message,fontSize=11.sp)
        Row(verticalAlignment=Alignment.CenterVertically){Text("壁纸亮度",fontSize=12.sp);Slider(value=options.brightness.toFloat(),onValueChange={update(options.copy(brightness=it.toInt()))},valueRange=0f..40f,modifier=Modifier.weight(1f));Text("${options.brightness}%",fontSize=12.sp)}
        Row(verticalAlignment=Alignment.CenterVertically){Text("卡片不透明度",fontSize=12.sp);Slider(value=options.opacity.toFloat(),onValueChange={update(options.copy(opacity=it.toInt()))},valueRange=75f..100f,modifier=Modifier.weight(1f));Text("${options.opacity}%",fontSize=12.sp)}
        UiHelp("全屏重复点击当前标签切换已启用视图；状态图标可作为备用入口。分屏由宿主展开，跟随全屏仪表主题。各主题、全屏与分屏字段独立；曲线参数和量程共用。","车机仪表")
    }
}
@Composable private fun SurfaceViewEditor(c:Context,geometry:SurfaceGeometry,options:SurfaceOptions,day:Boolean,wallpaper:android.graphics.Bitmap?){
    var page by remember{mutableStateOf(SurfacePage.RANGE)}
    var revision by remember{mutableIntStateOf(0)}
    val p=remember(c){c.getSharedPreferences("motodash",Context.MODE_PRIVATE)}
    DisposableEffect(p){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,k->if(k?.startsWith("aa_views_")==true)revision++}
        p.registerOnSharedPreferenceChangeListener(listener)
        onDispose{p.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val chosen=remember(page,revision){SurfaceViewOptions.enabled(c,page)}
    fun save(items:List<SurfaceView>){SurfaceViewOptions.save(c,page,items);revision++}
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
        SurfacePage.entries.forEach{v->FilterChip(selected=page==v,onClick={page=v},label={Text(v.label,fontSize=11.sp)},modifier=Modifier.weight(1f))}
    }
    if(page!=SurfacePage.DASH){
        var previewView by remember(page){mutableStateOf(SurfaceView.choices(page).first())}
        val detail=rememberInstrumentPreview(true,options,day,wallpaper,0,geometry,previewView)
        SurfaceChoice("详情预览 · 模拟数据",previewView,SurfaceView.choices(page),{it.label},Modifier.fillMaxWidth()){previewView=it}
        SurfacePreviewImage(detail,Modifier.fillMaxWidth(),180.dp){}
    }
    Text("勾选循环视图 · ↑↓排序 · 至少1项",fontSize=11.sp)
    (chosen+SurfaceView.choices(page).filter{it !in chosen}).forEach{v->
        val i=chosen.indexOf(v)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Checkbox(checked=i>=0,enabled=i<0||chosen.size>1,onCheckedChange={on->save(if(on)chosen+v else chosen-v)})
            Text((if(i>=0)"${i+1}. " else "")+v.label,modifier=Modifier.weight(1f),fontSize=12.sp)
            if(i>=0){
                TextButton(enabled=i>0,onClick={save(chosen.toMutableList().apply{val a=removeAt(i);add(i-1,a)})},contentPadding=PaddingValues(0.dp)){Text("↑")}
                TextButton(enabled=i<chosen.lastIndex,onClick={save(chosen.toMutableList().apply{val a=removeAt(i);add(i+1,a)})},contentPadding=PaddingValues(0.dp)){Text("↓")}
            }
        }
    }
    TextButton(onClick={save(SurfaceView.defaults(page))}){Text("恢复当前导航默认视图",fontSize=12.sp)}
}

@Composable private fun SurfacePreviewImage(rendered:SurfaceThemePreview.Result?,modifier:Modifier,maxHeight:androidx.compose.ui.unit.Dp=460.dp,onField:(SurfaceFieldSlot)->Unit){
    if(rendered==null){
        Box(modifier.heightIn(min=minOf(maxHeight,65.dp)),contentAlignment=Alignment.Center){
            Text("预览尚未生成",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val ratio=rendered.bitmap.width.toFloat()/rendered.bitmap.height
    val current by rememberUpdatedState(onField)
    BoxWithConstraints(modifier,contentAlignment=Alignment.Center){
        val width=minOf(maxWidth,maxHeight*ratio)
        Image(rendered.bitmap.asImageBitmap(),contentDescription="当前车机主题模拟预览，点击字段编辑",
            modifier=Modifier.width(width).aspectRatio(ratio).pointerInput(rendered){detectTapGestures{p->
                val x=p.x/size.width*rendered.bitmap.width;val y=p.y/size.height*rendered.bitmap.height
                rendered.hits.firstOrNull{SurfaceThemeTap.contains(it.rect,x,y)}?.let{current(it.slot)}
            }},contentScale=ContentScale.FillBounds)
    }
}
@Composable fun Rc4RangePanel(d:Dashboard,prefs:RidePreferences,pack:String?,offline:OfflineBattery?){
    val c=LocalContext.current
    val model by RangeLearningStore.state.collectAsState()
    val history by SessionStore.state.collectAsState()
    val now=android.os.SystemClock.elapsedRealtime()
    val live=UnifiedEnergy.live(d,pack,now)
    val b=live?:offline?.battery
    val engine by BatteryEngineStore.state.collectAsState()
    val modeRevision by BatteryEngineStore.modeRevision.collectAsState()
    LaunchedEffect(pack){BatteryEngineStore.load(c,pack)}
    val display=remember(engine,modeRevision,b,pack,offline?.capturedAt,d.batteryAt){BatteryEngineStore.display(c,pack,b,if(live!=null)System.currentTimeMillis()-(now-d.batteryAt).coerceAtLeast(0)else offline?.capturedAt,live!=null)}
    val profile=remember(model,pack){RangeLearningStore.prediction(c,pack,System.currentTimeMillis())}
    fun fmt(n:Double?,digits:Int=0)=n?.let{String.format(Locale.ROOT,"%."+digits+"f",it)}?:"—"
    fun range(consumption:Double?)=display.range(consumption,prefs)
    val historical=SessionStats.recentConsumption(SessionStats.combined(history.rows,d.session),pack)
    val prediction=UnifiedEnergy.predict(display,prefs,profile,historical,System.currentTimeMillis())
    val overall=prediction.overall
    Text("动态续航预测",fontWeight=FontWeight.Bold)
    Text(display.source+" · "+display.confidence.label,fontSize=11.sp)
    if(live==null)Text(display.at?.let{"离线估算 · 快照 "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(it))}?: "等待电池数据",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        listOf("综合剩余续航" to (fmt(range(overall.consumption))+" km"),"剩余可用能量" to (fmt(display.usableWh(prefs)?.div(1000),2)+" kWh")).forEach{(label,value)->
            Card(Modifier.weight(1f)){Column(Modifier.padding(10.dp)){
                Text(label,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value,fontSize=24.sp,fontWeight=FontWeight.Bold,color=metricToneColor(MetricColorEngine.soc(display.soc,b?.soc?.toDouble(),live==null,live?.protection?.let{it!=0L}==true,dynamicMetricColors())))
                if(label=="综合剩余续航")Text(fmt(overall.consumption,1)+" Wh/km · "+if(overall.reference)"参考" else "估算",fontSize=11.sp)
                else Text("整包预留 "+prefs.reserve+"%",fontSize=11.sp)
            }}
        }
    }
    Text("近10km动态续航 "+fmt(prediction.recentKm)+" km · "+fmt(prediction.recent.consumption,1)+" Wh/km"+if(prediction.recent.reference)" · 参考" else "",fontSize=13.sp)
    Text("速度区间 · 实际净电耗",fontWeight=FontWeight.SemiBold)
    Row(Modifier.fillMaxWidth()){Text("时速区间",Modifier.weight(1.15f),fontSize=11.sp);Text("净电耗 / 样本",Modifier.weight(1.5f),fontSize=11.sp);Text("预测",Modifier.weight(1f),fontSize=11.sp)}
    for(n in 20..80 step 10){
        val bin=prediction.bands[n]
        val consumption=bin?.referenceConsumption
        Row(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalArrangement=Arrangement.SpaceBetween){
            Text("${n-5}–${n+5} km/h",modifier=Modifier.weight(1.15f),fontSize=12.sp)
            Column(Modifier.weight(1.5f)){
                Text(if(consumption==null)"暂无数据" else fmt(consumption,1)+" Wh/km",fontSize=12.sp)
                Text("加权 "+fmt(bin?.km?:0.0,2)+" km · "+if(bin?.consumption!=null)"有效" else if(consumption!=null)"参考" else "样本不足",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if((bin?.observedKm?:0.0)>0)Text("新版实采 "+fmt(bin?.observedKm,2)+" km",fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(fmt(range(consumption))+" km",modifier=Modifier.weight(1f),color=metricToneColor(if(range(consumption)==null)MetricTone.MUTED else MetricColorEngine.soc(display.soc,b?.soc?.toDouble(),live==null,live?.protection?.let{it!=0L}==true,dynamicMetricColors())))
        }
    }
    UiHelp("正常加减速及回充都参与；仅同步有效速度与 BMS 功率积分。跨档按时间比例分配；5km有效加权样本为有效预测，0.2km起显示参考。综合按近期有效骑行加权，样本不足使用最近10km真实配对净耗。骑行中有配对证据的静止放电计入近10km净耗，不进入速度区间。旧样本未保存未衰减里程；新版实采单独显示。离线只使用带时间的快照。","预测口径")
}



private data class GaugeDraft(val threshold:String,val hex:String)
@Composable private fun GaugeInput(value:String,onChange:(String)->Unit,modifier:Modifier=Modifier,numeric:Boolean=false){
    val colors=MaterialTheme.colorScheme
    BasicTextField(value=value,onValueChange=onChange,singleLine=true,modifier=modifier,
        textStyle=TextStyle(color=colors.onSurface,fontSize=13.sp),
        keyboardOptions=KeyboardOptions(keyboardType=if(numeric)KeyboardType.Decimal else KeyboardType.Ascii),
        decorationBox={inner->Surface(shape=MaterialTheme.shapes.small,color=colors.surfaceVariant){
            Box(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=8.dp),contentAlignment=Alignment.CenterStart){inner()}
        }})
}

/** One compact shared editor; the existing AA preview consumes the same stored profile. */
@Composable private fun GaugeColorEditor(o:SurfaceOptions,update:(SurfaceOptions)->Unit){
    var expanded by rememberSaveable{mutableStateOf(false)}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f).clickable{expanded=!expanded}){
            Text("仪表量程与动态配色 "+(if(expanded)"⌃" else "⌄"),fontWeight=FontWeight.Bold,fontSize=13.sp)
            Text("${o.speedLimit} km/h · ${o.powerLimit} kW · 全主题共用",fontSize=11.sp)
        }
        Switch(checked=o.dynamicColors,onCheckedChange={update(o.copy(dynamicColors=it))})
    }
    if(!expanded)return
    var speedMode by rememberSaveable{mutableStateOf(true)}
    var speedMax by remember(o.speedLimit){mutableStateOf(o.speedLimit.toString())}
    var powerMax by remember(o.powerLimit){mutableStateOf(o.powerLimit.toString())}
    fun draft(items:List<GaugeStop>)=items.map{GaugeDraft(it.at.toString().removeSuffix(".0"),GaugeColors.hex(it.rgb))}
    var speed by remember(o.gaugeColors){mutableStateOf(draft(o.gaugeColors.speed))}
    var power by remember(o.gaugeColors){mutableStateOf(draft(o.gaugeColors.power))}
    var regen by remember(o.gaugeColors){mutableStateOf(GaugeColors.hex(o.gaugeColors.regen))}
    var gradient by remember(o.gaugeColors){mutableStateOf(o.gaugeColors.gradient)}
    val rows=if(speedMode)speed else power
    fun replace(items:List<GaugeDraft>){if(speedMode)speed=items else power=items}
    fun parse(items:List<GaugeDraft>,max:Double):List<GaugeStop>?{
        val result=items.map{GaugeStop(it.threshold.toDoubleOrNull()?:return null,GaugeColors.parseHex(it.hex)?:return null)}
        return result.takeIf{GaugeColors.valid(it,max)}
    }
    val s=parse(speed,200.0);val p=parse(power,40.0)
    val sm=speedMax.toIntOrNull()?.takeIf{it in 20..200}
    val pm=powerMax.toIntOrNull()?.takeIf{it in 1..40}
    val r=GaugeColors.parseHex(regen)
    val valid=s!=null&&p!=null&&sm!=null&&pm!=null&&r!=null
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){Text("时速上限 km/h",fontSize=11.sp);GaugeInput(speedMax,{speedMax=it.take(3)},numeric=true)}
        Column(Modifier.weight(1f)){Text("功率上限 kW",fontSize=11.sp);GaugeInput(powerMax,{powerMax=it.take(2)},numeric=true)}
    }
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically){
        FilterChip(selected=speedMode,onClick={speedMode=true},label={Text("车速",fontSize=12.sp)},modifier=Modifier.weight(1f))
        FilterChip(selected=!speedMode,onClick={speedMode=false},label={Text("功率",fontSize=12.sp)},modifier=Modifier.weight(1f))
        FilterChip(selected=gradient,onClick={gradient=!gradient},label={Text(if(gradient)"渐变" else "分段",fontSize=12.sp)},modifier=Modifier.weight(1f))
    }
    Text("阈值（${if(speedMode)"km/h" else "kW"}） / HEX 颜色",fontSize=11.sp)
    var colorRow by remember(speedMode){mutableStateOf<Int?>(null)}
    rows.forEachIndexed{i,row->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
            GaugeInput(row.threshold,{value->if(i!=0)replace(rows.toMutableList().apply{set(i,row.copy(threshold=value.take(7)))})},Modifier.weight(1f),true)
            Box(Modifier.size(28.dp).background(Color(0xFF000000.toInt() or (GaugeColors.parseHex(row.hex)?:0)),MaterialTheme.shapes.small).clickable{colorRow=i})
            GaugeInput(row.hex,{value->replace(rows.toMutableList().apply{set(i,row.copy(hex=value.take(7)))})},Modifier.weight(1.3f))
            Text("−",Modifier.clickable(enabled=i>0&&rows.size>2){replace(rows.filterIndexed{j,_->j!=i})}.padding(horizontal=10.dp,vertical=6.dp),fontSize=18.sp)
        }
    }
    if(!speedMode)Row(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically){
        Text("回充",fontSize=12.sp,modifier=Modifier.weight(1f))
        Box(Modifier.size(28.dp).background(Color(0xFF000000.toInt() or (r?:0)),MaterialTheme.shapes.small).clickable{colorRow=-1})
        GaugeInput(regen,{regen=it.take(7)},Modifier.weight(1.3f))
    }
    colorRow?.let{index->
        AlertDialog(onDismissRequest={colorRow=null},title={Text("选择颜色")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                GaugeColors.presets.chunked(4).forEach{palette->
                    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        palette.forEach{rgb->Box(Modifier.size(42.dp).background(Color(0xFF000000.toInt() or rgb),MaterialTheme.shapes.small).clickable{
                            if(index<0)regen=GaugeColors.hex(rgb)else if(index in rows.indices)replace(rows.toMutableList().apply{set(index,get(index).copy(hex=GaugeColors.hex(rgb)))})
                            colorRow=null
                        })}
                    }
                }
            }
        },confirmButton={TextButton(onClick={colorRow=null}){Text("取消")}})
    }
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically){
        TextButton(enabled=rows.size<8,onClick={
            val last=rows.last().threshold.toDoubleOrNull()?:0.0
            val max=if(speedMode)200.0 else 40.0
            if(last<max)replace(rows+GaugeDraft((last+(if(speedMode)10 else 1)).coerceAtMost(max).toString().removeSuffix(".0"),"FB7185"))
        },contentPadding=PaddingValues(horizontal=5.dp)){Text("＋ 阈值",fontSize=12.sp)}
        TextButton(onClick={val d=GaugeColors();speed=draft(d.speed);power=draft(d.power);regen=GaugeColors.hex(d.regen);gradient=d.gradient;speedMax="80";powerMax="10"},contentPadding=PaddingValues(horizontal=5.dp)){Text("恢复默认",fontSize=12.sp)}
        Spacer(Modifier.weight(1f))
        Button(enabled=valid,onClick={if(valid)update(o.copy(speedLimit=sm!!,powerLimit=pm!!,gaugeColors=GaugeColors(s!!,p!!,r!!,gradient)))},contentPadding=PaddingValues(horizontal=12.dp,vertical=4.dp)){Text("应用",fontSize=12.sp)}
    }
    if(!valid)Text("阈值从 0 开始递增；量程 20–200 km/h / 1–40 kW，颜色为六位 HEX。",fontSize=11.sp,color=MaterialTheme.colorScheme.error)
}
