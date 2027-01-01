package com.sockc.motodash

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable internal fun rememberAssetHistory(catalog:AssetCatalog?,history:SessionHistory):AssetHistorySnapshot?{
    val c=LocalContext.current
    val revision by AssetCatalogService.revision.collectAsState()
    val snapshot by produceState<AssetHistorySnapshot?>(null,catalog?.revision,history.rows,revision){
        if(catalog!=null)value=withContext(Dispatchers.IO){runCatching{AssetHistoryReader.snapshot(c)}.getOrNull()}
        else value=null
    }
    return snapshot
}
@Composable private fun AssetChoice(label:String,choices:List<Pair<AssetId?,String>>,value:AssetId?,tag:String,onChange:(AssetId?)->Unit){
    var open by remember{mutableStateOf(false)}
    Box{
        OutlinedButton({open=true},modifier=Modifier.testTag(tag)){Text(label+"："+(choices.firstOrNull{it.first==value}?.second?:"全部"),fontSize=12.sp,maxLines=1)}
        DropdownMenu(open,{open=false}){
            choices.forEach{(id,title)->DropdownMenuItem(text={Text(title)},onClick={open=false;onChange(id)})}
        }
    }
}
@Composable internal fun AssetHistoryFilters(catalog:AssetCatalog,onFilter:(AssetHistoryFilter)->Unit){
    var vehicle by rememberSaveable{mutableStateOf<String?>(null)}
    var battery by rememberSaveable{mutableStateOf<String?>(null)}
    val v=catalog.vehicles.firstOrNull{it.id.value==vehicle}?.id
    val b=catalog.batteries.firstOrNull{it.id.value==battery}?.id
    val filter=AssetHistoryFilter(v,b)
    LaunchedEffect(filter){onFilter(filter)}
    AssetHistoryFilters(catalog,filter){next->vehicle=next.vehicle?.value;battery=next.battery?.value}
}
/** Controlled variant keeps the history selection at the screen scope across tab changes. */
@Composable internal fun AssetHistoryFilters(catalog:AssetCatalog,filter:AssetHistoryFilter,onFilter:(AssetHistoryFilter)->Unit){
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        AssetChoice("车辆",listOf(null to "全部")+catalog.vehicles.map{it.id to (it.name+if(it.archivedAt!=null)"（归档）"else "")},filter.vehicle,"asset-stat-vehicle"){onFilter(filter.copy(vehicle=it))}
        AssetChoice("电池",listOf(null to "全部")+catalog.batteries.map{it.id to (it.name+if(it.archivedAt!=null)"（归档）"else "")},filter.battery,"asset-stat-battery"){onFilter(filter.copy(battery=it))}
    }
}
internal fun assetBatteryViewLabel(catalog:AssetCatalog):String{
    val viewed=catalog.selection.viewedBattery?:catalog.selection.monitoredBattery
    return if(viewed==catalog.selection.monitoredBattery)"当前监控电池" else "历史查看 · 不改变连接"
}

@Composable internal fun AssetBatteryPicker(catalog:AssetCatalog,compact:Boolean=false,showLabel:Boolean=true){
    val c=LocalContext.current;val scope=rememberCoroutineScope()
    var error by remember{mutableStateOf<String?>(null)}
    val viewed=catalog.selection.viewedBattery?:catalog.selection.monitoredBattery
    val choices=catalog.batteries.map{it.id to (it.name+if(it.archivedAt!=null)"（归档）"else "")}
    val change:(AssetId?)->Unit={id->scope.launch{AssetCatalogService.apply(c,catalog.revision,AssetCommand.ViewBattery(id)).onFailure{error=it.message}}}
    val label=assetBatteryViewLabel(catalog)
    if(compact){
        var open by remember{mutableStateOf(false)}
        Box{
            Row(Modifier.testTag("asset-battery-picker").clickable{open=true}.heightIn(min=36.dp),verticalAlignment=Alignment.CenterVertically){
                Text(choices.firstOrNull{it.first==viewed}?.second?:"未选择电池",fontSize=19.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,modifier=Modifier.weight(1f,false))
                Text(" ▾",fontSize=13.sp)
            }
            DropdownMenu(open,{open=false}){choices.forEach{(id,name)->DropdownMenuItem(text={Text(name)},onClick={open=false;change(id)})}}
        }
        if(showLabel)Text(label,fontSize=11.sp)
    }else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        AssetChoice("查看",choices,viewed,"asset-battery-picker",change)
        if(showLabel)Text(label,fontSize=11.sp,modifier=Modifier.padding(start=8.dp))
    }
    error?.let{Text(it,fontSize=11.sp,color=MaterialTheme.colorScheme.error)}
}
/** Keep the state and actual sample timestamp together; not the cloud query time. */
@Composable internal fun BatteryHeaderMetadata(label:String?,updated:String,timestampColor:Color=MaterialTheme.colorScheme.onSurfaceVariant){
    Row(Modifier.fillMaxWidth().testTag("battery-header-metadata"),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)){
        if(label!=null)Text(label,Modifier.weight(1f).testTag("battery-monitor-label"),fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        else Spacer(Modifier.weight(1f))
        Text(updated,Modifier.widthIn(max=200.dp).testTag("battery-updated-at"),fontSize=11.sp,color=timestampColor,
            maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.End)
    }
}

