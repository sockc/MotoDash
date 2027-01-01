package com.sockc.motodash

import android.os.SystemClock
import androidx.compose.foundation.layout.*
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

private data class ControlLocal(val grant:NiuControlGrant?,val receipt:NiuControlReceipt?)
@Composable private fun rememberControlLocal(b:NiuCloudBinding):ControlLocal?{
    val c=LocalContext.current
    val rev by NiuControlStore.revision.collectAsState()
    val value by produceState<Pair<String,ControlLocal>?>(null,b.generation,rev){
        value=b.generation to withContext(Dispatchers.IO){ControlLocal(NiuControlStore.read(c,b),NiuControlStore.receipt(c,b))}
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
    var note by remember(binding.generation){mutableStateOf<String?>(null)}
    var clear by remember(binding.generation){mutableStateOf(false)}
    var busy by remember(binding.generation){mutableStateOf(false)}
    var task by remember(binding.generation){mutableStateOf<Job?>(null)}
    val work=rememberCoroutineScope()
    LaunchedEffect(visible,revision,binding.generation){if(!visible){task?.cancel();token="";tested=null}}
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
    OutlinedTextField(token,{token=it;tested=null},label={Text("独立控车访问凭据")},visualTransformation=PasswordVisualTransformation(),
        enabled=!busy,singleLine=true,modifier=Modifier.fillMaxWidth().testTag("cloud-control-token"))
    val effectiveToken=token.takeIf{it.isNotEmpty()}?:grant?.token.orEmpty()
    OutlinedButton({
        val candidate=effectiveToken
        tested=null;busy=true;note=null
        task=work.launch{
            try{
                if(!current())return@launch
                if(!withContext(Dispatchers.IO){controlExactScope(c,binding,revision)})return@launch
                val actions=NiuControlClient.capabilities(binding,candidate)
                if(!current())return@launch
                tested=actions
                note=if(actions.isEmpty())"服务器未启用该车辆控车能力" else "接口核验通过："+actions.joinToString(" · "){it.title}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){note=(e as? NiuCloudFailure)?.kind?:"连接测试失败"}
            finally{busy=false}
        }
    },enabled=visible&&!busy&&NiuControlPolicy.validToken(effectiveToken,binding.token),modifier=Modifier.fillMaxWidth().testTag("cloud-control-test")){Text(if(busy)"处理中…" else "测试控车接口 / 能力")}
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
    note?.let{Text(it,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    if(clear)AlertDialog(onDismissRequest={clear=false},title={Text("清除本车控车授权？")},text={Text("删除本机独立控车凭据及权限，不影响只读接口。服务器授权需在 VPS 独立撤销。未决执行记录保留。")},
        confirmButton={TextButton({clear=false;task=work.launch{withContext(Dispatchers.IO){NiuCloudStore.ifCurrent(c,binding){NiuControlStore.remove(c,binding)}};tested=null;token=""}}){Text("清除")}},
        dismissButton={TextButton({clear=false}){Text("取消")}})
}

/** This is rendered only on the phone HomeOverview; no background sender or car surface. */
@Composable internal fun NiuHomeControls(data:HomeData,onDetails:()->Unit){
    val b=rememberNiuCloudBinding(data.cloudScope)?:return
    key(b.generation){NiuHomeControlRow(b,data,onDetails)}
}
@Composable private fun NiuHomeControlRow(b:NiuCloudBinding,data:HomeData,onDetails:()->Unit){
    val c=LocalContext.current
    val local=rememberControlLocal(b)?:return
    val g=local.grant?.takeIf{it.enabled&&it.actions.isNotEmpty()}?:return
    val receipts=local.receipt
    val visible by MonitorService.phoneVisible.collectAsState()
    val revision by AssetCatalogService.revision.collectAsState()
    val stateMap by NiuCloudRuntime.states.collectAsState()
    val read=stateMap[b.generation]
    val power=NiuControlPolicy.powerState(read?.read?.takeIf{r->receipts==null||(r.reportAt?:0L)>=receipts.at},System.currentTimeMillis(),read?.cached!=false)
    val work=rememberCoroutineScope()
    var chooser by remember{mutableStateOf(false)}
    var challenge by remember{mutableStateOf<NiuControlChallenge?>(null)}
    var confirmNearby by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var note by remember{mutableStateOf<String?>(null)}
    var task by remember{mutableStateOf<Job?>(null)}
    val latestSafe by rememberUpdatedState(!NiuControlPolicy.localConflict(data.d,SystemClock.elapsedRealtime(),VehicleMotion.assess(SystemClock.elapsedRealtime()).possibleMotion()))
    val latestEnabled by rememberUpdatedState(g.enabled)
    val safe=visible&&latestSafe&&controlLocallySafe(c,b,revision)
    LaunchedEffect(visible,revision,safe){
        if(!safe){chooser=false;challenge=null;confirmNearby=false;task?.cancel()}
    }
    fun admitted(rev:Long)=latestSafe&&latestEnabled&&controlLocallySafe(c,b,rev)
    fun prepare(action:NiuControlAction){
        if(!safe||busy||receipts?.unresolved==true||action !in g.actions)return
        val rev=revision
        chooser=false;busy=true;challenge=null;confirmNearby=false;note=null
        task=work.launch{
            try{
                if(!admitted(rev))return@launch
                val p=NiuControlClient.prepare(b,g,action,UUID.randomUUID().toString()){admitted(rev)&&controlExactScope(c,b,rev)}
                if(admitted(rev))challenge=p
            }catch(e:CancellationException){throw e}
            catch(e:Exception){note=(e as? NiuCloudFailure)?.kind?:"安全核验失败"}
            finally{busy=false}
        }
    }
    fun execute(p:NiuControlChallenge){
        if(!safe||busy||!confirmNearby||receipts?.unresolved==true||!NiuControlPolicy.validChallenge(p,SystemClock.elapsedRealtime()))return
        val rev=revision
        challenge=null;confirmNearby=false;busy=true;note=null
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
                note=if(p.action==NiuControlAction.SEAT)"座筒结果需现场确认" else result.state.label
            }catch(e:CancellationException){throw e}
            catch(e:Exception){note=if(saved)"结果未知 · 不自动重发，现场核对后查询结果" else "未发送，安全核验失败"}
            finally{busy=false}
        }
    }
    fun observe(r:NiuControlReceipt){
        if(busy||!visible||!controlScopeCurrent(c,b,revision))return
        val rev=revision
        busy=true;note=null
        task=work.launch{
            try{
                val result=NiuControlClient.result(b,g,r.requestId){controlExactScope(c,b,rev)}
                if(!controlScopeCurrent(c,b,rev))return@launch
                withContext(Dispatchers.IO){if(NiuControlStore.receipt(c,b)?.requestId==r.requestId)NiuControlStore.record(c,b,r.copy(state=if(r.action==NiuControlAction.SEAT&&result.state==NiuControlState.SUCCESS)NiuControlState.UNKNOWN else result.state,resolved=result.resolved))}
                note=if(result.resolved)"结果未知 · 服务器已完成现场核对" else "已查询 · "+result.state.label
            } catch(e:CancellationException){throw e}
            catch(e:Exception){note="结果仍待核对 · 不自动重发"}
            finally{busy=false}
        }
    }
    val allow=safe&&!busy&&receipts?.unresolved!=true
    Column(Modifier.fillMaxWidth().testTag("home-cloud-controls"),verticalArrangement=Arrangement.spacedBy(2.dp)){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically){
            val powerAllowed=g.actions.any{it!=NiuControlAction.SEAT}
            OutlinedButton({
                when(power){true->prepare(NiuControlAction.OFF);false->prepare(NiuControlAction.ON);null->chooser=true}
            },enabled=allow&&powerAllowed&&(power!=true||NiuControlAction.OFF in g.actions)&&(power!=false||NiuControlAction.ON in g.actions),
                modifier=Modifier.weight(1f).testTag("home-cloud-power"),contentPadding=PaddingValues(horizontal=4.dp,vertical=5.dp)){
                Text(if(power==true)"⏻ 已开机" else if(power==false)"⏻ 已关机" else "⏻ 电源",fontSize=12.sp,color=if(power==true)Color(0xff28b98a)else MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
            }
            OutlinedButton({prepare(NiuControlAction.SEAT)},enabled=allow&&NiuControlAction.SEAT in g.actions,modifier=Modifier.weight(1f).testTag("home-cloud-seat"),
                contentPadding=PaddingValues(horizontal=4.dp,vertical=5.dp)){Text("座筒",fontSize=12.sp,maxLines=1)}
            OutlinedButton(onDetails,modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=4.dp,vertical=5.dp)){Text("云端车况",fontSize=12.sp,maxLines=1)}
        }
        if(busy)Text("处理中 · 请勿重复操作",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(!safe)Text("骑行、充电、车机连接或车辆身份变化时禁止控车",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        receipts?.let{r->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(r.action.title+" · "+r.label,Modifier.weight(1f),fontSize=11.sp)
                if(r.unresolved)TextButton({observe(r)},enabled=!busy&&visible){Text("查询结果",fontSize=12.sp)}
            }
        }
        note?.let{Text(it,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
    if(chooser)AlertDialog(onDismissRequest={chooser=false},title={Text("电源状态未知")},text={Text("选择操作；服务器将重新核对车辆、静止状态及电源状态。")},
        confirmButton={Row{
            if(NiuControlAction.ON in g.actions)TextButton({prepare(NiuControlAction.ON)},enabled=allow){Text("开机")}
            if(NiuControlAction.OFF in g.actions)TextButton({prepare(NiuControlAction.OFF)},enabled=allow){Text("关机")}
        }},dismissButton={TextButton({chooser=false}){Text("取消")}})
    challenge?.let{p->
        AlertDialog(onDismissRequest={challenge=null;confirmNearby=false},title={Text("确认"+p.action.title+"？")},
            text={Column(Modifier.verticalScroll(rememberScrollState())){
                Text("仅在你本人位于车辆旁且服务器复核通过时执行一次。",fontSize=13.sp)
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(confirmNearby,{confirmNearby=it},modifier=Modifier.testTag("cloud-control-nearby"))
                    Text("我在车旁亲眼确认：停放稳固、无人骑乘、未充电，座筒已关（开机时），不会碰油门，周围安全。",fontSize=13.sp)
                }
                Text("超时或不明确时不自动重发。关机和打开座筒也需现场核对。",fontSize=12.sp)
            }},confirmButton={TextButton({execute(p)},enabled=confirmNearby&&allow,modifier=Modifier.testTag("cloud-control-confirm")){Text("确认执行一次")}},
            dismissButton={TextButton({challenge=null;confirmNearby=false}){Text("取消")}})
    }
}
