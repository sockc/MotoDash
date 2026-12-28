package com.sockc.motodash
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class HomeEntryTest{
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    @Test fun realActivityOpensHomeInstrumentAndExistingAlarmHistory(){
        compose.onNodeWithTag("home-notice-center").assertExists()
        compose.onNodeWithTag("home-instrument").performScrollTo().performClick()
        compose.onNodeWithText("实时仪表").assertIsDisplayed()
        compose.onNodeWithTag("home-notice-center").assertDoesNotExist()
        compose.onNodeWithText("‹ 首页").performClick()
        compose.onNodeWithTag("home-notice-center").performScrollTo().performClick()
        compose.onNodeWithText("通知中心").assertIsDisplayed()
        compose.onNodeWithText("查看原始报警历史").performClick()
        compose.onNodeWithTag("battery-log-1").assertIsSelected()
    }
}
