package com.sockc.motodash

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private data class HudField(val label:String,val value:String,val action:()->Unit,val warning:Boolean=false)

/** Static RC1 artwork; no frame clock, animation, remote request, BLE or AA callback. */
@Composable internal fun SmartHomeVehicleHud(data:HomeData,layout:SmartHomeLayout,scene:SmartHomeScene,showMetrics:Boolean,
    onBattery:()->Unit,onEnergy:()->Unit,onInstrument:()->Unit,onCharge:()->Unit){
    val live=data.battery
    val saved=data.snapshot
    val shown=live?:saved?.battery
    val soc=HomeHudSocPolicy.select(live?.soc,data.d.active,data.vehicleId,data.batteryId,data.cloudSoc,
        saved?.battery?.soc,saved?.capturedAt,System.currentTimeMillis())
    val isRiding=scene==SmartHomeScene.RIDING||scene==SmartHomeScene.TEMPORARY_STOP
    val isCharging=scene==SmartHomeScene.CHARGING||scene==SmartHomeScene.CHARGE_PAUSED
    val flowing=scene==SmartHomeScene.CHARGING&&live?.current?.let{it<0}==true
    val tone=when(scene){
        SmartHomeScene.CHARGING->Color(0xff32bd92)
        SmartHomeScene.CHARGE_PAUSED->Color(0xffc79a4b)
        SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP->Color(0xff3e9cd7)
        SmartHomeScene.OFFLINE,SmartHomeScene.UNKNOWN->MaterialTheme.colorScheme.onSurfaceVariant
        else->Color(0xff9477d7)
    }
    val primary=when{
        isRiding->HudField(if(data.speedEstimated)"预估时速" else data.d.speedSource?.label?:"实时速度",
            hudValue(data.speed,0,"km/h"),onInstrument)
        isCharging->HudField(if(flowing)"充电功率" else "实时功率",hudValue(live?.power?.toDouble()?.let{if(flowing)abs(it)/1000 else it/1000},2,"kW"),onCharge)
        SmartHomeMetric.RANGE in layout.metrics->HudField(if(live!=null)"预计续航" else "历史电量估算",
            hudValue(data.range.takeIf{shown!=null},0,"km"),onEnergy)
        else->null
    }
    val fields=layout.metrics.mapNotNull{metric->
        when(metric){
            SmartHomeMetric.RANGE->if(isRiding||isCharging)HudField("预计续航",hudValue(data.range.takeIf{shown!=null},0,"km"),onEnergy)else null
            SmartHomeMetric.POWER->if(isCharging)null else HudField("实时功率",hudValue(live?.power?.div(1000.0),2,"kW"),onInstrument)
            SmartHomeMetric.VOLTAGE->HudField(if(live==null&&shown!=null)"上次电压" else "总电压",hudValue(shown?.voltage,1,"V"),onBattery)
            SmartHomeMetric.CURRENT->HudField(if(flowing)"充电电流" else "实时电流",hudValue(live?.current?.let{if(flowing)abs(it)else it},1,"A"),onBattery)
            SmartHomeMetric.REMAINING->HudField(if(live==null&&shown!=null)"上次容量" else "剩余容量",hudValue(shown?.remaining,1,"Ah"),onBattery)
            SmartHomeMetric.DELTA->HudField(if(live==null&&shown!=null)"上次压差" else "电芯压差",hudValue(shown?.delta?.toDouble(),0,"mV"),onBattery,live!=null&&Reminder.DELTA in data.d.reminders)
            SmartHomeMetric.TEMPERATURE->HudField(if(live==null&&shown!=null)"上次温度" else "电池温度",hudValue(shown?.let{(it.temperatures+listOf(it.mos,it.balanceTemp)).maxOrNull()?.toDouble()},0,"°C"),onBattery,live!=null&&Reminder.TEMP in data.d.reminders)
        }
    }
    // Place readings in the empty space above the bars/seat and below the wheels, never on a separate card.
    Column(Modifier.fillMaxWidth().testTag("home-vehicle-hud"),horizontalAlignment=Alignment.CenterHorizontally){
        BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.TopCenter){
            val width=maxWidth.coerceAtMost(500.dp)
            val compact=width<340.dp||LocalDensity.current.fontScale>1.2f
            val artWidth=width*(if(compact).86f else .91f)
            val artHeight=artWidth*.945f
            Column(Modifier.width(width).then(if(showMetrics)Modifier.testTag("home-battery")else Modifier),verticalArrangement=Arrangement.spacedBy(2.dp)){
                if(showMetrics){
                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                        if(primary!=null)HudPrimary(primary,Modifier.weight(1f))else Spacer(Modifier.weight(1f))
                        HudSoc(soc,onBattery)
                    }
                    data.batteryTitle?.let{Text(it,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)}
                }
                val upper=if(showMetrics)fields.take(4)else emptyList()
                val lower=if(showMetrics)fields.drop(4)else emptyList()
                if(compact&&upper.isNotEmpty())HudRows(upper)
                // Normal portrait: upper metrics occupy the unused corners beside the handlebars.
                val inset=if(!compact&&upper.isNotEmpty())62.dp else 0.dp
                Box(Modifier.fillMaxWidth().height(artHeight+inset)){
                    Box(Modifier.align(Alignment.BottomCenter).size(artWidth,artHeight)){
                        Canvas(Modifier.fillMaxSize()){
                            val r=size.minDimension*.44f
                            val center=Offset(size.width*.54f,size.height*.48f)
                            drawCircle(Brush.radialGradient(listOf(tone.copy(alpha=.21f),tone.copy(alpha=0f)),center,r*1.18f),r*1.18f,center)
                            drawCircle(tone.copy(alpha=.12f),r,center,style=Stroke(width=12.dp.toPx()))
                            drawCircle(tone.copy(alpha=.35f),r*1.08f,center,style=Stroke(width=1.dp.toPx()))
                            drawOval(tone.copy(alpha=.09f),Offset(size.width*.10f,size.height*.89f),androidx.compose.ui.geometry.Size(size.width*.82f,size.height*.075f))
                        }
                        HudArt(artWidth,Modifier.fillMaxSize())
                    }
                    if(!compact&&upper.isNotEmpty()){
                        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),horizontalArrangement=Arrangement.SpaceBetween){
                            Column(Modifier.width(width*.35f),verticalArrangement=Arrangement.spacedBy(5.dp)){
                                upper.filterIndexed{i,_->i%2==0}.forEach{HudMetric(it,Modifier.fillMaxWidth())}
                            }
                            Column(Modifier.width(width*.35f),horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.spacedBy(5.dp)){
                                upper.filterIndexed{i,_->i%2==1}.forEach{HudMetric(it,Modifier.fillMaxWidth(),true)}
                            }
                        }
                    }
                }
                if(lower.isNotEmpty())HudRows(lower)
                if(showMetrics){
                    val note=if(live!=null)"实时 BMS" else if(saved!=null)"电池历史快照" else "未连接 · 暂无实测"
                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),horizontalArrangement=Arrangement.SpaceBetween){
                        Text(note,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if(live==null&&saved!=null)Text("更新 "+homeTime(saved.capturedAt),fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick=onEnergy,modifier=Modifier.testTag("home-energy").align(Alignment.End),contentPadding=PaddingValues(horizontal=4.dp,vertical=0.dp)){Text("动态续航与能量 ›",fontSize=11.sp)}
                }
            }
        }
    }
}

