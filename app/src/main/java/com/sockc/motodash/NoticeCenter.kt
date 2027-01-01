package com.sockc.motodash

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

internal enum class NoticeCategory(val label:String){PROTECTION("保护"),BATTERY("电池异常"),DATA("数据提醒"),CHARGE("充电"),CAPACITY("容量检测"),RIDE("骑行"),DEVICE("连接")}
internal enum class NoticeLevel(val label:String){SEVERE("严重警报"),WARNING("异常警告"),STATUS("状态通知"),DATA("数据记录")}
internal enum class NoticeKind(val label:String,val category:NoticeCategory,val defaultSystem:Boolean=true,val canRecover:Boolean=false,val defaultCooldown:Int=60){
    PROTECT("BMS 保护",NoticeCategory.PROTECTION,true,true,0),
    WARNING("BMS 告警",NoticeCategory.BATTERY,true,true,0),
    DELTA("压差提醒",NoticeCategory.BATTERY,true,true),
    TEMP("温度提醒",NoticeCategory.BATTERY,true,true),
    SOC_LOW("低电量提醒",NoticeCategory.BATTERY,true,true),
    JUMP("SOC/Ah 变化 · 证据待核对",NoticeCategory.DATA,true,false,60),
    CAPACITY_CORRECTION("疑似容量修正",NoticeCategory.DATA,true,false,60),
    COUNTER("计数记录 / 经核验异常",NoticeCategory.DATA,true),
    CHARGE_START("充入开始",NoticeCategory.CHARGE,false),
    CHARGE_PAUSE("充入暂停 / 停止观察",NoticeCategory.CHARGE,true),
    CHARGE_END("充入会话结束",NoticeCategory.CHARGE,true),
    CHARGE_TARGET("充入达到指定电量",NoticeCategory.CHARGE,true),
    CAPACITY_START("充电开始检测提醒",NoticeCategory.CAPACITY,true,false,0),
    CAPACITY_END("充电结束与放电检测",NoticeCategory.CAPACITY,true,false,0),
    RANGE_LOW("低续航估算",NoticeCategory.RIDE,true,true),
    RIDE_END("骑行记录结束",NoticeCategory.RIDE,false),
    DEVICE_LINK("BMS 使用中断连 / 恢复",NoticeCategory.DEVICE,true,true)
}
internal object NoticePrefs {
    const val MASTER="notice_system_enabled"
    const val TARGET_ENABLED="notice_target_enabled"
    const val TARGET="notice_target_soc"
    const val RANGE_ENABLED="notice_range_enabled"
    const val RANGE="notice_range_km"
    const val CORRECTION_MAH="notice_correction_mah"
    const val CORRECTION_SOC="notice_correction_soc"
    fun enabledKey(k:NoticeKind)="notice_enabled_"+k.name
    fun recoverKey(k:NoticeKind)="notice_recover_"+k.name
    fun coolKey(k:NoticeKind)="notice_cool_"+k.name
    fun durationKey(k:NoticeKind)="notice_duration_"+k.name
    val durationKinds=setOf(NoticeKind.DELTA,NoticeKind.TEMP,NoticeKind.SOC_LOW,NoticeKind.CHARGE_TARGET,NoticeKind.RANGE_LOW,NoticeKind.DEVICE_LINK)
    val booleanKeys=setOf(MASTER,TARGET_ENABLED,RANGE_ENABLED)+NoticeKind.entries.map{enabledKey(it)}+NoticeKind.entries.filter{it.canRecover}.map{recoverKey(it)}
    val intKeys=setOf(TARGET,RANGE,CORRECTION_MAH,CORRECTION_SOC)+NoticeKind.entries.map{coolKey(it)}+durationKinds.map{durationKey(it)}
    fun allowedInt(key:String,n:Int)=when(key){
        TARGET->n in 1..100
        RANGE->n in 1..300
        CORRECTION_MAH->n in 50..50000
        CORRECTION_SOC->n in 1..100
        else->when{
            NoticeKind.entries.any{coolKey(it)==key}->n in 0..3600
            durationKinds.any{durationKey(it)==key}->n in 1..120
            else->false
        }
    }
    fun prefs(c:Context)=c.applicationContext.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    fun master(c:Context)=prefs(c).getBoolean(MASTER,true)
    fun system(c:Context,k:NoticeKind)=prefs(c).getBoolean(enabledKey(k),k.defaultSystem)
    fun recovery(c:Context,k:NoticeKind)=prefs(c).getBoolean(recoverKey(k),false)
    fun cooldown(c:Context,k:NoticeKind)=prefs(c).getInt(coolKey(k),k.defaultCooldown).coerceIn(0,3600)
    fun duration(c:Context,k:NoticeKind)=prefs(c).getInt(durationKey(k),if(k==NoticeKind.DEVICE_LINK)10 else 5).coerceIn(1,120)
    fun target(c:Context)=prefs(c).getInt(TARGET,85).coerceIn(1,100)
    fun range(c:Context)=prefs(c).getInt(RANGE,20).coerceIn(1,300)
    fun correctionAh(c:Context,pack:String?=null)=prefs(c).let{it.getInt(RidePreferences.profileKey(pack,CORRECTION_MAH),it.getInt(CORRECTION_MAH,500)).coerceIn(50,50000)/1000.0}
    fun correctionSoc(c:Context,pack:String?=null)=prefs(c).let{it.getInt(RidePreferences.profileKey(pack,CORRECTION_SOC),it.getInt(CORRECTION_SOC,2)).coerceIn(1,100)}
    fun targetEnabled(c:Context)=prefs(c).getBoolean(TARGET_ENABLED,false)
    fun rangeEnabled(c:Context)=prefs(c).getBoolean(RANGE_ENABLED,false)
    fun reminderKind(r:Reminder)=when(r){Reminder.DELTA->NoticeKind.DELTA;Reminder.TEMP->NoticeKind.TEMP;Reminder.SOC->NoticeKind.SOC_LOW}
    fun reminderDurations(c:Context)=Reminder.entries.associateWith{duration(c,reminderKind(it))*1000L}
}
/** A durable reconciliation row is the source of this notice. Legacy telemetry observation
 * notices remain pointers to raw evidence; do not mistake either pointer for an accounting write. */
