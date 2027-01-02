package com.sockc.motodash
import android.content.res.Configuration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VehicleFullscreenUiTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    @Test fun doubleTapEntersLandscapeAndExitRestoresHome(){
        val previous=compose.activity.requestedOrientation
        try {
            compose.waitUntil(15000){compose.onAllNodesWithTag("home-vehicle-fullscreen-entry",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("home-vehicle-fullscreen-entry",useUnmergedTree=true).performScrollTo().performTouchInput{doubleClick(center)}
            compose.waitUntil(20000){compose.activity.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE&&compose.onAllNodesWithTag("vehicle-fullscreen").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("vehicle-fullscreen-speed").assertIsDisplayed()
            compose.onNodeWithTag("vehicle-fullscreen-soc").assertIsDisplayed()
            // A disconnected fixture must never animate wheels.
            compose.onNodeWithTag("vehicle-fullscreen-wheel-motion").assertDoesNotExist()
            compose.onNodeWithTag("vehicle-fullscreen-exit").assertIsDisplayed().performClick()
            compose.waitUntil(20000){compose.activity.requestedOrientation==previous&&compose.onAllNodesWithTag("smart-home-fixed-header").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("vehicle-fullscreen").assertDoesNotExist()
            assertEquals(previous,compose.activity.requestedOrientation)
        } finally {
            compose.runOnUiThread{compose.activity.requestedOrientation=previous}
        }
    }
}
