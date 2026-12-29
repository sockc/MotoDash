package com.sockc.motodash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable fun WebDashboardPanel(){
    val context=LocalContext.current
    val web by DashboardWeb.state.collectAsState()
    val d by MonitorService.data.collectAsState()
    Text("动态网页仪表 · 实验",fontWeight=FontWeight.Bold)
    Text("停车开启 · 仅本机访问，勿分享链接。",fontSize=12.sp)
    UiHelp("复制地址到手机浏览器或 CarWebWide。仅手机回环连接，分屏由车机决定；停止监控自动关闭。","网页仪表说明")
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Button(onClick={context.startService(Intent(context,MonitorService::class.java).setAction(MonitorService.WEB_ON))},
            enabled=d.active&&!web.starting&&web.url==null){Text("开启")}
        OutlinedButton(onClick={context.startService(Intent(context,MonitorService::class.java).setAction(MonitorService.WEB_OFF))},
            enabled=web.starting||web.url!=null){Text("关闭")}
    }
    if(!d.active)Text("请先在手机启动 BMS 监控",fontSize=12.sp)
    if(web.starting)Text("正在启动本机仪表…",fontSize=12.sp)
    if(web.error)Text("本机仪表启动失败，请重新开启",fontSize=12.sp)
    web.url?.let{url->
        fun copy(s:String){
            val clip=context.getSystemService(ClipboardManager::class.java)
            val data=ClipData.newPlainText("MotoDash 本地仪表",s)
            if(android.os.Build.VERSION.SDK_INT>=33)data.description.extras=android.os.PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
            clip.setPrimaryClip(data)
            Toast.makeText(context,"已复制本次会话地址",Toast.LENGTH_SHORT).show()
        }
        Text("本机服务已开启 · 只读",fontSize=12.sp)
        Button(onClick={copy(url)},modifier=Modifier.fillMaxWidth()){Text("复制自适应仪表地址")}
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedButton({copy(url+"?layout=compact")}){Text("复制精简版")}
            OutlinedButton({copy(url+"?layout=full")}){Text("复制详细版")}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedButton({copy(url+"?theme=day")}){Text("复制日间地址")}
            OutlinedButton({copy(url+"?theme=night")}){Text("复制夜间地址")}
        }
    }
}
