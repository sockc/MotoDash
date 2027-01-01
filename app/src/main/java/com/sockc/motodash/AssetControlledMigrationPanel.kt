package com.sockc.motodash

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Actual controlled metadata admission is distinct from the isolated rehearsal.
 * Local cutover is explicit. A durable maintenance hold survives restart. */
@Composable internal fun AssetControlledMigrationPanel(stopped:Boolean){
    val c=LocalContext.current
    val s by AssetControlledMigration.state.collectAsState()
    LaunchedEffect(c){AssetControlledMigration.refresh(c)}
    if(AssetRuntimeCutover.usesAssetPaths){AssetRuntimeActions(s,stopped);return}
    Text("车辆管理启用向导",style=MaterialTheme.typography.titleMedium)
    Text("1 备份迁移历史  ·  2 确认实车  ·  3 启用多资产",fontSize=12.sp)
    Text("只在本机核验通过后切换。旧单车模式可继续使用；开始迁移前请停车、停止监控，确认已有原车及 BMS 蓝牙绑定、真实额定电池参数。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    AssetControlledActions(s,stopped,{AssetControlledMigration.start(c)},
        {AssetControlledMigration.rollback(c)}, {copyDeviceReport(c,"MotoDash 受控资产迁移",it)}, {AssetControlledMigration.confirmInstallation(c)}, {AssetControlledMigration.activate(c)})
}

@Composable internal fun AssetControlledMaintenanceScreen(s:AssetControlledMigrationState){
    val c=LocalContext.current
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("启用多资产管理",style=MaterialTheme.typography.titleLarge)
            Text("采集暂时关闭 · 不适合骑行或充电监控",color=MaterialTheme.colorScheme.error,fontSize=13.sp)
            if(!AssetRuntimeCutover.usesAssetPaths)Text("先迁移历史，再确认实际安装关系和备份。正式启用前可以撤销本次迁移。",fontSize=13.sp)
            if(AssetRuntimeCutover.usesAssetPaths)AssetRuntimeActions(s,true) else AssetControlledActions(s.copy(held=true),true,{AssetControlledMigration.start(c)},
                {AssetControlledMigration.rollback(c)}, {copyDeviceReport(c,"MotoDash 受控资产迁移",it)}, {AssetControlledMigration.confirmInstallation(c)}, {AssetControlledMigration.activate(c)})
        }
    }
}

@Composable internal fun AssetControlledActions(s:AssetControlledMigrationState,stopped:Boolean,begin:()->Unit,rollback:()->Unit,copy:(String)->Unit,admit:()->Unit={},activate:()->Unit={}){
    var confirm by remember{mutableStateOf("")}
    if(!s.held)Text("先停车、结束充电，断开 Android Auto，停止 BMS 与原车监控。此项会在本机数据库中写入可回退的资产档案；不会开启新版采集。",fontSize=11.sp)
    if(s.running){
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(s.phase.ifBlank{"正在核验…"},fontSize=12.sp)
    }else{
        OutlinedButton({confirm="start"},enabled=stopped,modifier=Modifier.fillMaxWidth().testTag("asset-controlled-start")){
            Text(if(s.held)"重新核验 / 继续迁移" else "开始资产迁移")
        }
        if(s.held&&s.report?.contains("结果：PASS")==true)Button({confirm="admit"},enabled=stopped,modifier=Modifier.fillMaxWidth().testTag("asset-controlled-admit")){
            Text(if(AssetControlledMigration.installationReport(s.report))"重新核验安装及恢复" else "确认安装关系及备份")
        }
        if(s.held&&AssetControlledMigration.installationReport(s.report)&&s.report?.contains("结果：PASS")==true)Button({confirm="activate"},enabled=stopped,modifier=Modifier.fillMaxWidth().testTag("asset-controlled-activate")){Text("启用多资产采集")}
        if(s.held)OutlinedButton({confirm="rollback"},enabled=stopped,modifier=Modifier.fillMaxWidth().testTag("asset-controlled-rollback")){
            Text("回退迁移并恢复旧采集")
        }
    }
    s.error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
    s.report?.let{r->
        Text(r,fontSize=11.sp)
        TextButton({copy(r)},modifier=Modifier.testTag("asset-controlled-copy")){Text("复制诊断报告")}
    }
    if(confirm.isNotEmpty()){
        val reverting=confirm=="rollback"
        val admitting=confirm=="admit"
        val activating=confirm=="activate"
        AlertDialog(onDismissRequest={confirm=""},title={Text(if(activating)"启用多资产采集？" else if(reverting)"回退受控迁移？" else if(admitting)"确认当前实车安装关系？" else "确认资产迁移？")},
            text={Text(if(activating)"真实连接目标将回写，靠近唤醒如已布防需要重新授权。新记录写入后不允许回退删除；可停止监控后暂停新版采集，保留全部历史。启用仅作用于当前安装的 MotoDash。" else if(reverting)"只移除本轮新增的资产档案及迁移状态，保留原始历史、配置、授权和备份。成功后可恢复旧版采集。数据库版本不会回退。"
                else if(admitting)"请核对报告中的当前车辆、额定电池参数及两个蓝牙地址尾号，确认电池已实际安装、兼容且这两个设备均属于当前车辆/电池。只从现在起建立安装关系，不追溯历史；采集仍暂停。若不一致，请取消并回退。" else "将先建立并验证本机备份，再写入实际资产档案。采集会保持暂停（重启也不会自动解除）。不会修改历史原始数据、配对或授权。请勿在骑行、充电或需要监控时操作。")},
            confirmButton={TextButton({confirm="";if(activating)activate()else if(reverting)rollback()else if(admitting)admit()else begin()},modifier=Modifier.testTag("asset-controlled-confirm")){Text(if(activating)"确认启用" else if(reverting)"确认回退" else if(admitting)"确认实际安装" else "确认迁移")}},
            dismissButton={TextButton({confirm=""},modifier=Modifier.testTag("asset-controlled-cancel")){Text("取消")}})
    }
}

@Composable private fun AssetRuntimeActions(s:AssetControlledMigrationState,stopped:Boolean){
    val c=LocalContext.current
    Text(AssetRuntimeCutover.description(),style=MaterialTheme.typography.titleMedium)
    Text("暂停不删除资产或历史，不会恢复旧采集。",fontSize=13.sp)
    if(s.running||AssetRuntimeCutover.status==AssetRuntimeCutover.Phase.STARTING)LinearProgressIndicator(Modifier.fillMaxWidth())
    else if(AssetRuntimeCutover.active)OutlinedButton({AssetControlledMigration.pause(c)},enabled=stopped){Text("暂停新版采集（保留数据）")}
    else Button({AssetControlledMigration.resume(c)},enabled=stopped){Text("核验并恢复新版采集")}
    s.error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
    s.report?.let{r->Text(r,fontSize=11.sp);TextButton({copyDeviceReport(c,"MotoDash 本机采集",r)}){Text("复制验收报告")}}
}
