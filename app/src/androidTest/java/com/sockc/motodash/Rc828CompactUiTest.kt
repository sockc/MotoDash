package com.sockc.motodash
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
class Rc828CompactUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun healthAndLogsFixedTabs(){
        compose.setContent{
            var page by remember{mutableIntStateOf(3)}
            var health by remember{mutableIntStateOf(0)}
            var log by remember{mutableIntStateOf(0)}
            val h=List(4){rememberScrollState()}
            val l=List(3){rememberScrollState()}
            val states=List(3){rememberScrollState()}+h[health]+l[log]
            MaterialTheme{
                BatteryPages(Modifier.fillMaxSize(),"pack",page,states,Color.Black,{page=it},subHeader={p->
                    if(p==3)StatsSectionTabs(listOf("概览","电芯","容量","修正"),health,"battery-health"){health=it}
                    if(p==4)BatterySectionTabs(listOf("BMS日志","报警历史","采样/事件"),log,"battery-log",Color.Black,{log=it})
                }){p->
                    Text("section-"+p+"-"+(if(p==3)health else log))
                    repeat(40){Text("row $it",Modifier.height(56.dp))}
                }
            }
        }
        compose.onNodeWithTag("battery-page-3").performTouchInput{swipeUp()}
        compose.onNodeWithTag("battery-health-tab-1").assertIsDisplayed().performClick()
        compose.onNodeWithText("section-3-1").assertIsDisplayed()
        compose.onNodeWithTag("battery-health-tab-3").performClick()
        compose.onNodeWithText("section-3-3").assertIsDisplayed()
        compose.onNodeWithTag("battery-tab-4").performClick()
        compose.onNodeWithTag("battery-page-4").performTouchInput{swipeUp()}
        compose.onNodeWithTag("battery-log-2").assertIsDisplayed().performClick()
        compose.onNodeWithText("section-4-2").assertIsDisplayed()
    }
    @Test fun rideCardWholeSurfaceOpens(){
        val r=SessionRecord("ride","pack",SessionKind.RIDE,1000,120000,seconds=119.0,km=1.0,startSoc=50,maxDelta=3,maxTemp=20)
        var opened=false
        compose.setContent{MaterialTheme{CompactRideCard(r){opened=true}}}
        compose.onNodeWithTag("ride-card-ride").assertIsDisplayed().performClick()
        compose.runOnIdle{assertTrue(opened)}
    }
}
