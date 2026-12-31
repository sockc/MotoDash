package com.sockc.motodash

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay

/** Preview is synthetic and draw-only. Never publishes to MonitorService. */
@Composable internal fun SurfaceAnimationSettings(){
    val context=LocalContext.current
    var o by remember(context){mutableStateOf(SurfaceAnimationOptions.read(context))}
    var wide by remember{mutableStateOf(true)}
    var chargePreview by remember{mutableStateOf(false)}
    var preview by remember{mutableStateOf(false)}
    var phase by remember{mutableLongStateOf(0L)}
    val prefs=remember(context){context.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE)}
    val day=when(prefs.getString("aa_surface_theme","auto")){"day"->true;"night"->false;else->!androidx.compose.foundation.isSystemInDarkTheme()}
    val renderer=remember{SurfaceDashboardRenderer()}
    val wallpaper=remember(day,o.wallpaper,preview){if(o.wallpaper&&preview)SurfaceWallpaper.load(context,day)else null}
    DisposableEffect(wallpaper){onDispose{wallpaper?.recycle()}}
    fun change(next:SurfaceAnimationOptions){o=next;next.save(context)}
    Text("车机动画主题",fontWeight=FontWeight.Medium,modifier=Modifier.testTag("aa-animation-settings"))
    @Composable fun toggle(text:String,checked:Boolean,action:(Boolean)->Unit){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(text,Modifier.weight(1f),fontSize=13.sp)
            Switch(checked,action)
        }
    }
    toggle("开机启动动画",o.boot){change(o.copy(boot=it))}
    toggle("待骑行动画",o.standby){change(o.copy(standby=it))}
    toggle("充电动画",o.charge){change(o.copy(charge=it))}
    Text("开机 / 待骑行主题",fontSize=12.sp)
    StandbyAnimationTheme.entries.chunked(2).forEach{row->
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            row.forEach{theme->FilterChip(o.standbyTheme==theme,{change(o.copy(standbyTheme=theme));chargePreview=false},label={Text(theme.label)},modifier=Modifier.weight(1f).testTag("aa-standby-"+theme.name))}
        }
    }
    Text("充电主题",fontSize=12.sp)
    ChargeAnimationTheme.entries.chunked(2).forEach{row->
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            row.forEach{theme->FilterChip(o.chargeTheme==theme,{change(o.copy(chargeTheme=theme));chargePreview=true},label={Text(theme.label)},modifier=Modifier.weight(1f).testTag("aa-charge-"+theme.name))}
        }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
        SurfaceAnimationRate.entries.forEach{rate->FilterChip(o.rate==rate,{change(o.copy(rate=rate))},label={Text(rate.label)})}
    }
    toggle("沿用车机壁纸",o.wallpaper){change(o.copy(wallpaper=it))}
    toggle("每次车机启动随机主题",o.random){change(o.copy(random=it))}
    OutlinedButton({preview=!preview},modifier=Modifier.fillMaxWidth().testTag("aa-animation-preview-toggle")){Text(if(preview)"收起预览"else "预览分屏 / 全屏动画")}
    if(preview){
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
            FilterChip(wide,{wide=true},label={Text("全屏")})
            FilterChip(!wide,{wide=false},label={Text("分屏")})
            FilterChip(!chargePreview,{chargePreview=false},label={Text("待骑行")})
            FilterChip(chargePreview,{chargePreview=true},label={Text("充电")})
        }
        LaunchedEffect(o.rate,chargePreview,wide){
            phase=0
            if(o.rate!=SurfaceAnimationRate.STATIC)while(true){delay(o.rate.interval);phase+=o.rate.interval}
        }
        Canvas(Modifier.fillMaxWidth().aspectRatio(if(wide)2.61f else 1.09f).testTag("aa-animation-preview")){
            val r=ProbeRect(0,0,size.width.toInt(),size.height.toInt())
            val snapshot=WebDashboardSnapshot(0.0,3000,if(chargePreview)-1.02 else 0.0,3000,68,102.0,12,81.6,if(chargePreview)-12.5 else 0.0,91.8,135.0,25,29,0.0,null,emptyList(),"online",day)
            val wall=1767168000000L
            val scene=if(chargePreview)SurfaceAnimationScene.CHARGING else if(o.boot&&phase<1800)SurfaceAnimationScene.BOOT else SurfaceAnimationScene.STANDBY
            val art=SurfaceAnimationFrame(scene,o,phase,wall-5160000,5160,208,wall+208*60000,"恒流参考",18.0,1450.0)
            renderer.draw(drawContext.canvas.nativeCanvas,r,wide,SurfaceFrame(snapshot,snapshot.speed,snapshot.power),day,SurfaceOptions(),wallpaper,nativeTabs=true,animation=art)
        }
        Text("演示数据 · 不影响实时采集",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
