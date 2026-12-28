package com.sockc.motodash

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DeviceOverviewTest{
    @get:Rule val compose=createComposeRule()
    @Test fun cardsAndDiagnosticsPreserveConnectionAndNavigationCallbacks(){
        val address="AA:BB:CC:DD:EE:01"
        var connected:String?=null
        var scanCount=0
        var stopCount=0
        var vehicleAction=""
        var aaNavigation=0
        lateinit var setDashboard:(Dashboard)->Unit
        compose.setContent{
            var d by remember{mutableStateOf(Dashboard(status="离车休眠",chosen=address,antChannel=AntChannel.A))}
            SideEffect{setDashboard={d=it}}
            MaterialTheme{
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                    DeviceOverview(d,VehicleState(),d.status=="BMS 已连接",DashboardSettings(),{},
                        {scanCount++},{addr,channel->connected=addr;assertEquals(AntChannel.A,channel)},{stopCount++},{act,_->vehicleAction=act},0L,{aaNavigation++})
                }
            }
        }
        compose.onNodeWithTag("device-card-bms").assertExists()
        compose.onNodeWithTag("device-card-vehicle").assertExists()
        compose.onNodeWithTag("device-card-aa").assertExists()
        compose.onAllNodesWithText("蚂蚁 BMS").assertCountEquals(1)
        compose.onNodeWithText("连接上次设备").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(address,connected)}
        compose.onNodeWithText("扫描设备").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,scanCount)}
        compose.onNodeWithText("扫描并连接").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(VehicleProbeService.SCAN,vehicleAction)}
        compose.onNodeWithTag("device-aa-settings").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,aaNavigation)}
        compose.onNodeWithText("复制全部诊断").assertDoesNotExist()
        compose.onNodeWithTag("device-diagnostics").performScrollTo().performClick()
        compose.onNodeWithText("复制全部诊断").assertExists()
        compose.onNodeWithTag("diag-aa").performScrollTo().performClick()
        compose.onNodeWithText("复制全部车机诊断").assertExists()
        compose.onNodeWithTag("device-diagnostics").performScrollTo().performClick()
        compose.onNodeWithText("复制全部车机诊断").assertDoesNotExist()
        compose.runOnIdle{setDashboard(Dashboard(status="BMS 已连接",active=true,chosen=address,antChannel=AntChannel.A))}
        compose.onNodeWithText("断开监控").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,stopCount)}
    }
}
