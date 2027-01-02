package com.sockc.motodash

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import java.util.UUID

internal data class ControlLocal(val grant:NiuControlGrant?,val receipt:NiuControlReceipt?,val diagnostic:NiuControlDiagnostic?)
private suspend fun saveControlDiagnostic(c:android.content.Context,b:NiuCloudBinding,d:NiuControlDiagnostic){
    withContext(Dispatchers.IO){NiuCloudStore.ifCurrent(c,b){NiuControlStore.recordDiagnostic(c,b,d)}}
}
@Composable internal fun rememberControlLocal(b:NiuCloudBinding):ControlLocal?{
    val c=LocalContext.current
    val rev by NiuControlStore.revision.collectAsState()
    val value by produceState<Pair<String,ControlLocal>?>(null,b.generation,rev){
        value=b.generation to withContext(Dispatchers.IO){ControlLocal(NiuControlStore.read(c,b),NiuControlStore.receipt(c,b),NiuControlStore.diagnostic(c,b))}
    }
    return value?.takeIf{it.first==b.generation}?.second
}
@Composable internal fun NiuControlSettings(binding:NiuCloudBinding,revision:Long){
    val c=LocalContext.current
    val local=rememberControlLocal(binding)
    val grant=local?.grant
    val visible by MonitorService.phoneVisible.collectAsState()
    var token by remember(binding.generation){mutableStateOf("")}
    var tested by remember(binding.generation){mutableStateOf<Set<NiuControlAction>?>(null)}
    var capability by remember(binding.generation){mutableStateOf<NiuControlCapabilities?>(null)}
    var note by remember(binding.generation){mutableStateOf<String?>(null)}
    var clear by remember(binding.generation){mutableStateOf(false)}
    var busy by remember(binding.generation){mutableStateOf(false)}
    var task by remember(binding.generation){mutableStateOf<Job?>(null)}
    val work=rememberCoroutineScope()
    LaunchedEffect(visible,revision,binding.generation){if(!visible){task?.cancel();token="";tested=null;capability=null}}
    fun current()=controlScopeCurrent(c,binding,revision)
    fun save(g:NiuControlGrant){
        if(busy||!current())return
        busy=true
        task=work.launch{
            try{
                val ok=withContext(Dispatchers.IO){
                    current()&&controlExactScope(c,binding,revision)&&(NiuCloudStore.ifCurrent(c,binding){NiuControlStore.save(c,binding,g)}==true)
                }
                note=if(ok)"已保存 · 服务器独立授权仍须有效" else "保存失败或车辆已变化"
            }finally{busy=false}
        }
    }
    HorizontalDivider()
    Text("云端控车",fontSize=16.sp,modifier=Modifier.testTag("cloud-control-settings"))
    Text("独立授权；仅手机现场操作。车况不满足安全条件时服务器拒绝执行。",fontSize=12.sp)
    OutlinedTextField(token,{token=it;tested=null;capability=null},label={Text("独立控车访问凭据")},visualTransformation=PasswordVisualTransformation(),
        enabled=!busy,singleLine=true,modifier=Modifier.fillMaxWidth().testTag("cloud-control-token"))
    val effectiveToken=token.takeIf{it.isNotEmpty()}?:grant?.token.orEmpty()
    OutlinedButton({
        val candidate=effectiveToken
        tested=null;capability=null;busy=true;note=null
        task=work.launch{
            try{
                if(!current())return@launch
                if(!withContext(Dispatchers.IO){controlExactScope(c,binding,revision)})return@launch
                val result=NiuControlClient.capabilities(binding,candidate)
                if(!current())return@launch
                capability=result;tested=result.actions
                saveControlDiagnostic(c,binding,NiuControlDiagnostic(NiuControlStage.CAPABILITIES))
                note=if(result.actions.isEmpty())"服务器未启用该车辆控车能力" else "能力已读取："+result.actions.joinToString(" · "){it.title}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){val f=e as? NiuControlFailure;note=f?.userLabel?:"连接测试失败";saveControlDiagnostic(c,binding,f?.diagnostic?:NiuControlDiagnostic(NiuControlStage.CAPABILITIES))}
            finally{busy=false}
        }
    },enabled=visible&&!busy&&NiuControlPolicy.validToken(effectiveToken,binding.token),modifier=Modifier.fillMaxWidth().testTag("cloud-control-test")){Text(if(busy)"处理中…" else "测试控车接口 / 能力")}
    capability?.let{result->
        Text("能力查询耗时：${cloudDuration(result.responseMs)} · "+(if(result.localAuthorization==true&&result.ownerVerified==false)"服务器本地授权（现场提交时核验车主）" else "不代替现场安全复核"),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.testTag("control-capability-duration"))
        if(result.blocked==true)Text("服务器存在未决控车 · 需本人现场核对",fontSize=12.sp,color=MaterialTheme.colorScheme.error)
    }
    if(tested?.isNotEmpty()==true&&NiuControlPolicy.validToken(effectiveToken,binding.token)){
        Button({val t=effectiveToken;save(NiuControlGrant(t,false,emptySet()));token="";note="控车授权已保存（默认关闭）"},
            enabled=!busy&&visible,modifier=Modifier.fillMaxWidth()){Text("保存控车授权（默认关闭）")}
    }
    if(grant!=null){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("云端控车总开关",Modifier.weight(1f),fontSize=13.sp)
            Switch(grant.enabled,{save(NiuControlGrant(grant.token,it,grant.actions))},enabled=!busy&&visible)
        }
        Text("权限开关按本车保存；实际能力由服务器再次核验。",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        NiuControlAction.entries.forEach{action->
            val verified=(tested?.contains(action)==true)||action in grant.actions
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(action.title,Modifier.weight(1f),fontSize=13.sp)
                Switch(action in grant.actions,{on->
                    val next=if(on)grant.actions+action else grant.actions-action
                    save(NiuControlGrant(grant.token,grant.enabled,next))
                },enabled=!busy&&visible&&verified)
            }
        }
        TextButton({clear=true},enabled=!busy&&visible){Text("清除控车授权")}
    }
    local?.receipt?.let{Text("最近控车：${it.action.title} · ${it.label}",fontSize=12.sp)}
    local?.diagnostic?.let{Text(it.detail(),fontSize=12.sp,modifier=Modifier.testTag("cloud-control-diagnostic"),color=MaterialTheme.colorScheme.onSurfaceVariant)}
    note?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("清除本车控车授权？")},text={Text("删除本机独立控车凭据及权限，不影响只读接口。服务器授权需在 VPS 独立撤销。未决执行记录保留。")},
        confirmButton={TextButton({clear=false;task=work.launch{withContext(Dispatchers.IO){NiuCloudStore.ifCurrent(c,binding){NiuControlStore.remove(c,binding)}};tested=null;capability=null;token=""}}){Text("清除")}},
        dismissButton={TextButton({clear=false}){Text("取消")}})
}

