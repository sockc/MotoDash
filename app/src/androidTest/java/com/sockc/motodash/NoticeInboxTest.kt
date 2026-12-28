package com.sockc.motodash
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NoticeInboxTest{
    @get:Rule val compose=createComposeRule()
    @Test fun filterAndOpenRetainExactReference(){
        val a=NoticeEntry.of("pack",1000,NoticeKind.JUMP,"SOC/Ah 跳变","3.528 Ah",event="SOC/Ah 跳变")
        val b=NoticeEntry.of("pack",2000,NoticeKind.PROTECT,"保护·单体过压","BMS 状态",event="BMS 触发 保护·单体过压").copy(read=true)
        var selected:NoticeEntry?=null
        var markAll=0
        compose.setContent{
            MaterialTheme{NoticeInbox(NoticeState(true,listOf(b,a)),null,{},{selected=it},{markAll++},{},{})}
        }
        compose.onNodeWithText("未读 1").performClick()
        compose.onNodeWithTag("notice-"+b.id).assertDoesNotExist()
        compose.onNodeWithTag("notice-"+a.id).performClick()
        compose.runOnIdle{assertEquals(EventFocus.of("pack",1000,a.event!!,a.title),selected?.focus)}
        compose.onNodeWithText("全部已读").performClick()
        compose.runOnIdle{assertEquals(1,markAll)}
    }
}
