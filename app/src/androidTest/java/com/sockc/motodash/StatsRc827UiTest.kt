package com.sockc.motodash

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class StatsRc827UiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun tabsSwitch() {
        compose.setContent {
            MaterialTheme {
                var index by remember { mutableIntStateOf(0) }
                Column {
                    StatsSectionTabs(listOf("概览","行程","能耗","趋势"),index,"stats"){index=it}
                    androidx.compose.material3.Text("section="+index)
                }
            }
        }
        (0..3).forEach{ i->
            compose.onNodeWithTag("stats-tab-$i").performClick()
            compose.onNodeWithText("section=$i").assertExists()
        }
    }
    @Test fun chartZoomAndReset() {
        val trace=HistoryTrace(listOf(HistoryDot(1000,1.0),HistoryDot(3000,2.0),HistoryDot(9000,4.0,true)),3,1)
        compose.setContent { MaterialTheme {
            HistoryChart("速度","km/h",1,trace,HistoryWindow(1000,11000),null,{})
        } }
        compose.onNodeWithTag("chart-fullscreen").assertIsDisplayed().performTouchInput{click()}
        compose.waitUntil(5000){compose.onAllNodesWithTag("chart-zoom-dialog",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("chart-zoom-dialog",useUnmergedTree=true).assertExists()
        compose.onNodeWithTag("chart-zoom-out").assertIsNotEnabled()
        compose.onNodeWithTag("chart-zoom-in").performClick()
        compose.onNodeWithTag("chart-zoom-out").assertIsEnabled()
        compose.onNodeWithTag("chart-zoom-reset").performClick()
        compose.onNodeWithTag("chart-zoom-out").assertIsNotEnabled()
        compose.onNodeWithTag("chart-zoom-close").performClick()
        compose.waitUntil(5000){compose.onAllNodesWithTag("chart-zoom-dialog",useUnmergedTree=true).fetchSemanticsNodes().isEmpty()}
        compose.onNodeWithTag("chart-zoom-dialog",useUnmergedTree=true).assertDoesNotExist()
        compose.onNodeWithTag("chart-fullscreen").assertExists()
    }
}

/** Verify the production phone navigation, not only the standalone tab component. */
class StatsRc827NavigationTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    @Test fun realStatsPageFourTabsKeepDateHeader(){
        compose.onNodeWithText("统计").performClick()
        compose.onNodeWithTag("statistics-history-content").assertExists()
        compose.onNodeWithTag("stats-tabs").assertIsDisplayed()
        compose.waitUntil(10000){compose.onAllNodesWithText("出行与能耗统计").fetchSemanticsNodes().isNotEmpty()}
        val labels=listOf("概览","行程","能耗","趋势")
        labels.forEachIndexed{i,label->
            compose.onNodeWithTag("stats-tab-$i").assertIsDisplayed().performClick()
            compose.onNodeWithTag("stats-tab-$i").assertIsSelected()
            compose.onNodeWithText(label).assertExists()
            compose.onNodeWithTag("history-date").assertIsDisplayed()
        }
        compose.onNodeWithTag("stats-tab-0").performClick()
        compose.onNodeWithTag("stats-tab-0").assertIsSelected()
    }
}
