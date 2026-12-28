package com.sockc.motodash

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Presentation only. Connection and permission policy stay in their original services.
internal enum class DeviceTone { ONLINE, CONNECTING, IDLE, WARNING, FAULT }
internal data class DeviceBadge(val label:String,val tone:DeviceTone)
internal object DevicePresentation {
    private fun abnormal(s:String)=listOf("失败","超时","缺少","权限","无法","不受支持","无 BLE","无有效","拒绝","请开启","未建立","未发现支持","蓝牙断开").any{s.contains(it)}
    fun bms(status:String,active:Boolean,live:Boolean):DeviceBadge=when{
        live->DeviceBadge("在线",DeviceTone.ONLINE)
        status.contains("离车休眠")->DeviceBadge("离车休眠",DeviceTone.IDLE)
        abnormal(status)->DeviceBadge("连接异常",DeviceTone.WARNING)
        status.contains("扫描中")->DeviceBadge("扫描中",DeviceTone.CONNECTING)
        status.contains("请选择")->DeviceBadge("待选择",DeviceTone.CONNECTING)
        status.contains("未发现")->DeviceBadge("未发现设备",DeviceTone.IDLE)
        active->DeviceBadge("连接中",DeviceTone.CONNECTING)
        else->DeviceBadge(if(status.contains("已停止"))"已停止" else "未连接",DeviceTone.IDLE)
    }
    fun vehicle(status:String,connected:Boolean,discovering:Boolean,pending:Boolean):DeviceBadge=when{
        abnormal(status)->DeviceBadge("连接异常",DeviceTone.WARNING)
        discovering||pending||status.contains("扫描小牛")->DeviceBadge(if(status.contains("扫描"))"扫描中" else "连接中",DeviceTone.CONNECTING)
        connected->DeviceBadge("已连接",DeviceTone.ONLINE)
        status.contains("请选择")->DeviceBadge("待选择",DeviceTone.CONNECTING)
        status.contains("未发现")->DeviceBadge("未发现设备",DeviceTone.IDLE)
        else->DeviceBadge("未连接",DeviceTone.IDLE)
    }
    fun aa(connected:Boolean)=DeviceBadge(if(connected)"已连接" else "未连接",if(connected)DeviceTone.ONLINE else DeviceTone.IDLE)
    fun bmsScanResults(status:String)=status.contains("扫描中")||status.contains("请选择保护板")
    fun vehicleScanResults(status:String)=status.contains("扫描小牛蓝牙")||status.contains("请选择自己的小牛车辆")
}

@Composable internal fun DeviceStatus(badge:DeviceBadge){
    val c=when(badge.tone){
        DeviceTone.ONLINE->MaterialTheme.colorScheme.primary
        DeviceTone.CONNECTING->MaterialTheme.colorScheme.tertiary
        DeviceTone.IDLE->MaterialTheme.colorScheme.onSurfaceVariant
        DeviceTone.WARNING->metricToneColor(MetricTone.ORANGE)
        DeviceTone.FAULT->MaterialTheme.colorScheme.error
    }
    Surface(color=c.copy(alpha=.12f),shape=RoundedCornerShape(6.dp)){
        Text(badge.label,Modifier.padding(horizontal=8.dp,vertical=4.dp),fontSize=11.sp,color=c,maxLines=1)
    }
}

@Composable private fun DeviceGlyph(kind:String){
    val c=MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(21.dp)){
        val u=size.width/24f
        fun p(x:Float,y:Float)=Offset(x*u,y*u)
        fun line(x:Float,y:Float,a:Float,b:Float)=drawLine(c,p(x,y),p(a,b),1.7f*u,StrokeCap.Round)
        fun rect(x:Float,y:Float,w:Float,h:Float)=drawRoundRect(c,p(x,y),Size(w*u,h*u),CornerRadius(2*u),style=Stroke(1.7f*u))
        when(kind){
            "bms"->{rect(2f,6f,18f,12f);line(22f,10f,22f,14f);line(7f,9f,7f,15f);line(11f,9f,11f,15f);line(15f,9f,15f,15f)}
            "vehicle"->{drawCircle(c,4*u,p(5.5f,17f),style=Stroke(1.7f*u));drawCircle(c,4*u,p(18.5f,17f),style=Stroke(1.7f*u));line(5.5f,17f,10f,10f);line(10f,10f,14f,17f);line(14f,17f,18.5f,17f);line(18.5f,17f,16f,6f);line(16f,6f,19f,6f);line(7f,10f,12f,10f)}
            "aa"->{rect(2f,4f,20f,14f);line(8f,21f,16f,21f);line(12f,18f,12f,21f);line(8f,11f,12f,8f);line(12f,8f,16f,11f)}
        }
    }
}

@Composable internal fun DeviceCard(kind:String,title:String,badge:DeviceBadge,subtitle:String="",content:@Composable ColumnScope.()->Unit){
    Card(Modifier.fillMaxWidth().testTag("device-card-"+kind),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface),shape=RoundedCornerShape(14.dp)){
        Column(Modifier.fillMaxWidth().padding(horizontal=11.dp,vertical=9.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                DeviceGlyph(kind)
                Text(title,Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                DeviceStatus(badge)
            }
            if(subtitle.isNotBlank())Text(subtitle,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
            content()
        }
    }
}

@Composable internal fun DeviceLink(title:String,summary:String="",tag:String="",onClick:()->Unit){
    Row(Modifier.fillMaxWidth().then(if(tag.isNotEmpty())Modifier.testTag(tag) else Modifier).clickable(onClick=onClick).heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        Text(title,Modifier.weight(1f),fontSize=13.sp,fontWeight=FontWeight.Medium)
        if(summary.isNotBlank())Text(summary,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=140.dp))
        Text("›",fontSize=20.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable internal fun DeviceDisclosure(title:String,summary:String="",tag:String="",content:@Composable ()->Unit){
    var open by rememberSaveable{mutableStateOf(false)}
    Column(Modifier.fillMaxWidth()){
        Row(Modifier.fillMaxWidth().then(if(tag.isNotEmpty())Modifier.testTag(tag) else Modifier).clickable{open=!open}.heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Text(title,Modifier.weight(1f),fontSize=13.sp,fontWeight=FontWeight.Medium)
            if(!open&&summary.isNotBlank())Text(summary,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=140.dp))
            Text(if(open)"⌃" else "⌄",fontSize=17.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(open)Column(Modifier.fillMaxWidth().padding(start=4.dp,end=4.dp,bottom=4.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){content()}
    }
}
@Composable internal fun DeviceSwitch(title:String,checked:Boolean,onChange:(Boolean)->Unit,subtitle:String="",enabled:Boolean=true){
    Row(Modifier.fillMaxWidth().heightIn(min=46.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Column(Modifier.weight(1f)){
            Text(title,fontSize=13.sp)
            if(subtitle.isNotEmpty())Text(subtitle,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked,onChange,enabled=enabled)
    }
}
internal fun copyDeviceReport(context:Context,title:String,data:String){
    val clip=ClipData.newPlainText(title,data)
    if(Build.VERSION.SDK_INT>=33)clip.description.extras=PersistableBundle().apply{putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true)}
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    Toast.makeText(context,"已复制，请检查隐私信息后分享",Toast.LENGTH_SHORT).show()
}
