package com.sockc.motodash

import android.content.Context
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs

/** The existing detector's exact observed BMS checkpoint; no new capacity engine. */
internal data class CapacityPromptAnchor(val dischargeStart:CapacityRun,val chargeRun:CapacityRun?)
internal enum class CapacityPromptDecision { WAIT, PENDING, ACCEPTED, IGNORED, EXISTING, EXPIRED }
internal data class CapacityPromptRecord(
    val pack:String,val session:String,val since:Long,
    val start:CapacityPromptDecision=CapacityPromptDecision.WAIT,
    val end:CapacityPromptDecision=CapacityPromptDecision.WAIT,
    val anchor:CapacityPromptAnchor?=null,val gap:Boolean=false,val startPublished:Boolean=false,val endPublished:Boolean=false,
    val dischargeEnd:CapacityRun?=null
){
    val pendingStart get()=start==CapacityPromptDecision.PENDING
    val pendingEnd get()=end==CapacityPromptDecision.PENDING&&anchor!=null
    fun id(kind:NoticeKind)=SharedEvidence.eventId(pack,since,session+"|"+kind.name)
}
/** Sustained online idle only. Missing, repeated, clock-discontinuous, riding or charging samples
 * cannot turn a connection loss into a charge-end prompt. */
internal class CapacityEndGate{
    private var session:String?=null
    private var last:Long?=null
    private var idle:Long?=null
    fun reset(){session=null;last=null;idle=null}
    fun step(id:String,t:Long,isIdle:Boolean):Boolean{
        if(session!=id){reset();session=id}
        val old=last
        if(old==t)return false
        if(old!=null&&t-old !in 1..2500L)idle=null
        last=t
        if(!isIdle){idle=null;return false}
        if(idle==null)idle=t
        return t-checkNotNull(idle)>=15000L
    }
}
/** Local action state, not a new session/energy ledger. Same legacy/asset pack key as AdvancedStore and
 * PersistentChargeTracker. Each session has at most one start/end notification identity. */
internal object CapacityPrompts{
    private const val FILE="motodash_capacity_prompts_v1"
    val state=MutableStateFlow<Map<String,CapacityPromptRecord>>(emptyMap())
    private val loaded=mutableSetOf<String>()
    private val corrupt=mutableSetOf<String>()
    private var activePack:String?=null
    private var lastOpenSession:String?=null
    private var receivingSession:String?=null
    private val endGate=CapacityEndGate()
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences(FILE,Context.MODE_PRIVATE)

    @Synchronized fun invalidate(){loaded.clear();corrupt.clear();state.value=emptyMap();activePack=null;lastOpenSession=null;receivingSession=null;endGate.reset()}
    @Synchronized fun load(c:Context,pack:String):CapacityPromptRecord?{
        if(loaded.add(pack)){
            val encoded=prefs(c).getString(pack,null)
            if(encoded!=null)runCatching{
                val j=JSONObject(encoded)
                val session=j.getString("session");val since=j.getLong("since")
                require(session.isNotBlank()&&since>0&&j.getString("pack")==pack)
                val a=j.optJSONObject("anchor")?.let{
                    val start=AdvancedStore.parseRun(it.getJSONObject("discharge"))
                    val charge=it.optJSONObject("charge")?.let(AdvancedStore::parseRun)
                    require(!start.charge&&start.start==start.end&&start.start>=since&&!start.finished&&start.startVoltage!=null)
                    require(charge==null||charge.charge&&charge.end==start.start)
                    CapacityPromptAnchor(start,charge)
                }
                val discharge=j.optJSONObject("dischargeEnd")?.let(AdvancedStore::parseRun)?.also{require(!it.charge&&!it.finished&&it.start>0&&it.end in it.start..since)}
                CapacityPromptRecord(pack,session,since,CapacityPromptDecision.valueOf(j.getString("start")),CapacityPromptDecision.valueOf(j.getString("end")),a,j.optBoolean("gap"),j.optBoolean("startPublished"),j.optBoolean("endPublished"),discharge).also{
                    require(it.end!=CapacityPromptDecision.PENDING||a!=null)
                }
            }.onSuccess{state.value=state.value+(pack to it)}.onFailure{corrupt.add(pack)}
        }
        return state.value[pack]
    }
    private fun save(c:Context,p:CapacityPromptRecord):Boolean{
        if(p.pack in corrupt)return false
        val a=p.anchor?.let{JSONObject().put("discharge",AdvancedStore.runJson(it.dischargeStart)).put("charge",it.chargeRun?.let(AdvancedStore::runJson)?:JSONObject.NULL)}
        val j=JSONObject().put("pack",p.pack).put("session",p.session).put("since",p.since).put("start",p.start.name).put("end",p.end.name)
            .put("gap",p.gap).put("anchor",a?:JSONObject.NULL).put("startPublished",p.startPublished).put("endPublished",p.endPublished)
            .put("dischargeEnd",p.dischargeEnd?.let(AdvancedStore::runJson)?:JSONObject.NULL)
        if(!prefs(c).edit().putString(p.pack,j.toString()).commit())return false
        state.value=state.value+(p.pack to p);return true
    }
    private fun notice(c:Context,p:CapacityPromptRecord,kind:NoticeKind){
        val start=kind==NoticeKind.CAPACITY_START
        val a=p.anchor?.dischargeStart
        if(!start&&a==null)return
        val held=start&&AdvancedStore.load(c,p.pack).dischargeHeld
        val title=if(start){if(p.dischargeEnd!=null||held)"检测到充电 · 结束放电检测？" else "检测到充电 · 是否开启容量检测？"} else "检测到停止充入 · 请确认"
        val detail=if(start){if(p.dischargeEnd!=null)"已记录外部充电，已保留充电前放电检测端点。可保存放电结果并从接受后的实时样本开始充电检测。" else if(held)"放电检测已暂停。充电前端点未完整核验，请先查看容量检测并手动保存已测部分。" else "当前已记录充入会话。可开启已有独立充电容量检测；从接受后的实时采样开始。"}
            else checkNotNull(a).let{end->"确认充电是否结束，可继续开启放电容量检测。基准：${end.startSoc}% · ${homeNum(end.startAh,3)} Ah · ${homeNum(end.startVoltage,2)} V。非满充证明。累计充入 ${homeNum(end.startIn,3)} Ah，放出 ${homeNum(end.startOut,3)} Ah。"+(if(p.gap)" 本次存在离线或不连续区间，按实际证据处理。" else "")}
        val n=NoticeEntry.of(p.pack,if(start)p.since else a!!.start,kind,title,detail,sessionId=p.session,stable=p.session+"|"+kind.name).copy(id=p.id(kind))
        val published=if(start)p.startPublished else p.endPublished
        if(NoticeCenter.recordCapacityPrompt(c,n,published)&&!published)
            save(c,if(start)p.copy(startPublished=true) else p.copy(endPublished=true))
    }

