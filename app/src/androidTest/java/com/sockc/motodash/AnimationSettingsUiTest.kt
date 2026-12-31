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
            val aaBefore=MonitorService.data.value.aaConnected
            try{
                compose.runOnIdle{MonitorService.data.value=MonitorService.data.value.copy(aaConnected=true)}
                compose.onNodeWithTag("aa-preview-paused").assertExists()
                compose.onNodeWithTag("aa-boot-replay").assertIsNotEnabled()
            }finally{compose.runOnIdle{MonitorService.data.value=MonitorService.data.value.copy(aaConnected=aaBefore)}}
            compose.onNodeWithTag("aa-group-charge").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-scene-CHARGING").assertIsSelected()
            compose.onNodeWithTag("aa-preview-split").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("aa-preview-day").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithText("预览尺寸").performScrollTo().performClick()
            compose.onNodeWithText("800×480").performClick()
            val preview=compose.onNodeWithTag("aa-animation-preview")
            preview.performScrollTo()
            val ring=preview.captureToImage().toPixelMap()
            compose.onNodeWithTag("aa-charge-MATRIX").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            preview.performScrollTo()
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
        }
    }
}
