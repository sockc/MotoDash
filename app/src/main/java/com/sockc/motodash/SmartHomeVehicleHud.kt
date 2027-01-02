package com.sockc.motodash

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private data class HudField(val label:String,val value:String,val action:()->Unit,val warning:Boolean=false,val muted:Boolean=false)

/** Static vehicle image; low-rate phone-only ring is separately lifecycle-gated. */
@Composable internal fun SmartHomeVehicleHud(data:HomeData,layout:SmartHomeLayout,scene:SmartHomeScene,showMetrics:Boolean,
    onBattery:()->Unit,onEnergy:()->Unit,onInstrument:()->Unit,onCharge:()->Unit,evidence:SmartHomeEvidence?=null,completed:SessionRecord?=null,onSoc:()->Unit=onBattery,runDisplay:VehicleRunDisplay?=null,chargeEta:ChargeEta?=null,onVehicleFullscreen:(()->Unit)?=null,chargeVisual:PhoneChargeVisual?=null){
    val openFullscreen by rememberUpdatedState(onVehicleFullscreen)
    val vehicleGesture=if(onVehicleFullscreen==null)Modifier else Modifier.testTag("home-vehicle-fullscreen-entry")
        .pointerInput(Unit){detectTapGestures(onDoubleTap={openFullscreen?.invoke()})}
        .semantics{onClick(label="打开横屏车辆仪表"){openFullscreen?.invoke();true}}
    val live=HomeFxPolicy.scopedLive(data,evidence)
    val saved=data.snapshot
    val shown=live?:saved?.battery
    val target by MonitorService.hasConnectionTarget.collectAsState()
    val wall=currentPhoneWallTime()
    val soc=HomeHudSocPolicy.select(live?.soc,NiuCloudPolicy.blocks(data.d,live!=null,target),data.vehicleId,data.batteryId,data.cloudSoc,
        saved?.battery?.soc,saved?.capturedAt,wall,data.cloudLegacyWitness)
    val isRiding=(scene==SmartHomeScene.RIDING||scene==SmartHomeScene.TEMPORARY_STOP)&&completed==null&&(evidence==null||evidence.rideActive)
    val run=runDisplay?:rememberHomeRunDisplay(data,evidence)
    val visual=(chargeVisual?:rememberPhoneChargeVisual(data,evidence)).takeIf{HomeFxPolicy.permitsVisual(run)&&completed==null&&live!=null}?:PhoneChargeVisual.NONE
    val isCharging=completed==null&&!HomeFxPolicy.conflictingCharge(evidence)&&(visual!=PhoneChargeVisual.NONE||
        (scene==SmartHomeScene.CHARGING||scene==SmartHomeScene.CHARGE_PAUSED)&&(evidence==null||evidence.chargeActive||evidence.chargeAwaitingObservation))
    val flowing=isCharging&&(visual!=PhoneChargeVisual.NONE||scene==SmartHomeScene.CHARGING)&&evidence?.chargePaused!=true&&SurfaceAnimationPolicy.chargeFlow(live?.current,live?.power?.toDouble())
    val appearance=rememberHomeAppearance(data.vehicleId)
    val config=appearance.config
    val chargeEvidence=data.cloudCharge
    val cloudExpired=rememberCloudTimestampStale(chargeEvidence?.vehicleReportedAt,HomeCloudChargePolicy.FRESH_MS,chargeEvidence?.cached!=false,chargeEvidence?.queriedAt)
    val localConflict=data.d.aaConnected||data.d.recording||isRiding||isCharging||HomeFxPolicy.cloudChargeConflict(evidence)
    val cloudCharging=run.state==VehicleRunState.CHARGING&&!cloudExpired&&HomeCloudChargePolicy.eligible(chargeEvidence,data.cloudScope,wall,NiuCloudPolicy.blocks(data.d,live!=null,target)||evidence?.bmsLive==true||evidence?.bmsConnected==true,localConflict)
    val admittedFx=HomeFxPolicy.mode(scene,evidence,live?.current,data.d.aaConnected,visual)
        ?.takeUnless{it==HomeFxMode.CHARGE&&!flowing}
    val fxMode=HomeFxPolicy.selectForRun(admittedFx,run.state,visual,cloudCharging,run.motionConfirmed,
        data.d.aaConnected||evidence?.aaConnected==true||run.confidence=="冲突"||completed!=null||HomeFxPolicy.conflictingCharge(evidence)||
            (!HomeFxPolicy.permitsVisual(run)&&run.state!=VehicleRunState.RIDING))
    val full=completed?.kind==SessionKind.CHARGE&&completed.evidence?.chargeProof?.phase==ChargePhase.COMPLETE&&
        completed.endSoc>=100&&wall-completed.end in 0L..60_000L&&evidence?.bmsLive==true&&evidence.motion==SmartHomeMotion.STATIONARY&&
        live?.soc==100&&!SurfaceAnimationPolicy.chargeFlow(live?.current,live?.power?.toDouble())
    val regen=isRiding&&run.motionConfirmed&&evidence?.motion==SmartHomeMotion.MOVING&&evidence.speedFresh&&!data.speedEstimated&&
        data.speed?.let{it.isFinite()&&it>0.0&&it<=216.0}==true&&evidence.bmsLive&&SurfaceAnimationPolicy.chargeFlow(live?.current,live?.power?.toDouble())
    val totals=ChargeDisplayTotals.from(SmartHomeEvidence.chargeRecord(data),data.pack,System.currentTimeMillis())
    val fxTheme=fxMode?.let{config.theme(it)}?:HomeFxTheme.OFF
    val tone=when(scene){
        SmartHomeScene.CHARGING->Color(0xff32bd92)
        SmartHomeScene.CHARGE_PAUSED->Color(0xffc79a4b)
        SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP->Color(0xff3e9cd7)
        SmartHomeScene.OFFLINE,SmartHomeScene.UNKNOWN->MaterialTheme.colorScheme.onSurfaceVariant
        else->Color(0xff9477d7)
    }
    val ringTone=if(full)Color(0xff32bd92) else if(regen)Color(0xff55bdf5) else if(cloudCharging)Color(0xff479bdd) else if(visual!=PhoneChargeVisual.NONE)config.color.tint?:Color(0xff32bd92) else if(fxMode!=null||run.state==VehicleRunState.ON)config.color.tint?:tone else tone
    val primary=when{
        isRiding->HudField(if(data.speedEstimated)"预估时速" else data.d.speedSource?.label?:"速度",
            hudValue(data.speed,0,"km/h"),onInstrument)
        isCharging->HudField(if(flowing)"充电功率" else "功率",hudValue(live?.power?.toDouble()?.let{if(flowing)abs(it)/1000 else it/1000},2,"kW"),onCharge)
        SmartHomeMetric.RANGE in layout.metrics->HudField("估算续航",
            hudValue(data.range.takeIf{shown!=null},0,"km"),onEnergy,muted=live==null)
        else->null
    }
    val fields=layout.metrics.mapNotNull{metric->
        when(metric){
            SmartHomeMetric.RANGE->if(isCharging)HudField("实测充入",hudValue(totals.ah,2,"Ah"),onCharge,muted=live==null)
                else if(isRiding)HudField("预计续航",hudValue(data.range.takeIf{shown!=null},0,"km"),onEnergy)else null
            SmartHomeMetric.POWER->if(isCharging)HudField("实测充入电能",hudValue(totals.wh?.div(1000),3,"kWh"),onCharge,muted=live==null)
                else HudField("功率",hudValue(live?.power?.div(1000.0),2,"kW"),onInstrument)
            SmartHomeMetric.VOLTAGE->HudField("总电压",hudValue(shown?.voltage,1,"V"),onBattery,muted=live==null)
            SmartHomeMetric.CURRENT->HudField(if(flowing)"充电电流" else "电流",hudValue(live?.current?.let{if(flowing)abs(it)else it},1,"A"),onBattery)
            SmartHomeMetric.REMAINING->HudField("剩余容量",hudValue(shown?.remaining,1,"Ah"),onBattery,muted=live==null)
            SmartHomeMetric.DELTA->HudField("电芯压差",hudValue(shown?.delta?.toDouble(),0,"mV"),onBattery,live!=null&&Reminder.DELTA in data.d.reminders,muted=live==null)
            SmartHomeMetric.TEMPERATURE->HudField("电池温度",hudValue(shown?.maxTemperature?.toDouble(),0,"°C"),onBattery,live!=null&&Reminder.TEMP in data.d.reminders,muted=live==null)
        }
    }
    val activeRide=SmartHomeCardsPresentation.activeRide(data).takeIf{isRiding&&evidence?.rideActive==true}
    val sceneFields=fields+listOfNotNull(activeRide?.let{HudField("本次里程",hudValue(it.km.takeIf{_->it.seconds>0},2,"km"),onInstrument)})
    // One portrait HUD: the image, ring and six metric anchors share the same bounds.
    // The side scrims protect legibility without adding cards or reserving a second data grid.
    Column(Modifier.fillMaxWidth().testTag("home-vehicle-hud"),horizontalAlignment=Alignment.CenterHorizontally){
        BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.TopCenter){
            val width=maxWidth.coerceAtMost(500.dp)
            val fontScale=LocalDensity.current.fontScale
            val compact=width<340.dp||fontScale>1.2f
            val artWidth=width*(if(compact).84f else .90f)
            val artHeight=artWidth*.945f
            val rowHeight=if(compact) (52.dp*fontScale.coerceAtLeast(1f)) else 52.dp
            val topHeight=if(compact) (68.dp*fontScale.coerceAtLeast(1f)) else 68.dp
            val anchors=if(showMetrics)sceneFields else emptyList()
            // Explicit visual order: right-aligned current, capacity, temperature.
            // Keep the original art size; reserve only the rows actually displayed.
            val rightLabels=listOf("电流","充电电流","剩余容量","电池温度","实测充入电能")
            val rightAnchors=anchors.withIndex().filter{it.value.label in rightLabels}.sortedBy{rightLabels.indexOf(it.value.label)}
            val leftAnchors=anchors.withIndex().filter{it.value.label !in rightLabels}
            val rowCount=maxOf(leftAnchors.size,rightAnchors.size)
            val artStageHeight=if(showMetrics)maxOf(artHeight+36.dp,topHeight+rowHeight*rowCount+12.dp)else artHeight
            val stageHeight=artStageHeight
            val artTop=(artStageHeight-artHeight).coerceAtLeast(0.dp)
            val backdrop=MaterialTheme.colorScheme.background
            Box(Modifier.width(width).height(stageHeight).then(if(showMetrics)Modifier.testTag("home-battery")else Modifier)){
                Box(Modifier.align(Alignment.TopCenter).offset(y=artTop).size(artWidth,artHeight).clipToBounds().then(vehicleGesture)){
                    HomeFxRing(ringTone,fxMode,fxTheme,Modifier.fillMaxSize(),config,steadyGlow=full&&config.theme(HomeFxMode.CHARGE)!=HomeFxTheme.OFF||run.state==VehicleRunState.ON&&config.theme(HomeFxMode.STANDBY)!=HomeFxTheme.OFF)
                    HomeVehicleArt(data.vehicleId,appearance,artWidth,Modifier.align(Alignment.Center).offset(y=config.offset.dp).size(artWidth*(config.scale/100f),artHeight*(config.scale/100f)))
                }
                if(showMetrics){
                    // One continuous soft edge gradient replaces the conspicuous horizontal scrim seams.
                    if(anchors.isNotEmpty())Box(Modifier.matchParentSize().background(Brush.horizontalGradient(0f to backdrop.copy(alpha=.72f),.18f to backdrop.copy(alpha=.12f),.29f to Color.Transparent,.71f to Color.Transparent,.82f to backdrop.copy(alpha=.12f),1f to backdrop.copy(alpha=.72f))))
                    Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal=4.dp),verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.SpaceBetween){
                        if(primary!=null)HudPrimary(primary,Modifier.weight(1f))else Spacer(Modifier.weight(1f))
                        HudSoc(soc,onSoc)
                    }
                    listOf(false to leftAnchors,true to rightAnchors).forEach{(right,column)->
                        column.forEachIndexed{slot,indexed->
                            val y=topHeight+if(right)rowHeight*slot else if(column.size<=1)0.dp else
                                (artStageHeight-topHeight-rowHeight-8.dp).coerceAtLeast(0.dp)*slot.toFloat()/(column.size-1).toFloat()
                            HudMetric(indexed.value,Modifier.align(if(right)Alignment.TopEnd else Alignment.TopStart).offset(y=y)
                                .width(width*(if(compact).34f else .30f)).padding(horizontal=4.dp)
                                .testTag("home-hud-field-"+indexed.index),right,compact)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
            Column(Modifier.weight(1f)){
                data.batteryTitle?.let{Text(it,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)}
                if(cloudCharging)Text("云端充电 · 仅车况显示",Modifier.testTag("home-cloud-charging"),fontSize=11.sp,color=Color(0xff479bdd),maxLines=1,overflow=TextOverflow.Ellipsis)
                else (if(HomeFxPolicy.conflictingCharge(evidence))"状态待确认" else if(full)"已充满" else if(regen)"动能回收" else if(visual==PhoneChargeVisual.DETECTING)"充电检测中" else if(visual==PhoneChargeVisual.SESSION)"充电中" else HomeSceneUi.title(scene,evidence,completed))?.let{Text(it,Modifier.testTag("smart-home-scene"),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)}
            }
            if(showMetrics)Text("续航详情 ›",Modifier.testTag("home-energy").clickable(onClick=onEnergy).padding(vertical=6.dp),fontSize=11.sp,color=MaterialTheme.colorScheme.primary)
        }
        if(showMetrics&&isCharging&&visual!=PhoneChargeVisual.DETECTING)HomeFxChargeTimes(totals,chargeEta,wall)
    }
}

@Composable private fun HomeFxChargeTimes(totals:ChargeDisplayTotals,eta:ChargeEta?,now:Long){
    val start=SurfaceAnimationText.time(totals.start,now)
    val measured=SurfaceAnimationText.elapsed(totals.effectiveSeconds)
    val duration=eta?.let{"约 "+SurfaceAnimationFrame.duration(it.minutes)}?:"—"
    val finish=SurfaceAnimationText.time(eta?.finishWall,now)
    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=4.dp).testTag("home-fx-charge-times"),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        listOf("开始充电" to start,"有效充电" to measured,"预计剩余" to duration,"预计充满" to finish).forEach{(label,value)->
            Column(Modifier.weight(1f)){
                Text(label,fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
                Text(value,fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface,maxLines=2)
            }
        }
    }
}
private fun hudValue(n:Double?,digits:Int,unit:String)=if(n==null||!n.isFinite())"—" else homeNum(n,digits)+" "+unit

