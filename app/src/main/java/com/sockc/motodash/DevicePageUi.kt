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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Presentation only. Connection and permission policy stay in their original services.
internal enum class DeviceTone { ONLINE, CONNECTING, IDLE, WARNING, FAULT }
internal data class DeviceBadge(val label:String,val tone:DeviceTone,val iconTone:DeviceTone=tone)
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
    fun bms(d:Dashboard,live:Boolean):DeviceBadge {
        // Legacy/synthetic previews keep their existing inputs. Production
        // uses service-owned phase instead of stale diagnostic text.
        if(d.bmsLink==BmsLinkState.UNSPECIFIED){
            val badge=bms(d.status,d.active,live)
            return if(badge.tone==DeviceTone.WARNING&&d.active&&d.chosen!=null&&d.diagnostics.stage=="FAILED")
                badge.copy(iconTone=DeviceTone.CONNECTING) else badge
        }
        fun state(label:String,tone:DeviceTone,icon:DeviceTone=tone)=DeviceBadge(label,tone,icon)
        if(d.bmsLink==BmsLinkState.BLOCKED||d.bmsLink==BmsLinkState.IDLE&&d.bmsJkRefusal!=null)
            return state("连接拒绝",DeviceTone.WARNING,DeviceTone.IDLE)
        if(d.bmsLink==BmsLinkState.SLEEPING||d.status.contains("离车休眠"))
            return state("离车休眠",DeviceTone.IDLE)
        if(!d.active)return state(if(d.status.contains("已停止"))"已停止" else "未连接",DeviceTone.IDLE)
        return when(d.bmsLink){
            BmsLinkState.IDLE->if(abnormal(d.status))state("连接异常",DeviceTone.WARNING,DeviceTone.IDLE)
                else state(if(d.status.contains("未发现"))"未发现设备" else "未连接",DeviceTone.IDLE)
            BmsLinkState.SCANNING->state("扫描中",if(abnormal(d.status))DeviceTone.WARNING else DeviceTone.CONNECTING,DeviceTone.CONNECTING)
            BmsLinkState.SELECTING->state("待选择",DeviceTone.IDLE)
            BmsLinkState.CONNECTING->state("连接中",DeviceTone.CONNECTING)
            BmsLinkState.BLE_CONNECTED,BmsLinkState.DISCOVERING->state("蓝牙已连",DeviceTone.CONNECTING)
            BmsLinkState.SUBSCRIBING->state("订阅中",DeviceTone.CONNECTING)
            BmsLinkState.SUBSCRIBED->if(d.status.contains("数据冲突"))state("数据待复核",DeviceTone.WARNING,DeviceTone.CONNECTING)
                else state("已订阅待帧",DeviceTone.CONNECTING)
            BmsLinkState.DATA_READY->if(live&&d.bmsFamilyVerified&&d.battery?.family==d.bmsFamily)state("在线",DeviceTone.ONLINE)
                else state("数据过期",DeviceTone.WARNING,DeviceTone.CONNECTING)
            BmsLinkState.RETRY_WAIT->state("重连等待",DeviceTone.WARNING,DeviceTone.CONNECTING)
            BmsLinkState.BLOCKED->state("连接拒绝",DeviceTone.WARNING,DeviceTone.IDLE)
            BmsLinkState.SLEEPING,BmsLinkState.UNSPECIFIED->state("未连接",DeviceTone.IDLE)
        }
    }
    fun bmsCanStop(d:Dashboard)=d.active&&(if(d.bmsLink==BmsLinkState.UNSPECIFIED)true else d.bmsLink.canStopBms)
    fun bmsTransportConnected(d:Dashboard,live:Boolean)=d.active&&(if(d.bmsLink==BmsLinkState.UNSPECIFIED)live else d.bmsLink.bleConnected)
    fun vehicle(v:VehicleState):DeviceBadge =
        if(v.connected&&!v.discovering&&v.subscriptions.isNotEmpty())DeviceBadge("已连接",DeviceTone.ONLINE)
        else vehicle(v.status,v.connected,v.discovering,v.pending)
    fun aa(connected:Boolean)=DeviceBadge(if(connected)"已连接" else "未连接",if(connected)DeviceTone.ONLINE else DeviceTone.IDLE)
    fun bmsScanResults(status:String)=status.contains("扫描中")||status.contains("请选择保护板")
    fun bmsScanResults(d:Dashboard)=if(d.bmsLink==BmsLinkState.UNSPECIFIED)bmsScanResults(d.status) else d.bmsLink==BmsLinkState.SCANNING||d.bmsLink==BmsLinkState.SELECTING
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

