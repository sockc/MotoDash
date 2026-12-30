package com.sockc.motodash

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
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
        compose.onNodeWithTag("chart-fullscreen").performClick()
        compose.onNodeWithTag("chart-zoom-dialog").assertExists()
        compose.onNodeWithTag("chart-zoom-out").assertIsNotEnabled()
        compose.onNodeWithTag("chart-zoom-in").performClick()
        compose.onNodeWithTag("chart-zoom-out").assertIsEnabled()
        compose.onNodeWithTag("chart-zoom-reset").performClick()
        compose.onNodeWithTag("chart-zoom-out").assertIsNotEnabled()
        compose.onNodeWithTag("chart-zoom-close").performClick()
        compose.onNodeWithTag("chart-zoom-dialog").assertDoesNotExist()
        compose.onNodeWithTag("chart-fullscreen").assertExists()
    }
}
