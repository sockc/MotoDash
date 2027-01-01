package com.sockc.motodash
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HomeOverviewTest{
    @get:Rule val compose=createComposeRule()
    @Test fun offlineSnapshotNeverSignalsOnlineAndHistoricEventsStayInNoticeCenter(){
        val b=Battery(77.37,0.2,72,135.0,97.1,15,listOf(3866,3870),listOf(15),16,15,0L,0L,0,1,1)
        val focus=EventFocus.of("pack",1000L,"SOC/Ah 跳变")
        var event:EventFocus?=null
        var bell=0
        var device=0
        var instrument=0
        var curves=0
        compose.setContent{
            MaterialTheme{
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                    HomeOverviewContent(HomeData(d=Dashboard(status="离车休眠",reminders=setOf(Reminder.DELTA)),pack="pack",snapshot=OfflineBattery(b,2000L),
                        display=BatteryDisplay(97.1,135.0,72.0,2000L,"BMS 参考",false,BatteryConfidence.LOW,true),range=168.0,history=SessionHistory(loaded=true)),
                        listOf(HomeNotice("SOC/Ah 跳变","剩余变化 3.528 Ah",MetricTone.MUTED,focus)),true,false,
                        {device++},{},{},{},{},{bell++},{instrument++},{},{event=it},onCurves={curves++})
                }
            }
        }
        compose.onNodeWithTag("home-connection-vehicle").assertExists()
        compose.onNodeWithTag("home-connection-bms").assertExists()
        compose.onNodeWithTag("home-connection-aa").assertExists()
        compose.onNodeWithText("BMS 连接异常").assertDoesNotExist()
        compose.onNodeWithText("离线 · 当前异常未知").assertDoesNotExist()
        compose.onNodeWithText("离线待机").assertDoesNotExist()
        compose.onNodeWithText("智能唤醒",substring=true).assertDoesNotExist()
        compose.onNodeWithText("上次电压").assertDoesNotExist()
        compose.onNodeWithText("上次电量").assertDoesNotExist()
        compose.onNodeWithTag("home-hud-soc").assertExists()
        compose.onNodeWithText("电池历史快照").assertDoesNotExist()
        compose.onNodeWithText("总电压").assertExists()
        compose.onNodeWithText("77.4 V").assertExists()
        compose.onNodeWithText("电芯压差提醒").assertDoesNotExist()
        compose.onNodeWithText("SOC/Ah 跳变").assertDoesNotExist()
        compose.onNodeWithTag("home-alerts").assertDoesNotExist()
        compose.runOnIdle{assertNull(event)}
        compose.onNodeWithTag("home-notice-center").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,bell)}
        compose.onNodeWithTag("home-device-status").performScrollTo().performClick()
        compose.onNodeWithTag("home-vehicle-add").assertExists()
        compose.runOnIdle{assertEquals(0,device)}
        compose.onNodeWithTag("home-vehicle-management").performClick()
        compose.runOnIdle{assertEquals(1,device)}
        compose.onNodeWithTag("home-connection-aa").performClick()
        compose.runOnIdle{assertEquals(2,device)}
        compose.onNodeWithTag("home-instrument").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,instrument)}
        compose.onNodeWithTag("home-live-curves").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,curves)}
    }
    @Test fun safetyWarningsCannotBeHiddenEvenWithAllModulesOff(){
        val b=Battery(80.0,0.2,75,135.0,101.0,16,listOf(4000,4005),listOf(14),15,14,2L,16L,0,1,1)
        var alarms=0
        compose.setContent{
            MaterialTheme{Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                HomeOverviewContent(HomeData(d=Dashboard(reminders=setOf(Reminder.DELTA)),pack="pack",battery=b),emptyList(),true,false,
                    {},{},{},{},{},{alarms++},{},{},{},scene=SmartHomeScene.RIDING,
                    layout=SmartHomeLayout(hidden=SmartHomeModule.entries.toSet()))
            }}
        }
        compose.onNodeWithTag("home-alerts").assertExists()
        compose.onNodeWithTag("home-battery").assertDoesNotExist()
        compose.onNodeWithTag("home-vehicle-hud").assertExists()
        compose.onNodeWithText("电芯压差提醒").assertExists().performClick()
        compose.runOnIdle{assertEquals(1,alarms)}
    }
}
