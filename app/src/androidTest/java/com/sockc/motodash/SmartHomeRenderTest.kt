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
        val original=VehicleState(active=live,connected=riding||scene==SmartHomeScene.PARKED||scene==SmartHomeScene.PREPARING,status=if(live)"原车已连接" else "未连接",received=if(riding||scene==SmartHomeScene.PARKED)12 else 0)
        return HomeData(d=d,vehicle=original,vehicleTitle="小牛 FX 风速 · 演示",pack="fixture",battery=battery,snapshot=if(offline)OfflineBattery(b,wall-60000)else null,
            display=BatteryDisplay(97.1,135.0,72.0,wall-1000,"BMS 参考",false,BatteryConfidence.LOW,offline),range=168.0,
            speed=d.speed,trip=ride.takeIf{riding},liveCharge=charge.takeIf{charging},rows=listOf(last)+listOfNotNull(charge.takeIf{charging}),
            history=SessionHistory(loaded=true,rows=listOf(last)),batteryTitle="主电池 · 演示",observationAt=1000)
    }
    private fun save(name:String,requireVehicle:Boolean=true){
        if(android.os.Build.VERSION.SDK_INT<29)return
        if(requireVehicle)compose.waitUntil(5000){runCatching{compose.onNodeWithTag("home-vehicle-image").assertExists()}.isSuccess}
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
            val present=when(scene){
                SmartHomeScene.OFFLINE->SmartHomePresence(enabled=true,radioOn=true,bindingValid=true,registered=true,visit="ARMED")
                SmartHomeScene.APPROACHING->SmartHomePresence(enabled=true,radioOn=true,bindingValid=true,registered=true,visit="NEAR",confirmedNear=true,nearAt=900)
                SmartHomeScene.PREPARING->SmartHomePresence(enabled=true,radioOn=true,bindingValid=true,registered=true,visit="STARTED",confirmedNear=true,nearAt=100,pending=true,reusedService=false,timeline=mapOf("service" to 10L,"bms" to 800L))
                else->SmartHomePresence(enabled=true,radioOn=true,bindingValid=true,registered=true,visit="COMPLETED",completed=true)
            }
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,if(narrow)1.35f else density.fontScale)){
                DashTheme(RidePreferences(day=light)){
                    androidx.compose.material3.Surface(Modifier.then(if(narrow)Modifier.width(300.dp) else Modifier.fillMaxWidth())
                        .then(if(short)Modifier.height(320.dp) else Modifier.fillMaxHeight())
                        .safeDrawingPadding().testTag("smart-home-render-root"),color=MaterialTheme.colorScheme.background,contentColor=MaterialTheme.colorScheme.onBackground){
                        key(scene,narrow,short,light){Column(Modifier.fillMaxSize().padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            SmartHomeHeader(d,{},{_ ->},{},{})
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            HomeOverviewContent(d,emptyList(),true,false,{},{},{},{},{},{},{},{},{},scene=scene,presence=present,evidence=SmartHomeEvidence(now=1000L,assetKey="fixture",monitorActive=d.d.active,bmsLive=d.battery!=null,bmsConnected=d.battery!=null,rideActive=d.trip!=null,chargeActive=d.liveCharge!=null,aaConnected=d.d.aaConnected,vehicleConnected=d.vehicle.connected,vehicleRx=d.vehicle.received>0,vehicleSpeedFresh=d.trip!=null,presence=present,motion=when(scene){SmartHomeScene.CHARGING,SmartHomeScene.CHARGE_PAUSED,SmartHomeScene.PARKED,SmartHomeScene.PREPARING,SmartHomeScene.TEMPORARY_STOP->SmartHomeMotion.STATIONARY;SmartHomeScene.RIDING->SmartHomeMotion.MOVING;else->SmartHomeMotion.UNKNOWN},chargePaused=scene==SmartHomeScene.CHARGE_PAUSED),includeHeader=false)
                        }}}
                    }
                }
            }
        }
        SmartHomeScene.entries.forEach{value->
            compose.runOnIdle{scene=value}
            if(value in setOf(SmartHomeScene.OFFLINE,SmartHomeScene.UNKNOWN)){
                compose.onNodeWithText("离线待机").assertDoesNotExist()
                // Synthetic history can contain a recent completed ride; the compact summary replaces idle text.
                if(value==SmartHomeScene.UNKNOWN)compose.onNodeWithTag("smart-home-scene").assertExists()
            }else compose.onNodeWithTag("smart-home-scene").assertTextEquals(value.title)
            compose.onNodeWithTag("home-battery").assertExists()
            val hud=compose.onNodeWithTag("home-battery").fetchSemanticsNode().boundsInRoot
            val soc=compose.onNodeWithTag("home-hud-soc").fetchSemanticsNode().boundsInRoot
            assertTrue(soc.top>=hud.top&&soc.right<=hud.right+1f)
            (0 until 6).forEach{i->
                val metric=compose.onNodeWithTag("home-hud-field-"+i).fetchSemanticsNode().boundsInRoot
                assertTrue("metric outside HUD: "+i,metric.left>=hud.left-1f&&metric.right<=hud.right+1f&&metric.top>=hud.top-1f&&metric.bottom<=hud.bottom+1f)
            }
            compose.onNodeWithTag("home-notice-center").assertExists()
            if(value in setOf(SmartHomeScene.OFFLINE,SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP,SmartHomeScene.CHARGE_PAUSED))compose.onNodeWithTag("home-fx-static").assertExists()
            if(value in setOf(SmartHomeScene.CHARGING,SmartHomeScene.CHARGE_PAUSED))compose.onNodeWithTag("home-fx-charge-times").assertExists()
            when(value){
                SmartHomeScene.APPROACHING,SmartHomeScene.PREPARING->compose.onNodeWithTag("home-preparation").assertExists()
                SmartHomeScene.RIDING,SmartHomeScene.TEMPORARY_STOP->compose.onNodeWithTag("home-ride-active").assertExists()
                SmartHomeScene.PARKED->compose.onNodeWithTag("home-parking").assertExists()
                SmartHomeScene.CHARGING,SmartHomeScene.CHARGE_PAUSED->compose.onNodeWithTag("home-charge-active").assertExists()
                else->Unit
            }
            save("RC830-"+value.name+".png")
            val detailTag=when(value){SmartHomeScene.RIDING->"home-ride-active";SmartHomeScene.PARKED->"home-parking";SmartHomeScene.CHARGING->"home-charge-active";else->null}
            if(detailTag!=null){compose.onNodeWithTag(detailTag).performScrollTo();save("RC830-"+value.name+"-detail.png")}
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
    @Test fun captureRc71CloudChargeAndCompactControlsWithoutLocalChargeSession(){
        val scope=NiuCloudScope("legacy","rc71-render",null,null,"rc71-render")
        val fresh=HomeCloudCharge(scope,true,true,wall-8*60_000,wall,false)
        val soc=HomeCloudSoc(null,null,74,wall-8*60_000,wall,"rc71-render")
        var blocked by mutableStateOf(false)
        var historical by mutableStateOf(false)
        val oldTarget=MonitorService.hasConnectionTarget.value
        MonitorService.hasConnectionTarget.value=false
        try{
            compose.setContent{
                val f=fixture(SmartHomeScene.OFFLINE).copy(d=Dashboard(active=blocked,status=if(blocked)"正在连接" else "离线"),cloudSoc=soc,
                    cloudLegacyWitness=scope.witness,cloudScope=scope,cloudCharge=if(historical)fresh.copy(cached=true)else fresh)
                DashTheme(RidePreferences(day=false)){
                    androidx.compose.material3.Surface(Modifier.fillMaxSize().safeDrawingPadding().testTag("smart-home-render-root"),color=MaterialTheme.colorScheme.background,contentColor=MaterialTheme.colorScheme.onBackground){
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                            SmartHomeVehicleHud(f,SmartHomeLayout(),SmartHomeScene.OFFLINE,true,{},{},{},{},SmartHomeEvidence(1000L,"fixture"))
                            NiuControlButtons(NiuPowerBadge(null,"历史关机",true),true,true,{},{},{})
                        }
                    }
                }
            }
            compose.onNodeWithTag("home-cloud-charging").assertTextEquals("云端充电 · 仅车况显示")
            compose.onNodeWithTag("home-hud-cloud",useUnmergedTree=true).assertExists()
            compose.onNodeWithTag("home-fx-charge-times").assertDoesNotExist()
            compose.onNodeWithTag("niu-icon-power",useUnmergedTree=true).assertExists()
            compose.onNodeWithTag("niu-icon-seat",useUnmergedTree=true).assertExists()
            compose.onNodeWithTag("niu-icon-cloud",useUnmergedTree=true).assertExists()
            compose.waitUntil(5000){runCatching{compose.onNodeWithTag("home-vehicle-image").assertExists()}.isSuccess}
            val rem=compose.onNodeWithTag("home-hud-field-5",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val temp=compose.onNodeWithTag("home-hud-field-3",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val current=compose.onNodeWithTag("home-hud-field-1",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            assertTrue("capacity belongs above temperature",rem.bottom<=temp.top+1f)
            assertTrue("right metrics aligned",kotlin.math.abs(rem.right-temp.right)<1f&&kotlin.math.abs(rem.right-current.right)<1f)
            assertTrue("capacity below current",current.bottom<=rem.top+1f)
            // Preserve the original left-side full-stage spacing.
            val left=compose.onNodeWithTag("home-hud-field-0",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            assertTrue("left and right first row aligned",kotlin.math.abs(left.top-current.top)<1f)
            save("RC71-cloud-charge-controls.png")
            compose.runOnIdle{MonitorService.hasConnectionTarget.value=true}
            compose.onNodeWithTag("home-cloud-charging").assertDoesNotExist()
            compose.onNodeWithTag("home-hud-cloud",useUnmergedTree=true).assertDoesNotExist()
            compose.runOnIdle{MonitorService.hasConnectionTarget.value=false;blocked=true}
            compose.onNodeWithTag("home-cloud-charging").assertDoesNotExist()
            compose.runOnIdle{blocked=false;historical=true}
            compose.onNodeWithTag("home-cloud-charging").assertDoesNotExist()
        }finally{MonitorService.hasConnectionTarget.value=oldTarget}
    }

    @Test fun renderRc73CloudSummaryNarrowDayNight(){
        val read=NiuCloudRead("a".repeat(64),"FX 风速",wall-60000,wall,true,false,true,false,
            NiuCloudCompartment(true,72,null),NiuCloudCompartment(false,null,null),100,90.0,null,null,
            mileageTotalRaw=4687908.0,mileageProvenance="ride_stats_raw",mileageQueriedAt=wall-60000,lastRideDistanceM=1516.0,lastRideDurationSeconds=264L)
        var day by mutableStateOf(false)
        compose.setContent{
            DashTheme(RidePreferences(day=day)){
                androidx.compose.material3.Surface(Modifier.fillMaxSize().safeDrawingPadding().testTag("smart-home-render-root"),color=MaterialTheme.colorScheme.background){
                    Column(Modifier.width(300.dp).verticalScroll(rememberScrollState()).padding(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        NiuCloudVehicleSummary(read,false,"A",72,"云端",true)
                    }
                }
            }
        }
        compose.onNodeWithText("B 仓").assertDoesNotExist()
        compose.onNodeWithText("4687.91 km").assertExists()
        compose.onNodeWithText("1.52 km").assertExists()
        compose.onNodeWithText("4分24秒").assertExists()
        compose.onNodeWithText("90 km").assertExists()
        compose.onNodeWithText("今日里程").assertDoesNotExist()
        compose.onNodeWithTag("cloud-hero-soc").assertTextEquals("72%")
        save("RC73-cloud-detail-night.png",requireVehicle=false)
        compose.runOnIdle{day=true}
        save("RC73-cloud-detail-day.png",requireVehicle=false)
    }
    @Test fun pendingStateRendersStaticVehicleInsteadOfAnticipatedPower(){
        val run=VehicleRunDisplay(VehicleRunState.CONTROL_PENDING,"执行待核对","执行记录",null,"待确认",false)
        compose.setContent{
            DashTheme(RidePreferences(day=false)){
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                    SmartHomeVehicleHud(fixture(SmartHomeScene.PARKED),SmartHomeLayout(),SmartHomeScene.PARKED,true,{},{},{},{},
                        SmartHomeEvidence(1000L,"fixture",monitorActive=true,bmsLive=true,vehicleConnected=true,vehicleRx=true,motion=SmartHomeMotion.STATIONARY),
                        runDisplay=run)
                    NiuControlButtons(NiuPowerBadge(null,run.state.title,false,run.state),false,false,{},{},{})
                }
            }
        }
        compose.onNodeWithTag("home-fx-static").assertExists()
        compose.onNodeWithTag("home-cloud-power").assertIsNotEnabled()
        compose.onNodeWithText("结果待核对").assertExists()
    }
    @Test fun independentChargeBeforeQualifiedSessionDisplaysMovingGreenHalo(){
        val oldVisible=MonitorService.phoneVisible.value
        val oldAdvanced=AdvancedStore.state.value
        val pack="fixture"
        val now=System.currentTimeMillis()
        val detector=CapacityRun(now-70_000,now,true,135.0,74,82,99.0,109.3,null,null,null,null,Measure(inAh=.606,seconds=70.0))
        val original=fixture(SmartHomeScene.CHARGING)
        val battery=checkNotNull(original.battery).copy(current=-31.3,power=-2510)
        val data=original.copy(d=original.d.copy(battery=battery,session=null),battery=battery,liveCharge=null)
        val run=VehicleRunDisplay(VehicleRunState.UNKNOWN,"充电辅助证据","本地辅助",null,"待确认",true)
        var evidence by mutableStateOf(SmartHomeEvidence(1000L,pack,monitorActive=true,bmsLive=true,bmsConnected=true,motion=SmartHomeMotion.UNKNOWN))
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=HomeAppearanceStore.prefs(context)
        val scope=HomeAppearanceStore.scope(data.vehicleId)
        val oldAppearance=HomeAppearanceStore.read(prefs,scope)
        try{
            HomeAppearanceStore.update(prefs,scope){it.copy(charge=HomeFxTheme.ARC,brightness=100)}
            MonitorService.phoneVisible.value=true
            AdvancedStore.state.value=oldAdvanced+(pack to AdvancedState(run=detector))
            compose.setContent{
                DashTheme(RidePreferences(day=false)){
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("smart-home-render-root")){
                        SmartHomeVehicleHud(data,SmartHomeLayout(),SmartHomeScene.PREPARING,true,{},{},{},{},evidence,runDisplay=run)
                    }
                }
            }
            compose.runOnIdle{
                AdvancedStore.state.value=oldAdvanced+(pack to AdvancedState(run=detector.copy(end=System.currentTimeMillis())))
            }
            compose.onNodeWithText("充电检测中").assertExists()
            compose.onNodeWithText("充电功率").assertExists()
            compose.onNodeWithText("实测充入").assertExists()
            compose.onNodeWithText("实测充入电能").assertExists()
            compose.waitUntil(5000){compose.onAllNodesWithTag("home-fx-running").fetchSemanticsNodes().isNotEmpty()}
            val first=compose.onNodeWithTag("home-fx-running").captureToImage().asAndroidBitmap()
            android.os.SystemClock.sleep(360)
            compose.mainClock.advanceTimeBy(400)
            val second=compose.onNodeWithTag("home-fx-running").captureToImage().asAndroidBitmap()
            assertEquals(first.width,second.width);assertEquals(first.height,second.height)
            var changed=0
            for(y in 0 until first.height*3/4 step 3)for(x in 0 until first.width step 3)
                if(first.getPixel(x,y)!=second.getPixel(x,y))changed++
            assertTrue("No visible home charging motion: "+changed,changed>10)
            // Leave the last detector sample untouched. The UI deadline must stop
            // animation without a new BLE callback or a capacity-state publication.
            compose.waitUntil(8000){compose.onAllNodesWithTag("home-fx-static").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("home-fx-running").assertDoesNotExist()
            compose.runOnIdle{
                AdvancedStore.state.value=oldAdvanced+(pack to AdvancedState(run=detector.copy(end=System.currentTimeMillis())))
            }
            compose.waitUntil(5000){compose.onAllNodesWithTag("home-fx-running").fetchSemanticsNodes().isNotEmpty()}
            compose.runOnIdle{evidence=evidence.copy(chargePaused=true)}
            compose.onNodeWithTag("home-fx-static").assertExists()
            compose.onNodeWithTag("home-fx-running").assertDoesNotExist()
        }finally{
            MonitorService.phoneVisible.value=oldVisible
            AdvancedStore.state.value=oldAdvanced
            HomeAppearanceStore.update(prefs,scope){oldAppearance}
        }
    }
}
