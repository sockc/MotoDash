package com.sockc.motodash

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The displayed scope is the same inclusive local session-start date interval as history/export. */
internal enum class HistoryDateMode { DAY, RANGE, MONTH, YEAR, ALL }
internal data class HistoryDateSelection private constructor(val mode:HistoryDateMode,val from:LocalDate?,val to:LocalDate?){
    fun contains(date:LocalDate)=mode==HistoryDateMode.ALL||(from!=null&&to!=null&&date>=from&&date<=to)
    val label:String get()=when(mode){
        HistoryDateMode.ALL->"全部日期"
        HistoryDateMode.DAY->from.toString()
        HistoryDateMode.RANGE->"$from → $to"
        HistoryDateMode.MONTH->YearMonth.from(from!!).toString()
        HistoryDateMode.YEAR->"${from!!.year}年"
    }
    /** Move by a complete period, including both endpoints of an inclusive date range. */
    fun shifted(step:Int):HistoryDateSelection{
        if(step !in listOf(-1,1)||mode==HistoryDateMode.ALL)return this
        val first=from?:return this
        val last=to?:return this
        return runCatching{when(mode){
            HistoryDateMode.DAY->day(first.plusDays(step.toLong()))
            HistoryDateMode.MONTH->month(first.plusMonths(step.toLong()))
            HistoryDateMode.YEAR->year(first.plusYears(step.toLong()).year)
            HistoryDateMode.RANGE->{val length=ChronoUnit.DAYS.between(first,last)+1;range(first.plusDays(length*step),last.plusDays(length*step))}
            HistoryDateMode.ALL->this
        }}.getOrDefault(this)
    }
    companion object{
        fun day(date:LocalDate)=HistoryDateSelection(HistoryDateMode.DAY,date,date)
        fun range(a:LocalDate,b:LocalDate)=HistoryDateSelection(HistoryDateMode.RANGE,minOf(a,b),maxOf(a,b))
        fun month(date:LocalDate):HistoryDateSelection{
            val m=YearMonth.from(date);return HistoryDateSelection(HistoryDateMode.MONTH,m.atDay(1),m.atEndOfMonth())
        }
        fun year(year:Int)=HistoryDateSelection(HistoryDateMode.YEAR,LocalDate.of(year,1,1),LocalDate.of(year,12,31))
        fun all()=HistoryDateSelection(HistoryDateMode.ALL,null,null)
        fun restore(mode:String,from:String,to:String,today:LocalDate=LocalDate.now()):HistoryDateSelection=runCatching{
            when(HistoryDateMode.valueOf(mode)){
                HistoryDateMode.ALL->all()
                HistoryDateMode.DAY->day(LocalDate.parse(from))
                HistoryDateMode.MONTH->month(LocalDate.parse(from))
                HistoryDateMode.YEAR->year(LocalDate.parse(from).year)
                HistoryDateMode.RANGE->range(LocalDate.parse(from),LocalDate.parse(to))
            }
        }.getOrElse{day(today)}
    }
}

/** Kept independently for ride and charge at screen scope; filters survive subpage changes. */
internal class HistoryFilterState(initial:HistoryDateSelection){
    var selection by mutableStateOf(initial);private set
    var query by mutableStateOf("")
    var sort by mutableIntStateOf(0)
    var showAll by mutableStateOf(false)
    var page by mutableIntStateOf(0)
    var selectedId by mutableStateOf<String?>(null)
    fun resetPage(){page=0;selectedId=null}
    fun select(value:HistoryDateSelection){if(selection!=value){selection=value;resetPage()}}
    fun reset(today:LocalDate){selection=HistoryDateSelection.day(today);query="";sort=0;showAll=false;resetPage()}
    companion object{
        val Saver=listSaver<HistoryFilterState,Any>(save={s->listOf(s.selection.mode.name,s.selection.from?.toString().orEmpty(),s.selection.to?.toString().orEmpty(),s.query,s.sort,s.showAll,s.page,s.selectedId.orEmpty())},
            restore={x->HistoryFilterState(HistoryDateSelection.restore(x[0] as String,x[1] as String,x[2] as String)).apply{
                query=x[3] as String;sort=(x[4] as Int).coerceIn(0,3);showAll=x[5] as Boolean;page=(x[6] as Int).coerceAtLeast(0);selectedId=(x[7] as String).ifEmpty{null}
            }})
    }
}

