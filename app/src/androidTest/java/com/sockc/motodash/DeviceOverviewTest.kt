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
                val scroll=rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll)){
                    DeviceOverview(d,VehicleState(),d.status=="BMS 已连接",DashboardSettings(),{},
                        {scanCount++},{addr,channel->connected=addr;assertEquals(AntChannel.A,channel)},{stopCount++},{act,_->vehicleAction=act},0L,{aaNavigation++},parentScroll=scroll)
                }
            }
        }
        compose.onNodeWithTag("device-card-bms").assertExists()
        compose.onNodeWithTag("device-card-vehicle").assertExists()
        compose.onNodeWithTag("device-card-aa").assertExists()
        compose.onAllNodesWithText("蚂蚁 BMS").assertCountEquals(1)
        compose.onNodeWithText("连接上次设备").assertDoesNotExist()
        val quickBms=compose.onNodeWithTag("device-quick-action-bms")
        quickBms.performScrollTo()
        val quickBounds=quickBms.fetchSemanticsNode().boundsInRoot
        val stateBounds=compose.onNodeWithText("离车休眠").fetchSemanticsNode().boundsInRoot
        assertEquals(stateBounds.center.y,quickBounds.center.y,1f)
        assertTrue(quickBounds.center.x>stateBounds.center.x)
        quickBms.performClick()
        compose.runOnIdle{assertEquals(address,connected)}
        compose.onNodeWithText("扫描设备").assertDoesNotExist()
        compose.onNodeWithText("扫描并连接").assertDoesNotExist()
        compose.onNodeWithTag("device-bms-settings").performScrollTo().performClick()
        compose.onNodeWithText("连接通道与详情").assertExists()
        compose.onNodeWithText("连接上次设备").assertExists()
        compose.onNodeWithTag("device-quick-action-bms").assertDoesNotExist()
        compose.onNodeWithText("扫描设备").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,scanCount)}
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithTag("device-quick-action-vehicle").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("",vehicleAction)}
        compose.onNodeWithText("自动初始化").assertExists()
        compose.onNodeWithText("扫描并连接").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(VehicleProbeService.SCAN,vehicleAction)}
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithTag("device-aa-settings").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,aaNavigation)}
        compose.onNodeWithText("复制全部诊断").assertDoesNotExist()
        compose.onNodeWithTag("device-diagnostics").performScrollTo().performClick()
        compose.onNodeWithText("复制全部诊断").assertExists()
        compose.onNodeWithTag("diag-aa").performScrollTo().performClick()
        compose.onNodeWithText("复制全部车机诊断").assertExists()
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithText("复制全部车机诊断").assertDoesNotExist()
        compose.runOnIdle{setDashboard(Dashboard(status="BMS 已连接",active=true,chosen=address,antChannel=AntChannel.A))}
        compose.onNodeWithText("断开监控").assertDoesNotExist()
        compose.onNodeWithTag("device-quick-action-bms").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,stopCount)}
    }
    @Test fun quickWakeRowsHaveEqualHeightsAndSeparateSettingsNavigation(){
        var updates=0
        compose.setContent{
            var settings by remember{mutableStateOf(DashboardSettings(autoConnect=true))}
            MaterialTheme{
                val scroll=rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll)){
                    DeviceOverview(Dashboard(),VehicleState(),false,settings,{settings=it;updates++},
                        {},{_,_->},{},{_,_->},0L,{},parentScroll=scroll)
                }
            }
        }
        compose.onNodeWithText("靠近信号阈值").assertDoesNotExist()
        fun rowHeight(tag:String):Float{
            val row=compose.onNodeWithTag(tag+"-row")
            row.performScrollTo()
            return row.fetchSemanticsNode().boundsInRoot.height
        }
        val phone=rowHeight("wake-phone")
        assertTrue(phone>0)
        assertEquals(phone,rowHeight("wake-car"),1f)
        assertEquals(phone,rowHeight("wake-presence"),1f)
        compose.onNodeWithTag("wake-phone-switch",useUnmergedTree=true).performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,updates)}
        compose.onNodeWithTag("device-detail-back").assertDoesNotExist()
        compose.onNodeWithTag("wake-presence-label",useUnmergedTree=true).performScrollTo().performClick()
        compose.onNodeWithText("靠近信号阈值").assertExists()
        compose.onNodeWithText("靠近确认时间").assertExists()
        compose.onNodeWithText("Android Auto 协同").assertExists()
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithText("靠近信号阈值").assertDoesNotExist()
        compose.onNodeWithTag("wake-car-label",useUnmergedTree=true).performScrollTo().performClick()
        compose.onNodeWithText("后台权限与定位").assertExists()
        compose.onNodeWithTag("device-detail-back").assertExists()
    }
    @Test fun sharedHeaderGlyphsAreCompactAlignedAndIndividuallyClickable(){
        val opened=mutableListOf<String>()
        compose.setContent{
            MaterialTheme{
                DeviceStatusIcons(Dashboard(),VehicleState(),false,{opened.add(it)},"compact-test")
            }
        }
        val kinds=listOf("vehicle","bms","aa")
        val glyphs=kinds.map{kind->
            compose.onNodeWithTag("compact-test-$kind-glyph",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        }
        val targets=kinds.map{kind->
            compose.onNodeWithTag("compact-test-$kind",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        }
        glyphs.forEachIndexed{i,g->
            assertEquals(glyphs.first().center.y,g.center.y,1f)
            assertEquals(glyphs.first().width,g.width,1f)
            assertEquals(targets[i].center.y,g.center.y,1f)
            assertTrue(targets[i].height>=g.height*2f-1f)
        }
        val step=glyphs[1].center.x-glyphs[0].center.x
        assertEquals(step,glyphs[2].center.x-glyphs[1].center.x,1f)
        assertTrue(step<=glyphs[0].width*1.5f+1f)
        kinds.forEach{kind->compose.onNodeWithTag("compact-test-$kind",useUnmergedTree=true).performClick()}
        compose.runOnIdle{assertEquals(kinds,opened)}
    }
}
