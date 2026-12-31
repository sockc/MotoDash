package com.sockc.motodash

/** Presentation only: never closes sessions, changes sampling or infers an end from a disconnect. */
internal object HomeSceneUi{
    fun ready(e:SmartHomeEvidence?)=e!=null&&e.monitorActive&&e.bmsLive&&e.vehicleConnected&&e.vehicleRx&&
        e.motion==SmartHomeMotion.STATIONARY&&!e.rideActive&&!e.chargeActive&&!e.chargeAwaitingObservation
    fun recentCompletion(data:HomeData,e:SmartHomeEvidence?,now:Long):SessionRecord?{
        if(e==null||e.rideActive||e.chargeActive||e.chargeAwaitingObservation||data.pack==null||
            !data.history.loaded||data.history.error!=null||data.trip!=null||data.liveCharge!=null||e.vehiclePreparing||e.presence.pending||e.motion in setOf(SmartHomeMotion.MOVING,SmartHomeMotion.POSSIBLE_MOVING))return null
        // The current pack/asset scope is explicit. Do not carry cached or other-vehicle records.
        val newest=data.rows.filter{it.pack==data.pack&&it.qualified}.maxWithOrNull(compareBy<SessionRecord>{it.end}.thenBy{it.start})?:return null
        if(now-newest.end !in 0L..300_000L)return null
        return newest.takeIf{it.kind==SessionKind.RIDE||
            it.kind==SessionKind.CHARGE&&(it.evidence?.chargeProof?.phase==ChargePhase.COMPLETE||it.id in data.bills)}
    }
    fun title(scene:SmartHomeScene,e:SmartHomeEvidence?,completed:SessionRecord?):String?=when{
        completed!=null&&scene in setOf(SmartHomeScene.OFFLINE,SmartHomeScene.UNKNOWN,SmartHomeScene.CHARGING,SmartHomeScene.RIDING,SmartHomeScene.CHARGE_PAUSED,SmartHomeScene.TEMPORARY_STOP)->
            if(completed.kind==SessionKind.RIDE)"骑行结束" else "充电结束"
        scene==SmartHomeScene.OFFLINE->null
        scene==SmartHomeScene.UNKNOWN&&ready(e)->"待骑行"
        else->scene.title
    }
    fun modules(layout:SmartHomeLayout,scene:SmartHomeScene,e:SmartHomeEvidence?,completed:SessionRecord?):List<SmartHomeModule>{
        val order=layout.modules(scene.name);val group=SmartHomeLayoutGroup.from(scene.name)
        // Only improve default smart order; explicit custom ordering and hidden modules remain authoritative.
        if(!layout.smart||layout.sceneOrders[group]!=SmartHomeLayout().sceneOrders[group])return order
        val lead=when{
            e?.chargeActive==true||e?.chargeAwaitingObservation==true->SmartHomeModule.CHARGE
            e?.rideActive==true->SmartHomeModule.RIDE
            completed?.kind==SessionKind.CHARGE->SmartHomeModule.CHARGE
            completed?.kind==SessionKind.RIDE->SmartHomeModule.RECENT
            scene in setOf(SmartHomeScene.APPROACHING,SmartHomeScene.PREPARING)->SmartHomeModule.PREPARATION
            else->null
        }
        if(lead==null||lead !in order)return order
        return listOf(lead)+order.filterNot{it==lead}
    }
}
