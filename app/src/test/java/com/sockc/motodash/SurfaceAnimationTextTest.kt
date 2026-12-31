package com.sockc.motodash

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class SurfaceAnimationTextTest {
    private val wall=Instant.parse("2026-12-31T23:55:00Z").toEpochMilli()
    private fun at(s:String)=Instant.parse(s).toEpochMilli()
    private val battery=WebDashboardSnapshot(0.0,3000,-.87,3000,84,100.0,8,79.9,-10.9,113.4,135.0,25,29,0.0,null,emptyList(),"online",false)
    private val a=SurfaceAnimationFrame(SurfaceAnimationScene.CHARGING,SurfaceAnimationOptions(),
        startWall=at("2026-12-31T20:00:00Z"),elapsedSeconds=14100,etaMinutes=10,finishWall=wall+600000,
        etaSource="恒流参考",chargeAh=0.61,chargeWh=50.0,effectiveSeconds=3900,observedWall=wall)
    @Test fun shortSameDayAndUnambiguousCrossDay(){
        assertEquals("23:55",SurfaceAnimationText.time(wall,wall,ZoneOffset.UTC))
        assertEquals("明天 00:05",SurfaceAnimationText.time(wall+600000,wall,ZoneOffset.UTC))
        assertEquals("12-30 22:00",SurfaceAnimationText.time(at("2026-12-30T22:00:00Z"),wall,ZoneOffset.UTC))
        assertEquals("2027-01-02 00:00",SurfaceAnimationText.time(at("2027-01-02T00:00:00Z"),wall,ZoneOffset.UTC))
        assertEquals("—",SurfaceAnimationText.time(null,wall,ZoneOffset.UTC))
    }
    @Test fun realChargeShowsAllMetricsAndFiveTimes(){
        val f=SurfaceAnimationText.chargeFields(battery,a,wall,ZoneOffset.UTC)
        assertEquals("正在充电 · 恒流参考",f.status)
        assertEquals(84,f.soc)
        assertFalse(f.historical)
        assertEquals(mapOf("充电功率" to "870 W","充电电流" to "10.9 A","总电压" to "79.9 V","剩余容量" to "113.4 Ah","本次充入" to "0.61 Ah","充入电量" to "0.05 kWh"),f.metrics.toMap())
        assertEquals(mapOf("开始充电" to "20:00","有效充电" to "1h 5m","总历时" to "3h 55m","预计剩余" to SurfaceAnimationFrame.duration(10),"预计充满" to "明天 00:05"),f.times.toMap())
    }
    @Test fun pauseAndAwaitingDistinctAndNeverAdvertiseEta(){
        val pause=SurfaceAnimationText.chargeFields(battery.copy(power=0.0,current=0.0),a.copy(scene=SurfaceAnimationScene.PAUSED),wall,ZoneOffset.UTC)
        assertEquals("充电暂停",pause.status)
        assertEquals("—",pause.metrics.toMap()["充电功率"])
        assertEquals("—",pause.times.toMap()["预计充满"])
        assertEquals("79.9 V",pause.metrics.toMap()["总电压"])
        val stale=battery.copy(power=null,current=null,capacitySnapshotAt=wall-1000)
        val awaiting=SurfaceAnimationText.chargeFields(stale,a.copy(scene=SurfaceAnimationScene.AWAITING,liveData=false),wall,ZoneOffset.UTC)
        assertEquals("充电状态待确认 · 数据过期",awaiting.status)
        assertTrue(awaiting.historical)
        assertEquals(84,awaiting.soc)
        assertEquals("113.4 Ah",awaiting.metrics.toMap()["剩余容量"])
        assertEquals("0.61 Ah",awaiting.metrics.toMap()["本次充入"])
        assertEquals("—",awaiting.metrics.toMap()["总电压"])
        assertEquals("—",awaiting.times.toMap()["预计剩余"])
        assertNull(SurfaceAnimationText.chargeFields(stale.copy(capacitySnapshotAt=null),a.copy(liveData=false),wall,ZoneOffset.UTC).soc)
    }
    @Test fun staleOrConflictingLiveValuesCannotCarryOldEstimate(){
        val v=battery.copy(power=1.0,current=12.5)
        val f=SurfaceAnimationText.chargeFields(v,a,wall,ZoneOffset.UTC)
        assertEquals("充电状态待确认",f.status)
        assertEquals("—",f.metrics.toMap()["充电功率"])
        assertEquals("—",f.times.toMap()["预计充满"])
        assertEquals("充电结束",SurfaceAnimationText.status(SurfaceAnimationScene.COMPLETE,false))
        assertEquals("已充满",SurfaceAnimationText.status(SurfaceAnimationScene.COMPLETE,true))
    }
}
