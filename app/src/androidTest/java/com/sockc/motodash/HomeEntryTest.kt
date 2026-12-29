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
    @Test fun liveCurvesBelongToHomeAndSwitchRetainsViewSettings(){
        compose.onNodeWithTag("home-live-curves").performScrollTo().performClick()
        compose.onNodeWithTag("home-monitor-title").assertTextEquals("实时曲线")
        compose.onNodeWithTag("home-live-curves-content").assertExists()
        compose.onNodeWithTag("home-notice-center").assertDoesNotExist()
        compose.onNodeWithText("5 分钟").performScrollTo().performClick()
        compose.onNodeWithText("5 分钟").assertIsSelected()
        compose.onNodeWithText("暂停").performScrollTo().performClick()
        compose.onNodeWithText("已暂停查看").assertExists()
        compose.onNodeWithTag("home-monitor-switch").performScrollTo().performClick()
        compose.onNodeWithTag("home-monitor-title").assertTextEquals("实时仪表")
        compose.onNodeWithTag("home-live-curves-content").assertDoesNotExist()
        compose.onNodeWithTag("home-monitor-switch").performScrollTo().performClick()
        compose.onNodeWithTag("home-monitor-title").assertTextEquals("实时曲线")
        compose.onNodeWithText("5 分钟").assertIsSelected()
        compose.onNodeWithText("已暂停查看").assertExists()
        compose.runOnUiThread{compose.activity.onBackPressedDispatcher.onBackPressed()}
        compose.onNodeWithTag("home-live-curves").assertExists()
        compose.onNodeWithText("统计").performClick()
        compose.onNodeWithTag("statistics-history-content").assertExists()
        compose.onNodeWithTag("home-live-curves-content").assertDoesNotExist()
        compose.onNodeWithText("实时曲线").assertDoesNotExist()
        compose.waitUntil(10000){compose.onAllNodesWithText("出行与能耗统计").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("出行与能耗统计").assertExists()
    }
}
