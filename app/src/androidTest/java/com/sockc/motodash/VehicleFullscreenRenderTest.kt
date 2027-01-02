package com.sockc.motodash

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Display-only emulator fixtures. No actual vehicle, Bluetooth, GPS, or historical writes. */
internal data class FullscreenRenderCase(val data:HomeData,val evidence:SmartHomeEvidence,val scene:SmartHomeScene,
    val run:VehicleRunDisplay,val soc:HomeHudSoc,val wall:Long){
    // Explicit synthetic cloud authorization; real phone requires the scoped freshness policy.
    val presentation get()=vehicleFullscreenPresentation(data,evidence,scene,run,wall,cloudChargeAllowed=
        run.source=="云端"&&run.state==VehicleRunState.CHARGING&&soc.source==HomeHudSocSource.CLOUD)
}
internal object FullscreenRenderFixture {
    fun make(case:String,wall:Long=System.currentTimeMillis()):FullscreenRenderCase {
        val elapsed=android.os.SystemClock.elapsedRealtime().coerceAtLeast(1000L)
        val ride=case.startsWith("RIDE_")||case=="STALE"||case=="AA_RIDE"
        val v=if(case=="AA_RIDE")50.0 else case.removePrefix("RIDE_").toDoubleOrNull()
        val currentSpeed=v.takeUnless{case=="STALE"}
        val charge=case in setOf("CHARGING","PAUSED","FULL")
        val offline=case in setOf("OFFLINE","CLOUD_CHARGE","CLOUD_STALE")
        val b=Battery(78.29,if(case=="CHARGING")-20.0 else if(ride)27.0 else 0.0,if(case=="FULL")100 else 75,135.0,
            if(case=="FULL")135.0 else 101.6,if(case=="CHARGING")-1566 else if(ride)2114 else 0,
            List(20){3914+it%5},listOf(25,26),29,24,0L,0L,0,1,1,
            BmsCounters(chargeRemainingMinutes=93))
        val record=SessionRecord("synthetic-charge","fixture",SessionKind.CHARGE,wall-720_000,wall-1,seconds=600.0,
            chargeAh=3.14,chargeWh=250.0,startSoc=72,endSoc=b.soc,maxDelta=5,maxTemp=28,
            evidence=SessionEvidence(chargeProof=ChargeProof(when(case){"PAUSED"->ChargePhase.PAUSED;"FULL"->ChargePhase.COMPLETE;else->ChargePhase.CHARGING})))
        val trip=SessionRecord("synthetic-ride","fixture",SessionKind.RIDE,wall-240_000,wall-1,seconds=220.0,km=3.72,startSoc=77,endSoc=75,maxDelta=4,maxTemp=29)
        val live=!offline&&case!="STALE"
        val aa=case=="AA_RIDE"
        val d=Dashboard(active=!offline,pack="fixture",battery=b.takeIf{live},batteryAt=if(live)elapsed else 0,speed=currentSpeed,gpsAt=if(currentSpeed!=null)elapsed else 0,
            speedSource=SpeedSource.VEHICLE.takeIf{currentSpeed!=null},recording=ride,tripLive=trip.takeIf{ride},aaConnected=aa,
            session=record.takeIf{charge&&case!="FULL"})
        val data=HomeData(d=d,pack="fixture",vehicleTitle="NIU FX 风速 · 演示",battery=b.takeIf{live},
            snapshot=OfflineBattery(b,wall-600_000).takeIf{!live&&case!="CLOUD_CHARGE"},range=176.0,speed=currentSpeed,trip=trip.takeIf{ride},
            liveCharge=record.takeIf{charge&&case!="FULL"},rows=listOf(record).takeIf{case=="FULL"}.orEmpty(),
            history=SessionHistory(loaded=true),observationAt=elapsed)
        val motion=when{currentSpeed!=null&&currentSpeed>0->SmartHomeMotion.MOVING;case=="STALE"||offline->SmartHomeMotion.UNKNOWN;else->SmartHomeMotion.STATIONARY}
        val e=SmartHomeEvidence(now=elapsed,assetKey="fixture",monitorActive=!offline,bmsLive=live,rideActive=ride,
            chargeActive=charge&&case!="FULL",chargePaused=case=="PAUSED",motion=motion,aaConnected=aa,bmsConnected=live,
            speedFresh=currentSpeed!=null,vehicleSpeedFresh=currentSpeed!=null,vehicleConnected=case=="READY",vehicleRx=case=="READY")
        val scene=when{case=="CLOUD_CHARGE"||case=="CLOUD_STALE"||case=="OFFLINE"->SmartHomeScene.OFFLINE;case=="PAUSED"->SmartHomeScene.CHARGE_PAUSED;
            case=="CHARGING"->SmartHomeScene.CHARGING;case=="RIDE_0"->SmartHomeScene.TEMPORARY_STOP;ride->SmartHomeScene.RIDING;else->SmartHomeScene.PARKED}
        val run=VehicleRunDisplay(when{ride->VehicleRunState.RIDING;case=="CHARGING"||case=="PAUSED"||case=="CLOUD_CHARGE"->VehicleRunState.CHARGING;
            case=="READY"->VehicleRunState.ON;case=="OFFLINE"||case=="CLOUD_STALE"->VehicleRunState.HISTORICAL_OFF;else->VehicleRunState.OFF},
            "fixture",if(case.startsWith("CLOUD"))"云端"else "本地",wall,"模拟",true,motionConfirmed=motion==SmartHomeMotion.MOVING)
        val soc=when{
            case=="OFFLINE"->HomeHudSoc(75,HomeHudSocSource.HISTORY,wall-600_000)
            case=="CLOUD_CHARGE"->HomeHudSoc(75,HomeHudSocSource.CLOUD,wall-60_000,false,wall)
            case=="CLOUD_STALE"->HomeHudSoc(75,HomeHudSocSource.CLOUD,wall-7_500_000,false,wall)
            case=="STALE"->HomeHudSoc(75,HomeHudSocSource.HISTORY,wall-600_000)
            else->HomeHudSoc(b.soc,HomeHudSocSource.BMS)
        }
        return FullscreenRenderCase(data,e,scene,run,soc,wall)
    }
}
class VehicleFullscreenRenderTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private fun save(name:String) {
        android.util.Log.i("FullscreenRenderTest","Capturing actual renderer scene $name")
        compose.waitUntil(8000){
            compose.onAllNodesWithTag("vehicle-fullscreen-art-ready",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()||
                compose.onAllNodesWithTag("vehicle-fullscreen-wheel-motion",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()||
                compose.onAllNodesWithTag("home-vehicle-image",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()
        }
        val bitmap=compose.onNodeWithTag("vehicle-fullscreen").captureToImage().asAndroidBitmap()
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val values=ContentValues().apply{
            put(MediaStore.MediaColumns.DISPLAY_NAME,"RC38RC2-$name.png")
            put(MediaStore.MediaColumns.MIME_TYPE,"image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/MotoDashV182")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri=checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
        checkNotNull(resolver.openOutputStream(uri)).use{assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
        resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)
    }
    @Test fun actualLandscapeRenderStatesAndWidths(){
        compose.runOnUiThread{compose.activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE}
        compose.waitUntil(15000){compose.activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE}
        var case by mutableStateOf("OFFLINE")
        var light by mutableStateOf(false)
        var narrow by mutableStateOf(false)
        var foreground by mutableStateOf(true)
        val wall=System.currentTimeMillis()
        compose.setContent{
            val f=remember(case){FullscreenRenderFixture.make(case,wall)}
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,if(narrow)1.5f else density.fontScale)){
                MaterialTheme{
                    Box(if(narrow)Modifier.widthIn(max=540.dp).fillMaxHeight()else Modifier.fillMaxSize()){
                        val appearance=HomeAppearanceState(HomeVehicleAppearance(fullscreen=FullscreenMotionOptions(
                            theme=if(light)FullscreenDisplayTheme.LIGHT else FullscreenDisplayTheme.DARK)),0L,false)
                        VehicleFullscreenDashboard(f.data,f.evidence,f.presentation,appearance,f.soc,foreground,case=="AA_RIDE",wall,{})
                    }
                }
            }
        }
        compose.waitForIdle()
        try{
            for(c in listOf("OFFLINE","READY","RIDE_0","RIDE_10","RIDE_30","RIDE_50","RIDE_80","CHARGING","PAUSED","FULL","CLOUD_CHARGE","CLOUD_STALE","STALE","AA_RIDE")){
                compose.runOnIdle{case=c}
                val fixture=FullscreenRenderFixture.make(c,wall)
                compose.onNodeWithTag("vehicle-fullscreen-soc").assertIsDisplayed()
                compose.onNodeWithTag("vehicle-fullscreen-state").assertTextEquals(fixture.presentation.status)
                if(fixture.presentation.chargeLayout){
                    compose.onNodeWithTag("vehicle-fullscreen-charge").assertIsDisplayed()
                    compose.onNodeWithTag("vehicle-fullscreen-eta").assertIsDisplayed()
                    if(c!="CHARGING")assertNull(fixture.presentation.eta)
                }else compose.onNodeWithTag("vehicle-fullscreen-speed").assertIsDisplayed()
                if(c.startsWith("CLOUD"))compose.onNodeWithTag("vehicle-fullscreen-cloud").assertIsDisplayed()
                val expected=when(c){
                    "OFFLINE","CLOUD_STALE"->FullscreenArtMode.OFFLINE
                    "READY"->FullscreenArtMode.STANDBY
                    "CHARGING","CLOUD_CHARGE"->FullscreenArtMode.CHARGING
                    "PAUSED"->FullscreenArtMode.PAUSED
                    "FULL"->FullscreenArtMode.FULL
                    else->FullscreenArtMode.RIDE
                }
                assertEquals(expected,fixture.presentation.mode)
                assertEquals(when(c){
                    "AA_RIDE"->50.0
                    else->c.removePrefix("RIDE_").toDoubleOrNull()?:0.0
                },fixture.presentation.motionSpeed,.01)
                if(c=="CHARGING")assertNotNull(fixture.presentation.eta)
                if(fixture.presentation.motionSpeed>0){
                    compose.waitUntil(8000){
                        compose.onAllNodesWithTag("vehicle-fullscreen-wheel-motion",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()
                    }
                    val before=FullscreenArtDiagnostics.snapshot().frameCount
                    compose.waitUntil(8000){FullscreenArtDiagnostics.snapshot().frameCount>before}
                }else compose.onNodeWithTag("vehicle-fullscreen-wheel-motion",useUnmergedTree=true).assertDoesNotExist()
                if(c=="AA_RIDE"){
                    compose.onNodeWithTag("vehicle-fullscreen-aa").assertIsDisplayed()
                    assertEquals(50.0,fixture.presentation.motionSpeed,0.01)
                }
                save(c)
            }
            compose.runOnIdle{case="RIDE_50";light=true}
            save("LIGHT")
            compose.runOnIdle{narrow=true}
            compose.onNodeWithTag("vehicle-fullscreen-speed").assertIsDisplayed()
            compose.onNodeWithTag("vehicle-fullscreen-soc").assertIsDisplayed()
            val speed=compose.onNodeWithTag("vehicle-fullscreen-speed").fetchSemanticsNode().boundsInRoot
            val soc=compose.onNodeWithTag("vehicle-fullscreen-soc").fetchSemanticsNode().boundsInRoot
            assertTrue(speed.right<soc.left)
            save("NARROW-LARGE-FONT")
            compose.runOnIdle{foreground=false}
        }finally{
            compose.runOnUiThread{compose.activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED}
        }
    }
}
