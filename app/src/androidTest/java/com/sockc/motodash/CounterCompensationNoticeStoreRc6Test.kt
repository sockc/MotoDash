package com.sockc.motodash

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class CounterCompensationNoticeStoreRc6Test {
    @Test fun committedPointerPersistsAndDoesNotRepeatAfterReloadOrBackup() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences(NoticeCenter.FILE,Context.MODE_PRIVATE)
        val prior=prefs.getString("rows",null)
        val pack="a".repeat(64);val ref="b".repeat(24)
        try{
            prefs.edit().putString("rows","[]").commit();NoticeCenter.invalidate()
            fun record()=NoticeCenter.recordCounterCompensation(c,pack,1000,20000,ref,"UNCLASSIFIED",1.25,null)
            record();record()
            val first=NoticeCenter.state.value.rows.single()
            assertTrue(first.read);assertFalse(first.unread);assertEquals(0,NoticeCenter.state.value.unread)
            assertNull(first.lastAttemptAt);assertNull(first.lastSystemAt);assertEquals(1,first.count)
            NoticeCenter.invalidate();NoticeCenter.load(c);record()
            val reloaded=NoticeCenter.state.value.rows.single()
            assertEquals(first,reloaded)
            val encoded=JSONArray().put(first.encode()).toString()
            assertEquals(first,NoticeCenter.decodeBackup(NoticeCenter.mergeBackup(encoded,encoded)).single())
            assertEquals(1.25,reloaded.counterEvidence!!.recoveredInAh!!,.000001)
            assertNull(reloaded.counterEvidence?.recoveredOutAh)
        }finally{
            prefs.edit().let{if(prior==null)it.remove("rows")else it.putString("rows",prior)}.commit()
            NoticeCenter.invalidate()
        }
    }
    @Test fun scopedLedgerSuppressesOnlyCounterRawNoticeAndLegacyPathRemains() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences(NoticeCenter.FILE,Context.MODE_PRIVATE)
        val prior=prefs.getString("rows",null)
        val master=NoticePrefs.prefs(c)
        val masterWas=master.contains(NoticePrefs.MASTER)
        val oldMaster=master.getBoolean(NoticePrefs.MASTER,true)
        try{
            prefs.edit().putString("rows","[]").commit();NoticeCenter.invalidate()
            master.edit().putBoolean(NoticePrefs.MASTER,false).commit()
            val pack="a".repeat(64)
            val raw=BatteryLogPoint(20000,76.0,-12.0,-912,66,89.0,5,16,18,"3834","BMS 离线计数差 +0.1 Ah")
            val flag=raw.copy(at=21000,event="BMS 触发 保护·单体过压")
            NoticeCenter.raw(c,pack,listOf(raw,flag),suppressCounterGap=true)
            assertEquals(listOf(NoticeKind.PROTECT),NoticeCenter.state.value.rows.map{it.kind})
            NoticeCenter.recordCounterCompensation(c,pack,1000,20000,"b".repeat(24),"UNCLASSIFIED",.1,0.0)
            assertEquals(2,NoticeCenter.state.value.rows.size)
            assertEquals(1,NoticeCenter.state.value.rows.count{it.kind==NoticeKind.COUNTER})
            NoticeCenter.raw(c,pack,listOf(raw.copy(at=30000)))
            assertEquals(2,NoticeCenter.state.value.rows.count{it.kind==NoticeKind.COUNTER})
            assertEquals(1,NoticeCenter.state.value.unread)
        }finally{
            master.edit().let{if(masterWas)it.putBoolean(NoticePrefs.MASTER,oldMaster)else it.remove(NoticePrefs.MASTER)}.commit()
            prefs.edit().let{if(prior==null)it.remove("rows")else it.putString("rows",prior)}.commit()
            NoticeCenter.invalidate()
        }
    }
}
