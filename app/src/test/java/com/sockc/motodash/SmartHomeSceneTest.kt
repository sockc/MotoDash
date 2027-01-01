package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SmartHomeSceneTest {
    private fun e(t:Long=1000L,pack:String?="A")=SmartHomeEvidence(t,pack)
    private fun initial(e:SmartHomeEvidence)=SmartHomeScenePolicy.reduce(null,e)
    private fun step(s:SmartHomeSceneState,e:SmartHomeEvidence)=SmartHomeScenePolicy.reduce(s,e)

    @Test fun offlineAndAaAloneNeverClaimMotionOrParking() {
        assertEquals(SmartHomeScene.OFFLINE,initial(e()).scene)
        assertEquals(SmartHomeScene.OFFLINE,initial(e().copy(monitorActive=true,presence=SmartHomePresence(radioOn=false))).scene)
        assertEquals(SmartHomeScene.UNKNOWN,initial(e().copy(aaConnected=true)).scene)
        assertEquals(SmartHomeScene.UNKNOWN,initial(e().copy(monitorActive=true,bmsLive=true)).scene)
        assertEquals(SmartHomeScene.UNKNOWN,initial(e().copy(vehicleConnected=true,vehicleRx=true)).scene)
        assertEquals(SmartHomeScene.UNKNOWN,initial(e().copy(monitorActive=true,bmsLive=true,motion=SmartHomeMotion.MOVING)).scene)
        assertEquals(SmartHomeScene.PREPARING,initial(e().copy(monitorActive=true)).scene)
    }

    @Test fun currentNearAndPendingVisitArePreparingNotRide() {
        val near=SmartHomePresence(enabled=true,radioOn=true,bindingValid=true,visit="NEAR",confirmedNear=true,nearAt=1000)
        assertEquals(SmartHomeScene.APPROACHING,initial(e().copy(presence=near)).scene)
        assertEquals(SmartHomeScene.PREPARING,initial(e().copy(presence=near,monitorActive=true,vehicleConnected=true,vehicleRx=true)).scene)
        assertEquals(SmartHomeScene.PREPARING,initial(e().copy(presence=near.copy(visit="REQUESTED",pending=true,requestAt=1000))).scene)
        assertFalse(near.forNow(181000).confirmedNear)
        assertFalse(near.copy(bindingValid=false).forNow(2000).confirmedNear)
        assertFalse(near.copy(radioOn=false).forNow(2000).confirmedNear)
        assertFalse(near.copy(visit="REQUESTED",pending=true,requestAt=1000).forNow(21000).pending)
        assertFalse(near.copy(visit="STARTED",pending=true,requestAt=1000).forNow(31000).pending)
    }

    @Test fun rideRemainsDuringRedLightNativeLossGpsLossAndBmsGap() {
        val moving=e().copy(monitorActive=true,bmsLive=true,rideActive=true,motion=SmartHomeMotion.MOVING)
        val ride=initial(moving)
        assertEquals(SmartHomeScene.RIDING,ride.scene)
        val zero=moving.copy(now=2000,motion=SmartHomeMotion.STATIONARY)
        val waiting=step(ride,zero)
        assertEquals(SmartHomeScene.RIDING,waiting.scene)
        assertEquals(SmartHomeScene.TEMPORARY_STOP,waiting.pendingScene)
        // A single zero then telemetry loss does not confirm stationary.
        val missing=step(waiting,zero.copy(now=7000,motion=SmartHomeMotion.UNKNOWN,bmsLive=false,aaConnected=false))
        assertEquals(SmartHomeScene.RIDING,missing.scene)
        assertNull(missing.pendingScene)
        val zeroAgain=step(missing,zero.copy(now=8000))
        val stop=step(zeroAgain,zero.copy(now=14000))
        assertEquals(SmartHomeScene.TEMPORARY_STOP,stop.scene)
        assertEquals(SmartHomeSceneLayout.RIDING,stop.scene.layout)
        assertEquals(SmartHomeScene.RIDING,step(stop,zero.copy(now=14500,motion=SmartHomeMotion.UNKNOWN)).scene)
        assertEquals(SmartHomeScene.RIDING,step(stop,moving.copy(now=14500)).scene)
        val coldZero=initial(zero)
        assertEquals(SmartHomeScene.RIDING,coldZero.scene)
        assertEquals(SmartHomeScene.TEMPORARY_STOP,coldZero.pendingScene)
        assertEquals(SmartHomeScene.TEMPORARY_STOP,step(coldZero,zero.copy(now=8000)).scene)
    }

    @Test fun onlyConfirmedRideEndWithFreshParkingProofShowsParked() {
        val ride=initial(e().copy(monitorActive=true,rideActive=true,bmsLive=true))
        val one=step(ride,e(2000).copy(monitorActive=true,bmsLive=true,motion=SmartHomeMotion.STATIONARY,parkedEvidence=true))
        assertEquals(SmartHomeScene.RIDING,one.scene)
        val park=step(one,e(6000).copy(monitorActive=true,bmsLive=true,motion=SmartHomeMotion.STATIONARY,parkedEvidence=true))
        assertEquals(SmartHomeScene.PARKED,park.scene)
        val gap=step(park,e(6500).copy(monitorActive=true))
        assertEquals(SmartHomeScene.PARKED,gap.scene)
        val reconnect=step(gap,e(7100).copy(monitorActive=true,bmsLive=true,motion=SmartHomeMotion.STATIONARY,parkedEvidence=true))
        assertEquals(SmartHomeScene.PARKED,reconnect.scene)
        assertNull(reconnect.pendingScene)
        assertEquals(SmartHomeScene.UNKNOWN,initial(e().copy(monitorActive=true,bmsLive=true,motion=SmartHomeMotion.UNKNOWN)).scene)
        assertEquals(SmartHomeScene.UNKNOWN,initial(e().copy(monitorActive=true,bmsLive=true,motion=SmartHomeMotion.STATIONARY)).scene)
    }

    @Test fun chargeIsEvidenceBasedAndKeepsLayoutAcrossGapOrPause() {
        val charging=e().copy(monitorActive=true,bmsLive=true,chargeActive=true)
        val first=initial(charging)
        assertEquals(SmartHomeScene.CHARGING,first.scene)
        val pause=step(first,charging.copy(now=1500,chargePaused=true))
        assertEquals(SmartHomeScene.CHARGE_PAUSED,pause.scene)
        assertEquals(SmartHomeSceneLayout.CHARGING,pause.scene.layout)
        assertEquals(SmartHomeScene.CHARGE_PAUSED,step(first,charging.copy(now=1400,bmsLive=false)).scene)
        assertEquals(SmartHomeScene.CHARGE_PAUSED,step(first,e(2000).copy(monitorActive=true,chargeAwaitingObservation=true)).scene)
        assertEquals(SmartHomeScene.CHARGING,step(pause,charging.copy(now=2400)).scene)
        assertEquals(SmartHomeScene.UNKNOWN,step(first,charging.copy(now=2100,rideActive=true)).scene)
        assertEquals("CONFLICT_CHARGE_AND_MOTION",step(first,charging.copy(now=2200,motion=SmartHomeMotion.MOVING)).reason)
        // A restored open record with an admitted new ride is old history, not current charge.
        assertEquals(SmartHomeScene.RIDING,initial(e().copy(monitorActive=true,rideActive=true,chargeAwaitingObservation=true)).scene)
    }

    @Test fun priorityAndIdentityChangesCannotInheritPreviousPresentationState() {
        val prep=initial(e().copy(monitorActive=true,vehiclePreparing=true))
        val ride=step(prep,e(1100).copy(monitorActive=true,rideActive=true,vehiclePreparing=true))
        assertEquals(SmartHomeScene.RIDING,ride.scene)
        val new=step(ride,e(1101,"B"))
        assertEquals(SmartHomeScene.OFFLINE,new.scene)
        assertEquals(0,new.switches)
        assertNull(new.previousScene)
        val reboot=step(ride,e(10,"A"))
        assertEquals(SmartHomeScene.OFFLINE,reboot.scene)
        assertNull(reboot.previousScene)
    }

    @Test fun milestonesUseOnlyObservedTimesAndSignedLead() {
        val (times,reused,lead)=SmartHomePresence.milestones("TIMELINE visit=abc reusedAtStart=service:true,vehicle:false,rx:false,speed:false,bms:true,aa:false,recording:false relativeToNearMs service=0 vehicle=20 rx=30 speed=101 bms=15 aa=100 recording=-1 bmsLeadMs=85 speedLeadMs=-1")
        assertEquals(0L,times["service"])
        assertEquals(30L,times["rx"])
        assertFalse(times.containsKey("recording"))
        assertEquals(true,reused["service"])
        assertEquals(false,reused["vehicle"])
        assertEquals(85L,lead.first)
        assertEquals(-1L,lead.second)
        val unknown=SmartHomePresence.milestones("TIMELINE visit=abc reusedAtStart=— relativeToNearMs service=0 vehicle=-1 rx=-1 speed=-1 bms=-1 aa=-1 recording=-1 bmsLeadMs=— speedLeadMs=—")
        assertEquals(mapOf("service" to 0L),unknown.first)
        assertNull(unknown.third.first)
        assertTrue(SmartHomePresence.milestones("unknown").first.isEmpty())
    }

    @Test fun captureUsesCurrentQualifiedOpenChargeAndNeverOtherPack() {
        val proof=SessionEvidence(chargeProof=ChargeProof(ChargePhase.CHARGING))
        val r=SessionRecord("charge","A",SessionKind.CHARGE,1000,35000,seconds=34.0,startSoc=45,maxDelta=7,maxTemp=22,evidence=proof)
        val current=HomeData(d=Dashboard(active=true,pack="A",session=r),pack="A",liveCharge=r)
        val evidence=SmartHomeEvidence.capture(current,2000,SmartHomePresence(),SmartHomeMotion.UNKNOWN)
        assertTrue(evidence.chargeActive)
        assertEquals(r,SmartHomeEvidence.chargeRecord(current))
        assertFalse(SmartHomeEvidence.capture(current.copy(pack="B"),2000,SmartHomePresence(),SmartHomeMotion.UNKNOWN).chargeActive)
        assertNull(SmartHomeEvidence.chargeRecord(current.copy(pack="B")))
        // On reconnect, only an open same-scope summary is available and must be paused.
        val reconnect=current.copy(d=Dashboard(active=true,pack="A"),liveCharge=null,rows=listOf(r),history=SessionHistory(loaded=true,rows=listOf(r)))
        val waiting=SmartHomeEvidence.capture(reconnect,3000,SmartHomePresence(),SmartHomeMotion.UNKNOWN)
        assertFalse(waiting.chargeActive)
        assertTrue(waiting.chargeAwaitingObservation)
        assertEquals(r,SmartHomeEvidence.chargeRecord(reconnect))
        val closed=r.copy(evidence=proof.copy(chargeProof=ChargeProof(ChargePhase.COMPLETE)))
        assertNull(SmartHomeEvidence.chargeRecord(reconnect.copy(rows=listOf(closed))))
    }

    @Test fun smartHomeUsesActualLinkNotStaleDiagnosticStageOrCollectorActivity(){
        val old=Dashboard(active=true,pack="A",diagnostics=AntDiagnostics(stage="LIVE"))
        fun capture(p:BmsLinkState)=SmartHomeEvidence.capture(HomeData(d=old.copy(bmsLink=p),pack="A"),2000,SmartHomePresence(),SmartHomeMotion.UNKNOWN)
        val denied=capture(BmsLinkState.BLOCKED)
        assertFalse(denied.bmsConnected);assertFalse(denied.bmsLive)
        assertEquals("BMS_CONNECTION_BLOCKED",initial(denied).reason)
        assertEquals(SmartHomeScene.UNKNOWN,initial(denied).scene)
        assertFalse(capture(BmsLinkState.SCANNING).bmsConnected)
        assertFalse(capture(BmsLinkState.SELECTING).bmsConnected)
        assertFalse(capture(BmsLinkState.RETRY_WAIT).bmsConnected)
        val subscribed=capture(BmsLinkState.SUBSCRIBED)
        assertTrue(subscribed.bmsConnected);assertFalse(subscribed.bmsLive)
        assertEquals(SmartHomeScene.PREPARING,initial(subscribed).scene)
        assertEquals(SmartHomeScene.UNKNOWN,initial(capture(BmsLinkState.IDLE)).scene)
        val wrongScope=SmartHomeEvidence.capture(HomeData(d=old.copy(bmsLink=BmsLinkState.SUBSCRIBED),pack="B"),2000,SmartHomePresence(),SmartHomeMotion.UNKNOWN)
        assertFalse(wrongScope.monitorActive);assertFalse(wrongScope.bmsConnected)
        assertEquals(SmartHomeScene.OFFLINE,initial(wrongScope).scene)
    }
}
