package com.sockc.motodash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable private fun CapacityPromptActions(p:CapacityPromptRecord,kind:NoticeKind,currentPack:String?,live:Boolean,rated:Double,done:()->Unit={}){
    val c=LocalContext.current
    var message by remember(p.session,kind){mutableStateOf<String?>(null)}
    val start=kind==NoticeKind.CAPACITY_START
    val available=if(start)p.pendingStart else p.pendingEnd
    if(!available)return
    val detectors by AdvancedStore.state.collectAsState()
    val transition=start&&p.dischargeEnd!=null
    val unresolvedDischarge=start&&p.dischargeEnd==null&&detectors[p.pack]?.run?.charge==false
    fun select(accept:Boolean,closeOnly:Boolean=false){
        message=CapacityPrompts.choose(c,p.pack,p.session,kind,accept,currentPack,rated,closeOnly)
        if(message==null)done()
    }
    if(transition){
        val a=checkNotNull(p.dischargeEnd)
        Text("放电端点 ${a.startSoc} → ${a.endSoc}% · 净放出 ${homeNum(a.netAh,3)} Ah · 覆盖 ${homeNum(a.coverage*100,0)}% · ${homeTime(a.end)}",fontSize=12.sp)
        Button(onClick={select(true)},enabled=currentPack==p.pack&&live,modifier=Modifier.fillMaxWidth().testTag("capacity-prompt-start")){Text("结束放电并开启充电检测",fontSize=12.sp)}
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton(onClick={select(false,true)},enabled=currentPack==p.pack&&live,modifier=Modifier.weight(1f).testTag("capacity-prompt-finish-discharge")){Text("仅结束放电",fontSize=12.sp)}
            OutlinedButton(onClick={select(false)},enabled=currentPack==p.pack,modifier=Modifier.weight(1f).testTag("capacity-prompt-defer")){Text("本次忽略",fontSize=12.sp)}
        }
    }else if(unresolvedDischarge){
        Text(if(detectors[p.pack]?.dischargeHeld==true)"已有放电检测，充电前端点待核对。已暂停累计，请手动保存已测部分后再开始充电检测。" else "已有放电检测，端点待核对；原检测不会被自动覆盖。",color=MaterialTheme.colorScheme.error,fontSize=12.sp)
        OutlinedButton(onClick={select(false)},enabled=currentPack==p.pack,modifier=Modifier.fillMaxWidth().testTag("capacity-prompt-defer")){Text("本次忽略",fontSize=12.sp)}
    }else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        OutlinedButton(onClick={select(false)},enabled=currentPack==p.pack&&(start||live),modifier=Modifier.weight(1f).testTag("capacity-prompt-defer")){
            Text(if(start)"本次忽略" else "确认",fontSize=12.sp)
        }
        Button(onClick={select(true)},enabled=currentPack==p.pack&&live,modifier=Modifier.weight(1.6f).testTag("capacity-prompt-start")){
            Text(if(start)"开始检测" else "确认并开启放电检测",fontSize=12.sp)
        }
    }
    message?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=11.sp)}
}
@Composable internal fun CapacityHomePrompt(pack:String?,live:Boolean,rated:Double){
    if(pack==null)return
    val c=LocalContext.current
    val all by CapacityPrompts.state.collectAsState()
    val detectors by AdvancedStore.state.collectAsState()
    LaunchedEffect(pack){CapacityPrompts.load(c,pack);AdvancedStore.load(c,pack)}
    val p=all[pack]
    val kind=when{p?.pendingEnd==true->NoticeKind.CAPACITY_END;p?.pendingStart==true->NoticeKind.CAPACITY_START;else->null}
    val run=detectors[pack]?.run
    val held=detectors[pack]?.dischargeHeld==true
    if(kind!=null&&p!=null){
        val start=kind==NoticeKind.CAPACITY_START
        Card(Modifier.fillMaxWidth().testTag("home-capacity-prompt"),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.primaryContainer)){
            Column(Modifier.fillMaxWidth().padding(8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(if(start){if(p.dischargeEnd!=null||held)"检测到充电，是否结束放电检测？" else "检测到充电，是否开启容量检测？"} else "检测到停止充入，请确认是否充电结束",fontWeight=FontWeight.Bold,fontSize=15.sp,color=MaterialTheme.colorScheme.onPrimaryContainer)
                Text(if(start){if(p.dischargeEnd!=null)"先保存放电端点 · 新检测从接受后的有效样本起测" else if(held)"已暂停放电检测 · 端点待核对" else "从当前有效样本起测"} else "沿用充电结束端点 · 无需立即骑行",fontSize=11.sp)
                p.anchor?.dischargeStart?.let{a->Text("端点 ${a.startSoc}% · ${homeNum(a.startAh,2)} Ah · ${homeNum(a.startVoltage,2)} V · ${homeTime(a.start)}",fontSize=11.sp)}
                if(!live)Text("电池离线 · 等待恢复，不推断充满",fontSize=11.sp)
                if(p.gap)Text("部分采样缺失 · 见证据",fontSize=11.sp)
                CapacityPromptActions(p,kind,pack,live,rated)
            }
        }
    }else if(run!=null){
        Card(Modifier.fillMaxWidth().testTag("home-capacity-running")){
            Column(Modifier.fillMaxWidth().padding(9.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text((if(run.charge)"独立充电检测" else "独立放电检测")+(if(held)" · 充电前已暂停，待结算" else if(live)" · 进行中" else " · 离线等待恢复"),fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                Text("已测 ${homeNum(run.netAh,3)} Ah · SOC ${run.startSoc} → ${run.endSoc}% · 覆盖 ${homeNum(run.coverage*100,0)}%",fontSize=11.sp)
            }
        }
    }
}
@Composable internal fun CapacityNoticeActions(n:NoticeEntry,currentPack:String?,live:Boolean){
    if(n.kind.category!=NoticeCategory.CAPACITY||n.sessionId==null||n.pack!=currentPack)return
    val c=LocalContext.current
    val states by CapacityPrompts.state.collectAsState()
    LaunchedEffect(n.pack){CapacityPrompts.load(c,n.pack)}
    val p=states[n.pack]?.takeIf{it.session==n.sessionId}?:return
    CapacityPromptActions(p,n.kind,currentPack,live,AssetBatteryPreferences.read(c,n.pack).ratedAh)
}
@Composable internal fun CapacityPromptDialog(n:NoticeEntry,currentPack:String?,live:Boolean,close:()->Unit,openSession:()->Unit,openCapacity:(()->Unit)?){
    val c=LocalContext.current
    val states by CapacityPrompts.state.collectAsState()
    val detectors by AdvancedStore.state.collectAsState()
    LaunchedEffect(n.pack){CapacityPrompts.load(c,n.pack);AdvancedStore.load(c,n.pack)}
    val p=states[n.pack]?.takeIf{it.session==n.sessionId}
    val run=detectors[n.pack]?.run
    AlertDialog(onDismissRequest=close,title={Text(if(n.kind==NoticeKind.CAPACITY_START&&(p?.dischargeEnd!=null||detectors[n.pack]?.dischargeHeld==true))"检测到充电 · 结束放电检测？" else n.title)},text={
        Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
            Text(n.detail,fontSize=13.sp)
            Text(homeTime(n.at),fontSize=11.sp)
            if(p!=null){
                p.anchor?.dischargeStart?.let{a->Text("最近核验端点 ${a.startSoc}% · ${homeNum(a.startAh,3)} Ah · ${homeNum(a.startVoltage,2)} V · ${homeTime(a.start)}\n累计充入 ${homeNum(a.startIn,3)} Ah · 放出 ${homeNum(a.startOut,3)} Ah",fontSize=12.sp)}
                val pending=if(n.kind==NoticeKind.CAPACITY_START)p.pendingStart else p.pendingEnd
                if(pending&&currentPack==n.pack){
                    if(!live)Text("电池离线 · 等待有效数据",fontSize=11.sp)
                    CapacityPromptActions(p,n.kind,currentPack,live,AssetBatteryPreferences.read(c,n.pack).ratedAh)
                }
                else Text(if(pending)"请切换至对应监控电池" else "此提醒已处理或充电状态已变化",fontSize=11.sp)
            }else Text("历史充入会话 · 不执行旧提醒动作",fontSize=11.sp)
            if(run!=null&&p?.anchor?.dischargeStart?.start==run.start&&!run.charge)
                Text("已开启本次放电检测 · 实测 ${homeNum(run.netAh,3)} Ah",fontSize=12.sp)
            TextButton(onClick=openSession){Text("查看对应充入会话")}
            openCapacity?.let{TextButton(onClick=it){Text("查看容量检测")}}
        }
    },confirmButton={TextButton(onClick=close){Text("关闭")}})
}