    /** Call only with a distinct, actually received physical sample (or null for offline).
     * The persistent charge tracker owns all classification and counter reconciliation. */
    @Synchronized fun observe(c:Context,k:String?,r:SessionRecord?,sample:MeasureSample?,rated:Double){
        receivingSession=null
        if(k!=activePack){activePack=k;lastOpenSession=null;endGate.reset()}
        if(k==null||sample==null){lastOpenSession=null;endGate.reset();return}
        val b=sample.battery
        if(sample.wall<=0||sample.at<=0){lastOpenSession=null;endGate.reset();return}
        val live=load(c,k)
        var p=live
        val proof=r?.evidence?.chargeProof
        val external=r!=null&&r.pack==k&&r.kind==SessionKind.CHARGE&&r.qualified&&proof?.open==true
        lastOpenSession=r?.takeIf{it.pack==k&&proof?.open==true}?.id
        val moving=sample.riding||sample.speed?.kmh?.let{it>=2}==true
        val receiving=external&&!moving&&proof?.phase==ChargePhase.CHARGING&&b.current<-.1&&b.power< -10
        if(receiving&&r!=null){
            receivingSession=r.id
            if(p==null||p.session!=r.id){
                // A previous request is now historical; its old action cannot affect a new session.
                p?.let{old->if(old.pendingStart)NoticeCenter.read(c,old.id(NoticeKind.CAPACITY_START));if(old.pendingEnd)NoticeCenter.read(c,old.id(NoticeKind.CAPACITY_END))}
                p=CapacityPromptRecord(k,r.id,r.start,dischargeEnd=AdvancedStore.holdDischarge(c,k,r.start))
            }
            // Restore a persisted pre-RC6 pending offer without advancing a mixed run.
            val current0=checkNotNull(p)
            val held=AdvancedStore.holdDischarge(c,k,r.start,current0.dischargeEnd)
            val current=if(current0.dischargeEnd==null&&current0.start in setOf(CapacityPromptDecision.WAIT,CapacityPromptDecision.PENDING)&&held!=null)
                current0.copy(dischargeEnd=held) else current0
            val resumed=current.pendingEnd
            val activeRun=AdvancedStore.load(c,k).run
            val detectedManually=current.pendingStart&&activeRun?.charge==true
            val next=current.copy(start=if(detectedManually)CapacityPromptDecision.EXISTING else if(current.start==CapacityPromptDecision.WAIT){
                    if(activeRun?.charge!=true)CapacityPromptDecision.PENDING else CapacityPromptDecision.EXISTING
                }else current.start,
                end=if(resumed)CapacityPromptDecision.WAIT else current.end,anchor=if(resumed)null else current.anchor)
            if(next!=live&&!save(c,next))return
            if(resumed)NoticeCenter.read(c,next.id(NoticeKind.CAPACITY_END))
            if(detectedManually)NoticeCenter.read(c,next.id(NoticeKind.CAPACITY_START))
            if(next.pendingStart)notice(c,next,NoticeKind.CAPACITY_START)
            endGate.step(r.id,sample.at,false)
            return
        }
        // A qualified persisted charging session can resume while offline. Never infer ending from
        // the offline gap or an ambiguous/reviewed session; require fresh continuous idle.
        if(!external||r==null){
            endGate.reset()
            if(p?.pendingStart==true&&(moving||b.current>1&&b.power>100)){
                if(save(c,p.copy(start=CapacityPromptDecision.EXPIRED)))NoticeCenter.read(c,p.id(NoticeKind.CAPACITY_START))
            }
            return
        }
        if(p==null||p.session!=r.id){
            // Upgrade/restart may first observe an existing qualified open session at idle.
            // Its charge-start evidence is historical, not an invitation to backfill a test.
            if(proof?.phase!=ChargePhase.PAUSED){endGate.reset();return}
            p=CapacityPromptRecord(k,r.id,r.start,start=CapacityPromptDecision.EXPIRED)
            if(!save(c,checkNotNull(p)))return
        }
        var current=checkNotNull(p)
        val idle=!moving&&proof?.phase==ChargePhase.PAUSED&&abs(b.current)<=.2&&abs(b.power.toLong())<=20L
        val ready=endGate.step(r.id,sample.at,idle)
        if(!idle)return
        // A later observed increment in the same paused charge means the old checkpoint
        // may predate additional charging; wait for a fresh endpoint before allowing the action.
        val moreInput=current.anchor?.dischargeStart?.startIn?.let{old->b.counters.chargeAh?.let{it-old>.02}}==true
        if(current.pendingEnd&&moreInput){
            val updated=current.copy(end=CapacityPromptDecision.WAIT,anchor=null,gap=true)
            if(!save(c,updated))return
            NoticeCenter.read(c,current.id(NoticeKind.CAPACITY_END));endGate.reset()
            return
        }
        if(ready&&current.end==CapacityPromptDecision.WAIT){
            val anchor=AdvancedStore.checkpoint(c,k,sample.wall,rated)?:return
            val next=current.copy(start=if(current.pendingStart)CapacityPromptDecision.EXPIRED else current.start,end=CapacityPromptDecision.PENDING,anchor=anchor,
                gap=current.gap||(proof?.gaps?:0)>0||(anchor.chargeRun?.unresolvedGaps?:0)>0)
            if(!save(c,next))return
            if(current.pendingStart)NoticeCenter.read(c,current.id(NoticeKind.CAPACITY_START))
            current=next
        }
        if(current.pendingEnd)notice(c,current,NoticeKind.CAPACITY_END)
    }