private fun hudValue(n:Double?,digits:Int,unit:String)=if(n==null||!n.isFinite())"—" else homeNum(n,digits)+" "+unit

@Composable private fun HudArt(width:Dp,modifier:Modifier){
    val c=LocalContext.current
    val pixels=with(LocalDensity.current){width.roundToPx()}
    val sample=if(pixels<=645)2 else 1
    val art by produceState<ImageBitmap?>(null,c,sample){
        value=withContext(Dispatchers.IO){runCatching{
            BitmapFactory.decodeResource(c.resources,R.drawable.home_fx_vehicle,BitmapFactory.Options().apply{inSampleSize=sample})
                ?.asImageBitmap()
        }.getOrNull()}
    }
    art?.let{Image(it,contentDescription="FX 幻影紫车辆外观",modifier=modifier.testTag("home-vehicle-image"),contentScale=ContentScale.Fit)}
}

@Composable private fun HudPrimary(field:HudField,modifier:Modifier){
    Column(modifier.clickable(onClick=field.action)){
        Text(field.label,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)
        Text(field.value,fontSize=33.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
@Composable private fun HudSoc(soc:HomeHudSoc,onBattery:()->Unit){
    val pct=soc.percent
    val stale=soc.stale(System.currentTimeMillis())
    val tone=when{
        stale->MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.68f)
        soc.source==HomeHudSocSource.BMS->Color(0xff28b98a)
        soc.source==HomeHudSocSource.CLOUD->Color(0xff479bdd)
        else->MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label=when(soc.source){
        HomeHudSocSource.BMS->"BMS 实时"
        HomeHudSocSource.CLOUD->if(soc.at!=null)"云端 · "+homeTime(soc.at) else "云端 · 上报时间未知"
        HomeHudSocSource.HISTORY->"上次电量"
        else->"暂无电量"
    }
    Column(Modifier.widthIn(max=122.dp).clickable(onClick=onBattery).testTag("home-hud-soc"),horizontalAlignment=Alignment.CenterHorizontally){
        Box(Modifier.size(68.dp),contentAlignment=Alignment.Center){
            Canvas(Modifier.fillMaxSize()){
                val stroke=4.dp.toPx()
                val origin=Offset(stroke,stroke)
                val extent=androidx.compose.ui.geometry.Size(size.width-stroke*2,size.height-stroke*2)
                drawArc(tone.copy(alpha=.16f),0f,360f,false,origin,extent,style=Stroke(stroke))
                if(pct!=null)drawArc(tone,-90f,pct*3.6f,false,origin,extent,style=Stroke(stroke,cap=StrokeCap.Round))
            }
            Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(1.dp)){
                Text(pct?.let{"$it%"}?:"—",fontSize=21.sp,fontWeight=FontWeight.Bold,color=tone,maxLines=1)
                if(soc.source==HomeHudSocSource.CLOUD)Canvas(Modifier.size(17.dp,12.dp).testTag("home-hud-cloud")){
                    val x=size.width;val y=size.height
                    val cloud=Path().apply{
                        moveTo(.24f*x,.88f*y)
                        cubicTo(.02f*x,.88f*y,.02f*x,.42f*y,.28f*x,.39f*y)
                        cubicTo(.33f*x,.05f*y,.68f*x,.02f*y,.76f*x,.42f*y)
                        cubicTo(1.03f*x,.41f*y,1.02f*x,.88f*y,.78f*x,.88f*y)
                        close()
                    }
                    drawPath(cloud,tone,style=Stroke(width=1.4.dp.toPx(),cap=StrokeCap.Round))
                }
            }
        }
        Text(if(stale&&pct!=null)label+" · 已过期/时间未知" else label,fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center,maxLines=3,overflow=TextOverflow.Ellipsis)
    }
}
@Composable private fun HudMetric(field:HudField,modifier:Modifier,end:Boolean=false){
    Column(modifier.clickable(onClick=field.action).padding(vertical=1.dp),horizontalAlignment=if(end)Alignment.End else Alignment.Start){
        Text(field.label,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)
        Text(field.value,fontSize=19.sp,fontWeight=FontWeight.SemiBold,color=if(field.warning)metricToneColor(MetricTone.ORANGE) else MaterialTheme.colorScheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
@Composable private fun HudRows(fields:List<HudField>){
    fields.chunked(2).forEach{group->
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
            group.forEachIndexed{i,field->HudMetric(field,Modifier.weight(1f),i==1)}
            if(group.size==1)Spacer(Modifier.weight(1f))
        }
    }
}

/** No content provider is wired in RC1, so this slot creates no UI or blank area. */
@Composable internal fun HomeCloudControlsBetweenVehicleAndHistory(vehicle:AssetId?,slot:HomeCloudControlSlot?,content:(@Composable (HomeCloudControlSlot)->Unit)?=null){
    if(vehicle!=null&&slot!=null&&slot.vehicle==vehicle&&slot.capabilities.isNotEmpty()&&content!=null)content(slot)
}
