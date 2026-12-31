package com.sockc.motodash

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Presentation-only settings. Safety warnings are deliberately not an optional module. */
internal enum class SmartHomeModule(val title:String){
    BATTERY("电池概况"),PREPARATION("连接准备"),RIDE("本次骑行"),
    PARKING("停车观察"),CHARGE("充电进度"),CAPACITY("容量检测"),
    SHORTCUTS("快捷功能"),TODAY("今日骑行"),RECENT("最近骑行")
}
internal enum class SmartHomeMetric(val title:String){
    VOLTAGE("总电压"),CURRENT("电流"),DELTA("电芯压差"),TEMPERATURE("电池温度"),
    POWER("实时功率"),RANGE("估算续航"),REMAINING("剩余容量")
}
internal enum class SmartHomeShortcut(val title:String){
    INSTRUMENT("实时仪表"),CURVES("实时曲线"),DEVICES("连接设备"),OVERLAY("悬浮窗"),
    BATTERY("电池详情"),CHARGE("充电记录"),HISTORY("骑行统计"),ENERGY("续航与能量")
}
/** Nine presentation scenes use six ordering profiles; related scenes cannot
 * accidentally acquire different layouts during a brief interruption. */
internal enum class SmartHomeLayoutGroup(val title:String){
    OFFLINE("离线"),PREPARING("连接准备"),RIDING("骑行"),PARKED("停车"),
    CHARGING("充电"),UNKNOWN("待确认");
    companion object{
        fun from(scene:String):SmartHomeLayoutGroup=when(scene){
            "OFFLINE"->OFFLINE
            "APPROACHING","PREPARING"->PREPARING
            "RIDING","TEMPORARY_STOP"->RIDING
            "PARKED"->PARKED
            "CHARGING","CHARGE_PAUSED"->CHARGING
            else->UNKNOWN
        }
    }
}
private fun defaultHomeOrder(vararg lead:SmartHomeModule):List<SmartHomeModule> =
    lead.toList()+SmartHomeModule.entries.filterNot{it in lead}
private fun defaultSceneOrders():Map<SmartHomeLayoutGroup,List<SmartHomeModule>> =
    SmartHomeLayoutGroup.entries.associateWith{group->
        when(group){
            SmartHomeLayoutGroup.OFFLINE->defaultHomeOrder(SmartHomeModule.BATTERY,SmartHomeModule.SHORTCUTS,SmartHomeModule.TODAY,SmartHomeModule.RECENT)
            SmartHomeLayoutGroup.PREPARING->defaultHomeOrder(SmartHomeModule.PREPARATION,SmartHomeModule.SHORTCUTS,SmartHomeModule.BATTERY)
            SmartHomeLayoutGroup.RIDING->defaultHomeOrder(SmartHomeModule.BATTERY,SmartHomeModule.SHORTCUTS,SmartHomeModule.RIDE)
            SmartHomeLayoutGroup.PARKED->defaultHomeOrder(SmartHomeModule.BATTERY,SmartHomeModule.SHORTCUTS,SmartHomeModule.PARKING)
            SmartHomeLayoutGroup.CHARGING->defaultHomeOrder(SmartHomeModule.BATTERY,SmartHomeModule.SHORTCUTS,SmartHomeModule.CHARGE,SmartHomeModule.CAPACITY)
            SmartHomeLayoutGroup.UNKNOWN->defaultHomeOrder(SmartHomeModule.BATTERY,SmartHomeModule.SHORTCUTS,SmartHomeModule.TODAY,SmartHomeModule.RECENT)
        }
    }
private fun <T> List<T>.moveHomeItem(item:T,direction:Int):List<T>{
    val from=indexOf(item)
    if(from<0||direction !in setOf(-1,1))return this
    val to=from+direction
    if(to !in indices)return this
    return toMutableList().apply{add(to,removeAt(from))}
}

