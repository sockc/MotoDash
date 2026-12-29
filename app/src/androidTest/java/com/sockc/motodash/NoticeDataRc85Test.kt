package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class NoticeDataRc85Test {
    @Test fun legacyRestoreAndSameSessionCompensationStayQuietAndKeepEventLinks() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val pref=c.getSharedPreferences(NoticeCenter.FILE,android.content.Context.MODE_PRIVATE)
        val prior=pref.getString("rows",null)
        val pack="a".repeat(64)
        try {
            pref.edit().putString("rows","[]").commit()
            NoticeCenter.invalidate()
            fun make(t:Long,e:String,session:String?=null):NoticeEntry{
                val p=BatteryLogPoint(t,76.68,-12.5,-958,66,89.022,6,16,18,"3834",e)
                return requireNotNull(NoticeRules.raw(pack,p,session))
            }
            val legacy=make(1000,"BMS 离线计数差 +0.026 Ah · 充入来源未知")
            // Simulate pre-existing unread legacy row; opening the inbox cannot publish again.
            pref.edit().putString("rows",org.json.JSONArray().put(legacy.encode().also{it.remove("level")}).toString()).commit()
            NoticeCenter.invalidate();NoticeCenter.load(c)
            assertEquals(0,NoticeCenter.state.value.unread)
            val a=make(2000,"正常计数补偿 · 充入 +0.026 Ah","same")
            val b=make(3000,"正常计数补偿 · 充入 +0.011 Ah","same")
            NoticeCenter.record(c,a);NoticeCenter.record(c,b);NoticeCenter.record(c,b)
            val state=NoticeCenter.state.value
            assertEquals(0,state.unread)
            assertEquals(3,state.rows.size)
            assertEquals(2,state.visibleRows.size)
            assertEquals(2,state.visibleRows.single{it.id==a.id}.count)
            assertEquals(a.id,NoticeCenter.resolveNotice(b.id)?.id)
            assertTrue(state.rows.all{it.lastSystemAt==null&&it.lastAttemptAt==null})
            val merged=NoticeCenter.decodeBackup(NoticeCenter.mergeBackup("[]",org.json.JSONArray().also{arr->state.rows.forEach{arr.put(it.encode())}}.toString()))
            assertEquals(3,merged.size)
            assertEquals(a.id,merged.single{it.id==b.id}.mergedInto)
            assertEquals(0,NoticeState(true,merged).unread)
        }finally{
            val edit=pref.edit();if(prior==null)edit.remove("rows")else edit.putString("rows",prior);edit.commit()
            NoticeCenter.invalidate()
        }
    }
}
