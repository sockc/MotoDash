package com.sockc.motodash
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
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
    @Test fun dataRecordsOnlyOnExplicitFilterAndCategoryReadUsesExactIds(){
        val data=NoticeEntry.of("pack",1000,NoticeKind.COUNTER,"正常计数补偿 · 充入 +0.026 Ah","真实记录",event="正常计数补偿 · 充入 +0.026 Ah",sessionId="s")
        val warning=NoticeEntry.of("pack",2000,NoticeKind.JUMP,"证据不足","待核对",event="Ah 异常")
        var marked:Set<String> = emptySet()
        compose.setContent{
            MaterialTheme{NoticeInbox(NoticeState(true,listOf(warning,data)),null,{},{},{},{},{},markRows={marked=it})}
        }
        compose.onNodeWithTag("notice-"+data.id).assertDoesNotExist()
        compose.onNodeWithText("未读 1").assertExists()
        compose.onNodeWithTag("notice-level-WARNING").performScrollTo().performClick()
        compose.onNodeWithText("分类已读").performClick()
        compose.runOnIdle{assertEquals(setOf(warning.id),marked)}
        compose.onNodeWithTag("notice-level-DATA").performScrollTo().performClick()
        compose.onNodeWithTag("notice-"+data.id).assertExists()
        compose.onNodeWithTag("notice-"+warning.id).assertDoesNotExist()
        compose.onNodeWithText("未读 1").assertExists()
    }
    @Test fun notificationExplanationIsCollapsedButAccessible(){
        val rules="系统横幅与声音由 Android 控制。已补偿、来源待核对及计数周期重置仅为数据记录；经核验的计数异常才按设置提醒。数据记录不弹窗、不计未读。自定义容量修正超阈值仍按设置提醒。"
        compose.setContent{
            MaterialTheme{Column(Modifier.verticalScroll(rememberScrollState())){NoticeSettingsPanel()}}
        }
        compose.onNodeWithText("通知规则").assertExists()
        compose.onNodeWithText(rules).assertDoesNotExist()
        compose.onNodeWithText("通知规则").performScrollTo().performClick()
        compose.onNodeWithText(rules).assertExists()
        compose.onNodeWithText("通知规则").performScrollTo().performClick()
        compose.onNodeWithText(rules).assertDoesNotExist()
    }
}
