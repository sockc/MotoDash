package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class DataPresentationTest {
    @Test fun counterSummaryRetainsSignedExactAmountsAndUncertainty(){
        val raw="BMS 离线计数差 · 充入 +0.214 Ah / 放出 3.578 Ah（采集或时钟基准变化，来源待核对） · 3382.4 s · 无新鲜读数 · 仅归档时间"
        val s=summarizeRecord(raw)
        assertEquals("BMS 离线计数差",s.title)
        assertEquals(listOf("充入" to "+0.214 Ah","放出" to "3.578 Ah"),s.fields)
        assertTrue(s.note!!.contains("来源待核对"))
        assertTrue(s.note!!.contains("无新鲜读数"))
        assertTrue(s.note!!.contains("仅归档时间"))
    }
    @Test fun otherRecordsDoNotInventValues(){
        val s=summarizeRecord("采样基准变化 · 不跨段核算")
        assertEquals("采样基准变化",s.title)
        assertEquals("不跨段核算",s.note)
        assertTrue(s.fields.isEmpty())
        assertEquals("BMS 触发 保护·单体过压",summarizeRecord("BMS 触发 保护·单体过压").title)
        assertNull(summarizeRecord("连接/恢复").note)
    }
}