/** This is rendered only on the phone HomeOverview; no background sender or car surface. */
@Composable internal fun NiuHomeControls(data:HomeData,runDisplay:VehicleRunDisplay?=null,onDetails:()->Unit){
    val b=rememberNiuCloudBinding(data.cloudScope)?:return
    key(b.generation){NiuHomeControlRow(b,data,onDetails,runDisplay)}
}
@Composable private fun NiuHomeControlRow(b:NiuCloudBinding,data:HomeData,onDetails:()->Unit,runDisplay:VehicleRunDisplay?){
    val c=LocalContext.current
    val local=rememberControlLocal(b)?:return
    val g=local.grant?.takeIf{it.enabled&&it.actions.isNotEmpty()}?:return
    val receipts=local.receipt
    val visible by MonitorService.phoneVisible.collectAsState()
    val revision by AssetCatalogService.revision.collectAsState()
    val stateMap by NiuCloudRuntime.states.collectAsState()
    val read=stateMap[b.generation]
    val bindingVerified=read?.authPaused!=true
    val currentRead=read?.read?.takeIf{r->receipts==null||(r.reportAt?:0L)>=receipts.at}
    val run=runDisplay?:rememberVehicleRunDisplay(b,currentRead,read?.vehicleEvidenceUncertain!=false,receipts,data.d)
    val badge=NiuPowerBadge(run.actualPower,run.state.title,run.historical,run.state)
    val power=badge.actual
    val work=rememberCoroutineScope()
    var chooser by remember{mutableStateOf(false)}
    var diagnosticExpanded by remember{mutableStateOf(false)}
    var challenge by remember{mutableStateOf<NiuControlChallenge?>(null)}
    var confirmNearby by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var phase by remember{mutableStateOf("")}
    var note by remember{mutableStateOf<String?>(null)}
    var task by remember{mutableStateOf<Job?>(null)}
    val latestSafe by rememberUpdatedState((!run.blocksControl||run.state==VehicleRunState.CONTROL_PENDING&&!run.pendingHazard)&&!NiuControlPolicy.localConflict(data.d,SystemClock.elapsedRealtime(),VehicleMotion.assess(SystemClock.elapsedRealtime()).possibleMotion()))
    val latestEnabled by rememberUpdatedState(g.enabled)
    val latestBindingVerified by rememberUpdatedState(bindingVerified)
    val safe=visible&&latestSafe&&bindingVerified&&controlLocallySafe(c,b,revision)
    LaunchedEffect(visible,revision,safe){
        if(!safe){chooser=false;challenge=null;confirmNearby=false;task?.cancel()}
    }
    fun admitted(rev:Long)=latestSafe&&latestEnabled&&latestBindingVerified&&NiuCloudRuntime.states.value[b.generation]?.authPaused!=true&&controlLocallySafe(c,b,rev)
    fun refreshAfterOutcome(result:NiuControlOutcome,rev:Long){
        if(result.state !in setOf(NiuControlState.ACCEPTED,NiuControlState.SUCCESS))return
        // Read-only refresh, independent of control; obey the existing BMS/foreground/scope/cooldown gate.
        work.launch{
            fun admittedRead()=cloudAdmitted(c,b.scope,rev)&&controlScopeCurrent(c,b,rev)
            if(admittedRead()&&NiuCloudRuntime.due(b,true)==0L)NiuCloudRuntime.request(c,b,::admittedRead,manual=true)
        }
    }
    fun prepare(action:NiuControlAction){
        if(!safe||busy||receipts?.unresolved==true||action !in g.actions)return
        val rev=revision
        chooser=false;busy=true;phase="准备核验 · 尚未发送";challenge=null;confirmNearby=false;note=null;diagnosticExpanded=false
        task=work.launch{
            try{
                if(!admitted(rev))return@launch
                val p=NiuControlClient.prepare(b,g,action,UUID.randomUUID().toString()){admitted(rev)&&controlExactScope(c,b,rev)}
                if(admitted(rev)){challenge=p;note="准备通过 · 等待本人现场确认（未发送）";p.diagnostic?.let{saveControlDiagnostic(c,b,it)}}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){val f=e as? NiuControlFailure;note="准备失败 · 未发送";saveControlDiagnostic(c,b,f?.diagnostic?:NiuControlDiagnostic(NiuControlStage.PREPARE))}
            finally{busy=false}
        }
    }
    fun execute(p:NiuControlChallenge){
        if(!safe||busy||!confirmNearby||receipts?.unresolved==true||!NiuControlPolicy.validChallenge(p,SystemClock.elapsedRealtime()))return
        val rev=revision
        challenge=null;confirmNearby=false;busy=true;phase="现场确认完成 · 服务端最终核验";note=null;diagnosticExpanded=false
        task=work.launch{
            val attempt=NiuControlReceipt(p.requestId,p.action,NiuControlState.UNKNOWN)
            var saved=false
            try{
                saved=withContext(Dispatchers.IO){
                    val current=NiuControlStore.read(c,b)
                    admitted(rev)&&controlExactScope(c,b,rev)&&current!=null&&current.enabled&&current.token==g.token&&p.action in current.actions&&
                        NiuCloudStore.matches(c,b)&&
                        NiuControlStore.begin(c,b,attempt)
                }
                if(!saved){note="控车许可已变化或存在未决请求";return@launch}
                val result=NiuControlClient.execute(c,b,g,p,{admitted(rev)},{controlExactScope(c,b,rev)})
                withContext(Dispatchers.IO){NiuControlStore.record(c,b,attempt.copy(state=if(p.action==NiuControlAction.SEAT&&result.state==NiuControlState.SUCCESS)NiuControlState.UNKNOWN else result.state,resolved=result.resolved))}
                result.diagnostic?.let{saveControlDiagnostic(c,b,it)}
                note=if(result.state==NiuControlState.FAILED&&result.diagnostic?.sent==false)"最终复核拒绝 · 已确认未发送" else if(p.action==NiuControlAction.SEAT&&result.state!=NiuControlState.FAILED)"座筒结果需现场确认" else result.state.label
                refreshAfterOutcome(result,rev)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val f=e as? NiuControlFailure
                if(saved&&f?.neverSent==true){
                    withContext(Dispatchers.IO){NiuControlStore.record(c,b,attempt.copy(state=NiuControlState.FAILED))}
                    note="最终复核拒绝 · 已确认未发送"
                }else note=if(saved)"结果未知 · 不自动重发，现场核对后查询结果" else "未发送，安全核验失败"
                saveControlDiagnostic(c,b,f?.diagnostic?:NiuControlDiagnostic(NiuControlStage.EXECUTE))
            }
            finally{busy=false}
        }
    }
    fun observe(r:NiuControlReceipt){
        if(busy||!visible||!controlScopeCurrent(c,b,revision))return
        val rev=revision
        busy=true;phase="结果查询 · 不会重发";note=null
        task=work.launch{
            try{
                val result=NiuControlClient.result(b,g,r.requestId){controlExactScope(c,b,rev)}
                if(!controlScopeCurrent(c,b,rev))return@launch
                result.diagnostic?.let{saveControlDiagnostic(c,b,it)}
                withContext(Dispatchers.IO){if(NiuControlStore.receipt(c,b)?.requestId==r.requestId)NiuControlStore.record(c,b,r.copy(state=if(r.action==NiuControlAction.SEAT&&result.state==NiuControlState.SUCCESS)NiuControlState.UNKNOWN else result.state,resolved=result.resolved))}
                note=if(result.resolved)"结果未知 · 服务器已完成现场核对" else "已查询 · "+result.state.label
                refreshAfterOutcome(result,rev)
            } catch(e:CancellationException){throw e}
            catch(e:Exception){note="结果仍待核对 · 不自动重发";saveControlDiagnostic(c,b,(e as? NiuControlFailure)?.diagnostic?:NiuControlDiagnostic(NiuControlStage.RESULT))}
            finally{busy=false}
        }
    }
    val allow=safe&&!busy&&receipts?.unresolved!=true&&run.state!=VehicleRunState.CONTROL_PENDING
    Column(Modifier.fillMaxWidth().testTag("home-cloud-controls"),verticalArrangement=Arrangement.spacedBy(2.dp)){
        val powerAllowed=g.actions.any{it!=NiuControlAction.SEAT}
        NiuControlButtons(badge,allow&&powerAllowed&&(power!=true||NiuControlAction.OFF in g.actions)&&(power!=false||NiuControlAction.ON in g.actions),
            allow&&NiuControlAction.SEAT in g.actions,
            {when(power){true->prepare(NiuControlAction.OFF);false->prepare(NiuControlAction.ON);null->chooser=true}},
            {prepare(NiuControlAction.SEAT)},onDetails)
        if(busy){
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            Text(phase+" · 请勿重复操作",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(!safe)Text(if(!bindingVerified)"云端绑定已暂停 · 重新核验后才能控车" else "骑行、充电、车机连接或车辆身份变化时禁止控车",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        receipts?.let{r->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(r.action.title+" · "+r.label,Modifier.weight(1f),fontSize=11.sp)
                if(r.unresolved)TextButton({observe(r)},enabled=!busy&&visible){Text("查询结果",fontSize=12.sp)}
            }
        }
        note?.let{Text(it,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        local.diagnostic?.takeIf{it.reasons.isNotEmpty()||it.ageSeconds!=null||it.httpCode!=null}?.let{
            Text(if(diagnosticExpanded)"收起执行详情 −" else "执行详情 +",fontSize=11.sp,color=MaterialTheme.colorScheme.primary,modifier=Modifier.testTag("home-control-diagnostic").clickable{diagnosticExpanded=!diagnosticExpanded}.padding(vertical=4.dp))
            if(diagnosticExpanded){Text(run.detail(),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(it.detail(),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
    }
    if(chooser)AlertDialog(onDismissRequest={chooser=false},title={Text("电源状态未知")},text={Text("选择操作；服务器将重新核对车辆、静止状态及电源状态。")},
        confirmButton={Row{
            if(NiuControlAction.ON in g.actions)TextButton({prepare(NiuControlAction.ON)},enabled=allow){Text("开机")}
            if(NiuControlAction.OFF in g.actions)TextButton({prepare(NiuControlAction.OFF)},enabled=allow){Text("关机")}
        }},dismissButton={TextButton({chooser=false}){Text("取消")}})
    challenge?.let{p->
        AlertDialog(onDismissRequest={challenge=null;confirmNearby=false},title={Text("确认"+p.action.title+"？")},
            text={Column(Modifier.verticalScroll(rememberScrollState())){
                Text("准备核验通过，尚未发送车辆指令。仅在本人位于车辆旁且最终复核通过时执行一次。",fontSize=13.sp)
                p.diagnostic?.ageText?.let{Text("服务端核验时上报年龄：$it",fontSize=12.sp,modifier=Modifier.testTag("cloud-prepare-age"))}
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(confirmNearby,{confirmNearby=it},modifier=Modifier.testTag("cloud-control-nearby"))
                    Text("我在车旁亲眼确认：停放稳固、无人骑乘、未充电，座筒已关（开机时），不会碰油门，周围安全。",fontSize=13.sp)
                }
                Text("超时或不明确时不自动重发。关机和打开座筒也需现场核对。",fontSize=12.sp)
            }},confirmButton={TextButton({execute(p)},enabled=confirmNearby&&allow,modifier=Modifier.testTag("cloud-control-confirm")){Text("确认执行一次")}},
            dismissButton={TextButton({challenge=null;confirmNearby=false}){Text("取消")}})
    }
}

internal data class NiuPowerBadge(val actual:Boolean?,val label:String,val historical:Boolean=false,val state:VehicleRunState?=null)
internal fun niuPowerBadge(read:NiuCloudRead?,receipt:NiuControlReceipt?,now:Long,cached:Boolean):NiuPowerBadge{
    val recent=read?.takeIf{receipt==null||(it.reportAt?:0L)>=receipt.at}
    val run=VehicleRunPolicy.decide(VehicleRunEvidence(now,now,cloud=recent,cached=cached,scoped=true,pending=receipt?.unresolved==true))
    return NiuPowerBadge(run.actualPower,run.state.title,run.historical,run.state)
}
private enum class NiuControlGlyph{POWER,SEAT,CLOUD}
@Composable private fun NiuControlGlyphIcon(kind:NiuControlGlyph,tint:Color){
    Canvas(Modifier.size(17.dp).testTag("niu-icon-"+kind.name.lowercase())){
        val stroke=1.65.dp.toPx()
        val w=size.width
        val h=size.height
        when(kind){
            NiuControlGlyph.POWER->{
                drawArc(tint,-52f,284f,false,Offset(w*.12f,h*.14f),Size(w*.76f,h*.76f),style=Stroke(stroke,cap=StrokeCap.Round))
                drawLine(tint,Offset(w*.5f,h*.07f),Offset(w*.5f,h*.48f),stroke,StrokeCap.Round)
            }
            NiuControlGlyph.SEAT->{
                val path=Path().apply{moveTo(w*.11f,h*.61f);quadraticBezierTo(w*.2f,h*.37f,w*.45f,h*.37f);lineTo(w*.82f,h*.33f);quadraticBezierTo(w*.93f,h*.4f,w*.91f,h*.54f);lineTo(w*.83f,h*.72f);lineTo(w*.19f,h*.72f);close()}
                drawPath(path,tint,style=Stroke(stroke,cap=StrokeCap.Round))
                drawLine(tint,Offset(w*.28f,h*.8f),Offset(w*.73f,h*.8f),stroke,StrokeCap.Round)
            }
            NiuControlGlyph.CLOUD->{
                val path=Path().apply{moveTo(w*.23f,h*.78f);cubicTo(w*.02f,h*.78f,w*.03f,h*.41f,w*.28f,h*.43f);cubicTo(w*.35f,h*.12f,w*.69f,h*.12f,w*.77f,h*.43f);cubicTo(w*.99f,h*.41f,w*.99f,h*.77f,w*.78f,h*.78f);close()}
                drawPath(path,tint,style=Stroke(stroke,cap=StrokeCap.Round))
            }
        }
    }
}
@Composable internal fun NiuControlButtons(badge:NiuPowerBadge,powerEnabled:Boolean,seatEnabled:Boolean,onPower:()->Unit,onSeat:()->Unit,onDetails:()->Unit){
    val normal=MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().testTag("niu-control-buttons"),horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically){
        OutlinedButton(onPower,enabled=powerEnabled,modifier=Modifier.weight(1f).heightIn(min=40.dp).testTag("home-cloud-power"),contentPadding=PaddingValues(horizontal=3.dp,vertical=0.dp)){
            val tint=when(badge.state){VehicleRunState.RIDING,VehicleRunState.ON->Color(0xff28b98a);VehicleRunState.CHARGING->Color(0xff479bdd);VehicleRunState.CONTROL_PENDING->MaterialTheme.colorScheme.tertiary;else->if(badge.actual==true)Color(0xff28b98a)else normal}
            if(badge.state==VehicleRunState.CONTROL_PENDING)CircularProgressIndicator(Modifier.size(15.dp),strokeWidth=1.5.dp,color=tint) else NiuControlGlyphIcon(NiuControlGlyph.POWER,tint)
            Spacer(Modifier.width(3.dp))
            Text(badge.label,fontSize=11.sp,color=tint,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        OutlinedButton(onSeat,enabled=seatEnabled,modifier=Modifier.weight(1f).heightIn(min=40.dp).testTag("home-cloud-seat"),contentPadding=PaddingValues(horizontal=3.dp,vertical=0.dp)){
            val tint=if(seatEnabled)MaterialTheme.colorScheme.primary else normal.copy(alpha=.65f)
            NiuControlGlyphIcon(NiuControlGlyph.SEAT,tint);Spacer(Modifier.width(3.dp));Text("座筒",fontSize=11.sp,maxLines=1)
        }
        OutlinedButton(onDetails,modifier=Modifier.weight(1f).heightIn(min=40.dp).testTag("home-cloud-condition"),contentPadding=PaddingValues(horizontal=3.dp,vertical=0.dp)){
            NiuControlGlyphIcon(NiuControlGlyph.CLOUD,MaterialTheme.colorScheme.primary);Spacer(Modifier.width(3.dp));Text("云端车况",fontSize=11.sp,maxLines=1)
        }
    }
}
