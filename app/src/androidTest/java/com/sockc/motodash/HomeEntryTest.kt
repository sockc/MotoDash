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
        compose.onNodeWithTag("home-notice-center").assertIsDisplayed().performClick()
        compose.onNodeWithText("通知中心").assertIsDisplayed()
        compose.onNodeWithTag("notice-alarm-history").assertIsDisplayed().assertTextEquals("报警历史").performClick()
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
    @Test fun smartHomeHeaderRemainsFixedAndSettingsReturnToHome(){
        compose.onNodeWithTag("smart-home-scroll").performTouchInput{swipeUp()}
        compose.onNodeWithTag("smart-home-fixed-header").assertIsDisplayed()
        compose.onNodeWithTag("home-layout").assertIsDisplayed().performClick()
        compose.onNodeWithTag("smart-home-layout-settings").assertExists()
        compose.runOnUiThread{compose.activity.onBackPressedDispatcher.onBackPressed()}
        compose.onNodeWithTag("smart-home-fixed-header").assertIsDisplayed()
        compose.onNodeWithTag("home-layout").performClick()
        compose.onNodeWithTag("home-layout-back").performClick()
        compose.onNodeWithTag("home-notice-center").assertIsDisplayed()
    }
    @Test fun realHomeSurvivesLandscapeAndReturnsToPortrait(){
        val initial=compose.activity.requestedOrientation
        try{
            compose.runOnUiThread{compose.activity.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
            compose.waitUntil(15000){compose.activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE}
            compose.onNodeWithTag("smart-home-fixed-header").assertIsDisplayed()
            compose.onNodeWithTag("home-layout").assertIsDisplayed()
            compose.onNodeWithTag("home-notice-center").performClick()
            compose.onNodeWithText("通知中心").assertIsDisplayed()
            compose.runOnUiThread{compose.activity.onBackPressedDispatcher.onBackPressed()}
            compose.onNodeWithTag("smart-home-fixed-header").assertIsDisplayed()
        }finally{
            compose.runOnUiThread{compose.activity.requestedOrientation=initial}
        }
    }
    @Test fun realStatsAndChargeHeadersUseIndependentCalendarScopes(){
        val today=java.time.LocalDate.now()
        val month=java.time.YearMonth.from(today)
        compose.onNodeWithText("统计").performClick()
        compose.waitUntil(10000){runCatching{compose.onNodeWithTag("history-date").assertIsEnabled()}.isSuccess}
        compose.onNodeWithTag("history-filter").assertDoesNotExist()
        compose.onNodeWithTag("history-date").assertTextEquals(today.toString()).performClick()
        compose.onNodeWithTag("calendar-mode-month").performClick()
        compose.onNodeWithTag("calendar-month-"+month).performScrollTo().performClick()
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithTag("history-date").assertTextEquals(month.toString())
        compose.onNodeWithText("电池").performClick()
        compose.onNodeWithTag("battery-tab-1").performTouchInput{click()}
        compose.waitUntil(10000){runCatching{compose.onNodeWithTag("history-date").assertIsEnabled()}.isSuccess}
        compose.onNodeWithTag("history-date").assertTextEquals(today.toString()).performClick()
        compose.onNodeWithTag("calendar-mode-all").performClick()
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithTag("history-date").assertTextEquals("全部日期")
        compose.onNodeWithTag("history-date-prev").assertIsNotEnabled()
        compose.onNodeWithTag("history-date-next").assertIsNotEnabled()
        compose.onNodeWithText("统计").performClick()
        compose.onNodeWithTag("history-date").assertTextEquals(month.toString())
        compose.onNodeWithText("电池").performClick()
        compose.onNodeWithTag("history-date").assertTextEquals("全部日期")
    }
}
