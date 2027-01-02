package com.sockc.motodash

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AnimationSettingsUiTest{
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun twoCardEntryBackAndLivePreviewUseSamePreferences(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val before=SurfaceAnimationOptions.read(context)
        val ordinaryBefore=SurfaceOptions.read(context)
        try{
            compose.runOnIdle{before.copy(boot=true,standby=true,charge=true,rate=SurfaceAnimationRate.STATIC,
                chargeTheme=ChargeAnimationTheme.RING,standbyTheme=StandbyAnimationTheme.HALO).save(context)}
            compose.onNodeWithText("设置").performClick()
            compose.onNodeWithText("Android Auto").performScrollTo().performClick()
            compose.onNodeWithTag("aa-instrument-config").assertExists()
            compose.onNodeWithTag("aa-animation-config").assertExists()
            val instrumentTab=compose.onNodeWithTag("aa-instrument-config").assertIsSelected()
            val animationTab=compose.onNodeWithTag("aa-animation-config").assertIsNotSelected()
            val left=instrumentTab.fetchSemanticsNode().boundsInRoot
            val right=animationTab.fetchSemanticsNode().boundsInRoot
            assertEquals(left.top,right.top,1f)
            assertEquals(left.width,right.width,1f)
            assertTrue(left.right<=right.left)
            compose.onNodeWithTag("aa-display-options").assertExists()
            compose.onNodeWithTag("aa-battery-engine").assertExists()
            compose.onNodeWithTag("aa-animation-settings").assertDoesNotExist()
            animationTab.performClick().assertIsSelected()
            compose.onNodeWithTag("aa-display-options").assertDoesNotExist()
            compose.onNodeWithTag("aa-animation-settings").assertExists()
            compose.onNodeWithTag("aa-animation-preview").assertExists()
            compose.onNodeWithTag("aa-enable-boot").performScrollTo().assertIsDisplayed().performClick().assertIsOff()
            compose.onNodeWithTag("aa-standby-FX").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-standby-DIGITAL").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-scene-BOOT").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-boot-replay").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("aa-animation-preview").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"开机"))
            val aaBefore=AutoWake.diagnostics.value
            try{
                compose.runOnIdle{AutoWake.diagnostics.value=aaBefore.copy(projection="CONNECTED",carConnected=true)}
                compose.onNodeWithTag("aa-preview-paused").assertExists()
                compose.onNodeWithTag("aa-boot-replay").assertIsNotEnabled()
            }finally{compose.runOnIdle{AutoWake.diagnostics.value=aaBefore}}
            compose.onNodeWithTag("aa-group-charge").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-scene-CHARGING").assertIsSelected()
            compose.onNodeWithTag("aa-preview-split").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-preview-day").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithText("预览尺寸").performScrollTo().performClick()
            compose.onNodeWithText("800×480").performClick()
            val preview=compose.onNodeWithTag("aa-animation-preview")
            preview.performScrollTo()
            waitRendered()
            val ring=preview.captureToImage().toPixelMap()
            compose.onNodeWithTag("aa-charge-MATRIX").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            preview.performScrollTo()
            waitRendered()
            val matrix=preview.captureToImage().toPixelMap()
            assertEquals(ring.width,matrix.width)
            assertEquals(ring.height,matrix.height)
            var changed=0
            for(y in 0 until ring.height step 3)for(x in 0 until ring.width step 3)if(ring[x,y]!=matrix[x,y])changed++
            assertTrue("Theme change must immediately change the real preview",changed>20)
            listOf("PAUSED" to "暂停","AWAITING" to "待确认","COMPLETE" to "充满").forEach{(tag,label)->
                compose.onNodeWithTag("aa-scene-"+tag).performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
                preview.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,label))
            }
            compose.runOnIdle{
                val after=SurfaceAnimationOptions.read(context)
                assertFalse(after.boot)
                assertEquals(StandbyAnimationTheme.DIGITAL,after.standbyTheme)
                assertEquals(ChargeAnimationTheme.MATRIX,after.chargeTheme)
                assertEquals(SurfaceAnimationRate.STATIC,after.rate)
                assertEquals(ordinaryBefore,SurfaceOptions.read(context))
            }
            compose.onNodeWithTag("aa-instrument-config").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-animation-settings").assertDoesNotExist()
            compose.onNodeWithTag("aa-animation-preview").assertDoesNotExist()
            compose.onNodeWithTag("aa-display-options").assertExists()
            compose.onNodeWithTag("aa-animation-config").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-scene-COMPLETE").assertIsSelected()
            compose.runOnIdle{compose.activity.onBackPressedDispatcher.onBackPressed()}
            compose.onNodeWithText("Android Auto").assertExists()
        }finally{compose.runOnIdle{before.save(context)}}
    }

    @Test fun deviceEntryUsesSameTwoCardsAndReturnsToDevice(){
        compose.onNodeWithText("设备").performClick()
        compose.onNodeWithTag("device-aa-settings").performScrollTo().performClick()
        compose.onNodeWithTag("aa-instrument-config").assertExists()
        compose.onNodeWithTag("aa-animation-config").assertExists()
        compose.runOnIdle{compose.activity.onBackPressedDispatcher.onBackPressed()}
        compose.onNodeWithTag("device-aa-settings").assertExists()
    }

    private fun openAnimation(){
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("Android Auto").performScrollTo().performClick()
        compose.onNodeWithTag("aa-animation-config").performClick().assertIsSelected()
    }

    private fun waitRendered(){
        compose.waitUntil(8_000L){compose.onAllNodesWithTag("aa-preview-rendered",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
    }

    private fun themePixels(tag:String):androidx.compose.ui.graphics.PixelMap{
        compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        compose.waitUntil(8_000L){compose.onAllNodesWithTag(tag+"-image",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
        return compose.onNodeWithTag(tag+"-image",useUnmergedTree=true).captureToImage().toPixelMap()
    }

    private fun changed(a:androidx.compose.ui.graphics.PixelMap,b:androidx.compose.ui.graphics.PixelMap):Int{
        assertEquals(a.width,b.width);assertEquals(a.height,b.height)
        var n=0
        for(y in 0 until a.height step 3)for(x in 0 until a.width step 3)if(a[x,y]!=b[x,y])n++
        return n
    }

    @Test fun connectedFxAndRingAreStaticCorrectAndResponsive(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val before=SurfaceAnimationOptions.read(c)
        val wake=AutoWake.diagnostics.value
        try{
            compose.runOnIdle{
                before.copy(rate=SurfaceAnimationRate.STATIC,standbyTheme=StandbyAnimationTheme.FX,chargeTheme=ChargeAnimationTheme.RING).save(c)
                AutoWake.diagnostics.value=wake.copy(projection="CONNECTED",carConnected=true)
            }
            openAnimation()
            compose.onNodeWithTag("aa-preview-paused").assertExists()
            // A connected phone must still show the FX artwork, not HALO.
            // Actual card raster is checked against the disconnected same-theme still.
            for(layout in listOf("wide","split")){
                compose.onNodeWithTag("aa-preview-"+layout).performScrollTo().performClick().assertIsSelected()
                val online=themePixels("aa-standby-FX")
                val halo=themePixels("aa-standby-HALO")
                assertTrue(changed(online,halo)>20)
                compose.onNodeWithTag("aa-animation-preview").performScrollTo()
                waitRendered()
                compose.onNodeWithTag("aa-preview-motion").assertTextEquals("车机连接中 · 静态预览")
                val connectedMain=compose.onNodeWithTag("aa-animation-preview").captureToImage().toPixelMap()
                compose.runOnIdle{AutoWake.diagnostics.value=wake.copy(projection="DISCONNECTED",carConnected=false)}
                assertEquals(0,changed(online,themePixels("aa-standby-FX")))
                compose.onNodeWithTag("aa-animation-preview").performScrollTo()
                waitRendered()
                val disconnectedMain=compose.onNodeWithTag("aa-animation-preview").captureToImage().toPixelMap()
                assertEquals(0,changed(connectedMain,disconnectedMain))
                compose.runOnIdle{AutoWake.diagnostics.value=wake.copy(projection="CONNECTED",carConnected=true)}
            }
            // Both layouts retain equal card width including the fifth FX theme.
            val fx=compose.onNodeWithTag("aa-standby-FX").performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val halo=compose.onNodeWithTag("aa-standby-HALO").performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(fx.width>10f)
            assertEquals(halo.width,fx.width,1f)
            compose.onNodeWithTag("aa-group-charge").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-preview-day").performScrollTo().performClick().assertIsSelected()
            // RC9 attempt 1 timed out waiting for LIQUID's image after the
            // preceding RING screenshot. Current tab stills must all be ready
            // without depending on the scroll visibility of each image box.
            compose.waitUntil(8_000L){
                ChargeAnimationTheme.entries.all{theme->
                    compose.onAllNodesWithTag("aa-charge-"+theme.name+"-image",useUnmergedTree=true).fetchSemanticsNodes().size==1
                }
            }
            val ring=themePixels("aa-charge-RING")
            val liquid=themePixels("aa-charge-LIQUID")
            assertTrue(changed(ring,liquid)>20)
            compose.onNodeWithTag("aa-scene-PAUSED").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-animation-preview").performScrollTo()
            waitRendered()
            compose.onNodeWithTag("aa-preview-motion").assertTextEquals("车机连接中 · 静态预览")
            assertEquals(ChargeAnimationTheme.RING,SurfaceAnimationOptions.read(c).chargeTheme)
            compose.onNodeWithTag("aa-preview-copy-diagnostics").performScrollTo().performClick()
            compose.runOnIdle{
                val report=c.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text.toString()
                assertTrue(report.contains("MotoDash 手机动画预览"))
                assertTrue(report.contains("当前=")&&report.contains("FPS=")&&report.contains("任务="))
            }
        }finally{compose.runOnIdle{before.save(c);AutoWake.diagnostics.value=wake}}
    }

    @Test fun currentPreviewStopsOutsideViewportAndPhoneAndSurvivesRapidSelection(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val before=SurfaceAnimationOptions.read(c)
        val wake=AutoWake.diagnostics.value
        val phone=MonitorService.phoneVisible.value
        try{
            compose.runOnIdle{
                before.copy(rate=SurfaceAnimationRate.STATIC,standbyTheme=StandbyAnimationTheme.DIGITAL).save(c)
                AutoWake.diagnostics.value=wake.copy(projection="DISCONNECTED",carConnected=false)
            }
            openAnimation()
            // Rapidly supersede pending thumbnails/raster without waiting for their workers.
            listOf("aa-standby-FX","aa-preview-split","aa-preview-day","aa-preview-wide","aa-preview-night","aa-standby-DIGITAL","aa-preview-split")
                .forEach{tag->compose.onNodeWithTag(tag).performScrollTo().performClick().assertIsSelected()}
            val preview=compose.onNodeWithTag("aa-animation-preview")
            preview.performScrollTo()
            waitRendered()
            compose.onNodeWithTag("aa-rate-STANDARD").performScrollTo().performClick().assertIsSelected()
            preview.performScrollTo()
            waitRendered()
            compose.onNodeWithTag("aa-preview-motion").assertTextContains("动态预览",substring=true)
            compose.onNodeWithTag("aa-animation-settings").performScrollTo()
            compose.waitUntil(4_000L){compose.onAllNodesWithTag("aa-preview-rendered",useUnmergedTree=true).fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithTag("aa-preview-motion").assertTextEquals("预览移出可见区域 · 已暂停")
            preview.performScrollTo()
            waitRendered()
            compose.onNodeWithTag("aa-preview-motion").assertTextContains("动态预览",substring=true)
            compose.runOnIdle{MonitorService.phoneVisible.value=false}
            compose.waitUntil(4_000L){compose.onAllNodesWithTag("aa-preview-rendered",useUnmergedTree=true).fetchSemanticsNodes().isEmpty()}
            compose.onNodeWithTag("aa-preview-motion").assertTextEquals("手机预览已暂停")
            compose.runOnIdle{MonitorService.phoneVisible.value=true}
            waitRendered()
            compose.onNodeWithTag("aa-preview-motion").assertTextContains("动态预览",substring=true)
            compose.onNodeWithTag("aa-instrument-config").performScrollTo().performClick()
            compose.onNodeWithTag("aa-animation-preview").assertDoesNotExist()
        }finally{compose.runOnIdle{before.save(c);AutoWake.diagnostics.value=wake;MonitorService.phoneVisible.value=phone}}
    }

    @Test fun previewFixturesDoNotInventEtaForPausedOrUnknown(){
        val wall=1767168000000L
        val o=SurfaceAnimationOptions()
        val active=SurfaceAnimationPreviewSample.frame(SurfaceAnimationScene.CHARGING,o,900,wall)
        assertEquals(208,active.etaMinutes)
        assertTrue(active.liveData)
        for(scene in listOf(SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.AWAITING,SurfaceAnimationScene.COMPLETE)){
            val frame=SurfaceAnimationPreviewSample.frame(scene,o,900,wall)
            assertNull(frame.etaMinutes)
            assertNull(frame.finishWall)
            assertFalse(frame.movingArt)
            if(scene==SurfaceAnimationScene.AWAITING){
                assertFalse(frame.liveData)
                val snapshot=SurfaceAnimationPreviewSample.snapshot(scene,true,wall)
                assertNull(snapshot.power);assertNull(snapshot.voltage)
                assertNotNull(snapshot.capacitySnapshotAt)
            }
        }
        for(wide in listOf(true,false))for(size in 0..4){
            val g=SurfaceSettingsGeometry.resolve(wide,size,null,true,true)
            assertEquals(wide,requireNotNull(g.viewport()).wide)
            val bounded=SurfaceAnimationPreviewRaster.from(g)
            assertTrue(bounded.width<=1280&&bounded.height<=720)
            assertEquals(wide,bounded.viewport.wide)
        }
        val pacing=AnimationPreviewPacing()
        assertEquals(0,pacing.observe(51,50));assertEquals(0,pacing.observe(51,50))
        assertEquals(0,pacing.observe(40,50)) // isolated late frames don't degrade
        repeat(3){pacing.observe(51,50)}
        assertEquals(1,pacing.tier);assertEquals(100L,pacing.interval(50))
        repeat(3){pacing.observe(101,100)}
        assertEquals(2,pacing.tier);assertEquals(200L,pacing.interval(50))
        repeat(3){pacing.observe(201,200)}
        assertTrue(pacing.static)
        val big=SurfaceGeometry.sample(true,2560,1440,320)
        val bounded=SurfaceAnimationPreviewRaster.from(big)
        assertEquals(1280,bounded.width);assertEquals(720,bounded.height)
        assertEquals(requireNotNull(big.viewport()).crop.width/2,bounded.viewport.crop.width)
        assertEquals(requireNotNull(big.viewport()).mode,bounded.viewport.mode)
    }
}