/** Display totals only: the same already-grouped and scoped history rows, no gap fill or new evidence. */
internal data class HistoryCalendarValue(val amount:Double=0.0,val count:Int=0,val unknownSourceCount:Int=0){
    operator fun plus(other:HistoryCalendarValue)=HistoryCalendarValue(amount+other.amount,count+other.count,unknownSourceCount+other.unknownSourceCount)
}
internal object HistoryCalendarTotals{
    fun day(start:Long,zone:ZoneId=ZoneId.systemDefault()):LocalDate=Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    fun daily(rows:List<SessionRecord>,charge:Boolean,confirmed:Set<String>,zone:ZoneId=ZoneId.systemDefault()):Map<LocalDate,HistoryCalendarValue>{
        val kind=if(charge)SessionKind.CHARGE else SessionKind.RIDE
        return rows.filter{it.kind==kind}.groupBy{day(it.start,zone)}.mapValues{(_,items)->
            HistoryCalendarValue(items.sumOf{if(charge)it.chargeAh else it.km},items.size,if(charge)items.count{it.id !in confirmed}else 0)
        }
    }
    fun months(days:Map<LocalDate,HistoryCalendarValue>)=days.entries.groupBy{YearMonth.from(it.key)}.mapValues{(_,items)->items.fold(HistoryCalendarValue()){a,b->a+b.value}}
    fun years(days:Map<LocalDate,HistoryCalendarValue>)=days.entries.groupBy{it.key.year}.mapValues{(_,items)->items.fold(HistoryCalendarValue()){a,b->a+b.value}}
    fun selected(days:Map<LocalDate,HistoryCalendarValue>,selection:HistoryDateSelection)=days.entries.filter{selection.contains(it.key)}.fold(HistoryCalendarValue()){a,b->a+b.value}
}
private fun calendarAmount(value:HistoryCalendarValue?,unit:String):String{
    if(value==null||value.count==0||!value.amount.isFinite())return "—"
    val amount=if(value.amount>0&&value.amount<.005)"<0.01" else String.format(Locale.US,"%.2f",value.amount).trimEnd('0').trimEnd('.')
    return amount+unit+if(value.unknownSourceCount>0)"*" else ""
}

