package com.sockc.motodash

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Rule
import org.junit.Test

class BatteryPagesTest{
    @get:Rule val compose=createComposeRule()
    @Test fun eachSingleTapChangesVisiblePageAndAlarmCanJump(){
        compose.setContent{
            var page by remember{mutableIntStateOf(0)}
            val scrolls=listOf(rememberScrollState(),rememberScrollState(),rememberScrollState(),rememberScrollState(),rememberScrollState(),rememberScrollState())
            MaterialTheme{
                BatteryPages(Modifier.fillMaxSize(),"test",page,scrolls,Color.Black,{page=it}){selected->
                    Text("content-$selected")
                    if(selected==4)TextButton(onClick={page=5}){Text("alarm-to-telemetry")}
                }
            }
        }
        compose.onNodeWithText("content-0").assertIsDisplayed()
        for(i in listOf(1,2,3,4,5,0,4)){
            compose.onNodeWithTag("battery-tab-$i").performScrollTo().performClick()
            compose.onNodeWithTag("battery-tab-$i").assertIsSelected()
            compose.onNodeWithText("content-$i").assertIsDisplayed()
            (0..5).filter{it!=i}.forEach{compose.onNodeWithText("content-$it").assertDoesNotExist()}
        }
        compose.onNodeWithText("alarm-to-telemetry").performClick()
        compose.onNodeWithText("content-5").assertIsDisplayed()
        compose.onNodeWithTag("battery-tab-5").assertIsSelected()
    }
}
