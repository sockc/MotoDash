package com.sockc.motodash

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BatteryPagesTest{
    @get:Rule val compose=createComposeRule()
    @Test fun eachSingleTouchChangesVisiblePageAndAlarmCanJump(){
        compose.setContent{
            var page by remember{mutableIntStateOf(0)}
            var log by remember{mutableIntStateOf(0)}
            val scrolls=List(5){rememberScrollState()}
            MaterialTheme{
                BatteryPages(Modifier.fillMaxSize(),"test",page,scrolls,Color.Black,{page=it}){selected->
                    Text("content-$selected")
                    if(selected==4){
                        BatterySectionTabs(listOf("BMS日志","报警历史","采样/事件"),log,"battery-log",Color.Black,{log=it})
                        Text("log-$log")
                        if(log==1)TextButton(onClick={log=2}){Text("alarm-to-telemetry")}
                    }
                }
            }
        }
        compose.onNodeWithText("content-0").assertIsDisplayed()
        for(i in listOf(1,2,3,4,0,4)){
            compose.onNodeWithTag("battery-tab-$i").performTouchInput{click()}
            compose.onNodeWithTag("battery-tab-$i").assertIsSelected().assertIsDisplayed()
            compose.onNodeWithText("content-$i").assertIsDisplayed()
            (0..4).filter{it!=i}.forEach{compose.onNodeWithText("content-$it").assertDoesNotExist()}
        }
        compose.onNodeWithTag("battery-log-1").performTouchInput{click()}
        compose.onNodeWithText("log-1").assertIsDisplayed()
        compose.onNodeWithText("alarm-to-telemetry").performTouchInput{click()}
        compose.onNodeWithText("log-2").assertIsDisplayed()
        compose.onNodeWithTag("battery-tab-4").assertIsSelected().assertIsDisplayed()
        compose.onNodeWithTag("battery-log-2").assertIsSelected().assertIsDisplayed()
    }
    @Test fun eventInspectorReturnsToOriginalList(){
        compose.setContent{
            var focus by remember{mutableStateOf<EventFocus?>(null)}
            MaterialTheme{
                Column{
                    Text("alarm-list-original")
                    TextButton(onClick={focus=EventFocus.of("test-event-inspector",System.currentTimeMillis(),"Ah 异常")}){Text("查看附近采样")}
                }
                focus?.let{EventInspectorDialog("test-event-inspector",it){focus=null}}
            }
        }
        compose.onNodeWithText("查看附近采样").performClick()
        compose.onNodeWithText("事件详情").assertIsDisplayed()
        compose.onNodeWithText("±5分钟").assertIsDisplayed()
        compose.onNodeWithText("返回列表").performClick()
        compose.onNodeWithText("alarm-list-original").assertIsDisplayed()
        compose.onNodeWithText("事件详情").assertDoesNotExist()
    }
    @Test fun scrollingDoesNotHideTabsOrTransferToAnotherPage(){
        lateinit var scrolls:List<ScrollState>
        compose.setContent{
            var page by remember{mutableIntStateOf(0)}
            val states=List(5){rememberScrollState()}
            SideEffect{scrolls=states}
            MaterialTheme{
                BatteryPages(Modifier.fillMaxSize(),"test",page,states,Color.Black,{page=it}){selected->
                    Text("content-$selected")
                    repeat(40){Text("item-$selected-$it",Modifier.height(64.dp))}
                }
            }
        }
        compose.onNodeWithTag("battery-page-0").performTouchInput{swipeUp()}
        var saved=0
        compose.runOnIdle{saved=scrolls[0].value;assertTrue(saved>0);assertEquals(0,scrolls[1].value)}
        compose.onNodeWithTag("battery-tab-bar").assertIsDisplayed()
        compose.onNodeWithTag("battery-tab-1").performTouchInput{click()}
        compose.onNodeWithText("content-1").assertIsDisplayed()
        compose.runOnIdle{assertEquals(0,scrolls[1].value);assertEquals(saved,scrolls[0].value)}
        compose.onNodeWithTag("battery-tab-0").performTouchInput{click()}
        compose.onNodeWithTag("battery-page-0").assertIsDisplayed()
        compose.runOnIdle{assertEquals(saved,scrolls[0].value)}
    }
    @Test fun contextualHistoryToolsKeepActionsBehindMenu(){
        val controls=PanelControls().apply{filterReady=true}
        compose.setContent{
            MaterialTheme{
                PanelTools(controls,true,listOf(PanelMenuItem("导出当前筛选 CSV"){controls.command="history-csv"}))
            }
        }
        compose.onNodeWithText("导出当前筛选 CSV").assertDoesNotExist()
        compose.onNodeWithTag("history-filter").performClick()
        compose.runOnIdle{assertTrue(controls.filterOpen)}
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithText("导出当前筛选 CSV").performClick()
        compose.runOnIdle{assertEquals("history-csv",controls.command)}
        compose.onNodeWithText("导出当前筛选 CSV").assertDoesNotExist()
    }
}
