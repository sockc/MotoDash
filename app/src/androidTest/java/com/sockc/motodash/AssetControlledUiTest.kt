package com.sockc.motodash

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AssetControlledUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun explicitConfirmationAndRecoveryOnly(){
        val s=mutableStateOf(AssetControlledMigrationState())
        val stopped=mutableStateOf(false)
        var starts=0;var rollbacks=0;var admissions=0;var activations=0;var copied=""
        compose.setContent{MaterialTheme{Column{AssetControlledActions(s.value,stopped.value,{starts++},{rollbacks++},{copied=it},{admissions++},{activations++})}}}
        compose.onNodeWithTag("asset-controlled-start").assertIsNotEnabled()
        compose.onNodeWithTag("asset-controlled-rollback").assertDoesNotExist()
        compose.runOnIdle{stopped.value=true}
        compose.onNodeWithTag("asset-controlled-start").performClick()
        compose.onNodeWithTag("asset-controlled-cancel").performClick()
        compose.runOnIdle{assertEquals(0,starts)}
        compose.onNodeWithTag("asset-controlled-start").performClick()
        compose.onNodeWithTag("asset-controlled-confirm").performClick()
        compose.runOnIdle{assertEquals(1,starts);s.value=AssetControlledMigrationState(held=true,report="结果：PASS（真实档案验证；采集关闭）")}
        compose.onNodeWithTag("asset-controlled-copy").performClick()
        compose.runOnIdle{assertTrue(copied.contains("采集关闭"))}
        compose.onNodeWithTag("asset-controlled-admit").performClick()
        compose.onNodeWithTag("asset-controlled-cancel").performClick()
        compose.runOnIdle{assertEquals(0,admissions)}
        compose.onNodeWithTag("asset-controlled-admit").performClick()
        compose.onNodeWithTag("asset-controlled-confirm").performClick()
        compose.runOnIdle{assertEquals(1,admissions)}
        compose.onNodeWithTag("asset-controlled-activate").assertDoesNotExist()
        compose.runOnIdle{s.value=AssetControlledMigrationState(held=true,report="RC10 安装及切换准备验收\n结果：PASS")}
        compose.onNodeWithTag("asset-controlled-activate").performClick()
        compose.onNodeWithTag("asset-controlled-cancel").performClick()
        compose.runOnIdle{assertEquals(0,activations)}
        compose.onNodeWithTag("asset-controlled-activate").performClick()
        compose.onNodeWithTag("asset-controlled-confirm").performClick()
        compose.runOnIdle{assertEquals(1,activations);s.value=AssetControlledMigrationState(held=true,report="安装与备份核验\n结果：PASS")}
        compose.onNodeWithTag("asset-controlled-activate").assertExists()
        compose.onNodeWithTag("asset-controlled-rollback").performClick()
        compose.onNodeWithTag("asset-controlled-confirm").performClick()
        compose.runOnIdle{assertEquals(1,rollbacks);s.value=AssetControlledMigrationState(running=true,held=true,phase="核验")}
        compose.onNodeWithTag("asset-controlled-start").assertDoesNotExist()
        compose.onNodeWithTag("asset-controlled-rollback").assertDoesNotExist()
    }
}
