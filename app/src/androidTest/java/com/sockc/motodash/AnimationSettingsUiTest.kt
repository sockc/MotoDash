package com.sockc.motodash

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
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
            compose.onNodeWithTag("aa-animation-settings").assertDoesNotExist()
            compose.onNodeWithTag("aa-instrument-config").performClick()
            compose.onNodeWithTag("aa-display-options").assertExists()
            compose.onNodeWithTag("aa-battery-engine").assertExists()
            compose.onNodeWithTag("aa-animation-settings").assertDoesNotExist()
            compose.runOnIdle{compose.activity.onBackPressedDispatcher.onBackPressed()}
            compose.onNodeWithTag("aa-animation-config").performClick()
            compose.onNodeWithTag("aa-animation-settings").assertExists()
            compose.onNodeWithTag("aa-animation-preview").assertExists()
            compose.onNodeWithTag("aa-enable-boot").performScrollTo().performClick()
            compose.onNodeWithTag("aa-standby-DIGITAL").performScrollTo().performClick()
            compose.onNodeWithTag("aa-scene-BOOT").performScrollTo().performClick()
            compose.onNodeWithTag("aa-boot-replay").assertExists()
            compose.onNodeWithTag("aa-group-charge").performScrollTo().performClick()
            compose.onNodeWithTag("aa-scene-CHARGING").assertExists()
            compose.onNodeWithTag("aa-preview-split").performScrollTo().performClick()
            compose.onNodeWithTag("aa-preview-day").performScrollTo().performClick()
            compose.onNodeWithText("预览尺寸").performScrollTo().performClick()
            compose.onNodeWithText("800×480").performClick()
            val preview=compose.onNodeWithTag("aa-animation-preview")
            preview.performScrollTo()
            val ring=preview.captureToImage().toPixelMap()
            compose.onNodeWithTag("aa-charge-MATRIX").performScrollTo().performClick()
            preview.performScrollTo()
            val matrix=preview.captureToImage().toPixelMap()
            assertEquals(ring.width,matrix.width)
            assertEquals(ring.height,matrix.height)
            var changed=0
            for(y in 0 until ring.height step 3)for(x in 0 until ring.width step 3)if(ring[x,y]!=matrix[x,y])changed++
            assertTrue("Theme change must immediately change the real preview",changed>20)
            compose.onNodeWithTag("aa-scene-PAUSED").performScrollTo().performClick()
            compose.onNodeWithTag("aa-scene-AWAITING").performScrollTo().performClick()
            compose.onNodeWithTag("aa-scene-COMPLETE").performScrollTo().performClick()
            compose.runOnIdle{
                val after=SurfaceAnimationOptions.read(context)
                assertFalse(after.boot)
                assertEquals(StandbyAnimationTheme.DIGITAL,after.standbyTheme)
                assertEquals(ChargeAnimationTheme.MATRIX,after.chargeTheme)
                assertEquals(SurfaceAnimationRate.STATIC,after.rate)
                assertEquals(ordinaryBefore,SurfaceOptions.read(context))
                compose.activity.onBackPressedDispatcher.onBackPressed()
            }
            compose.onNodeWithTag("aa-instrument-config").assertExists()
            compose.onNodeWithTag("aa-animation-config").assertExists()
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
