package com.sockc.motodash

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Actual Compose rendering with deterministic, explicitly synthetic evidence.
 * This is not a real vehicle/charger measurement or a phone acceptance pass. */
class SmartHomeRenderTest{
    @get:Rule val compose=createComposeRule()
    private val b=Battery(77.37,12.5,72,135.0,97.1,967,listOf(3866,3870),listOf(15),16,15,0L,0L,0,1,1)
    private val wall=System.currentTimeMillis()
    private val last=SessionRecord("saved","fixture",SessionKind.RIDE,wall-720000,wall-60000,seconds=650.0,km=12.4,
        dischargeWh=630.0,chargeWh=35.0,chargeAh=.4,startSoc=80,endSoc=72,maxDelta=8,maxTemp=23,maxSpeed=53.0,
        dischargeAh=8.1,coveredSeconds=600.0,movingSeconds=550.0,pairedWh=595.0,pairedAh=7.7,
        evidence=SessionEvidence(firstAh=108.0,lastAh=97.1,firstV=79.2,lastV=77.37))
    private fun fixture(scene:SmartHomeScene):HomeData{
        val riding=scene in setOf(SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP)
        val charging=scene in setOf(SmartHomeScene.CHARGING,SmartHomeScene.CHARGE_PAUSED)
        val offline=scene==SmartHomeScene.OFFLINE
        val live=!offline&&scene!=SmartHomeScene.APPROACHING
        val ride=last.copy(id="active",start=wall-180000,end=wall,seconds=175.0,km=3.2,coveredSeconds=150.0,movingSeconds=140.0)
        val charge=SessionRecord("charge","fixture",SessionKind.CHARGE,wall-180000,wall,seconds=170.0,chargeAh=1.2,chargeWh=90.0,startSoc=70,endSoc=72,
            maxDelta=5,maxTemp=16,evidence=SessionEvidence(firstAh=95.9,lastAh=97.1,chargeProof=ChargeProof(if(scene==SmartHomeScene.CHARGE_PAUSED)ChargePhase.PAUSED else ChargePhase.CHARGING)))
        val battery=if(live)if(charging)b.copy(current=-12.5,power=-967)else b else null
        val d=Dashboard(active=live,pack="fixture",battery=battery,speed=if(riding)if(scene==SmartHomeScene.TEMPORARY_STOP)0.0 else 53.0 else null,
            batteryAt=1000,gpsAt=1000,speedSource=if(riding)SpeedSource.VEHICLE else null,aaConnected=riding,recording=riding,tripLive=ride.takeIf{riding},session=charge.takeIf{charging})
        return HomeData(d=d,vehicleTitle="小牛 FX 风速 · 演示",pack="fixture",battery=battery,snapshot=if(offline)OfflineBattery(b,wall-60000)else null,
            display=BatteryDisplay(97.1,135.0,72.0,wall-1000,"BMS 参考",false,BatteryConfidence.LOW,offline),range=168.0,
            speed=d.speed,trip=ride.takeIf{riding},liveCharge=charge.takeIf{charging},rows=listOf(last)+listOfNotNull(charge.takeIf{charging}),
            history=SessionHistory(loaded=true,rows=listOf(last)),batteryTitle="主电池 · 演示",observationAt=1000)
    }
    private fun save(name:String){
        if(android.os.Build.VERSION.SDK_INT<29)return
        val bitmap=compose.onNodeWithTag("smart-home-render-root").captureToImage().asAndroidBitmap()
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val values=android.content.ContentValues().apply{
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"image/png")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,"Download/MotoDashV182")
            put(android.provider.MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri=checkNotNull(resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
        checkNotNull(resolver.openOutputStream(uri)).use{assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
        resolver.update(uri,android.content.ContentValues().apply{put(android.provider.MediaStore.MediaColumns.IS_PENDING,0)},null,null)
    }
    @Test fun captureNineScenesAndThemeAndViewportVariants(){
        var scene by mutableStateOf(SmartHomeScene.OFFLINE)
        var light by mutableStateOf(false)
        var narrow by mutableStateOf(false)
        var short by mutableStateOf(false)
        compose.setContent{
            val d=fixture(scene)
            val present=SmartHomePresence(enabled=true,radioOn=true,bindingValid=true,registered=true,visit="COMPLETED",confirmedNear=true,nearAt=900,
                timeline=mapOf("service" to 10L,"bms" to 1200L,"rx" to 1700L,"speed" to 2100L,"aa" to 2500L),bmsLeadMs=1300L,speedLeadMs=400L)
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,if(narrow)1.35f else density.fontScale)){
                DashTheme(RidePreferences(day=light)){
                    Column(Modifier.then(if(narrow)Modifier.width(300.dp) else Modifier.fillMaxWidth())
                        .then(if(short)Modifier.height(320.dp) else Modifier.fillMaxHeight())
                        .background(MaterialTheme.colorScheme.background).testTag("smart-home-render-root").padding(10.dp)){
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            HomeOverviewContent(d,emptyList(),true,false,{},{},{},{},{},{},{},{},{},scene=scene,presence=present,evidence=SmartHomeEvidence(now=1000L,assetKey="fixture",monitorActive=d.d.active,bmsLive=d.battery!=null,bmsConnected=d.battery!=null,rideActive=d.trip!=null,chargeActive=d.liveCharge!=null,aaConnected=d.d.aaConnected,presence=present))
                        }
                    }
                }
            }
        }
        SmartHomeScene.entries.forEach{value->
            compose.runOnIdle{scene=value}
            compose.onNodeWithTag("smart-home-scene").assertTextEquals(value.title)
            compose.onNodeWithTag("home-notice-center").assertExists()
            when(value){
                SmartHomeScene.APPROACHING,SmartHomeScene.PREPARING->compose.onNodeWithTag("home-preparation").assertExists()
                SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP->compose.onNodeWithTag("home-ride-active").assertExists()
                SmartHomeScene.PARKED->compose.onNodeWithTag("home-parking").assertExists()
                SmartHomeScene.CHARGING,SmartHomeScene.CHARGE_PAUSED->compose.onNodeWithTag("home-charge-active").assertExists()
                else->Unit
            }
            save("RC830-"+value.name+".png")
        }
        compose.runOnIdle{scene=SmartHomeScene.RIDING;light=true}
        save("RC830-light-riding.png")
        compose.runOnIdle{narrow=true;scene=SmartHomeScene.OFFLINE}
        compose.onNodeWithTag("home-notice-center").assertExists()
        compose.onNodeWithTag("home-layout").assertExists()
        save("RC830-narrow-largefont.png")
        compose.runOnIdle{narrow=false;short=true;scene=SmartHomeScene.CHARGING}
        save("RC830-short-viewport.png")
    }
}
