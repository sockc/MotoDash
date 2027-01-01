package com.sockc.motodash

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable internal fun NoticeInbox(state:NoticeState,livePack:String?,close:()->Unit,open:(NoticeEntry)->Unit,markAll:()->Unit,history:()->Unit,settings:()->Unit,assetCatalog:AssetCatalog?=null,assetHistory:AssetHistorySnapshot?=null,markRows:((Set<String>)->Unit)?=null){
    var filtersOpen by rememberSaveable{mutableStateOf(false)}
    var dateText by rememberSaveable{mutableStateOf("")}
    val day=remember(dateText){runCatching{java.time.LocalDate.parse(dateText)}.getOrNull()}
    var category by rememberSaveable{mutableStateOf<String?>(null)}
    var level by rememberSaveable{mutableStateOf<String?>(null)}
    var unreadOnly by rememberSaveable{mutableStateOf(false)}
    var assetFilter by remember{mutableStateOf(AssetHistoryFilter())}
    val raw=remember(state.rows,category,level,unreadOnly,day){state.visibleRows.filter{
        (day==null||java.time.Instant.ofEpochMilli(it.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()==day)&&(!unreadOnly||it.unread)&&(category==null||it.kind.category.name==category)&&
        (if(level!=null)it.level.name==level else it.level!=NoticeLevel.DATA||category==NoticeCategory.DATA.name)
    }}
    val attributed=remember(assetHistory,assetFilter,raw){assetHistory?.let{AssetHistoryReader.notices(it,raw,assetFilter)}}
    val rows=attributed?.map{it.value}?:raw
    val owners=attributed?.associate{it.value.id to it.owner}.orEmpty()
    val filtered=category!=null||level!=null||!assetFilter.all||day!=null
    val selectedUnread=rows.filter{it.unread}.map{it.id}.toSet()
    BackHandler(onBack=close)
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=10.dp,vertical=6.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=close,contentPadding=PaddingValues(horizontal=3.dp)){Text("‹ 返回")}
                Text("通知中心",fontSize=20.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                TextButton(onClick=settings){Text("设置")}
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                Text("严重 ${state.severe} · 警告 ${state.warnings}",fontSize=11.sp,modifier=Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurfaceVariant)
                FilterChip(unreadOnly,{unreadOnly=!unreadOnly},label={Text("未读 ${state.unread}")})
                TextButton(onClick=markAll,enabled=state.unread>0,contentPadding=PaddingValues(horizontal=4.dp)){Text("全部已读",fontSize=12.sp)}
            }
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                FilterChip(level==null,{level=null},label={Text("全部通知")})
                NoticeLevel.entries.forEach{k->FilterChip(level==k.name,{
                    level=k.name;if(k==NoticeLevel.DATA){unreadOnly=false;category=null}
                },modifier=Modifier.testTag("notice-level-"+k.name),label={Text(k.label)})}
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={filtersOpen=!filtersOpen},contentPadding=PaddingValues(horizontal=2.dp)){Text(if(filtersOpen)"收起筛选" else "筛选"+(if(filtered)" · 已筛选" else ""),fontSize=12.sp)}
                TextButton(onClick=history,modifier=Modifier.testTag("notice-alarm-history"),contentPadding=PaddingValues(horizontal=4.dp)){Text("报警历史",fontSize=12.sp)}
                Spacer(Modifier.weight(1f))
                if(filtered&&markRows!=null)TextButton(onClick={markRows(selectedUnread)},enabled=selectedUnread.isNotEmpty()){Text("分类已读",fontSize=12.sp)}
            }
            if(assetCatalog!=null&&assetHistory!=null)AssetHistoryFilters(assetCatalog){assetFilter=it}
            if(filtersOpen){
            OutlinedTextField(dateText,{dateText=it.take(10)},label={Text("日期（YYYY-MM-DD，留空全部）")},singleLine=true,modifier=Modifier.fillMaxWidth(),isError=dateText.isNotBlank()&&day==null)
            if(dateText.isNotBlank()&&day==null)Text("日期无效，暂不筛选日期",fontSize=11.sp,color=MaterialTheme.colorScheme.error)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                FilterChip(category==null,{category=null},label={Text("全部类别")})
                NoticeCategory.entries.forEach{k->FilterChip(category==k.name,{category=k.name},label={Text(k.label)})}
            }
            Text("已读≠恢复 · 数据不计未读",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
            if(!state.loaded)Text("正在读取…",fontSize=12.sp)
            else if(rows.isEmpty())Text(if(unreadOnly)"暂无未读通知" else "暂无此类通知",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
                itemsIndexed(rows,key={_,n->n.id}){index,n->
                    val date=java.time.Instant.ofEpochMilli(n.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                    if(index==0||java.time.Instant.ofEpochMilli(rows[index-1].at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()!=date)
                        Text(date.toString(),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)

                    val tone=when{
                        n.recovery||n.resolvedAt!=null->MetricTone.MUTED
                        n.level==NoticeLevel.SEVERE->MetricTone.RED
                        n.level==NoticeLevel.WARNING->MetricTone.ORANGE
                        n.level==NoticeLevel.DATA->MetricTone.BLUE
                        else->MetricTone.NORMAL
                    }
                    Card(Modifier.fillMaxWidth().testTag("notice-"+n.id).clickable{open(n)}){
                        Column(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=7.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                if(n.unread)Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.primary,CircleShape))
                                Text(n.title,Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=metricToneColor(tone))
                                Text(n.level.label,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(n.detail,fontSize=12.sp,maxLines=if(n.level==NoticeLevel.SEVERE||n.level==NoticeLevel.WARNING)Int.MAX_VALUE else 2,overflow=TextOverflow.Ellipsis)
                            CapacityNoticeActions(n,livePack,livePack!=null)
                            val owner=owners[n.id]
                            val label=if(assetCatalog!=null&&owner!=null){if(owner.confirmed)listOfNotNull(owner.vehicle?.let{assetCatalog.name(AssetRef(AssetKind.VEHICLE,it))},owner.battery?.let{assetCatalog.name(AssetRef(AssetKind.BATTERY,it))}).joinToString(" · ").ifBlank{"已归属"}else "历史归属待确认"}else if(n.pack==livePack)"当前监控电池" else "历史电池 "+n.pack.takeLast(8)
                            Text(homeTime(n.at)+" · "+n.kind.category.label+" · "+label+(if(n.count>1)" · ${n.count} 次观察" else ""),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            when{
                                n.resolvedAt!=null->Text("已观察恢复 · "+homeTime(n.resolvedAt),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                n.open->Text(if(livePack==n.pack)"最近观测尚未恢复" else "最近观测异常 · 当前状态未知",fontSize=11.sp,color=metricToneColor(tone))
                                n.recovery->Text("恢复观察",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            n.systemStatus?.let{Text("系统通知：$it",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                            if(n.count>1)Text("最近 "+homeTime(n.lastAt)+" · 保留原始",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
/** A reconciliation ledger notice has no synthetic telemetry-event timestamp. Open its
 * exact battery partition, and inspect only actual archived endpoints where available. */
@Composable internal fun CounterCompensationDetailDialog(n:NoticeEntry,catalog:AssetCatalog?,
    history:AssetHistorySnapshot?,livePack:String?,onBatteryOpened:()->Unit,close:()->Unit){
    val e=n.counterEvidence?:return
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    val owner=remember(n.id,history){history?.let{AssetHistoryReader.notices(it,listOf(n),AssetHistoryFilter()).singleOrNull()}?.owner}
    val battery=owner?.battery?.takeIf{owner?.confirmed==true&&history?.index?.containsEvidence(n.pack,e.firstAt,e.lastAt)==true&&catalog?.batteries?.any{b->b.id==it}==true}
    val label=battery?.let{catalog?.name(AssetRef(AssetKind.BATTERY,it))}
        ?:if(catalog==null&&livePack==n.pack)"当前电池" else "历史电池 "+n.pack.takeLast(8)
    var raw by remember(n.id){mutableStateOf<Pair<BatteryLogPoint?,BatteryLogPoint?>?>(null)}
    var failed by remember(n.id){mutableStateOf(false)}
    var busy by remember(n.id){mutableStateOf(false)}
    var error by remember(n.id){mutableStateOf<String?>(null)}
    LaunchedEffect(n.id){
        val result=withContext(Dispatchers.IO){runCatching{
            fun endpoint(at:Long):BatteryLogPoint?{
                val rows=mutableListOf<BatteryLogPoint>()
                BmsArchiveStore.visitTelemetry(c,n.pack,HistoryWindow(at,at)){rows.add(it)}
                return CounterGapClassifier.endpoint(rows)
            }
            endpoint(e.firstAt) to endpoint(e.lastAt)
        }}
        raw=result.getOrNull();failed=result.isFailure
    }
    fun stamp(at:Long)=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        .withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(at))
    AlertDialog(onDismissRequest=close,title={Text(n.title,fontSize=18.sp)},text={
        Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(label,fontWeight=FontWeight.SemiBold)
            Text("来源：BMS 累计计数核对",fontSize=12.sp)
            Text("核对范围：\n"+stamp(e.firstAt)+" → "+stamp(e.lastAt),fontSize=12.sp)
            Text(n.detail,fontSize=13.sp)
            Text("两端观测不代表连续实测；不由 Ah 推算 kWh、功率或精确起止时刻。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(e.accounted){
                Text("补偿充入 "+homeNum(e.recoveredInAh,3)+" Ah · 补偿放出 "+homeNum(e.recoveredOutAh,3)+" Ah",fontSize=12.sp)
            }
            HorizontalDivider()
            Text("实际遥测端点",fontWeight=FontWeight.SemiBold,fontSize=12.sp)
            if(failed)Text("原始遥测读取失败",fontSize=12.sp)
            else if(raw==null)Text("读取原始证据…",fontSize=12.sp)
            else listOf("前值" to raw?.first,"后值" to raw?.second).forEach{(title,p)->
                Text(title+" · "+(if(p==null)"未留档或采样冲突" else stamp(p.at)+" · 累计充/放 "+homeNum(p.cumIn,3)+" / "+homeNum(p.cumOut,3)+" Ah"),fontSize=12.sp)
            }
            Text("核对编号 "+e.reference,fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(catalog!=null&&battery==null)Text("当前资产归属待核对，不跳转到其他电池。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let{Text(it,fontSize=11.sp,color=MaterialTheme.colorScheme.error)}
        }
    },confirmButton={TextButton(onClick=close){Text("关闭")}},dismissButton={
        if(battery!=null&&catalog!=null)TextButton(enabled=!busy,onClick={
            busy=true;scope.launch{
                // ViewBattery deliberately does not change monitoredBattery, current vehicle, or capture.
                AssetCatalogService.apply(c,catalog.revision,AssetCommand.ViewBattery(battery))
                    .onSuccess{onBatteryOpened()}
                    .onFailure{error="查看电池失败，请重新打开详情";busy=false}
            }
        }){Text("查看对应电池")}
        else if(catalog==null&&n.pack==livePack)TextButton(onClick=onBatteryOpened){Text("查看电池能量")}
    })
}
@Composable private fun NoticeNumber(label:String,value:Int,min:Int,max:Int,unit:String,onSave:(Int)->Unit){
    var draft by rememberSaveable(label,value){mutableStateOf(value.toString())}
    val n=draft.toIntOrNull()
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
        Column(Modifier.weight(1f)){Text(label,fontSize=13.sp);Text("$min–$max $unit",fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        OutlinedTextField(draft,{if(it.length<=4&&it.all{v->v.isDigit()})draft=it},modifier=Modifier.width(82.dp),singleLine=true,
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),textStyle=MaterialTheme.typography.bodyMedium)
        TextButton(onClick={n?.let(onSave)},enabled=n!=null&&n in min..max&&n!=value){Text("保存",fontSize=12.sp)}
    }
}
@Composable internal fun NoticeSettingsPanel(pack:String?=null){
    val c=LocalContext.current
    val pref=remember(c){NoticePrefs.prefs(c)}
    var revision by remember{mutableIntStateOf(0)}
    fun bool(key:String,v:Boolean){pref.edit().putBoolean(key,v).apply();revision++}
    fun number(key:String,v:Int){if(NoticePrefs.allowedInt(key,v)){pref.edit().putInt(key,v).apply();revision++}}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){revision++}
    val master=remember(revision){NoticePrefs.master(c)}
    val allowed=remember(revision){NoticePublisher.permitted(c)}
    Text("系统通知",fontWeight=FontWeight.Bold,fontSize=15.sp)
    DeviceSwitch("弹出系统通知",master,{bool(NoticePrefs.MASTER,it)},if(allowed)"系统通知权限已开启" else "系统通知权限未开启")
    if(!allowed&&Build.VERSION.SDK_INT>=33)OutlinedButton(onClick={launcher.launch(Manifest.permission.POST_NOTIFICATIONS)},modifier=Modifier.fillMaxWidth()){Text("申请通知权限")}
    OutlinedButton(onClick={
        runCatching{c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))}
    },modifier=Modifier.fillMaxWidth()){Text("Android 通知频道设置")}
    UiHelp("系统横幅与声音由 Android 控制。已补偿、来源待核对及计数周期重置仅为数据记录；经核验的计数异常才按设置提醒。数据记录不弹窗、不计未读。自定义容量修正超阈值仍按设置提醒。","通知规则")
    NoticeCategory.entries.forEach{category->
        Card(Modifier.fillMaxWidth()){
            Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                val kinds=NoticeKind.entries.filter{it.category==category}
                val opened=remember(revision,category){kinds.count{NoticePrefs.system(c,it)}}
                DeviceDisclosure(category.label+"提醒","系统通知 $opened/${kinds.size}"){
                    kinds.forEach{k->key(k){
                        val enabled=remember(revision,k){NoticePrefs.system(c,k)}
                        DeviceSwitch(k.label,enabled,{bool(NoticePrefs.enabledKey(k),it)})
                        DeviceDisclosure(k.label+" · 规则"){
                            val cool=remember(revision,k){NoticePrefs.cooldown(c,k)}
                            NoticeNumber("同类弹窗冷却",cool,0,3600,"秒"){number(NoticePrefs.coolKey(k),it)}
                            if(k.canRecover)DeviceSwitch("恢复时也通知",remember(revision,k){NoticePrefs.recovery(c,k)},{bool(NoticePrefs.recoverKey(k),it)})
                            if(k in NoticePrefs.durationKinds)NoticeNumber("连续确认时间",remember(revision,k){NoticePrefs.duration(c,k)},1,120,"秒"){number(NoticePrefs.durationKey(k),it)}
                        }
                    }}
                }
            }
        }
    }
    Text("自定义提醒",fontWeight=FontWeight.Bold,fontSize=15.sp)
    val correctionAh=remember(revision,pack){NoticePrefs.correctionAh(c,pack)}
    var ahText by rememberSaveable(correctionAh){mutableStateOf(homeNum(correctionAh,2))}
    val ah=ahText.toDoubleOrNull()?.takeIf{it.isFinite()&&it in .05..50.0}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
        Column(Modifier.weight(1f)){Text("容量修正通知阈值",fontSize=13.sp);Text("0.05–50 Ah",fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        OutlinedTextField(ahText,{if(it.length<=6&&it.all{v->v.isDigit()||v=='.'})ahText=it},modifier=Modifier.width(100.dp),singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
        TextButton(onClick={ah?.let{pref.edit().putInt(RidePreferences.profileKey(pack,NoticePrefs.CORRECTION_MAH),(it*1000).toInt()).apply();revision++}},enabled=ah!=null&&ah!=correctionAh){Text("保存",fontSize=12.sp)}
    }
    NoticeNumber("SOC 变化幅度",remember(revision,pack){NoticePrefs.correctionSoc(c,pack)},1,100,"百分点"){pref.edit().putInt(RidePreferences.profileKey(pack,NoticePrefs.CORRECTION_SOC),it).apply();revision++}
    Text(if(pack==null)"默认电池配置" else "当前电池 "+pack.takeLast(8),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    UiHelp("合并后的疑似容量修正，绝对修正 Ah 或 SOC 变化任一达到阈值才弹通知；小修正仍保存，原始事件不合并删除。","容量修正规则")
    DeviceSwitch("充入达到目标电量",remember(revision){NoticePrefs.targetEnabled(c)},{bool(NoticePrefs.TARGET_ENABLED,it)},"按 BMS 报告电量和已有充入会话判断")
    NoticeNumber("目标电量",remember(revision){NoticePrefs.target(c)},1,100,"%"){number(NoticePrefs.TARGET,it)}
    DeviceSwitch("低续航估算提醒",remember(revision){NoticePrefs.rangeEnabled(c)},{bool(NoticePrefs.RANGE_ENABLED,it)},"沿用首页续航估算，缺少数据不提醒")
    NoticeNumber("剩余续航低于",remember(revision){NoticePrefs.range(c)},1,300,"km"){number(NoticePrefs.RANGE,it)}
    UiHelp("压差、温度、低电量数值使用下方当前电池的已有自定义阈值。连续异常不反复弹窗；断连不推断恢复。","其他提醒规则")
}
