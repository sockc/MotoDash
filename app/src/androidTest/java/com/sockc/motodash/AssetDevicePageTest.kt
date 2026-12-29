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
class AssetDevicePageTest{
    @get:Rule val compose=createComposeRule()
    @Test fun parkedAndActivePanelSeparateViewingFromMutation(){
        val v=VehicleAsset(name="FX",createdAt=1000)
        val a=BatteryAsset(name="主电池",createdAt=1000)
        val b=BatteryAsset(name="备用电池",createdAt=1000)
        val catalog=AssetCatalog(listOf(v),listOf(a,b),emptyList(),listOf(BatteryInstallation(vehicle=v.id,battery=a.id,from=2000)),emptyList(),AssetSelection(v.id,a.id,a.id))
        var command:AssetCommand?=null
        compose.setContent{MaterialTheme{Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){AssetManagementPanel(catalog,false){command=it}}}}
        compose.onNodeWithText("车辆管理").assertExists();compose.onNodeWithText("电池管理").assertExists();compose.onNodeWithText("外接设备").assertExists()
        compose.onNodeWithTag("asset-add").assertIsNotEnabled()
        compose.onNodeWithTag("asset-row-"+b.id.value).performScrollTo().performClick()
        compose.onNodeWithTag("asset-view-battery").performClick()
        compose.runOnIdle{assertEquals(AssetCommand.ViewBattery(b.id),command)}
    }
}
