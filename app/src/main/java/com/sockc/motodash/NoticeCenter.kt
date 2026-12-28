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

internal enum class NoticeCategory(val label:String){PROTECTION("保护"),BATTERY("电池异常"),DATA("数据提醒"),CHARGE("充电"),RIDE("骑行"),DEVICE("设备")}
internal enum class NoticeKind(val label:String,val category:NoticeCategory,val defaultSystem:Boolean=true,val canRecover:Boolean=false,val defaultCooldown:Int=60){
    PROTECT("BMS 保护",NoticeCategory.PROTECTION,true,true,0),
    WARNING("BMS 告警",NoticeCategory.BATTERY,true,true,0),
    DELTA("压差提醒",NoticeCategory.BATTERY,true,true),
    TEMP("温度提醒",NoticeCategory.BATTERY,true,true),
    SOC_LOW("低电量提醒",NoticeCategory.BATTERY,true,true),
    JUMP("SOC/Ah 变化 · 证据待核对",NoticeCategory.DATA,true,false,60),
    CAPACITY_CORRECTION("疑似容量修正",NoticeCategory.DATA,true,false,60),
    COUNTER("离线计数 / 计数异常",NoticeCategory.DATA,false),
    CHARGE_START("充入开始",NoticeCategory.CHARGE,false),
    CHARGE_PAUSE("充入暂停 / 停止观察",NoticeCategory.CHARGE,true),
    CHARGE_END("充入会话结束",NoticeCategory.CHARGE,true),
    CHARGE_TARGET("充入达到指定电量",NoticeCategory.CHARGE,true),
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
    fun correctionAh(c:Context)=prefs(c).getInt(CORRECTION_MAH,500).coerceIn(50,50000)/1000.0
    fun correctionSoc(c:Context)=prefs(c).getInt(CORRECTION_SOC,2).coerceIn(1,100)
    fun targetEnabled(c:Context)=prefs(c).getBoolean(TARGET_ENABLED,false)
    fun rangeEnabled(c:Context)=prefs(c).getBoolean(RANGE_ENABLED,false)
    fun reminderKind(r:Reminder)=when(r){Reminder.DELTA->NoticeKind.DELTA;Reminder.TEMP->NoticeKind.TEMP;Reminder.SOC->NoticeKind.SOC_LOW}
    fun reminderDurations(c:Context)=Reminder.entries.associateWith{duration(c,reminderKind(it))*1000L}
}
internal data class NoticeEntry(
    val id:String,val pack:String,val at:Long,val kind:NoticeKind,val title:String,val detail:String,
    val event:String?=null,val sessionId:String?=null,val activeKey:String?=null,val recovery:Boolean=false,
    val read:Boolean=false,val resolvedAt:Long?=null,val count:Int=1,val lastAt:Long=at,val lastSystemAt:Long?=null
){
    val focus get()=event?.let{EventFocus.of(pack,at,it,title)}
    val open get()=activeKey!=null&&!recovery&&resolvedAt==null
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
            return NoticeEntry(id,pack,at,NoticeKind.valueOf(o.getString("kind")),o.getString("title"),o.getString("detail"),string("event"),string("session"),string("active"),o.optBoolean("recovery"),o.optBoolean("read"),time("resolved"),o.optInt("count",1).coerceAtLeast(1),time("last")?:at,time("system"))
        }
    }
    fun encode()=JSONObject().put("id",id).put("pack",pack).put("at",at).put("kind",kind.name).put("title",title).put("detail",detail)
        .put("event",event.orEmpty()).put("session",sessionId.orEmpty()).put("active",activeKey.orEmpty()).put("recovery",recovery).put("read",read)
        .put("resolved",resolvedAt?:0).put("count",count).put("last",lastAt).put("system",lastSystemAt?:0)
}
internal data class NoticeState(val loaded:Boolean=false,val rows:List<NoticeEntry> = emptyList(),val error:String?=null){
    val unread get()=rows.count{!it.read}
}
/** Notification metadata is a pointer to original logs/sessions, never a replacement for them. */
internal object NoticeRules {
    fun flagKind(flag:String)=if(flag.startsWith("保护·"))NoticeKind.PROTECT else NoticeKind.WARNING
    fun raw(pack:String,p:BatteryLogPoint):NoticeEntry?{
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
            e.startsWith("BMS 离线")||e.startsWith("BMS 累计")->NoticeEntry.of(pack,p.at,NoticeKind.COUNTER,e,detail,event=e)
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
    fun grouping(rows:List<NoticeEntry>,n:NoticeEntry)=if(n.kind!=NoticeKind.JUMP)null else rows.firstOrNull{it.pack==n.pack&&it.kind==n.kind&&it.title==n.title&&n.at-it.lastAt in 1..60000L}
    fun eligibleSystem(cooldown:Int,now:Long,rows:List<NoticeEntry>,n:NoticeEntry):Boolean{
        val last=rows.firstOrNull{it.pack==n.pack&&it.kind==n.kind&&(it.title==n.title||n.kind==NoticeKind.CHARGE_PAUSE)&&it.recovery==n.recovery&&it.lastSystemAt!=null}?.lastSystemAt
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
            List(a.length()){NoticeEntry.decode(a.getJSONObject(it))}.distinctBy{it.id}.sortedByDescending{it.lastAt}
        }.onSuccess{state.value=NoticeState(true,it)}.onFailure{state.value=NoticeState(true,error="通知中心读取失败，原记录保留")}
    }
    private fun save(c:Context,rows:List<NoticeEntry>){
        val sorted=rows.sortedByDescending{it.lastAt}
        // Preserve active unresolved entries first; ordinary entries are limited. Raw events are retained separately.
        val keep=(sorted.filter{it.open}+sorted.filterNot{it.open}.take((LIMIT-sorted.count{it.open}).coerceAtLeast(0))).distinctBy{it.id}.sortedByDescending{it.lastAt}
        val a=JSONArray();keep.forEach{a.put(it.encode())}
        prefs(c).edit().putString("rows",a.toString()).apply()
        state.value=NoticeState(true,keep)
    }
    @Synchronized fun record(c:Context,n:NoticeEntry,allowSystem:Boolean=true,coalesce:Boolean=true){
        load(c);val s=state.value
        if(s.error!=null||s.rows.any{it.id==n.id}||NoticeRules.matchingActive(s.rows,n))return
        val group=if(coalesce)NoticeRules.grouping(s.rows,n)else null
        if(group!=null){
            save(c,s.rows.map{if(it.id==group.id)it.copy(count=it.count+1,lastAt=n.at,read=false)else it})
            return
        }
        var entry=n
        if(allowSystem&&NoticePrefs.master(c)&&NoticePrefs.system(c,n.kind)&&(!n.recovery||NoticePrefs.recovery(c,n.kind))&&
            NoticeRules.eligibleSystem(NoticePrefs.cooldown(c,n.kind),System.currentTimeMillis(),s.rows,n)&&NoticePublisher.canNotify(c,n)){
            entry=entry.copy(lastSystemAt=System.currentTimeMillis())
        }
        save(c,listOf(entry)+s.rows)
        if(entry.lastSystemAt!=null)NoticePublisher.post(c,entry)
    }
    @Synchronized fun resolve(c:Context,pack:String,key:String,at:Long){
        load(c);val s=state.value
        if(s.error!=null||s.rows.none{it.pack==pack&&it.activeKey==key&&it.open})return
        save(c,s.rows.map{if(it.pack==pack&&it.activeKey==key&&it.open)it.copy(resolvedAt=at)else it})
    }
    /** A classified group references its first original event; updates keep identity and only alert once as it crosses threshold. */
    @Synchronized fun recordCorrection(c:Context,pack:String,a:BatteryAnomaly){
        val first=a.jumps.firstOrNull()?.after?:return
        if(a.kind!=BatteryAnomalyKind.CALIBRATION){
            val j=a.jumps.first()
            val n=NoticeEntry.of(pack,first.at,NoticeKind.JUMP,j.classification.label,
                j.context.state.label+" · "+homeNum(j.changeAh,3)+" Ah 观测变化 · 积分 "+homeNum(j.integratedAh,3)+" Ah；不作为实测电量",event=first.event)
            // Integral-consistent observations remain available but aren't a system anomaly.
            record(c,n,allowSystem=j.classification!=CorrectionClass.CONSISTENT,coalesce=false)
            return
        }
        load(c);val s=state.value
        if(s.error!=null)return
        val value=a.correctionAh?:return
        val id=SharedEvidence.eventId(pack,first.at,first.event)
        val old=s.rows.firstOrNull{it.id==id}
        if(old!=null&&old.kind==NoticeKind.CAPACITY_CORRECTION&&old.count>=a.jumps.size&&old.lastAt>=a.end)return
        val socChange=if(a.startSoc!=null&&a.endSoc!=null)kotlin.math.abs(a.endSoc!!-a.startSoc!!)else 0
        val detail=(a.context?.state?.label?:"状态未知")+" · "+(a.startSoc?.let{"$it%"}?:"—")+" → "+(a.endSoc?.let{"$it%"}?:"—")+
            " · 修正 "+homeNum(value,3)+" Ah · 事件积分 "+homeNum(a.integratedAh,3)+" Ah · 不计实际充放电"
        var entry=NoticeEntry.of(pack,first.at,NoticeKind.CAPACITY_CORRECTION,"疑似容量修正",detail,event=first.event).copy(
            id=id,count=a.jumps.size,lastAt=a.end,lastSystemAt=old?.lastSystemAt,read=false)
        val crossed=kotlin.math.abs(value)>=NoticePrefs.correctionAh(c)||socChange>=NoticePrefs.correctionSoc(c)
        val send=entry.lastSystemAt==null&&crossed&&NoticePrefs.master(c)&&NoticePrefs.system(c,entry.kind)&&
            NoticeRules.eligibleSystem(NoticePrefs.cooldown(c,entry.kind),System.currentTimeMillis(),s.rows.filterNot{it.id==id},entry)&&NoticePublisher.canNotify(c,entry)
        if(send)entry=entry.copy(lastSystemAt=System.currentTimeMillis())
        save(c,listOf(entry)+s.rows.filterNot{it.id==id})
        if(send)NoticePublisher.post(c,entry)
    }
    fun raw(c:Context,pack:String,points:List<BatteryLogPoint>){
        points.forEach{p->
            if(CapacityCorrection.jumpLabel(p)){
                val from=(p.at-CapacityCorrection.GROUP_SPAN-2500).coerceAtLeast(0L)
                // The raw event is committed before this bounded read. Reuse the same projection as the logs.
                val group=runCatching{BmsArchiveStore.anomalies(c,pack,HistoryWindow(from,p.at),SessionStore.state.value.rows).firstOrNull{a->a.jumps.any{it.after.at==p.at&&it.after.event==p.event}}}.getOrNull()
                if(group!=null)recordCorrection(c,pack,group)
                else NoticeRules.raw(pack,p)?.let{record(c,it.copy(title="容量变化 · 证据暂不足"),coalesce=false)}
            }else{
                // No string formatting or notification work for routine samples.
                if(!p.event.startsWith("BMS "))return@forEach
                NoticeRules.raw(pack,p)?.let{n->
                    if(n.recovery)n.activeKey?.let{resolve(c,pack,it,n.at)}
                    record(c,n)
                }
            }
        }
    }
    fun reconcileFlags(c:Context,pack:String,b:Battery,wall:Long,conditionKeys:Set<Reminder>,customEnabled:Boolean){
        load(c);val flags=BmsFlags.alarms(b)
        state.value.rows.filter{it.pack==pack&&it.open}.forEach{n->
            val key=n.activeKey?:return@forEach
            if(n.kind in setOf(NoticeKind.PROTECT,NoticeKind.WARNING)&&key !in flags)resolve(c,pack,key,wall)
            else if(customEnabled&&n.kind in setOf(NoticeKind.DELTA,NoticeKind.TEMP,NoticeKind.SOC_LOW)&&conditionKeys.none{it.name==key}){
                resolve(c,pack,key,wall)
                record(c,NoticeEntry.of(pack,wall,n.kind,n.title+" · 恢复观察","已观察到当前读数不再满足提醒条件；不推断离线期间恢复时间。",activeKey=key,recovery=true,stable="恢复|"+key),true)
            }
        }
    }
    @Synchronized fun read(c:Context,id:String){
        load(c);val s=state.value
        if(s.error==null&&s.rows.any{it.id==id&&!it.read})save(c,s.rows.map{if(it.id==id)it.copy(read=true)else it})
        NoticePublisher.dismiss(c,id)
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
    private fun channel(n:NoticeEntry)=when{
        n.recovery->INFO
        n.kind==NoticeKind.PROTECT->HIGH
        n.kind in setOf(NoticeKind.DELTA,NoticeKind.TEMP,NoticeKind.SOC_LOW)->"battery_reminders"
        n.kind.category==NoticeCategory.BATTERY||n.kind==NoticeKind.DEVICE_LINK->WARNING
        n.kind.category==NoticeCategory.DATA->DATA
        else->INFO
    }
    fun prepare(c:Context){
        val m=c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannels(listOf(
            NotificationChannel(HIGH,"BMS 保护提醒",NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(WARNING,"设备与 BMS 告警",NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(DATA,"数据异常提醒",NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(INFO,"充电、骑行与恢复提醒",NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel("battery_reminders","电池自定义提醒",NotificationManager.IMPORTANCE_DEFAULT)))
    }
    fun permitted(c:Context)=c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()&&(Build.VERSION.SDK_INT<33||c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
    fun canNotify(c:Context,n:NoticeEntry):Boolean{
        if(!permitted(c))return false
        prepare(c)
        return c.getSystemService(NotificationManager::class.java).getNotificationChannel(channel(n))?.importance!=NotificationManager.IMPORTANCE_NONE
    }
    fun post(c:Context,n:NoticeEntry){
        if(!canNotify(c,n))return
        val intent=Intent(c,MainActivity::class.java).setAction(NoticeRouter.ACTION).putExtra(NoticeRouter.EXTRA,n.id)
            .setData(Uri.parse("motodash://notice/"+n.id)).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open=PendingIntent.getActivity(c,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(c,channel(n)).setSmallIcon(R.drawable.ic_dash).setContentTitle(n.title).setContentText(n.detail)
            .setStyle(Notification.BigTextStyle().bigText(n.detail)).setVisibility(Notification.VISIBILITY_PRIVATE).setWhen(n.at)
            .setContentIntent(open).setAutoCancel(true).build()
        runCatching{c.getSystemService(NotificationManager::class.java).notify(n.id,205,notification)}
    }
    fun dismiss(c:Context,id:String)=runCatching{c.getSystemService(NotificationManager::class.java).cancel(id,205)}
}