internal enum class CounterNoticeCategory{UNCLASSIFIED,CHARGE,PARKING,REFERENCE,RESET,MISMATCH}
internal data class CounterNoticeEvidence(
    val reference:String,val category:CounterNoticeCategory,val firstAt:Long,val lastAt:Long,
    val recoveredInAh:Double?,val recoveredOutAh:Double?
){
    val valid get()=reference.matches(Regex("[a-f0-9]{24,64}"))&&firstAt>0&&lastAt>firstAt&&
        listOf(recoveredInAh,recoveredOutAh).all{it==null||it.isFinite()&&it>=0}
    val accounted get()=category in setOf(CounterNoticeCategory.UNCLASSIFIED,CounterNoticeCategory.CHARGE,CounterNoticeCategory.PARKING)
    val level get()=if(category==CounterNoticeCategory.MISMATCH)NoticeLevel.WARNING else NoticeLevel.DATA
    fun noticeId(pack:String)=SharedEvidence.eventId(pack,firstAt,"rc6_counter|"+reference)
    fun encode()=JSONObject().put("reference",reference).put("category",category.name)
        .put("first",firstAt).put("last",lastAt).put("inAh",recoveredInAh?:JSONObject.NULL).put("outAh",recoveredOutAh?:JSONObject.NULL)
    companion object{
        fun decode(o:JSONObject):CounterNoticeEvidence{
            fun quantity(key:String)=if(o.isNull(key))null else o.getDouble(key)
            return CounterNoticeEvidence(o.getString("reference"),CounterNoticeCategory.valueOf(o.getString("category")),
                o.getLong("first"),o.getLong("last"),quantity("inAh"),quantity("outAh")).also{require(it.valid)}
        }
    }
}
internal data class NoticeEntry(
    val id:String,val pack:String,val at:Long,val kind:NoticeKind,val title:String,val detail:String,
    val event:String?=null,val sessionId:String?=null,val activeKey:String?=null,val recovery:Boolean=false,
    val read:Boolean=false,val resolvedAt:Long?=null,val count:Int=1,val lastAt:Long=at,val lastSystemAt:Long?=null,
    val systemStatus:String?=null,val lastAttemptAt:Long?=null,val mergedInto:String?=null,val classifiedLevel:NoticeLevel?=null,
    val counterEvidence:CounterNoticeEvidence?=null
){
    // Category identifies the source; level describes this occurrence. Protection cannot be downgraded by metadata.
    val level get()=when{
        recovery->NoticeLevel.STATUS
        kind==NoticeKind.PROTECT->NoticeLevel.SEVERE
        kind==NoticeKind.WARNING&&NoticeRules.isSafetyFlag(event?:title)->NoticeLevel.SEVERE
        kind==NoticeKind.COUNTER->counterEvidence?.level?:if(NoticeRules.counterWarning(event?:title))NoticeLevel.WARNING else NoticeLevel.DATA
        classifiedLevel!=null->classifiedLevel
        kind in setOf(NoticeKind.WARNING,NoticeKind.DELTA,NoticeKind.TEMP,NoticeKind.SOC_LOW,NoticeKind.JUMP,NoticeKind.CAPACITY_CORRECTION,NoticeKind.RANGE_LOW,NoticeKind.DEVICE_LINK)->NoticeLevel.WARNING
        else->NoticeLevel.STATUS
    }
    val unread get()=!read&&level!=NoticeLevel.DATA
    val focus get()=event?.let{EventFocus.of(pack,at,it,title)}
    val open get()=activeKey!=null&&!recovery&&resolvedAt==null&&mergedInto==null
    companion object{
        fun of(pack:String,at:Long,kind:NoticeKind,title:String,detail:String,event:String?=null,sessionId:String?=null,
            activeKey:String?=null,recovery:Boolean=false,stable:String=event?:title)=NoticeEntry(
            SharedEvidence.eventId(pack,at,stable),pack,at,kind,title,detail,event,sessionId,activeKey,recovery)
        fun decode(o:JSONObject):NoticeEntry{
            fun string(k:String)=o.optString(k,"").takeIf{it.isNotEmpty()}
            fun time(k:String)=o.optLong(k,0L).takeIf{it>0}
            val at=o.getLong("at")
            val id=o.getString("id");require(id.matches(Regex("[a-f0-9]{24}"))&&at>0)
            val pack=o.getString("pack");require(pack.isNotBlank()&&pack.length<=128)
            val kind=NoticeKind.valueOf(o.getString("kind"))
            val counter=o.optJSONObject("counter")?.let{CounterNoticeEvidence.decode(it)}
            if(counter!=null)require(kind==NoticeKind.COUNTER&&counter.noticeId(pack)==id&&counter.lastAt==at)
            return NoticeEntry(id,pack,at,kind,o.getString("title"),o.getString("detail"),string("event"),string("session"),string("active"),o.optBoolean("recovery"),o.optBoolean("read"),time("resolved"),o.optInt("count",1).coerceAtLeast(1),time("last")?:at,time("system"),string("systemStatus"),time("attempt"),string("mergedInto"),string("level")?.let{NoticeLevel.valueOf(it)},counter)
        }
    }
    fun encode()=JSONObject().put("id",id).put("pack",pack).put("at",at).put("kind",kind.name).put("title",title).put("detail",detail)
        .put("event",event.orEmpty()).put("session",sessionId.orEmpty()).put("active",activeKey.orEmpty()).put("recovery",recovery).put("read",read)
        .put("resolved",resolvedAt?:0).put("count",count).put("last",lastAt).put("system",lastSystemAt?:0).put("systemStatus",systemStatus.orEmpty()).put("attempt",lastAttemptAt?:0).put("mergedInto",mergedInto.orEmpty()).put("level",classifiedLevel?.name.orEmpty()).apply{counterEvidence?.let{put("counter",it.encode())}}
}
/** Normalize legacy low-SOC keys and only follow verified same-pack alias links.
 * Invalid or orphaned aliases become individually visible rather than hiding evidence. */