@Composable internal fun DeviceGlyph(kind:String,tone:DeviceTone=DeviceTone.ONLINE,modifier:Modifier=Modifier,sizeDp:androidx.compose.ui.unit.Dp=21.dp){
    // Connection glyphs have precisely three colors; warnings remain visible as text/alerts.
    val c=metricToneColor(when(tone){DeviceTone.ONLINE->MetricTone.GREEN;DeviceTone.CONNECTING->MetricTone.YELLOW;else->MetricTone.MUTED})
    Canvas(modifier.size(sizeDp)){
        val u=size.width/24f
        // All three icons use a visible 20 x 16 coordinate envelope (x2..22, y4..20).
        // Identical strokes and optical bounds align the outlines rather than just their canvases.
        val stroke=1.7f*u
        fun p(x:Float,y:Float)=Offset(x*u,y*u)
        fun line(x:Float,y:Float,a:Float,b:Float)=drawLine(c,p(x,y),p(a,b),stroke,StrokeCap.Round)
        fun rect(x:Float,y:Float,w:Float,h:Float)=drawRoundRect(c,p(x,y),Size(w*u,h*u),CornerRadius(2*u),style=Stroke(stroke))
        when(kind){
            "bms"->{
                rect(2f,4f,18f,16f)
                line(22f,10f,22f,14f)
                line(7f,8f,7f,16f);line(11f,8f,11f,16f);line(15f,8f,15f,16f)
            }
            "vehicle"->{
                // Step-through motor scooter: small wheels, saddle, solid rear body,
                // low footboard and front leg shield/handlebar. No bicycle frame.
                drawCircle(c,3.1f*u,p(5.1f,16.9f),style=Stroke(stroke))
                drawCircle(c,3.1f*u,p(18.9f,16.9f),style=Stroke(stroke))
                val body=Path().apply{
                    moveTo(2.5f*u,11.2f*u)
                    quadraticBezierTo(4.5f*u,9.0f*u,7.6f*u,9.0f*u)
                    lineTo(10.1f*u,9.0f*u)
                    quadraticBezierTo(11.7f*u,9.0f*u,11.0f*u,11.2f*u)
                    lineTo(10.0f*u,13.7f*u)
                    lineTo(14.4f*u,13.7f*u)
                    lineTo(16.1f*u,8.0f*u)
                    lineTo(18.0f*u,8.0f*u)
                    lineTo(19.5f*u,13.8f*u)
                    moveTo(8.2f*u,16.9f*u)
                    lineTo(13.1f*u,16.9f*u)
                    quadraticBezierTo(14.7f*u,16.9f*u,15.8f*u,14.8f*u)
                }
                drawPath(body,c,style=Stroke(stroke,cap=StrokeCap.Round,join=StrokeJoin.Round))
                line(3.7f,7.5f,9.4f,7.5f)
                line(17f,8f,15.8f,4f);line(15.8f,4f,19.1f,4f)
            }
            "aa"->{
                rect(2f,4f,20f,12f)
                line(12f,16f,12f,20f);line(8f,20f,16f,20f)
                line(8f,11.5f,12f,8.2f);line(12f,8.2f,16f,11.5f)
            }
        }
    }
}

private val DeviceStatusItemWidth=29.dp
internal val DeviceStatusGroupWidth=DeviceStatusItemWidth*3

/** Small shared three-device header indicators. AA has no public connecting signal;
 * it remains gray until the actual projection connection is reported. */
@Composable internal fun DeviceStatusIcons(d:Dashboard,v:VehicleState,live:Boolean,onDevice:(String)->Unit,tagPrefix:String){
    val items=listOf(
        Triple("vehicle","原车车辆",DevicePresentation.vehicle(v)),
        Triple("bms",if(d.bmsFamily==BmsFamily.ANT)"蚂蚁 BMS" else d.bmsFamily.title,DevicePresentation.bms(d,live)),
        Triple("aa","Android Auto",DevicePresentation.aa(d.aaConnected))
    )
    Row(verticalAlignment=Alignment.CenterVertically){
        items.forEach{(kind,title,badge)->
            Box(Modifier.width(DeviceStatusItemWidth).height(48.dp).testTag("$tagPrefix-$kind")
                .clickable{onDevice(kind)}
                .semantics{contentDescription="$title · "+if(kind=="bms"&&d.bmsLink!=BmsLinkState.UNSPECIFIED)badge.label else when(badge.iconTone){
                    DeviceTone.ONLINE->"已连接"
                    DeviceTone.CONNECTING->"连接中"
                    else->"未连接"
                }+(if(badge.tone==DeviceTone.WARNING)" · ${badge.label}" else "")},contentAlignment=Alignment.Center){
                DeviceGlyph(kind,badge.iconTone,Modifier.testTag("$tagPrefix-$kind-glyph"),26.dp)
            }
        }
    }
}

/** A header shortcut requests that the existing device card be scrolled into view.
 * It does not open a new screen or start a BLE connection. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable internal fun DeviceTarget(kind:String,focus:String?,onFocused:()->Unit,content:@Composable ()->Unit){
    val requester=remember{BringIntoViewRequester()}
    LaunchedEffect(focus){
        if(focus==kind){
            // Wait for the scroll parent/tab and any expanded section to lay out.
            withFrameNanos{}
            withFrameNanos{}
            requester.bringIntoView()
            onFocused()
        }
    }
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(requester)){content()}
}
/** Small header action: navigation/connection still uses the caller's
 * existing callback. Keep Material's interactive target and min dimensions. */
