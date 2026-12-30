package com.sockc.motodash
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class Rc829DataUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun compactRecordOpensExactRecordAndPreservesValues(){
        var opened=0
        compose.setContent{
            MaterialTheme{
                Column{
                    DataRecord("BMS 离线计数差","12-31 00:39",MetricTone.ORANGE,{opened++},Modifier.testTag("compact-record")){
                        DataFields(listOf("充入" to "+0.214 Ah","放出" to "3.578 Ah"),"计数参考")
                    }
                }
            }
        }
        compose.onNodeWithText("+0.214 Ah",useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithText("3.578 Ah",useUnmergedTree=true).assertIsDisplayed()
        compose.onNodeWithTag("compact-record").performClick()
        compose.runOnIdle{assertEquals(1,opened)}
    }
}
