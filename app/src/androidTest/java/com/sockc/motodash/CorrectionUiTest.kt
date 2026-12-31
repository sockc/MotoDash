package com.sockc.motodash
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class CorrectionUiTest{
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    @Test fun existingIndependentCalculationIsReachableFromAaSettings(){
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("Android Auto").performScrollTo().performClick()
        compose.onNodeWithTag("aa-instrument-config").performScrollTo().performClick()
        compose.onNodeWithTag("aa-battery-engine").performScrollTo().performClick()
        compose.onNodeWithText("Dash 剩余估算").assertExists()
        compose.onNodeWithText("BMS 原始剩余").assertExists()
    }
}
