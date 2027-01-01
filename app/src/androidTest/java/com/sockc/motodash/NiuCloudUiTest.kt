package com.sockc.motodash
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test

class NiuCloudUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun requireOfflineAndValidHttpsCredentialsBeforeExplicitTest(){
        val old=MonitorService.phoneVisible.value
        val oldTarget=MonitorService.hasConnectionTarget.value
        val vehicle=AssetId.new();val battery=AssetId.new()
        val scope=NiuCloudScope(vehicle.value,AssetId.new().value+"|"+battery.value,vehicle,battery)
        var toggle:((Boolean)->Unit)?=null
        try{
            MonitorService.phoneVisible.value=true;MonitorService.hasConnectionTarget.value=false
            compose.setContent{
                var blocked by remember{mutableStateOf(true)}
                SideEffect{toggle={blocked=it}}
                MaterialTheme{Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){NiuCloudDetails(scope,blocked,false)}}
            }
            compose.onNodeWithTag("cloud-bind").assertIsNotEnabled()
            compose.onNodeWithText("BMS 优先 · 已暂停云端查询").assertExists()
            compose.runOnIdle{toggle!!(false)}
            compose.onNodeWithTag("cloud-bind").assertIsEnabled().performScrollTo().performClick()
            compose.onNodeWithTag("cloud-test").assertIsNotEnabled()
            compose.onNodeWithTag("cloud-server").performTextInput("https://example.com")
            compose.onNodeWithTag("cloud-token").performTextInput("x".repeat(32))
            compose.onNodeWithTag("cloud-test").assertIsEnabled()
            compose.onNodeWithText("确认绑定").assertIsNotEnabled()
            compose.runOnIdle{toggle!!(true)}
            compose.onNodeWithTag("cloud-test").assertIsNotEnabled()
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithTag("cloud-bind").assertIsNotEnabled()
        }finally{MonitorService.phoneVisible.value=old;MonitorService.hasConnectionTarget.value=oldTarget}
    }
}