    /** Actions are revalidated at click time, against the exact currently selected pack and session. */
    @Synchronized fun choose(c:Context,pack:String,session:String,kind:NoticeKind,accept:Boolean,currentPack:String?,rated:Double,closeOnly:Boolean=false):String?{
        if(pack!=currentPack)return "请先查看本次检测对应的当前监控电池"
        val p=load(c,pack)?.takeIf{it.session==session}?:return "此充电会话已成为历史记录"
        val result=when(kind){
            NoticeKind.CAPACITY_START->{
                if(!p.pendingStart)return "此提醒已处理"
                if(accept||closeOnly){
                    if(activePack!=pack||receivingSession!=session)return "当前充电未确认或数据已过期，请等待有效采样"
                    val run=AdvancedStore.load(c,pack).run
                    val anchor=p.dischargeEnd
                    if(anchor!=null){
                        if(!AdvancedStore.confirmDischargeEndpoint(c,pack,anchor,!closeOnly,rated))return "放电检测已变化或当前充电数据无效，未覆盖旧检测"
                    }else{
                        if(closeOnly||run?.charge==false)return "未找到可靠的充电前放电端点，请查看容量检测并手动确认"
                        if(run?.charge!=true&&!AdvancedStore.startChargingPrompt(c,pack,rated))return "未收到当前充电有效数据，请重试"
                    }
                }
                p.copy(start=if(accept&&!closeOnly)CapacityPromptDecision.ACCEPTED else CapacityPromptDecision.IGNORED)
            }
            NoticeKind.CAPACITY_END->{
                if(!p.pendingEnd)return "此提醒已处理或充电已恢复"
                val anchor=p.anchor?:return "缺少充电结束端点"
                if(activePack==pack&&lastOpenSession?.let{it!=p.session}==true)return "已发现其他充电会话，请等待核验"
                if(!AdvancedStore.confirmChargeEndpoint(c,pack,anchor,accept,activePack==pack&&lastOpenSession==p.session))return "等待当前电池实时数据，或充电已恢复/已有其他检测；未覆盖原检测"
                p.copy(end=if(accept)CapacityPromptDecision.ACCEPTED else CapacityPromptDecision.IGNORED)
            }
            else->return "不是容量检测提醒"
        }
        if(!save(c,result))return "提醒状态保存失败，可重试；原数据已保留"
        NoticeCenter.read(c,p.id(kind))
        return null
    }
}
