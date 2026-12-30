package com.sockc.motodash

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SmartHomeCardsUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun staleRideAndChargeCheckpointRetainRecordsButNotLiveMeasurements(){
        val ride=SessionRecord("r","p",SessionKind.RIDE,1000,121000,seconds=120.0,km=2.0,
            startSoc=80,maxDelta=5,maxTemp=20,dischargeAh=1.0,coveredSeconds=90.0,movingSeconds=50.0)
        val charge=SessionRecord("c","p",SessionKind.CHARGE,122000,183000,seconds=60.0,
            startSoc=80,maxDelta=5,maxTemp=20,chargeAh=1.25,evidence=SessionEvidence(chargeProof=ChargeProof(phase=ChargePhase.PAUSED)))
        var opened=0
        compose.setContent {
            MaterialTheme{
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                    SmartHomeRideCard(HomeData(pack="p",trip=ride)) { opened++ }
                    SmartHomeChargeCard(HomeData(pack="p",rows=listOf(charge))) { opened++ }
                }
            }
        }
        compose.onNodeWithText("BMS 实时数据未就绪 · 保留已记录的骑行数据").assertExists()
        compose.onNodeWithText("2.00 km").assertExists()
        compose.onNodeWithText("速度暂无有效数据").assertExists()
        compose.onNodeWithTag("home-ride-active").performScrollTo().performClick()
        compose.onNodeWithTag("home-charge-active").performScrollTo().performClick()
        compose.onNodeWithText("历史检查点 · 当前充入状态待确认").assertExists()
        compose.onNodeWithText("1.250 Ah").assertExists()
        compose.runOnIdle{assertEquals(2,opened)}
    }
}
