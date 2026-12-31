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
 * No activation switch is presented. A durable maintenance hold survives restart. */
@Composable internal fun AssetControlledMigrationPanel(stopped:Boolean){
    val c=LocalContext.current
    val s by AssetControlledMigration.state.collectAsState()
    LaunchedEffect(c){AssetControlledMigration.refresh(c)}
    AssetControlledActions(s,stopped,{AssetControlledMigration.start(c)},
        {AssetControlledMigration.rollback(c)}, {copyDeviceReport(c,"MotoDash 受控资产迁移",it)}, {AssetControlledMigration.confirmInstallation(c)})
}

@Composable internal fun AssetControlledMaintenanceScreen(s:AssetControlledMigrationState){
    val c=LocalContext.current
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("资产迁移验收",style=MaterialTheme.typography.titleLarge)
            Text("采集暂时关闭 · 不适合骑行或充电监控",color=MaterialTheme.colorScheme.error,fontSize=13.sp)
            Text("先验证真实资产档案，再确认当前实际安装关系并验证备份恢复。完成后复制报告；恢复日常使用请选择回退迁移。",fontSize=13.sp)
            AssetControlledActions(s.copy(held=true),true,{AssetControlledMigration.start(c)},
                {AssetControlledMigration.rollback(c)}, {copyDeviceReport(c,"MotoDash 受控资产迁移",it)}, {AssetControlledMigration.confirmInstallation(c)})
        }
    }
}

@Composable internal fun AssetControlledActions(s:AssetControlledMigrationState,stopped:Boolean,begin:()->Unit,rollback:()->Unit,copy:(String)->Unit,admit:()->Unit={}){
    var confirm by remember{mutableStateOf("")}
    if(!s.held)Text("先停车、结束充电，断开 Android Auto，停止 BMS 与原车监控。此项会在本机数据库中写入可回退的资产档案；不会开启新版采集。",fontSize=11.sp)
    if(s.running){
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(s.phase.ifBlank{"正在核验…"},fontSize=12.sp)
    }else{
        OutlinedButton({confirm="start"},enabled=stopped,modifier=Modifier.fillMaxWidth().testTag("asset-controlled-start")){
            Text(if(s.held)"重新核验 / 继续迁移" else "开始受控真实迁移")
        }
        if(s.held&&s.report?.contains("结果：PASS")==true)Button({confirm="admit"},enabled=stopped,modifier=Modifier.fillMaxWidth().testTag("asset-controlled-admit")){
            Text(if(s.report?.contains("RC10 安装及切换准备验收")==true)"重新核验安装及恢复" else "确认实际安装并验收")
        }
        if(s.held)OutlinedButton({confirm="rollback"},enabled=stopped,modifier=Modifier.fillMaxWidth().testTag("asset-controlled-rollback")){
            Text("回退迁移并恢复旧采集")
        }
    }
    s.error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
    s.report?.let{r->
        Text(r,fontSize=11.sp)
        TextButton({copy(r)},modifier=Modifier.testTag("asset-controlled-copy")){Text("复制验收报告")}
    }
    if(confirm.isNotEmpty()){
        val reverting=confirm=="rollback"
        val admitting=confirm=="admit"
        AlertDialog(onDismissRequest={confirm=""},title={Text(if(reverting)"回退受控迁移？" else if(admitting)"确认当前实车安装关系？" else "确认受控真实迁移？")},
            text={Text(if(reverting)"只移除本轮新增的资产档案及迁移状态，保留原始历史、配置、授权和备份。成功后可恢复旧版采集。数据库版本不会回退。"
                else if(admitting)"请核对报告中的当前车辆、额定电池参数及两个蓝牙地址尾号，确认电池已实际安装、兼容且这两个设备均属于当前车辆/电池。只从现在起建立安装关系，不追溯历史；采集仍暂停。若不一致，请取消并回退。" else "将先建立并验证本机备份，再写入实际资产档案。采集会保持暂停（重启也不会自动解除）。不会修改历史原始数据、配对或授权。请勿在骑行、充电或需要监控时操作。")},
            confirmButton={TextButton({confirm="";if(reverting)rollback()else if(admitting)admit()else begin()},modifier=Modifier.testTag("asset-controlled-confirm")){Text(if(reverting)"确认回退" else if(admitting)"确认实际安装" else "确认迁移")}},
            dismissButton={TextButton({confirm=""},modifier=Modifier.testTag("asset-controlled-cancel")){Text("取消")}})
    }
}
