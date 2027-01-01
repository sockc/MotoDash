package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class ChargeEtaProjectionTest {
    private val now=100_000L
    private val wall=1_767_225_300_000L
    private val pack="p"
    private val raw=Battery(75.0,-20.0,74,135.0,100.0,-1500,listOf(3750,3751),listOf(20),20,20,0,0,0,1,1)
    private fun record(phase:ChargePhase=ChargePhase.CHARGING)=SessionRecord("charge",pack,SessionKind.CHARGE,
        wall-120_000L,wall,seconds=120.0,startSoc=70,maxDelta=5,maxTemp=20,
        evidence=SessionEvidence(chargeProof=ChargeProof(phase=phase)))
    private fun dash(b:Battery=raw,phase:ChargePhase=ChargePhase.CHARGING,history:List<LiveDetailPoint> = emptyList())=
        Dashboard(active=true,pack=pack,battery=b,batteryAt=now,bmsFamily=b.family,bmsFamilyVerified=true,
            bmsLink=BmsLinkState.DATA_READY,session=record(phase),extendedHistory=history)
    private fun point(i:Int,rate:Double,b:Battery=raw)=LiveDetailPoint(now-i*1000L,wall-i*1000L,0.0,
        -rate*b.voltage/1000.0,b.voltage,-rate,b.soc.toDouble(),b.remaining,1.0,20.0,20.0)
    private fun eta(d:Dashboard,scope:String?=pack,motion:SmartHomeMotion=SmartHomeMotion.STATIONARY,t:Long=now,w:Long=wall)=
        ChargeEtaProjection.project(d,scope,motion,t,w)

    @Test fun singleRawEstimatorAndAaFrameAgreeAndFinishAnchoredToPhysicalSample(){
        val d=dash()
        val e=eta(d)!!
        assertEquals(105,e.minutes)
        assertEquals(wall+105*60_000L,e.finishWall)
        assertEquals(e,eta(d,t=now+1000L,w=wall+1000L))
        val frame=SurfaceAnimationController().project(d,pack,raw,null,null,true,emptySet(),SmartHomeMotion.STATIONARY,
            now,wall,SurfaceAnimationOptions())!!
        assertEquals(SurfaceAnimationScene.CHARGING,frame.scene)
        assertEquals(e.minutes,frame.etaMinutes)
        assertEquals(e.finishWall,frame.finishWall)
        assertEquals(e.source,frame.etaSource)
    }
    @Test fun bmsReportedTimeOnlyWithKnownRemainingAndRealFlow(){
        val b=raw.copy(counters=BmsCounters(chargeRemainingMinutes=125))
        assertEquals(125,eta(dash(b))!!.minutes)
        assertEquals("BMS 估算",eta(dash(b))!!.source)
        assertNull(eta(dash(b.copy(remaining=Double.NaN))))
        assertNull(eta(dash(b.copy(remaining=135.0))))
        assertNull(eta(dash(b.copy(remaining=140.0))))
        assertNull(eta(dash(b.copy(current=0.0,power=0))))
        assertEquals(105,eta(dash(b.copy(counters=BmsCounters(chargeRemainingMinutes=65535))))!!.minutes)
    }
    @Test fun rejectsStaleUnqualifiedHistoricalConflictsAndCloudOnly(){
        val d=dash()
        assertNull(eta(d,scope="other"))
        assertNull(eta(d,scope=null))
        assertNull(eta(d,t=now+3000,w=wall+3000))
        assertNull(eta(d,t=now-1))
        assertNull(eta(d.copy(active=false)))
        assertNull(eta(d.copy(bmsLink=BmsLinkState.SUBSCRIBED)))
        assertNull(eta(d.copy(battery=null))) // a cloud or history SOC is not a substitute
        assertNull(eta(d.copy(session=null)))
        assertNull(eta(d.copy(session=record().copy(seconds=20.0))))
        assertNull(eta(d.copy(session=record().copy(pack="other"))))
        assertNull(eta(d.copy(recording=true)))
        assertNull(eta(d,motion=SmartHomeMotion.MOVING))
        assertNull(eta(d,motion=SmartHomeMotion.POSSIBLE_MOVING))
        assertNull(eta(d.copy(speed=5.0,gpsAt=now,speedSource=SpeedSource.GPS)))
        // Actual charging/paused phase is decisive; stale speed is not movement evidence.
        assertNotNull(eta(d.copy(speed=5.0,gpsAt=now-3001,speedSource=SpeedSource.GPS)))
    }
    @Test fun pauseAndUnobservedNeverRetainEtaInAa(){
        val paused=dash(raw.copy(current=0.0,power=0),ChargePhase.PAUSED)
        assertNull(eta(paused))
        val frame=SurfaceAnimationController().project(paused,pack,paused.battery,null,null,true,
            emptySet(),SmartHomeMotion.STATIONARY,now,wall,SurfaceAnimationOptions())!!
        assertEquals(SurfaceAnimationScene.PAUSED,frame.scene)
        assertNull(frame.etaMinutes)
        assertNull(frame.finishWall)
        assertNull(eta(dash(phase=ChargePhase.PAUSED)))
        assertNull(eta(dash(phase=ChargePhase.COMPLETE)))
    }
    @Test fun recentMedianSmoothsNoisyInstantaneousCurrent(){
        val h=(1..30).reversed().map{point(it,20.0)}
        val noisy=raw.copy(current=-30.0,power=-2250)
        val e=eta(dash(noisy,history=h))!!
        assertEquals(105,e.minutes)
        assertEquals("近期电流参考",e.source)
        assertEquals(e.minutes,eta(dash(raw.copy(current=-12.0,power=-900),history=h))!!.minutes)
    }
    @Test fun observedTaperUsesSlowRecentRateNotEarlierFastCurrent(){
        val b=raw.copy(soc=95,remaining=128.0,current=-5.0,power=-375)
        val h=(1..50).reversed().map{point(it,if(it<=10)5.0 else 20.0,b)}
        val e=eta(dash(b,history=h))!!
        assertEquals(84,e.minutes)
        assertEquals("低电流参考",e.source)
        assertTrue(e.minutes>21)
    }
    @Test fun pausedGapAndChangedCapacityCannotBeBridgedByOldHistory(){
        val h=(1..30).reversed().map{point(it,10.0)}
        val gapped=h.map{if(it.at==now-1000L)it.copy(current=null,power=null)else it}
        assertEquals(105,eta(dash(history=gapped))!!.minutes)
        val corrected=h.map{if(it.at==now-1000L)it.copy(soc=90.0,remaining=120.0)else it}
        assertEquals("当前电流参考",eta(dash(history=corrected))!!.source)
        val unsynced=h.map{if(it.at==now-1000L)it.copy(wall=wall-20_000L)else it}
        assertEquals(105,eta(dash(history=unsynced))!!.minutes)
        val priorSession=h.map{it.copy(wall=wall-200_000L)}
        assertEquals(105,eta(dash(history=priorSession))!!.minutes)
    }
}
