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
        compose.onNodeWithTag("event-inspector-tab-1").performClick()
        compose.onNodeWithText("±5分钟").assertIsDisplayed()
        compose.onNodeWithTag("event-inspector-tab-2").performClick()
        compose.onNodeWithTag("event-inspector-tab-0").performClick()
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
        val filter=HistoryFilterState(HistoryDateSelection.day(java.time.LocalDate.of(2026,1,31)))
        compose.setContent{
            MaterialTheme{Row{
                HistoryDateNavigator(filter.selection,true,{controls.filterOpen=true},filter::select,Modifier.weight(1f))
                PanelTools(listOf(PanelMenuItem("导出当前筛选 CSV"){controls.command="history-csv"}))
            }}
        }
        compose.onNodeWithText("导出当前筛选 CSV").assertDoesNotExist()
        compose.onNodeWithTag("history-filter").assertDoesNotExist()
        compose.onNodeWithTag("history-date").performClick()
        compose.runOnIdle{assertTrue(controls.filterOpen)}
        compose.onNodeWithTag("history-date-next").performClick()
        compose.runOnIdle{assertEquals(java.time.LocalDate.of(2026,2,1),filter.selection.from)}
        compose.onNodeWithTag("history-date").performTouchInput{swipeRight()}
        compose.runOnIdle{assertEquals(java.time.LocalDate.of(2026,1,31),filter.selection.from)}
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithText("导出当前筛选 CSV").performClick()
        compose.runOnIdle{assertEquals("history-csv",controls.command)}
        compose.onNodeWithText("导出当前筛选 CSV").assertDoesNotExist()
    }
    @Test fun dayRangeCanCrossMonthsAndCancelIncompleteSelection(){
        val first=java.time.LocalDate.of(2024,2,29)
        val state=HistoryFilterState(HistoryDateSelection.day(first))
        val second=first.plusDays(1)
        var open by mutableStateOf(true)
        compose.setContent{
            MaterialTheme{
                HistoryDateNavigator(state.selection,true,{open=true},state::select)
                if(open)HistoryCalendarDialog(state,mapOf(first to HistoryCalendarValue(15.2,1),second to HistoryCalendarValue(3.0,1)),false,null,first){open=false}
            }
        }
        compose.onNodeWithTag("calendar-range").performClick()
        compose.onNodeWithTag("calendar-day-"+first).performScrollTo().performClick()
        compose.onNodeWithText("完成").assertIsNotEnabled()
        compose.runOnIdle{assertEquals(HistoryDateSelection.day(first),state.selection)}
        compose.onNodeWithTag("calendar-month-next").performClick()
        compose.onNodeWithTag("calendar-day-"+second).performScrollTo().performClick()
        compose.runOnIdle{assertEquals(HistoryDateSelection.range(first,second),state.selection)}
        compose.onNodeWithTag("calendar-sort-3").performScrollTo().assertIsDisplayed().performTouchInput{click()}
        compose.onNodeWithTag("calendar-sort-3").assertIsSelected()
        compose.runOnIdle{assertEquals(3,state.sort)}
        compose.onNodeWithTag("calendar-sort-2").performScrollTo().assertIsDisplayed().performTouchInput{click()}
        compose.onNodeWithTag("calendar-sort-2").assertIsSelected()
        compose.onNodeWithText("完成").performClick()
        compose.runOnIdle{assertEquals(2,state.sort)}
        compose.onNodeWithTag("history-date-next").performClick()
        compose.runOnIdle{assertEquals(HistoryDateSelection.range(second.plusDays(1),second.plusDays(2)),state.selection)}
    }
    @Test fun separateHistoryFilterStatesSaveAndRestore(){
        val restoration=androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        val first=java.time.LocalDate.of(2026,1,1)
        lateinit var ride:HistoryFilterState
        lateinit var charge:HistoryFilterState
        restoration.setContent{
            ride=androidx.compose.runtime.saveable.rememberSaveable(saver=HistoryFilterState.Saver){HistoryFilterState(HistoryDateSelection.day(first))}
            charge=androidx.compose.runtime.saveable.rememberSaveable(saver=HistoryFilterState.Saver){HistoryFilterState(HistoryDateSelection.day(first))}
            Text(ride.selection.label+" / "+charge.selection.label)
        }
        compose.runOnIdle{
            ride.select(HistoryDateSelection.month(first));ride.sort=3;ride.query="ride"
            charge.select(HistoryDateSelection.year(2025));charge.sort=1;charge.query="charge"
        }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle{
            assertEquals(HistoryDateSelection.month(first),ride.selection);assertEquals(3,ride.sort);assertEquals("ride",ride.query)
            assertEquals(HistoryDateSelection.year(2025),charge.selection);assertEquals(1,charge.sort);assertEquals("charge",charge.query)
        }
    }
    @Test fun monitorLabelAndUpdateShareOneRowAndRawSourcesStayInMenu(){
        val old="a".repeat(64);val recent="b".repeat(64)
        var selected=recent
        compose.setContent{
            var open by remember{mutableStateOf(false)}
            val density=androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density,1.35f)){
                MaterialTheme{
                    Column(Modifier.width(300.dp)){
                        BatteryHeaderMetadata("当前监控电池","更新 01-01 02:26:41")
                        PanelTools(listOf(PanelMenuItem("原始历史来源"){open=true}))
                    }
                    if(open)AssetBatterySourceDialog(listOf(recent,old),selected,{selected=it},{open=false})
                }
            }
        }
        val row=compose.onNodeWithTag("battery-header-metadata").fetchSemanticsNode().boundsInRoot
        val label=compose.onNodeWithTag("battery-monitor-label").fetchSemanticsNode().boundsInRoot
        val stamp=compose.onNodeWithTag("battery-updated-at").fetchSemanticsNode().boundsInRoot
        assertTrue(label.right<=stamp.left)
        assertTrue(kotlin.math.abs(label.center.y-stamp.center.y)<2)
        assertTrue(kotlin.math.abs(stamp.right-row.right)<2)
        compose.onNodeWithText("原始历史来源").assertDoesNotExist()
        compose.onNodeWithTag("page-menu").performClick()
        compose.onNodeWithText("原始历史来源").performClick()
        compose.onNodeWithTag("asset-raw-source-1").performClick()
        compose.runOnIdle{assertEquals(old,selected)}
        compose.onNodeWithText("原始历史来源").assertDoesNotExist()
    }

}
