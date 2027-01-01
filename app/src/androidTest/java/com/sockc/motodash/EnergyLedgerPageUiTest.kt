package com.sockc.motodash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test

/** UI-only isolated view; no monitor, BMS, vendor transport or real records. */
class EnergyLedgerPageUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun lifetimeRecordedAndReconciliationAreSeparateInBothThemes(){
        var day by mutableStateOf(false)
        val board=Battery(80.0,0.0,50,135.0,67.5,0,listOf(4000),emptyList(),20,20,0L,0L,0,0,0,
            counters=BmsCounters(chargeAh=125.0,dischargeAh=130.0))
        val controls=PanelControls()
        compose.setContent{
            DashTheme(RidePreferences(day=day)){
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                    BatteryEnergyPanel("preview",board,false,123456L,emptyList(),null,null,true,emptyMap(),emptyMap(),controls,
                        assetMode=true,assetHistory=null,battery=null)
                }
            }
        }
        repeat(2){
            compose.onNodeWithTag("energy-lifetime").assertExists()
            compose.onNodeWithText("BMS 自身累计").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("125.000 Ah").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("累计充入电能").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("energy-recorded").assertExists()
            compose.onNodeWithText("MotoDash 已记录会话").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("energy-reconciliation").assertExists()
            compose.onNodeWithText("RC6 能量核对与补偿").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("尚无有效核对区间，历史会话不受影响。").performScrollTo().assertIsDisplayed()
            compose.runOnIdle{day=true}
        }
    }
    @Test fun recentAndHistoricalChargingUseOneListAndHistoryIsNotAlwaysOpen(){
        fun charge(id:String,start:Long)=SessionRecord(id,"preview",SessionKind.CHARGE,start,start+60_000,
            seconds=60.0,chargeAh=2.0,chargeWh=150.0,startSoc=40,endSoc=42,maxDelta=3,maxTemp=21)
        val older=charge("ui-test-older",1767283200000L)
        val recent=charge("ui-test-recent",1767456000000L)
        val records=listOf(older,recent)
        val snapshot=AssetHistorySnapshot(AssetHistoryIndex(emptyMap(),emptyMap()),records)
        val filter=HistoryFilterState(HistoryDateSelection.all())
        val controls=PanelControls()
        compose.setContent{
            DashTheme(RidePreferences()){
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                    SessionPanel(SessionHistory(records,true),records,null,null,true,snapshot,
                        AssetHistoryFilter(),controls,filter,batteryCharge=true)
                }
            }
        }
        compose.waitUntil(10_000){compose.onAllNodesWithText("最近充电").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("最近充电").assertExists()
        compose.onNodeWithTag("history-date").assertDoesNotExist()
        compose.onAllNodesWithText("在线采样").assertCountEquals(1)
        compose.onNodeWithTag("battery-charge-history-toggle").performScrollTo().performClick()
        compose.onAllNodesWithText("在线采样").assertCountEquals(2)
        compose.onNodeWithTag("battery-charge-history-toggle").performScrollTo().performClick()
        compose.onAllNodesWithText("在线采样").assertCountEquals(1)
    }
}