internal data class SmartHomeLayout(
    val smart:Boolean=true,
    val fixedOrder:List<SmartHomeModule> = defaultHomeOrder(SmartHomeModule.BATTERY,SmartHomeModule.SHORTCUTS,SmartHomeModule.PREPARATION,SmartHomeModule.RIDE,SmartHomeModule.PARKING,SmartHomeModule.CHARGE,SmartHomeModule.CAPACITY,SmartHomeModule.TODAY,SmartHomeModule.RECENT),
    val sceneOrders:Map<SmartHomeLayoutGroup,List<SmartHomeModule>> = defaultSceneOrders(),
    val hidden:Set<SmartHomeModule> = emptySet(),
    val metrics:List<SmartHomeMetric> = SmartHomeMetric.entries.toList(),
    val shortcuts:List<SmartHomeShortcut> = listOf(SmartHomeShortcut.INSTRUMENT,SmartHomeShortcut.CURVES,SmartHomeShortcut.DEVICES,SmartHomeShortcut.OVERLAY)
){
    /** Do not synthesize context from layout modules. Caller must independently
     * check availability/evidence before rendering a scene-specific card. */
    fun modules(scene:String):List<SmartHomeModule> =
        (if(smart)sceneOrders.getValue(SmartHomeLayoutGroup.from(scene))else fixedOrder).filterNot{it in hidden}
    fun moveModule(group:SmartHomeLayoutGroup,module:SmartHomeModule,direction:Int):SmartHomeLayout =
        if(smart)copy(sceneOrders=sceneOrders+(group to sceneOrders.getValue(group).moveHomeItem(module,direction)))
        else copy(fixedOrder=fixedOrder.moveHomeItem(module,direction))
    fun toggle(module:SmartHomeModule)=copy(hidden=if(module in hidden)hidden-module else hidden+module)
    fun toggle(metric:SmartHomeMetric)=copy(metrics=if(metric in metrics)metrics-metric else metrics+metric)
    fun toggle(shortcut:SmartHomeShortcut)=when{
        shortcut in shortcuts->copy(shortcuts=shortcuts-shortcut)
        shortcuts.size<MAX_SHORTCUTS->copy(shortcuts=shortcuts+shortcut)
        else->this
    }
    fun moveMetric(metric:SmartHomeMetric,direction:Int)=copy(metrics=metrics.moveHomeItem(metric,direction))
    fun moveShortcut(shortcut:SmartHomeShortcut,direction:Int)=copy(shortcuts=shortcuts.moveHomeItem(shortcut,direction))
    fun encode():String{
        fun names(values:Collection<Enum<*>>)=values.joinToString(","){it.name}
        return (listOf("v1",if(smart)"smart" else "fixed",names(fixedOrder),
            names(hidden.sortedBy{it.ordinal}),names(metrics),names(shortcuts))+
            SmartHomeLayoutGroup.entries.map{names(sceneOrders.getValue(it))}).joinToString("|")
    }
    companion object{
        const val MAX_SHORTCUTS=4
        /** The format contains stable enum keys only, no asset identifiers or
         * transitory scene/telemetry. Malformed imports are rejected, not applied. */
        fun decode(value:String?):SmartHomeLayout?=runCatching{
            require(value!=null&&value.length<=2048)
            val p=value.split('|')
            require(p.size==6+SmartHomeLayoutGroup.entries.size&&p[0]=="v1"&&p[1] in setOf("smart","fixed"))
            fun <T:Enum<T>> parse(raw:String,allowed:List<T>):List<T>{
                val names=if(raw.isEmpty())emptyList()else raw.split(',')
                require(names.distinct().size==names.size&&names.size<=allowed.size)
                return names.map{n->requireNotNull(allowed.firstOrNull{it.name==n})}
            }
            fun order(raw:String)=parse(raw,SmartHomeModule.entries).also{require(it.size==SmartHomeModule.entries.size)}
            val shortcuts=parse(p[5],SmartHomeShortcut.entries)
            require(shortcuts.size<=MAX_SHORTCUTS)
            SmartHomeLayout(p[1]=="smart",order(p[2]),SmartHomeLayoutGroup.entries.mapIndexed{i,g->g to order(p[6+i])}.toMap(),
                parse(p[3],SmartHomeModule.entries).toSet(),parse(p[4],SmartHomeMetric.entries),shortcuts)
        }.getOrNull()
    }
}
/** Same portable preference file as other presentation configuration. */
internal object SmartHomeLayoutStore{
    const val KEY="smart_home_layout_v1"
    internal fun preferences(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    fun read(c:Context):SmartHomeLayout=
        SmartHomeLayout.decode(preferences(c).all[KEY] as? String)?:SmartHomeLayout()
    @Synchronized fun update(c:Context,transform:(SmartHomeLayout)->SmartHomeLayout){
        val next=transform(read(c))
        val encoded=next.encode()
        require(SmartHomeLayout.decode(encoded)==next)
        preferences(c).edit().putString(KEY,encoded).apply()
    }
}
@Composable internal fun rememberSmartHomeLayout():SmartHomeLayout{
    val c=LocalContext.current
    val prefs=remember(c){SmartHomeLayoutStore.preferences(c)}
    var value by remember(prefs){mutableStateOf(SmartHomeLayoutStore.read(c))}
    DisposableEffect(prefs,c){
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,key->
            if(key==SmartHomeLayoutStore.KEY||key==null)value=SmartHomeLayoutStore.read(c)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        value=SmartHomeLayoutStore.read(c)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    return value
}

@Composable private fun HomeLayoutDragHandle(title:String,onMove:(Int)->Unit){
    val latest by rememberUpdatedState(onMove)
    val step=with(LocalDensity.current){48.dp.toPx()}
    val color=MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(48.dp).semantics{contentDescription="长按拖动"+title}
        .pointerInput(title,step){
            var distance=0f
            detectDragGesturesAfterLongPress(onDragStart={distance=0f},onDragEnd={distance=0f},onDragCancel={distance=0f}){change,drag->
                change.consume()
                distance+=drag.y
                while(kotlin.math.abs(distance)>=step){
                    val direction=if(distance>0)1 else -1
                    latest(direction)
                    distance-=direction*step
                }
            }
        }){
        repeat(3){i->drawLine(color,Offset(size.width*.32f,size.height*(.38f+i*.12f)),Offset(size.width*.68f,size.height*(.38f+i*.12f)),2.dp.toPx(),StrokeCap.Round)}
    }
}
@Composable private fun HomeLayoutOption(title:String,tag:String,checked:Boolean,onToggle:()->Unit,toggleEnabled:Boolean=true,
    canUp:Boolean=false,canDown:Boolean=false,onMove:((Int)->Unit)?=null){
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
        Checkbox(checked,{onToggle()},enabled=toggleEnabled,modifier=Modifier.testTag(tag+"-check"))
        Text(title,Modifier.weight(1f),fontSize=13.sp)
        if(onMove!=null&&checked){
            // Buttons are accessible alternatives to the long-press drag gesture.
            TextButton(onClick={onMove(-1)},enabled=canUp,contentPadding=PaddingValues(0.dp),
                modifier=Modifier.size(40.dp,48.dp).testTag(tag+"-up").semantics{contentDescription=title+"上移"}){Text("↑")}
            TextButton(onClick={onMove(1)},enabled=canDown,contentPadding=PaddingValues(0.dp),
                modifier=Modifier.size(40.dp,48.dp).testTag(tag+"-down").semantics{contentDescription=title+"下移"}){Text("↓")}
            HomeLayoutDragHandle(title,onMove)
        }
    }
    HorizontalDivider()
}

