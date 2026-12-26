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
            val scrolls=List(6){rememberScrollState()}
            MaterialTheme{
                BatteryPages(Modifier.fillMaxSize(),"test",page,scrolls,Color.Black,{page=it}){selected->
                    Text("content-$selected")
                    if(selected==4)TextButton(onClick={page=5}){Text("alarm-to-telemetry")}
                }
            }
        }
        compose.onNodeWithText("content-0").assertIsDisplayed()
        for(i in listOf(1,2,3,4,5,0,4)){
            compose.onNodeWithTag("battery-tab-$i").performScrollTo().performTouchInput{click()}
            compose.onNodeWithTag("battery-tab-$i").assertIsSelected().assertIsDisplayed()
            compose.onNodeWithText("content-$i").assertIsDisplayed()
            (0..5).filter{it!=i}.forEach{compose.onNodeWithText("content-$it").assertDoesNotExist()}
        }
        compose.onNodeWithText("alarm-to-telemetry").performTouchInput{click()}
        compose.onNodeWithText("content-5").assertIsDisplayed()
        compose.onNodeWithTag("battery-tab-5").assertIsSelected().assertIsDisplayed()
    }
    @Test fun scrollingDoesNotHideTabsOrTransferToAnotherPage(){
        lateinit var scrolls:List<ScrollState>
        compose.setContent{
            var page by remember{mutableIntStateOf(0)}
            val states=List(6){rememberScrollState()}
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
        compose.onNodeWithTag("battery-tab-1").performScrollTo().performTouchInput{click()}
        compose.onNodeWithText("content-1").assertIsDisplayed()
        compose.runOnIdle{assertEquals(0,scrolls[1].value);assertEquals(saved,scrolls[0].value)}
        compose.onNodeWithTag("battery-tab-0").performScrollTo().performTouchInput{click()}
        compose.onNodeWithTag("battery-page-0").assertIsDisplayed()
        compose.runOnIdle{assertEquals(saved,scrolls[0].value)}
    }
}