@Composable internal fun DeviceQuickAction(kind:String,label:String,description:String,primary:Boolean,onClick:()->Unit){
    val modifier=Modifier.testTag("device-quick-action-$kind").semantics{contentDescription=description}
    val padding=PaddingValues(horizontal=10.dp,vertical=4.dp)
    if(primary)Button(onClick=onClick,modifier=modifier,contentPadding=padding){Text(label,fontSize=12.sp,maxLines=1)}
    else OutlinedButton(onClick=onClick,modifier=modifier,contentPadding=padding){Text(label,fontSize=12.sp,maxLines=1)}
}

@Composable internal fun DeviceCard(kind:String,title:String,badge:DeviceBadge,subtitle:String="",compactHeader:Boolean=false,headerAction:@Composable ()->Unit={},
    content:@Composable ColumnScope.()->Unit){
    Card(Modifier.fillMaxWidth().testTag("device-card-"+kind),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface),shape=RoundedCornerShape(14.dp)){
        Column(Modifier.fillMaxWidth().padding(horizontal=11.dp,vertical=9.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(if(compactHeader)6.dp else 8.dp)){
                DeviceGlyph(kind,badge.iconTone)
                Text(title,Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.SemiBold,
                    maxLines=if(compactHeader)1 else Int.MAX_VALUE,overflow=TextOverflow.Ellipsis)
                DeviceStatus(badge)
                if(compactHeader)headerAction()
            }
            if(subtitle.isNotBlank())Text(subtitle,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
            content()
        }
    }
}


/** Secondary line of a connected-device card: name and settings share one tap row. */
@Composable internal fun DeviceDetailLink(summary:String,title:String,tag:String,onClick:()->Unit){
    Row(Modifier.fillMaxWidth().testTag(tag).clickable(onClick=onClick).heightIn(min=44.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Text(summary,Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines=2,overflow=TextOverflow.Ellipsis)
        Text(title,fontSize=12.sp,fontWeight=FontWeight.Medium,maxLines=1,color=MaterialTheme.colorScheme.primary)
        Text("›",fontSize=19.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Flat section card used by the device secondary pages. */
@Composable internal fun DeviceSettingsGroup(title:String,tag:String,content:@Composable ColumnScope.()->Unit){
    Card(Modifier.fillMaxWidth().testTag(tag),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface),
        shape=RoundedCornerShape(14.dp)){
        Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            if(title.isNotBlank())Text(title,fontSize=14.sp,fontWeight=FontWeight.SemiBold)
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

@Composable internal fun DeviceDisclosure(title:String,summary:String="",tag:String="",autoOpen:Boolean=false,content:@Composable ()->Unit){
    var open by rememberSaveable{mutableStateOf(false)}
    LaunchedEffect(autoOpen){if(autoOpen)open=true}
    Column(Modifier.fillMaxWidth()){
        Row(Modifier.fillMaxWidth().then(if(tag.isNotEmpty())Modifier.testTag(tag) else Modifier).clickable{open=!open}.heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Text(title,Modifier.weight(1f),fontSize=13.sp,fontWeight=FontWeight.Medium)
            if(!open&&summary.isNotBlank())Text(summary,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=140.dp))
            Text(if(open)"⌃" else "⌄",fontSize=17.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(open)Column(Modifier.fillMaxWidth().padding(start=4.dp,end=4.dp,bottom=4.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){content()}
    }
}
/** All quick toggles share the same row dimensions. A clickable label is a
 * separate target from the switch, so opening settings cannot change consent. */
@Composable internal fun DeviceSwitch(title:String,checked:Boolean,onChange:(Boolean)->Unit,subtitle:String="",enabled:Boolean=true,
    onOpen:(()->Unit)?=null,tag:String=""){
    val rowTag=if(tag.isNotEmpty())Modifier.testTag(tag+"-row") else Modifier
    val labelTag=if(tag.isNotEmpty())Modifier.testTag(tag+"-label") else Modifier
    val switchTag=if(tag.isNotEmpty())Modifier.testTag(tag+"-switch") else Modifier
    Row(Modifier.fillMaxWidth().heightIn(min=46.dp).then(rowTag),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.weight(1f).heightIn(min=46.dp).then(labelTag).then(if(onOpen!=null)Modifier.clickable(onClick=onOpen) else Modifier),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
            Column(Modifier.weight(1f)){
                Text(title,fontSize=13.sp,maxLines=if(onOpen!=null&&subtitle.isEmpty())1 else Int.MAX_VALUE,overflow=TextOverflow.Ellipsis)
                if(subtitle.isNotEmpty())Text(subtitle,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(onOpen!=null)Text("›",fontSize=19.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked,onChange,modifier=switchTag,enabled=enabled)
    }
}
internal fun copyDeviceReport(context:Context,title:String,data:String){
    val clip=ClipData.newPlainText(title,data)
    if(Build.VERSION.SDK_INT>=33)clip.description.extras=PersistableBundle().apply{putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true)}
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    Toast.makeText(context,"已复制，请检查隐私信息后分享",Toast.LENGTH_SHORT).show()
}
