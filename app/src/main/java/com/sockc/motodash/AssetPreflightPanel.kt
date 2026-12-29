package com.sockc.motodash

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun AssetPreflightPanel(stopped:Boolean){
    val context=LocalContext.current
    val s by AssetPreflightRunner.state.collectAsState()
    Text("仅验收本机临时副本 · 原始数据和授权不修改；完成自动清理。",fontSize=11.sp)
    OutlinedButton({AssetPreflightRunner.start(context)},enabled=stopped&&!s.running,modifier=Modifier.fillMaxWidth().testTag("asset-preflight-start")){Text("开始资产升级隔离验收")}
    if(s.running){LinearProgressIndicator(Modifier.fillMaxWidth());Text(s.phase,fontSize=12.sp)}
    s.error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=12.sp)}
    s.report?.let{report->
        Text(report,fontSize=11.sp)
        TextButton({copyDeviceReport(context,"MotoDash 资产验收",report)},modifier=Modifier.testTag("asset-preflight-copy")){Text("复制验收报告")}
    }
}