/** Advanced original-source viewing stays available without a permanent top-row button.
 * Choosing a historical partition never changes monitoring, ownership or recovery. */
@Composable internal fun AssetBatterySourceDialog(keys:List<String>,selected:String?,onSelect:(String)->Unit,onDismiss:()->Unit){
    if(keys.size<=1)return
    AlertDialog(onDismissRequest=onDismiss,title={Text("原始历史来源")},text={
        Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())){
            Text("仅切换历史查看来源，不改变监控电池。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            keys.forEachIndexed{i,k->
                TextButton({onSelect(k);onDismiss()},modifier=Modifier.fillMaxWidth().testTag("asset-raw-source-"+i)){
                    Text("来源 "+k.takeLast(8)+(if(i==0)"（最近）" else "")+(if(k==selected)" · 已选" else ""))
                }
            }
        }
    },confirmButton={TextButton(onDismiss){Text("关闭")}})
}
@Composable internal fun AssetBatteryAggregate(snapshot:AssetHistorySnapshot,battery:AssetId){
    val c=LocalContext.current
    val bills by ChargeBills.state.collectAsState();val links by ChargeGrouping.state.collectAsState()
    val totals=remember(snapshot,battery,bills,links){snapshot.index.summarize(snapshot.records,AssetHistoryFilter(battery=battery),bills,links)}
    val counters by produceState<AssetCounterSummary?>(null,snapshot,battery){value=withContext(Dispatchers.IO){runCatching{AssetCounterHistory.read(c,snapshot.index,battery)}.getOrNull()}}
    val cellHistory by produceState<List<OwnedEvidence<CellSnapshot>>?>(null,snapshot,battery){
        value=withContext(Dispatchers.IO){runCatching{AssetHistoryReader.health(c,snapshot,battery,System.currentTimeMillis())}.getOrNull()}
    }
    val corrections by produceState<CorrectionTotals?>(null,snapshot,battery){
        val now=System.currentTimeMillis()
        value=withContext(Dispatchers.IO){runCatching{AssetHistoryReader.correctionTotals(AssetHistoryReader.corrections(c,snapshot,battery,HistoryWindow((now-30L*86400000).coerceAtLeast(0L),now)))}.getOrNull()}
    }
    fun n(v:Double)=String.format(java.util.Locale.ROOT,"%.2f",v)
    Card(Modifier.fillMaxWidth().testTag("asset-battery-aggregate")){
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text("电池完整历史 · 所有采集来源",fontSize=13.sp)
            Text("骑行 ${totals.totals.rides} 次 · ${n(totals.totals.km)} km · 充入 ${n(totals.totals.chargedWh/1000)} kWh",fontSize=12.sp)
            counters?.let{Text("累计计数证据：${it.periods.size} 周期 · 充 ${n(it.reportedInAh)} / 放 ${n(it.reportedOutAh)} Ah（不重复计入实测）",fontSize=11.sp)}
            cellHistory?.let{rows->Text("近7天电芯健康样本：${rows.size} 条 · 最大压差 ${rows.maxOfOrNull{it.value.delta}?:"—"} mV",fontSize=11.sp)}
            corrections?.let{Text("近30天容量修正：${it.groups} 组 · 净 ${n(it.net)} Ah（非真实充放电）",fontSize=11.sp)}
        }
    }
}

/** Confirmation is made on the actual phone, after an exact source preview. */
@Composable internal fun AssetLegacyRecoveryCard(catalog:AssetCatalog,stopped:Boolean){
    val c=LocalContext.current
    val revision by AssetCatalogService.revision.collectAsState()
    val history by SessionStore.state.collectAsState()
    val preview by produceState<LegacyRecoveryPreview?>(null,catalog.revision,revision,history.rows){
        value=withContext(Dispatchers.IO){runCatching{SessionStore.backupAccess(c,AssetLegacyRecovery::preview)}.getOrNull()}
    }
    val candidate=preview?:return
    val coroutine=rememberCoroutineScope()
    var dialog by remember{mutableStateOf(false)}
    var running by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    Card(Modifier.fillMaxWidth().testTag("legacy-history-recovery")){
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text("恢复旧电池历史",fontSize=15.sp)
            Text("发现旧来源：骑行 ${candidate.rides} 次 · 充电 ${candidate.charges} 次",fontSize=12.sp)
            Text("原始记录仍在，确认归属后即可查看。",fontSize=12.sp)
            OutlinedButton({dialog=true},enabled=stopped&&!running){Text(if(running)"核验中…"else "确认历史归属")}
            if(!stopped)Text("请先停止监控并断开车机",fontSize=11.sp)
            error?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.error)}
        }
    }
    if(dialog)AlertDialog(onDismissRequest={dialog=false},title={Text("确认旧历史归属")},
        text={Text("来源 ${candidate.pack.takeLast(8)} 的历史均属于：\n车辆：${candidate.vehicleName}\n电池：${candidate.batteryName}\n\n骑行 ${candidate.rides} 次 · 充电 ${candidate.charges} 次。仅增加历史归属，不更改原始记录、连接或过去安装时间。")},
        confirmButton={TextButton({dialog=false;running=true;error=null;coroutine.launch{
            AssetLegacyRecovery.confirm(c,candidate).onFailure{error=it.message?:"历史确认失败"}
            running=false
        }},enabled=stopped&&!running){Text("全部属于，确认")}},
        dismissButton={TextButton({dialog=false}){Text("取消")}})
}
