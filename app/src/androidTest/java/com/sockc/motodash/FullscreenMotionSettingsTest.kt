package com.sockc.motodash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FullscreenMotionSettingsTest {
    @get:Rule val compose=createComposeRule()

    @Test fun controlsPersistPerVehicleAndDemoDoesNotPersistModeOrSpeed(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=HomeAppearanceStore.prefs(c)
        val a=AssetId.new()
        val b=AssetId.new()
        val scopeA=HomeAppearanceStore.scope(a)
        val scopeB=HomeAppearanceStore.scope(b)
        val vehicle=mutableStateOf(a)
        try{
            // Use AA=true to stop the pre-existing *home* ring preview; fullscreen
            // preferences and demo remain independent of this AA presentation flag.
            compose.setContent{
                MaterialTheme{
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                        HomeVehicleAppearanceSettings(vehicle.value,"测试车辆",true)
                    }
                }
            }
            compose.onNodeWithTag("fullscreen-animation-enabled").performScrollTo().assertIsOn()
            compose.onNodeWithTag("fullscreen-animation-enabled").performClick().assertIsOff()
            compose.onNodeWithTag("fullscreen-background").performScrollTo().performClick().assertIsOff()
            compose.onNodeWithTag("fullscreen-wheels").performScrollTo().performClick().assertIsOff()
            compose.onNodeWithTag("fullscreen-intensity-35").performScrollTo().performClick().assertIsSelected()
            compose.onNodeWithTag("fullscreen-animation-diagnostics").performScrollTo().performClick()
            compose.onNodeWithTag("fullscreen-animation-diagnostics-result").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("fullscreen-quality-ECONOMY").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("fullscreen-theme-LIGHT").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            val saved=HomeAppearanceStore.read(prefs,scopeA).fullscreen
            assertEquals(35,saved.intensity)
            assertFalse(saved.enabled)
            assertFalse(saved.background)
            assertFalse(saved.wheels)
            assertEquals(FullscreenMotionQuality.ECONOMY,saved.quality)
            assertEquals(FullscreenDisplayTheme.LIGHT,saved.theme)
            listOf(0,10,30,50,80).forEach{preset->
                compose.onNodeWithTag("fullscreen-demo-speed-$preset").performScrollTo().assertIsDisplayed()
                    .performClick().assertIsSelected()
            }
            compose.runOnIdle{assertEquals(saved,HomeAppearanceStore.read(prefs,scopeA).fullscreen)}
            compose.onNodeWithTag("fullscreen-demo-CHARGING").performScrollTo().assertIsDisplayed().performClick().assertIsSelected()
            compose.onNodeWithTag("fullscreen-motion-demo").assertExists()
            compose.runOnIdle{
                assertEquals(saved,HomeAppearanceStore.read(prefs,scopeA).fullscreen)
                vehicle.value=b
            }
            compose.onNodeWithTag("fullscreen-animation-enabled").performScrollTo().assertIsOn()
            compose.onNodeWithTag("fullscreen-background").performScrollTo().assertIsOn()
            compose.onNodeWithTag("fullscreen-quality-STANDARD").performScrollTo().assertIsSelected()
            compose.runOnIdle{
                assertEquals(FullscreenMotionOptions(),HomeAppearanceStore.read(prefs,scopeB).fullscreen)
                vehicle.value=a
            }
            compose.onNodeWithTag("fullscreen-animation-enabled").performScrollTo().assertIsOff()
            compose.onNodeWithTag("fullscreen-reset").performScrollTo().performClick()
            assertEquals(FullscreenMotionOptions(),HomeAppearanceStore.read(prefs,scopeA).fullscreen)
        }finally{
            prefs.edit().remove(HomeAppearanceStore.profileKey(scopeA)).remove(HomeAppearanceStore.profileKey(scopeB)).commit()
        }
    }
}
