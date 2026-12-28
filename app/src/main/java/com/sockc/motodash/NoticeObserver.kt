package com.sockc.motodash

import android.content.Context

/** Only consumes existing monitor tick/sample and existing session transitions; never starts BLE/GPS. */
internal class NoticeObserver{
    private var pack:String?=null
    private var lastSample=0L
    private var targetSince:Long?=null
    private var targetSession:String?=null
    private var previousTarget:Int?=null
    private var previousRange:Int?=null
    private var rangeSince:Long?=null
    private var rangeChecked=0L
    private var observedLink=false
    private var missingSince:Long?=null
    private var linkPack:String?=null
    private fun resetSamples(){lastSample=0;targetSince=null;targetSession=null;rangeSince=null;rangeChecked=0}
    fun observe(c:Context,t:Long,wall:Long,b:Battery?,sampleAt:Long,k:String?,targetPack:String?,engaged:Boolean,
        charge:SessionRecord?,prefs:RidePreferences,physicalPoint:BatteryLogPoint?,range:()->Double?){
        if(pack!=k){pack=k;resetSamples()}
        if(linkPack!=targetPack){linkPack=targetPack;observedLink=false;missingSince=null}
        if(targetPack!=null){
            val good=b!=null&&targetPack==k
            if(good){
                val open=NoticeCenter.state.value.rows.any{it.pack==targetPack&&it.activeKey=="bms_link"&&it.open}
                if(open){
                    NoticeCenter.resolve(c,targetPack,"bms_link",wall)
                    NoticeCenter.record(c,NoticeEntry.of(targetPack,wall,NoticeKind.DEVICE_LINK,"BMS 连接已恢复","重新收到有效 BMS 数据。",activeKey="bms_link",recovery=true,stable="bms_link_recovery"))
                }
                observedLink=true;missingSince=null
            }else if(observedLink&&engaged){
                if(missingSince==null)missingSince=t
                val since=missingSince?:t
                if(t-since>=NoticePrefs.duration(c,NoticeKind.DEVICE_LINK)*1000L){
                    NoticeCenter.record(c,NoticeEntry.of(targetPack,wall-(t-since),NoticeKind.DEVICE_LINK,"使用中 BMS 数据中断","持续未收到有效 BMS 数据；未推断电池故障。",activeKey="bms_link",stable="bms_link_lost"))
                }
            }else missingSince=null
        }
        if(k==null||b==null){resetSamples();return}
        if(sampleAt<=lastSample)return
        if(lastSample>0&&sampleAt-lastSample>2500){targetSince=null;rangeSince=null;rangeChecked=0}
        lastSample=sampleAt
        val chargeId=charge?.id
        if(targetSession!=chargeId){targetSession=chargeId;targetSince=null}
        val target=NoticePrefs.target(c)
        if(previousTarget!=target){targetSince=null;previousTarget=target}
        val receiving=charge!=null&&charge.pack==k&&charge.evidence?.chargeProof?.phase==ChargePhase.CHARGING&&b.current< -0.1&&b.power< -10
        if(NoticePrefs.targetEnabled(c)&&receiving&&b.soc>=target){
            if(targetSince==null)targetSince=sampleAt
            if(sampleAt-(targetSince?:sampleAt)>=NoticePrefs.duration(c,NoticeKind.CHARGE_TARGET)*1000L&&charge!=null){
                val n=NoticeEntry.of(k,wall,NoticeKind.CHARGE_TARGET,"BMS 报告电量达到 $target%","当前 ${b.soc}% · 正在记录充入，容量及满充以原始数据为准。",sessionId=charge.id,stable=charge.id+"|目标|"+target)
                NoticeCenter.record(c,n.copy(id=SharedEvidence.eventId(k,charge.start,charge.id+"|目标|"+target)))
            }
        }else targetSince=null
        if(!NoticePrefs.rangeEnabled(c)){rangeSince=null;rangeChecked=0;return}
        if(rangeChecked>0&&sampleAt-rangeChecked<5000)return
        rangeChecked=sampleAt
        val threshold=NoticePrefs.range(c)
        if(previousRange!=threshold){rangeSince=null;previousRange=threshold}
        val km=range()?.takeIf{it.isFinite()&&it>=0}
        if(km==null){rangeSince=null;return}
        if(km<=threshold){
            if(rangeSince==null)rangeSince=sampleAt
            if(sampleAt-(rangeSince?:sampleAt)>=NoticePrefs.duration(c,NoticeKind.RANGE_LOW)*1000L){
                val key="range_low"
                if(NoticeCenter.state.value.rows.none{it.pack==k&&it.activeKey==key&&it.open}){
                    val title="估算续航偏低";val e="自定义低续航提醒"
                    val observed=physicalPoint?.takeIf{it.at>0}
                    // Reuse the original BMS sample identity; never synthesize a new telemetry timestamp.
                    observed?.let{BmsArchiveStore.saveTelemetry(c,k,listOf(it.copy(event=e)))}
                    NoticeCenter.record(c,NoticeEntry.of(k,observed?.at?:wall,NoticeKind.RANGE_LOW,title,"估算 "+homeNum(km,1)+" km · 阈值 $threshold km；非保证续航。",event=e.takeIf{observed!=null},activeKey=key))
                }
            }
        }else{
            rangeSince=null
            if(NoticeCenter.state.value.rows.any{it.pack==k&&it.activeKey=="range_low"&&it.open}){
                NoticeCenter.resolve(c,k,"range_low",wall)
                NoticeCenter.record(c,NoticeEntry.of(k,wall,NoticeKind.RANGE_LOW,"估算续航回升","估算 "+homeNum(km,1)+" km · 当前高于提醒阈值。",activeKey="range_low",recovery=true,stable="range_recovery"))
            }
        }
    }
}