@Composable internal fun HistoryDateNavigator(selection:HistoryDateSelection,enabled:Boolean,onOpen:()->Unit,onChange:(HistoryDateSelection)->Unit,modifier:Modifier=Modifier){
    val density=LocalDensity.current
    val latestChange by rememberUpdatedState(onChange)
    val prev=selection.shifted(-1);val next=selection.shifted(1)
    Row(modifier,verticalAlignment=Alignment.CenterVertically){
        IconButton(onClick={onChange(prev)},enabled=enabled&&prev!=selection,modifier=Modifier.size(32.dp).testTag("history-date-prev").semantics{contentDescription="上一日期范围"}){
            Text("‹",fontSize=23.sp)
        }
        Box(Modifier.weight(1f).heightIn(min=40.dp)
            .pointerInput(selection,enabled){if(enabled&&selection.mode!=HistoryDateMode.ALL){
                var distance=0f
                detectHorizontalDragGestures(onDragStart={distance=0f},onHorizontalDrag={change,delta->distance+=delta;change.consume()},onDragEnd={
                    val threshold=with(density){36.dp.toPx()}
                    if(kotlin.math.abs(distance)>=threshold)latestChange(selection.shifted(if(distance<0)1 else -1))
                })
            }}
            .clickable(enabled=enabled,onClick=onOpen).testTag("history-date").semantics{contentDescription="选择日期 "+selection.label},
            contentAlignment=Alignment.Center){
            Text(selection.label,fontSize=12.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center,color=MaterialTheme.colorScheme.primary)
        }
        IconButton(onClick={onChange(next)},enabled=enabled&&next!=selection,modifier=Modifier.size(32.dp).testTag("history-date-next").semantics{contentDescription="下一日期范围"}){
            Text("›",fontSize=23.sp)
        }
    }
}
@Composable private fun CalendarCell(label:String,amount:String,selected:Boolean,tag:String,onClick:()->Unit,modifier:Modifier=Modifier){
    val colors=MaterialTheme.colorScheme
    Column(modifier.heightIn(min=44.dp).background(if(selected)colors.primaryContainer else colors.surfaceVariant.copy(alpha=.4f),RoundedCornerShape(5.dp))
        .clickable(onClick=onClick).testTag(tag).padding(horizontal=1.dp,vertical=3.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
        Text(label,fontSize=12.sp,fontWeight=if(selected)FontWeight.Bold else FontWeight.Normal,maxLines=1)
        BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            val scale=LocalDensity.current.fontScale
            val numberSize=(maxWidth.value/(amount.length.coerceAtLeast(1)*.61f*scale)).coerceIn(7f,10f)
            Text(amount,fontSize=numberSize.sp,color=if(amount=="—")colors.onSurfaceVariant else colors.primary,textAlign=TextAlign.Center,maxLines=2)
        }
    }
}
@Composable private fun CalendarArrow(label:String,tag:String,action:()->Unit){
    IconButton(action,Modifier.size(32.dp).testTag(tag)){Text(label,fontSize=20.sp)}
}
@Composable internal fun HistoryCalendarDialog(state:HistoryFilterState,daily:Map<LocalDate,HistoryCalendarValue>,charge:Boolean,pack:String?,
    today:LocalDate=LocalDate.now(),onClose:()->Unit){
    val selection=state.selection
    val unit=if(charge)"Ah" else "km"
    var mode by rememberSaveable{mutableStateOf(if(selection.mode==HistoryDateMode.RANGE)HistoryDateMode.DAY.name else selection.mode.name)}
    var rangeMode by rememberSaveable{mutableStateOf(selection.mode==HistoryDateMode.RANGE)}
    var pendingStartText by rememberSaveable{mutableStateOf<String?>(null)}
    val pending=pendingStartText?.let{runCatching{LocalDate.parse(it)}.getOrNull()}
    var browseText by rememberSaveable{mutableStateOf(YearMonth.from(selection.from?:today).toString())}
    val browse=runCatching{YearMonth.parse(browseText)}.getOrDefault(YearMonth.from(today))
    val monthValues=remember(daily){HistoryCalendarTotals.months(daily)}
    val yearValues=remember(daily){HistoryCalendarTotals.years(daily)}
    val sortLabels=if(charge)listOf("最新","最早")else listOf("最新","最早","最长骑行","最省电（可信）")
    fun monthShift(by:Long){browseText=runCatching{browse.plusMonths(by)}.getOrDefault(browse).toString()}
    fun pickDate(date:LocalDate){
        if(!rangeMode){state.select(HistoryDateSelection.day(date));return}
        if(pending==null)pendingStartText=date.toString() else{
            state.select(HistoryDateSelection.range(pending,date));pendingStartText=null
        }
    }
    fun showMode(m:HistoryDateMode){
        pendingStartText=null;mode=m.name
        if(m==HistoryDateMode.ALL)state.select(HistoryDateSelection.all())
    }
    AlertDialog(onDismissRequest=onClose,title={Text(if(charge)"充入日期" else "骑行日期")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)){
                listOf(HistoryDateMode.DAY to "日",HistoryDateMode.MONTH to "月",HistoryDateMode.YEAR to "年",HistoryDateMode.ALL to "全部").forEach{(m,label)->
                    FilterChip(selected=mode==m.name,onClick={showMode(m)},label={Text(label,fontSize=12.sp)},modifier=Modifier.weight(1f).testTag("calendar-mode-"+m.name.lowercase()))
                }
            }
            when(mode){
                HistoryDateMode.DAY.name->{
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        FilterChip(!rangeMode,{rangeMode=false;pendingStartText=null},label={Text("单日")},modifier=Modifier.testTag("calendar-single"))
                        FilterChip(rangeMode,{rangeMode=true;pendingStartText=null},label={Text("日期范围")},modifier=Modifier.testTag("calendar-range"))
                    }
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        CalendarArrow("«","calendar-year-prev"){monthShift(-12)}
                        CalendarArrow("‹","calendar-month-prev"){monthShift(-1)}
                        Text("${browse.year}年${browse.monthValue}月",Modifier.weight(1f),textAlign=TextAlign.Center,fontWeight=FontWeight.SemiBold)
                        CalendarArrow("›","calendar-month-next"){monthShift(1)}
                        CalendarArrow("»","calendar-year-next"){monthShift(12)}
                    }
                    if(rangeMode)Text(if(pending==null)"点选开始日期，再选结束日期" else "开始：$pending · 请选择结束日期",fontSize=11.sp,color=MaterialTheme.colorScheme.primary)
                    Row(Modifier.fillMaxWidth()){listOf("一","二","三","四","五","六","日").forEach{Text(it,Modifier.weight(1f),fontSize=10.sp,textAlign=TextAlign.Center)}}
                    val offset=browse.atDay(1).dayOfWeek.value-1
                    val cells=List(offset+browse.lengthOfMonth()){i->if(i<offset)null else browse.atDay(i-offset+1)}
                    cells.chunked(7).forEach{week->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)){
                            (week+List(7-week.size){null}).forEach{date->
                                if(date==null)Spacer(Modifier.weight(1f))
                                else{
                                    val selected=if(pending!=null)date==pending else selection.mode in setOf(HistoryDateMode.DAY,HistoryDateMode.RANGE)&&selection.contains(date)
                                    CalendarCell(date.dayOfMonth.toString(),calendarAmount(daily[date],unit),selected,"calendar-day-$date",{pickDate(date)},Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                HistoryDateMode.MONTH.name->{
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        CalendarArrow("‹","calendar-year-prev"){monthShift(-12)}
                        Text("${browse.year}年",Modifier.weight(1f),textAlign=TextAlign.Center,fontWeight=FontWeight.SemiBold)
                        CalendarArrow("›","calendar-year-next"){monthShift(12)}
                    }
                    (1..12).chunked(3).forEach{group->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)){
                            group.forEach{m->val ym=YearMonth.of(browse.year,m)
                                CalendarCell("${m}月",calendarAmount(monthValues[ym],unit),selection.mode==HistoryDateMode.MONTH&&selection.from==ym.atDay(1),
                                    "calendar-month-$ym",{state.select(HistoryDateSelection.month(ym.atDay(1)));browseText=ym.toString()},Modifier.weight(1f))
                            }
                        }
                    }
                }
                HistoryDateMode.YEAR.name->{
                    val years=(yearValues.keys+today.year+browse.year+listOfNotNull(selection.from?.year,selection.to?.year)).distinct().sortedDescending()
                    years.forEach{year->
                        Row(Modifier.fillMaxWidth().heightIn(min=42.dp).background(
                            if(selection.mode==HistoryDateMode.YEAR&&selection.from?.year==year)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.4f),RoundedCornerShape(5.dp))
                            .clickable{state.select(HistoryDateSelection.year(year));browseText=YearMonth.of(year,browse.monthValue).toString()}.testTag("calendar-year-$year").padding(horizontal=8.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            Text("${year}年",Modifier.weight(1f),fontSize=13.sp)
                            Text(calendarAmount(yearValues[year],unit),fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                else->Text("纳入本资产范围全部历史记录",fontSize=12.sp)
            }
            if(charge)Text("* 含来源未确认的充入；数值为已记录充入 Ah",fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            val amount=HistoryCalendarTotals.selected(daily,selection)
            Text(selection.label+" · "+calendarAmount(amount,unit)+" · "+amount.count+" 条"+if(charge&&amount.unknownSourceCount>0)" · 来源待确认 "+amount.unknownSourceCount+" 组" else "",fontSize=11.sp)
            if(pack!=null)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(if(state.showAll)"全部电池" else "当前电池 · "+pack.takeLast(8),Modifier.weight(1f),fontSize=12.sp)
                TextButton(onClick={state.showAll=!state.showAll;state.resetPage()}){Text(if(state.showAll)"仅当前" else "查看全部")}
            }
            OutlinedTextField(state.query,{state.query=it;state.resetPage()},singleLine=true,label={Text("日期 / 电池 / 类型")},modifier=Modifier.fillMaxWidth().testTag("history-query"))
            // Keep every sort option inside the dialog's width. A nested horizontal
            // scroller can clip a chip after vertical scrolling, leaving it untappable.
            sortLabels.withIndex().chunked(2).forEach{row->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    row.forEach{(i,label)->
                        FilterChip(state.sort==i,{state.sort=i;state.resetPage()},label={Text(label,fontSize=12.sp)},
                            modifier=Modifier.weight(1f).testTag("calendar-sort-$i"))
                    }
                }
            }
        }
    },confirmButton={TextButton(onClick=onClose,enabled=pending==null){Text("完成")}},dismissButton={TextButton(onClick={
        state.reset(today);pendingStartText=null;rangeMode=false;mode=HistoryDateMode.DAY.name;browseText=YearMonth.from(today).toString()
    }){Text("重置")}})
}