internal object NoticeProjection {
    const val LOW_KEY="SOC"
    fun normalize(input:List<NoticeEntry>):List<NoticeEntry>{
        val rows=input.map{if(it.kind==NoticeKind.SOC_LOW&&it.activeKey=="builtin_low_soc")it.copy(activeKey=LOW_KEY)else it}
        val byId=rows.associateBy{it.id}
        fun compatible(a:NoticeEntry,b:NoticeEntry)=a.pack==b.pack&&(
            a.kind==NoticeKind.SOC_LOW&&b.kind==NoticeKind.SOC_LOW||
            a.kind==b.kind&&a.activeKey!=null&&a.activeKey==b.activeKey&&!a.recovery&&!b.recovery&&a.level==b.level||
            a.kind in setOf(NoticeKind.JUMP,NoticeKind.CAPACITY_CORRECTION)&&b.kind in setOf(NoticeKind.JUMP,NoticeKind.CAPACITY_CORRECTION)||
            a.kind==NoticeKind.COUNTER&&b.kind==NoticeKind.COUNTER&&a.level==NoticeLevel.DATA&&b.level==NoticeLevel.DATA&&
            a.sessionId!=null&&a.sessionId==b.sessionId&&NoticeRules.normalCompensation(a.event)&&NoticeRules.normalCompensation(b.event))
        fun target(row:NoticeEntry):String?{
            var cur=row;val seen=hashSetOf(row.id)
            while(true){
                val ref=cur.mergedInto?:break
                val next=byId[ref]?:return null
                if(!seen.add(next.id)||!compatible(row,next))return null
                cur=next
            }
            return cur.id.takeUnless{it==row.id}
        }
        val flat=rows.map{it.copy(mergedInto=target(it))}
        val keep=flat.filter{it.open&&it.kind==NoticeKind.SOC_LOW&&it.activeKey==LOW_KEY}.groupBy{it.pack}
            .mapValues{(_,group)->group.minWith(compareBy<NoticeEntry>{it.at}.thenBy{it.id}).id}
        val merged=flat.map{row->
            val primary=keep[row.pack]
            if(primary!=null&&row.open&&row.kind==NoticeKind.SOC_LOW&&row.activeKey==LOW_KEY&&row.id!=primary)
                row.copy(mergedInto=primary) else row
        }
        val links=merged.associateBy{it.id}
        return merged.map{row->val target=row.mergedInto?.let{links[it]?.mergedInto};if(target!=null)row.copy(mergedInto=target)else row}
    }
}
internal data class NoticeState(val loaded:Boolean=false,val rows:List<NoticeEntry> = emptyList(),val error:String?=null){
    val visibleRows get()=rows.filter{it.mergedInto==null}
    val unread get()=visibleRows.count{it.unread}
    val severe get()=visibleRows.count{it.level==NoticeLevel.SEVERE&&it.open}
    val warnings get()=visibleRows.count{it.level==NoticeLevel.WARNING&&(it.open||it.unread)}
}
/** Notification metadata is a pointer to original logs/sessions, never a replacement for them. */
internal object NoticeRules {
    // Only an explicit reported BMS safety flag is elevated, not a custom threshold or guessed cause.
    fun isSafetyFlag(flag:String)=listOf("单体过压","单体欠压","单体高压","单体低压","总压过压","总压欠压","过温","高温","过流","短路").any{it in flag}
    fun normalCompensation(event:String?)=event?.startsWith("正常计数补偿")==true
    fun isCounterCompensation(n:NoticeEntry)=n.kind==NoticeKind.COUNTER&&n.counterEvidence!=null
    /** Create exactly one data record for one committed reconciliation event. Evidence-only
     * rows are explicitly not compensated. No SOC or implied kWh is invented here. */
    fun counterCompensation(pack:String,firstAt:Long,lastAt:Long,eventId:String,category:String,
        recoveredInAh:Double?,recoveredOutAh:Double?,sessionId:String?=null):NoticeEntry?{
        val cat=CounterNoticeCategory.entries.firstOrNull{it.name==category}?:return null
        val e=CounterNoticeEvidence(eventId,cat,firstAt,lastAt,recoveredInAh,recoveredOutAh)
        if(!e.valid||pack.isBlank()||pack.length>128)return null
        if(e.accounted&&(recoveredInAh?:0.0)<=0.0&&(recoveredOutAh?:0.0)<=0.0)return null
        val title=when(cat){
            CounterNoticeCategory.UNCLASSIFIED->when{
                (recoveredInAh?:0.0)>0&&(recoveredOutAh?:0.0)>0->"离线充放电数据已补偿 · 未分类"
                (recoveredInAh?:0.0)>0->"离线充入数据已补偿 · 未分类"
                else->"离线放电数据已补偿 · 未分类"
            }
            CounterNoticeCategory.CHARGE->"离线充电数据已补偿"
            CounterNoticeCategory.PARKING->"停车耗电已核对"
            CounterNoticeCategory.REFERENCE->"离线能量差额待核对"
            CounterNoticeCategory.RESET->"BMS 累计计数器重置 · 建立新基准"
            CounterNoticeCategory.MISMATCH->"BMS 计数变化异常 · 拒绝补偿"
        }
        val qty="充入 "+homeNum(recoveredInAh,3)+" Ah · 放出 "+homeNum(recoveredOutAh,3)+" Ah"
        val detail=when(cat){
            CounterNoticeCategory.UNCLASSIFIED->qty+"；外部充电、回收、骑行与停车归属未确认。"
            CounterNoticeCategory.CHARGE->qty+"；关联计数补偿与已有充电证据。"
            CounterNoticeCategory.PARKING->qty+"；关联已确认的停车证据。"
            CounterNoticeCategory.REFERENCE->"仅保留核对证据，不计入实际耗电或充入。"
            CounterNoticeCategory.RESET->"前后计数周期已分隔，不跨周期核算；不代表电池故障。"
            CounterNoticeCategory.MISMATCH->"经核验的计数异常，保留证据；该异常未进入能量补偿。"
        }
        return NoticeEntry(e.noticeId(pack),pack,lastAt,NoticeKind.COUNTER,title,detail+"\n核对范围 "+homeTime(firstAt)+" → "+homeTime(lastAt),
            sessionId=sessionId,read=e.level==NoticeLevel.DATA,counterEvidence=e)
    }
    fun counterWarning(event:String)=event.startsWith("BMS 计数变化异常")
    fun flagKind(flag:String)=if(flag.startsWith("保护·"))NoticeKind.PROTECT else NoticeKind.WARNING
    fun raw(pack:String,p:BatteryLogPoint,chargeSessionId:String?=null):NoticeEntry?{
        val e=p.event
        val detail="${p.soc}% · "+homeNum(p.remaining,3)+" Ah · "+homeNum(p.voltage,2)+" V · "+homeNum(p.current,2)+" A"
        val flag=e.substringAfter("BMS 触发 ",e.substringAfter("BMS 首次观察 ",e.substringAfter("BMS 恢复 ","")))
        if(flag.startsWith("保护·")||flag.startsWith("告警·")){
            val recovery=e.startsWith("BMS 恢复 ")
            return NoticeEntry.of(pack,p.at,flagKind(flag),e,detail,event=e,activeKey=flag,recovery=recovery)
        }
        return when{
            e.startsWith("SOC")||e.startsWith("Ah")->NoticeEntry.of(pack,p.at,NoticeKind.JUMP,e,
                detail+(p.ahChange?.let{" · 剩余变化 "+homeNum(it,3)+" Ah"}.orEmpty())+(p.integratedAh?.let{" · 电流积分 "+homeNum(it,3)+" Ah"}.orEmpty()),event=e)
            e.startsWith("BMS 充入停止观察")->NoticeEntry.of(pack,p.at,NoticeKind.CHARGE_PAUSE,e,detail,event=e)
            normalCompensation(e)||e.startsWith("BMS 离线")||e.startsWith("BMS 累计")||counterWarning(e)->NoticeEntry.of(pack,p.at,NoticeKind.COUNTER,e,
                detail+(if(e.startsWith("BMS 离线"))" · 来源待核对，不等同电池故障" else ""),event=e,
                sessionId=chargeSessionId.takeIf{normalCompensation(e)})
            else->null
        }
    }
    fun threshold(a:AlarmEvent)=NoticeEntry.of(a.pack,a.at,NoticePrefs.reminderKind(a.kind),a.kind.label,
        "实测 ${a.measured} ${a.unit} · 阈值 ${a.threshold} ${a.unit}",event=a.kind.name,activeKey=a.kind.name)
    fun session(r:SessionRecord,kind:NoticeKind):NoticeEntry{
        val at=if(kind==NoticeKind.CHARGE_START)r.start else r.end
        val title=when(kind){NoticeKind.CHARGE_START->"已记录充入开始";NoticeKind.CHARGE_PAUSE->"充入暂停 · 等待确认";NoticeKind.CHARGE_END->if(r.evidence?.chargeProof?.phase==ChargePhase.REVIEW)"充入记录待核对" else "充入会话结束";NoticeKind.RIDE_END->"骑行记录结束";else->kind.label}
        val detail=if(r.kind==SessionKind.CHARGE)"SOC ${r.startSoc}% → ${r.endSoc}% · 实测 "+homeNum(r.chargeAh,2)+" Ah / "+homeNum(r.chargeWh/1000,3)+" kWh · 不代表已充满"
            else homeNum(r.km,2)+" km · 净耗 "+homeNum(r.netWh/1000,3)+" kWh"+(r.samplingLabel?.let{" · "+it}.orEmpty())
        // Stable session-start identity allows one notice per phase per session across a process restart.
        return NoticeEntry.of(r.pack,at,kind,title,detail,sessionId=r.id,stable=r.id+"|"+kind.name).copy(id=SharedEvidence.eventId(r.pack,r.start,r.id+"|"+kind.name))
    }
    fun matchingActive(rows:List<NoticeEntry>,n:NoticeEntry)=n.activeKey!=null&&!n.recovery&&rows.any{it.pack==n.pack&&it.activeKey==n.activeKey&&it.open}
    fun grouping(rows:List<NoticeEntry>,n:NoticeEntry):NoticeEntry?=when{
        n.kind==NoticeKind.JUMP->rows.firstOrNull{it.mergedInto==null&&it.pack==n.pack&&it.kind==n.kind&&it.title==n.title&&it.level==n.level&&n.at-it.lastAt in 1..60000L}
        n.kind==NoticeKind.COUNTER&&n.sessionId!=null&&normalCompensation(n.event)->rows.firstOrNull{
            it.mergedInto==null&&it.pack==n.pack&&it.kind==n.kind&&it.level==NoticeLevel.DATA&&it.sessionId==n.sessionId&&normalCompensation(it.event)&&n.at>=it.lastAt
        }
        else->null
    }
    fun eligibleSystem(cooldown:Int,now:Long,rows:List<NoticeEntry>,n:NoticeEntry):Boolean{
        val last=rows.firstOrNull{it.pack==n.pack&&it.kind==n.kind&&(it.title==n.title||n.kind in setOf(NoticeKind.CHARGE_PAUSE,NoticeKind.SOC_LOW))&&it.recovery==n.recovery&&(it.lastSystemAt!=null||it.lastAttemptAt!=null)}?.let{it.lastAttemptAt?:it.lastSystemAt}
        return last==null||now<last||now-last>=cooldown*1000L
    }
}
internal object NoticeCenter {
    const val FILE="motodash_notice_center_v1"
    const val LIMIT=600
    val state=MutableStateFlow(NoticeState())
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    @Synchronized fun load(c:Context){
        if(state.value.loaded)return
        runCatching{
            val a=JSONArray(prefs(c).getString("rows","[]"))
            NoticeProjection.normalize(List(a.length()){NoticeEntry.decode(a.getJSONObject(it))}.distinctBy{it.id}).sortedByDescending{it.lastAt}
        }.onSuccess{state.value=NoticeState(true,it)}.onFailure{state.value=NoticeState(true,error="通知中心读取失败，原记录保留")}
    }
    @Volatile private var historicalSignature:List<String>?=null
    @Synchronized fun invalidate(){state.value=NoticeState();historicalSignature=null}
    fun resolveNotice(id:String):NoticeEntry?{
        val rows=state.value.rows.associateBy{it.id};var item=rows[id]?:return null
        val seen=mutableSetOf<String>()
        while(seen.add(item.id)){val next=item.mergedInto?.let{rows[it]}?:break;item=next}
        return item
    }
    /** Backup codec validates metadata only. Import never calls record() or the OS publisher. */
    internal fun decodeBackup(value:String):List<NoticeEntry>{
        require(value.length<=4*1024*1024)
        val a=JSONArray(value);require(a.length()<=5000)
        val entries=List(a.length()){NoticeEntry.decode(a.getJSONObject(it))}
        require(entries.all{it.pack.matches(Regex("[a-f0-9]{64}"))&&it.title.length<=512&&it.detail.length<=8192&&it.lastAt>=it.at})
        require(entries.distinctBy{it.id}.size==entries.size)
        return entries
    }
    internal fun mergeBackup(old:String,new:String):String{
        val a=decodeBackup(old);val b=decodeBackup(new)
        val rows=(a+b).groupBy{it.id}.values.map{group->
            val first=group.first()
            require(group.all{it.pack==first.pack&&it.counterEvidence==first.counterEvidence&&(it.at==first.at||
                first.sessionId!=null&&it.sessionId==first.sessionId&&it.kind==first.kind&&
                it.event==null&&first.event==null&&it.activeKey==null&&first.activeKey==null&&
                it.kind in setOf(NoticeKind.CHARGE_START,NoticeKind.CHARGE_PAUSE,NoticeKind.CHARGE_END,NoticeKind.CHARGE_TARGET,NoticeKind.CAPACITY_START,NoticeKind.CAPACITY_END,NoticeKind.RIDE_END))})
            val latest=group.maxByOrNull{it.lastAt}!!
            latest.copy(read=group.any{it.read},resolvedAt=group.mapNotNull{it.resolvedAt}.maxOrNull(),
                count=group.maxOf{it.count},lastSystemAt=group.mapNotNull{it.lastSystemAt}.maxOrNull(),lastAttemptAt=group.mapNotNull{it.lastAttemptAt}.maxOrNull(),
                mergedInto=latest.mergedInto)
        }.sortedByDescending{it.lastAt}
        val aout=JSONArray()
        val normalized=NoticeProjection.normalize(rows)
        val keep=(normalized.filter{it.open}+normalized.filterNot{it.open}.take((LIMIT-normalized.count{it.open}).coerceAtLeast(0))).distinctBy{it.id}
        NoticeProjection.normalize(keep).forEach{aout.put(it.encode())};return aout.toString()
    }
    private fun save(c:Context,rows:List<NoticeEntry>){
        val sorted=NoticeProjection.normalize(rows).sortedByDescending{it.lastAt}
        // Preserve active unresolved entries first; ordinary entries are limited. Raw events are retained separately.
        val keep=(sorted.filter{it.open}+sorted.filterNot{it.open}.take((LIMIT-sorted.count{it.open}).coerceAtLeast(0))).distinctBy{it.id}.sortedByDescending{it.lastAt}
        val retained=NoticeProjection.normalize(keep)
        val a=JSONArray();retained.forEach{a.put(it.encode())}
        runCatching{prefs(c).edit().putString("rows",a.toString()).apply()}
            .onSuccess{state.value=NoticeState(true,retained)}.onFailure{state.value=state.value.copy(error="通知记录保存失败，保留已读取历史")}
    }
    @Synchronized fun record(c:Context,n:NoticeEntry,allowSystem:Boolean=true,coalesce:Boolean=true){
        load(c);val s=state.value
        if(s.error!=null||s.rows.any{it.id==n.id})return
        val active=s.rows.firstOrNull{it.pack==n.pack&&it.activeKey==n.activeKey&&n.activeKey!=null&&!n.recovery&&it.open}
        // Poll-based observers refresh continuously; only distinct raw BMS observations are counted.
        if(active!=null&&(n.event?.startsWith("BMS ")!=true||n.kind !in setOf(NoticeKind.PROTECT,NoticeKind.WARNING)||n.at<=active.lastAt))return
        val group=active?:if(coalesce)NoticeRules.grouping(s.rows,n)else null
        if(group!=null){
            save(c,listOf(n.copy(mergedInto=group.id,read=group.level==NoticeLevel.DATA))+s.rows.map{
                if(it.id==group.id)it.copy(count=it.count+1,lastAt=maxOf(it.lastAt,n.at),read=if(group.level==NoticeLevel.DATA)it.read else false,
                    title=if(group.kind==NoticeKind.COUNTER)"正常计数补偿 · 同一充入会话" else it.title,
                    detail=if(group.kind==NoticeKind.COUNTER)"已保存各次原始证据；查看对应充入会话与原始采样。" else it.detail)else it
            })
            return
        }
        val allowed=n.level!=NoticeLevel.DATA&&allowSystem&&NoticePrefs.master(c)&&NoticePrefs.system(c,n.kind)&&(!n.recovery||NoticePrefs.recovery(c,n.kind))&&
            NoticeRules.eligibleSystem(NoticePrefs.cooldown(c,n.kind),System.currentTimeMillis(),s.rows,n)
        val entry=n.copy(read=n.read||n.level==NoticeLevel.DATA,systemStatus=if(allowed)"待提交系统" else null)
        save(c,listOf(entry)+s.rows)
        if(allowed&&state.value.error==null)submitSystem(c,entry)
    }
    /** One reminder identity per charge session. A later online cessation can refresh its endpoint
     * after a temporary pause, without a new unread event or system alert. */
    @Synchronized internal fun recordCapacityPrompt(c:Context,n:NoticeEntry,published:Boolean):Boolean{
        if(n.kind.category!=NoticeCategory.CAPACITY)return false
        load(c);val s=state.value
        if(s.error!=null)return false
        val old=s.rows.firstOrNull{it.id==n.id}
        if(old!=null){
            if(old.pack!=n.pack||old.sessionId!=n.sessionId||old.kind!=n.kind)return false
            if(n.kind==NoticeKind.CAPACITY_END&&n.at>old.lastAt){
                val detail=old.detail.substringBefore("\n再次核验：")+"\n再次核验："+n.detail
                save(c,s.rows.map{if(it.id==old.id)it.copy(lastAt=n.at,count=it.count+1,detail=detail)else it})
            }
            return true
        }
        if(published)return true // retained notices have their own bounded history; never re-alert after eviction
        record(c,n,coalesce=false)
        return state.value.rows.any{it.id==n.id}
    }
    private fun submitSystem(c:Context,n:NoticeEntry){
        val at=System.currentTimeMillis()
        val can=runCatching{NoticePublisher.canNotify(c,n)}.getOrDefault(false)
        val posted=can&&runCatching{NoticePublisher.post(c,n)}.getOrDefault(false)
        val status=if(posted)"已提交系统" else if(can)"系统通知提交失败" else "系统通知权限或频道关闭"
        val s=state.value
        if(s.error==null)save(c,s.rows.map{if(it.id==n.id)it.copy(lastAttemptAt=at,lastSystemAt=if(posted)at else it.lastSystemAt,systemStatus=status)else it})
    }
    @Synchronized fun resolve(c:Context,pack:String,key:String,at:Long){
        load(c);val s=state.value
        if(s.error!=null||s.rows.none{it.pack==pack&&it.activeKey==key&&it.open})return
        save(c,s.rows.map{if(it.pack==pack&&it.activeKey==key&&!it.recovery&&it.resolvedAt==null)it.copy(resolvedAt=at)else it})
    }
    /** A classified group references its first original event; updates keep identity and only alert once as it crosses threshold. */
    @Synchronized fun recordCorrection(c:Context,pack:String,a:BatteryAnomaly,allowSystem:Boolean=true,preserveRead:Boolean=false,inherited:List<NoticeEntry> = emptyList()){
        val first=a.jumps.firstOrNull()?.after?:return
        if(a.kind!=BatteryAnomalyKind.CALIBRATION){
            val j=a.jumps.first()
            val n=NoticeEntry.of(pack,first.at,NoticeKind.JUMP,j.classification.label,
                j.context.state.label+" · "+homeNum(j.changeAh,3)+" Ah 观测变化 · 积分 "+homeNum(j.integratedAh,3)+" Ah；"+j.evidence.summary+"；不作为实测电量",event=first.event).copy(classifiedLevel=when(j.classification){
                CorrectionClass.CONSISTENT,CorrectionClass.COUNTER_RESET->NoticeLevel.DATA
                CorrectionClass.SOC_ONLY->if(j.before?.let{kotlin.math.abs(j.after.soc-it.soc)>=NoticePrefs.correctionSoc(c,pack)}==true)NoticeLevel.WARNING else NoticeLevel.DATA
                else->NoticeLevel.WARNING
            })
            // Integral-consistent observations remain available but aren't a system anomaly.
            if(preserveRead){
                load(c);val stateNow=state.value;val old=stateNow.rows.firstOrNull{it.id==n.id}
                if(stateNow.error==null&&(old!=null||inherited.isNotEmpty())){
                    val prior=listOfNotNull(old).ifEmpty{inherited}
                    val updated=n.copy(read=n.level==NoticeLevel.DATA||prior.all{it.read},lastSystemAt=prior.mapNotNull{it.lastSystemAt}.maxOrNull(),
                        lastAttemptAt=prior.mapNotNull{it.lastAttemptAt}.maxOrNull(),systemStatus=old?.systemStatus?:"历史核对 · 不补发")
                    if(updated!=old)save(c,listOf(updated)+stateNow.rows.filterNot{it.id==n.id})
                }
            }else record(c,n,allowSystem=allowSystem&&n.level!=NoticeLevel.DATA,coalesce=false)
            return
        }
        load(c);val s=state.value
        if(s.error!=null)return
        val value=a.correctionAh?:return
        val id=SharedEvidence.eventId(pack,first.at,first.event)
        val old=s.rows.firstOrNull{it.id==id}
        val socChange=if(a.startSoc!=null&&a.endSoc!=null)kotlin.math.abs(a.endSoc!!-a.startSoc!!)else 0
        val detail=(a.context?.state?.label?:"状态未知")+" · "+(a.startSoc?.let{"$it%"}?:"—")+" → "+(a.endSoc?.let{"$it%"}?:"—")+
            " · 修正 "+homeNum(value,3)+" Ah · 事件积分 "+homeNum(a.integratedAh,3)+" Ah · "+a.jumps.last().evidence.summary+" · 不计实际充放电"
        var entry=NoticeEntry.of(pack,first.at,NoticeKind.CAPACITY_CORRECTION,"疑似容量修正",detail,event=first.event).copy(
            id=id,count=a.jumps.size,lastAt=a.end,lastSystemAt=old?.lastSystemAt,lastAttemptAt=old?.lastAttemptAt,systemStatus=old?.systemStatus,read=false)
        val crossed=kotlin.math.abs(value)>=NoticePrefs.correctionAh(c,pack)||socChange>=NoticePrefs.correctionSoc(c,pack)
        entry=entry.copy(classifiedLevel=if(crossed)NoticeLevel.WARNING else NoticeLevel.DATA,read=!crossed)
        val related=a.jumps.map{SharedEvidence.eventId(pack,it.after.at,it.after.event)}.toSet()
        val older=s.rows.filter{it.id!=id&&it.id in related&&it.kind in setOf(NoticeKind.JUMP,NoticeKind.CAPACITY_CORRECTION)}
        if(old!=null&&old.kind==NoticeKind.CAPACITY_CORRECTION&&old.count==a.jumps.size&&old.lastAt==a.end&&old.mergedInto==null&&older.all{it.mergedInto==id}&&old.detail==entry.detail&&old.classifiedLevel==entry.classifiedLevel)return
        if(preserveRead){
            val prior=(listOfNotNull(old)+older).ifEmpty{inherited}
            entry=entry.copy(read=entry.level==NoticeLevel.DATA||prior.isNotEmpty()&&prior.all{it.read},systemStatus=old?.systemStatus?:"历史归组 · 不补发",
                lastSystemAt=prior.mapNotNull{it.lastSystemAt}.maxOrNull(),lastAttemptAt=prior.mapNotNull{it.lastAttemptAt}.maxOrNull())
        }
        if(older.isNotEmpty()){
            entry=entry.copy(lastSystemAt=(older.mapNotNull{it.lastSystemAt}+listOfNotNull(entry.lastSystemAt)).maxOrNull(),
                lastAttemptAt=(older.mapNotNull{it.lastAttemptAt}+listOfNotNull(entry.lastAttemptAt)).maxOrNull())
        }
        val send=allowSystem&&entry.lastSystemAt==null&&entry.lastAttemptAt==null&&crossed&&NoticePrefs.master(c)&&NoticePrefs.system(c,entry.kind)&&
            NoticeRules.eligibleSystem(NoticePrefs.cooldown(c,entry.kind),System.currentTimeMillis(),s.rows.filterNot{it.id==id},entry)
        if(send)entry=entry.copy(systemStatus="待提交系统")
        save(c,listOf(entry)+s.rows.filterNot{it.id==id}.map{if(it.id in related&&it.kind in setOf(NoticeKind.JUMP,NoticeKind.CAPACITY_CORRECTION))it.copy(mergedInto=id)else it})
        if(send&&state.value.error==null)submitSystem(c,entry)
    }
    /** Called only for newly committed counter reconciliation rows. The persistent ledger
     * controls replay; notice retention is bounded and must never drive accounting. */
    internal fun recordCounterCompensation(c:Context,pack:String,firstAt:Long,lastAt:Long,eventId:String,category:String,
        recoveredInAh:Double?,recoveredOutAh:Double?,sessionId:String?=null){
        NoticeRules.counterCompensation(pack,firstAt,lastAt,eventId,category,recoveredInAh,recoveredOutAh,sessionId)
            ?.let{record(c,it,coalesce=false)}
    }
    fun raw(c:Context,pack:String,points:List<BatteryLogPoint>,chargeSessionId:String?=null,suppressCounterGap:Boolean=false){
        val jumps=points.filter{CapacityCorrection.jumpLabel(it)}
        if(jumps.isNotEmpty())CorrectionNoticeQueue.enqueue(c,pack,jumps)
        points.filter{it.event.startsWith("BMS ")||NoticeRules.normalCompensation(it.event)}.forEach{p->
            NoticeRules.raw(pack,p,chargeSessionId)?.takeUnless{suppressCounterGap&&it.kind==NoticeKind.COUNTER}?.let{n->
                if(n.recovery)n.activeKey?.let{resolve(c,pack,it,n.at)}
                record(c,n)
            }
        }
    }
    /** Reclassify old notification metadata by original reference; never emit notifications during restoration. */
    fun reconcileHistorical(c:Context,finished:SessionRecord?=null){
        load(c)
        val old=state.value.rows.filter{it.kind in setOf(NoticeKind.JUMP,NoticeKind.CAPACITY_CORRECTION)&&it.event in setOf("Ah 异常","SOC 跳变","SOC/Ah 跳变")&&
            (finished==null||it.pack==finished.pack&&it.lastAt>=finished.start-CapacityCorrection.GROUP_SPAN&&it.at<=finished.end+300000L+CapacityCorrection.GROUP_SPAN)}
        if(old.isEmpty())return
        val fingerprint=old.map{it.id+":"+it.lastAt+":"+it.mergedInto}
        if(finished==null&&historicalSignature==fingerprint)return
        // Session store worker provides a commit barrier; never block sampling or hold the notice lock.
        val sessions=runCatching{SessionStore.all(c)}.getOrNull()?:return
        if(finished!=null&&sessions.none{it.id==finished.id&&it.end>=finished.end})return
        old.groupBy{it.pack}.forEach{(pack,rows)->
            val ordered=rows.sortedBy{it.at}
            var group=mutableListOf<NoticeEntry>()
            fun applyGroup(){
                if(group.isEmpty())return
                val from=group.first().at
                val to=group.maxOf{it.lastAt}
                val prior=group.toList()
                val groups=runCatching{BmsArchiveStore.anomalies(c,pack,HistoryWindow(from,to),sessions,finished?.id)}.getOrNull()?:return
                groups.filter{a->a.jumps.any{j->prior.any{r->
                    r.id==SharedEvidence.eventId(pack,j.after.at,j.after.event)||
                    r.kind==NoticeKind.CAPACITY_CORRECTION&&j.after.at in r.at..r.lastAt
                }}}.sortedBy{it.start}.forEach{a->
                    val inherit=prior.filter{r->a.jumps.any{j->r.id==SharedEvidence.eventId(pack,j.after.at,j.after.event)||
                        r.kind==NoticeKind.CAPACITY_CORRECTION&&j.after.at in r.at..r.lastAt}}
                    recordCorrection(c,pack,a,allowSystem=false,preserveRead=true,inherited=inherit)
                }
            }
            ordered.forEach{r->
                if(group.isNotEmpty()&&r.at-group.maxOf{it.lastAt}>CapacityCorrection.GROUP_SPAN){applyGroup();group=mutableListOf()}
                group.add(r)
            }
            applyGroup()
        }
        if(finished==null)historicalSignature=state.value.rows.filter{it.kind in setOf(NoticeKind.JUMP,NoticeKind.CAPACITY_CORRECTION)&&it.event in setOf("Ah 异常","SOC 跳变","SOC/Ah 跳变")}.map{it.id+":"+it.lastAt+":"+it.mergedInto}
    }
    fun reconcileFlags(c:Context,pack:String,b:Battery,wall:Long,conditionKeys:Set<Reminder>,customEnabled:Boolean){
        load(c);val flags=UnifiedBatteryStatus.reported(b)
        state.value.rows.filter{it.pack==pack&&it.open}.forEach{n->
            val key=n.activeKey?:return@forEach
            if(n.kind in setOf(NoticeKind.PROTECT,NoticeKind.WARNING)&&key !in flags)resolve(c,pack,key,wall)
            else if(customEnabled&&key!=NoticeProjection.LOW_KEY&&Reminder.entries.any{it.name==key}&&n.kind in setOf(NoticeKind.DELTA,NoticeKind.TEMP)&&conditionKeys.none{it.name==key}){
                resolve(c,pack,key,wall)
                record(c,NoticeEntry.of(pack,wall,n.kind,n.title+" · 恢复观察","已观察到当前读数不再满足提醒条件；不推断离线期间恢复时间。",activeKey=key,recovery=true,stable="恢复|"+key),true)
            }
        }
    }
    /** Built-in and custom SOC share one active episode. Hysteresis remains in ReminderEngine. */
    @Synchronized fun reconcileLowSoc(c:Context,pack:String,at:Long,rawLow:Boolean,customCondition:Boolean){
        load(c)
        if(rawLow||customCondition)return
        val old=state.value.rows.firstOrNull{it.pack==pack&&it.kind==NoticeKind.SOC_LOW&&it.open}?:return
        resolve(c,pack,NoticeProjection.LOW_KEY,at)
        record(c,NoticeEntry.of(pack,at,NoticeKind.SOC_LOW,"低电量提醒 · 恢复观察","当前 BMS 电量已不满足内置及有效自定义低电量条件。",activeKey=NoticeProjection.LOW_KEY,recovery=true,stable="SOC恢复|"+old.id))
    }
    @Synchronized fun read(c:Context,id:String){
        load(c);val s=state.value
        val root=resolveNotice(id)?.id?:id
        val ids=s.rows.filter{it.id==root||it.mergedInto==root}.map{it.id}.toSet()+id
        if(s.error==null&&s.rows.any{it.id in ids&&!it.read})save(c,s.rows.map{if(it.id in ids)it.copy(read=true)else it})
        ids.forEach{NoticePublisher.dismiss(c,it)}
    }
    @Synchronized fun readRows(c:Context,ids:Set<String>){
        load(c);val s=state.value
        if(s.error!=null)return
        val roots=ids.map{resolveNotice(it)?.id?:it}.toSet()
        val matched=s.rows.filter{it.id in roots||(it.mergedInto?.let{m->m in roots}==true)}.map{it.id}.toSet()
        if(s.rows.any{it.id in matched&&!it.read})save(c,s.rows.map{if(it.id in matched)it.copy(read=true)else it})
        matched.forEach{NoticePublisher.dismiss(c,it)}
    }
    @Synchronized fun allRead(c:Context){
        load(c);val s=state.value
        if(s.error==null&&s.unread>0){save(c,s.rows.map{it.copy(read=true)});s.rows.filter{!it.read}.forEach{NoticePublisher.dismiss(c,it.id)}}
    }
}
internal object NoticeRouter{
    const val EXTRA="motodash_notice_id"
    const val ACTION="com.sockc.motodash.OPEN_NOTICE"
    val requested=MutableStateFlow<String?>(null)
    fun accept(intent:Intent?){if(intent?.action==ACTION)intent.getStringExtra(EXTRA)?.takeIf{it.matches(Regex("[a-f0-9]{24}"))}?.let{requested.value=it}}
}
internal object NoticePublisher{
    private const val HIGH="motodash_bms_protection"
    private const val WARNING="motodash_bms_warning"
    private const val DATA="motodash_data_notice"
    private const val INFO="motodash_general_notice"
    private const val CAPACITY="motodash_capacity_detection"
    private fun channel(n:NoticeEntry)=when{
        n.recovery->INFO
        n.level==NoticeLevel.SEVERE->HIGH
        n.kind in setOf(NoticeKind.DELTA,NoticeKind.TEMP,NoticeKind.SOC_LOW)->"battery_reminders"
        n.kind.category==NoticeCategory.BATTERY||n.kind==NoticeKind.DEVICE_LINK->WARNING
        n.kind.category==NoticeCategory.DATA->DATA
        n.kind.category==NoticeCategory.CAPACITY->CAPACITY
        else->INFO
    }
    fun prepare(c:Context){
        val m=c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannels(listOf(
            NotificationChannel(HIGH,"BMS 保护提醒",NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(WARNING,"设备与 BMS 告警",NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(DATA,"数据异常提醒",NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(INFO,"充电、骑行与恢复提醒",NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CAPACITY,"独立容量检测提醒",NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel("battery_reminders","电池自定义提醒",NotificationManager.IMPORTANCE_DEFAULT)))
    }
    fun permitted(c:Context)=c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()&&(Build.VERSION.SDK_INT<33||c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
    fun canNotify(c:Context,n:NoticeEntry):Boolean{
        if(n.level==NoticeLevel.DATA||!permitted(c))return false
        prepare(c)
        return c.getSystemService(NotificationManager::class.java).getNotificationChannel(channel(n))?.importance!=NotificationManager.IMPORTANCE_NONE
    }
    fun post(c:Context,n:NoticeEntry):Boolean{
        if(!canNotify(c,n))return false
        val intent=Intent(c,MainActivity::class.java).setAction(NoticeRouter.ACTION).putExtra(NoticeRouter.EXTRA,n.id)
            .setData(Uri.parse("motodash://notice/"+n.id)).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open=PendingIntent.getActivity(c,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(c,channel(n)).setSmallIcon(R.drawable.ic_dash).setContentTitle(n.title).setContentText(n.detail)
            .setStyle(Notification.BigTextStyle().bigText(n.detail)).setVisibility(Notification.VISIBILITY_PRIVATE).setWhen(n.at)
            .setContentIntent(open).setAutoCancel(true).build()
        return runCatching{c.getSystemService(NotificationManager::class.java).notify(n.id,205,notification)}.isSuccess
    }
    fun dismiss(c:Context,id:String)=runCatching{c.getSystemService(NotificationManager::class.java).cancel(id,205)}
}

/** The archive worker commits original samples first. Batch projection on a separate worker;
 * urgent BMS flag notifications are not queued behind a history range scan. */
internal object CorrectionNoticeQueue{
    private val worker=java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
    private val pending=mutableMapOf<String,MutableMap<Pair<Long,String>,BatteryLogPoint>>()
    private var scheduled=false
    private val finalSeen=LinkedHashMap<String,Long>()
    @Synchronized fun sessionFinished(c:Context,r:SessionRecord){
        if(!r.qualified||finalSeen[r.id]==r.end)return
        finalSeen[r.id]=r.end
        while(finalSeen.size>128)finalSeen.remove(finalSeen.keys.first())
        val app=c.applicationContext
        worker.schedule({runCatching{NoticeCenter.reconcileHistorical(app,r)}},1000L,java.util.concurrent.TimeUnit.MILLISECONDS)
    }
    @Synchronized fun enqueue(c:Context,pack:String,points:List<BatteryLogPoint>){
        val map=pending.getOrPut(pack){mutableMapOf()}
        points.forEach{map[it.at to it.event]=it}
        if(!scheduled){scheduled=true;val app=c.applicationContext;worker.schedule({drain(app)},400L,java.util.concurrent.TimeUnit.MILLISECONDS)}
    }
    @Synchronized private fun take():Map<String,List<BatteryLogPoint>>{
        val all=pending.mapValues{it.value.values.sortedBy{p->p.at}}
        pending.clear();scheduled=false;return all
    }
    private fun drain(c:Context){
        take().forEach{(pack,points)->
            if(points.isEmpty())return@forEach
            val window=HistoryWindow(points.first().at,points.last().at)
            val groups=runCatching{BmsArchiveStore.anomalies(c,pack,window,SessionStore.state.value.rows)}.getOrDefault(emptyList())
            val keys=points.map{it.at to it.event}.toSet()
            val matched=mutableSetOf<Pair<Long,String>>()
            groups.forEach{a->
                val refs=a.jumps.map{it.after.at to it.after.event}.filter{it in keys}
                if(refs.isNotEmpty()){matched.addAll(refs);NoticeCenter.recordCorrection(c,pack,a)}
            }
            points.filter{(it.at to it.event) !in matched}.forEach{p->
                NoticeRules.raw(pack,p)?.let{NoticeCenter.record(c,it.copy(title="容量变化 · 证据暂不足"),coalesce=false)}
            }
        }
    }
}