/** Full settings content; parent supplies its scroll viewport just like other
 * detail settings. All changes apply only to presentation and survive restarts. */
@Composable internal fun SmartHomeLayoutSettings(vehicle:AssetId?=null,vehicleTitle:String="当前车辆",aa:Boolean=false,onClose:()->Unit){
    val c=LocalContext.current
    val layout=rememberSmartHomeLayout()
    var group by rememberSaveable{mutableStateOf(SmartHomeLayoutGroup.OFFLINE.name)}
    val chosen=SmartHomeLayoutGroup.from(group)
    fun update(f:(SmartHomeLayout)->SmartHomeLayout)=SmartHomeLayoutStore.update(c,f)
    Column(Modifier.fillMaxWidth().testTag("smart-home-layout-settings"),verticalArrangement=Arrangement.spacedBy(5.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=onClose,modifier=Modifier.testTag("home-layout-back"),contentPadding=PaddingValues(horizontal=4.dp)){Text("‹ 返回")}
            Text("首页布局",Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.SemiBold)
        }
        Card(Modifier.fillMaxWidth()){
            Column(Modifier.padding(horizontal=10.dp,vertical=7.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    FilterChip(layout.smart,{update{it.copy(smart=true)}},label={Text("智能模式")},modifier=Modifier.testTag("home-layout-smart"))
                    FilterChip(!layout.smart,{update{it.copy(smart=false)}},label={Text("固定模式")},modifier=Modifier.testTag("home-layout-fixed"))
                }
                Text(if(layout.smart)"按场景排列模块" else "不随场景重排；无有效证据的模块仍不显示",
                    fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text("当前安全警告不可隐藏。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HomeVehicleAppearanceSettings(vehicle,vehicleTitle,aa)
        Text("模块显示与排序",fontWeight=FontWeight.Medium)
        if(layout.smart)Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            SmartHomeLayoutGroup.entries.forEach{g->FilterChip(chosen==g,{group=g.name},label={Text(g.title)},modifier=Modifier.testTag("home-layout-scene-"+g.name))}
        }
        Text("勾选显示 · 长按拖动；隐藏对所有场景生效",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        val order=if(layout.smart)layout.sceneOrders.getValue(chosen)else layout.fixedOrder
        order.forEachIndexed{i,module->key(module){
            HomeLayoutOption(module.title,"home-layout-module-"+module.name,module !in layout.hidden,{update{it.toggle(module)}},
                canUp=i>0,canDown=i<order.lastIndex,onMove={d->update{it.moveModule(chosen,module,d)}})
        }}
        Text("常用电池指标",fontWeight=FontWeight.Medium)
        val allMetrics=layout.metrics+SmartHomeMetric.entries.filterNot{it in layout.metrics}
        allMetrics.forEach{metric->key(metric){
            val i=layout.metrics.indexOf(metric)
            HomeLayoutOption(metric.title,"home-layout-metric-"+metric.name,i>=0,{update{it.toggle(metric)}},
                canUp=i>0,canDown=i in 0 until layout.metrics.lastIndex,onMove={d->update{it.moveMetric(metric,d)}})
        }}
        Text("快捷入口 · "+layout.shortcuts.size+"/"+SmartHomeLayout.MAX_SHORTCUTS,fontWeight=FontWeight.Medium)
        val allShortcuts=layout.shortcuts+SmartHomeShortcut.entries.filterNot{it in layout.shortcuts}
        allShortcuts.forEach{shortcut->key(shortcut){
            val i=layout.shortcuts.indexOf(shortcut)
            HomeLayoutOption(shortcut.title,"home-layout-shortcut-"+shortcut.name,i>=0,{update{it.toggle(shortcut)}},
                toggleEnabled=i>=0||layout.shortcuts.size<SmartHomeLayout.MAX_SHORTCUTS,
                canUp=i>0,canDown=i in 0 until layout.shortcuts.lastIndex,onMove={d->update{it.moveShortcut(shortcut,d)}})
        }}
        OutlinedButton({update{SmartHomeLayout()}},modifier=Modifier.fillMaxWidth().testTag("home-layout-reset")){Text("恢复默认首页布局")}
    }
}