@Composable private fun HudPrimary(field:HudField,modifier:Modifier){
    Column(modifier.clickable(onClick=field.action)){
        Text(field.label,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)
        Text(field.value,fontSize=33.sp,fontWeight=FontWeight.Bold,color=if(field.muted)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
@Composable private fun HudSoc(soc:HomeHudSoc,onBattery:()->Unit){
    val pct=soc.percent
    val stale=rememberHudSocStale(soc)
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
    Column(Modifier.widthIn(max=94.dp).clickable(onClick=onBattery).testTag("home-hud-soc").semantics{contentDescription=(if(stale&&pct!=null)label+" · 已过期/时间未知" else label)},horizontalAlignment=Alignment.CenterHorizontally){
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
    }
}
@Composable private fun HudMetric(field:HudField,modifier:Modifier,end:Boolean=false,compact:Boolean=false){
    Column(modifier.clickable(onClick=field.action).padding(vertical=1.dp),horizontalAlignment=if(end)Alignment.End else Alignment.Start){
        Text(field.label,fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2)
        Text(field.value,fontSize=if(compact)15.sp else 17.sp,fontWeight=FontWeight.SemiBold,
            color=if(field.warning)metricToneColor(MetricTone.ORANGE) else if(field.muted||field.value=="—")MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

/** No content provider is wired in RC1, so this slot creates no UI or blank area. */
@Composable internal fun HomeCloudControlsBetweenVehicleAndHistory(vehicle:AssetId?,slot:HomeCloudControlSlot?,content:(@Composable (HomeCloudControlSlot)->Unit)?=null){
    if(vehicle!=null&&slot!=null&&slot.vehicle==vehicle&&slot.capabilities.isNotEmpty()&&content!=null)content(slot)
}
