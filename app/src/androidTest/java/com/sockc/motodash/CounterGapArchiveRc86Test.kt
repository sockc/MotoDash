package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CounterGapArchiveRc86Test{
    @Test fun archiveKeepsLatestPhysicalGapEndpointAndFailsClosedAfterRestart(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val pack=SessionStore.pack(UUID.randomUUID().toString())
        val at=System.currentTimeMillis()-60000
        fun p(t:Long,cin:Double,event:String="")=BatteryLogPoint(t,76.67,-12.5,-958,66,88.996,6,16,18,"3830,3836",
            event,0.0,"GPS",cin,213.090)
        val old=p(at,201.850)
        val prior=p(at+4000,201.864)
        val current=p(prior.at+7400,201.890,"连接/恢复")
        val context=CounterGapContext(BatteryLogRecoveryReason.SAMPLE_GAP,
            CounterGapCharge(pack,"charge-1",at-30000,prior.at,current.at,1000,1007),
            CounterGapClock(prior.at,7400),CounterGapBaseline(pack,prior,5000L),true)
        fun rows(t:Long)=BmsArchiveStore.backupAccess(c){db->
            val result=mutableListOf<Pair<String,Double>>()
            db.rawQuery("SELECT event,cum_in FROM telemetry WHERE pack=? AND at=? ORDER BY event",arrayOf(pack,t.toString())).use{q->
                while(q.moveToNext())result+=q.getString(0) to q.getDouble(1)
            };result
        }
        try{
            BmsArchiveStore.saveTelemetry(c,pack,listOf(old))
            BmsArchiveStore.saveTelemetry(c,pack,listOf(current),false,context)
            assertEquals(listOf(context.baseline!!.archivePoint().event to 201.864),rows(prior.at))
            assertTrue(rows(prior.at).single().first.contains("5000 ms"))
            val event=rows(current.at).single{it.first.startsWith(CounterGapClassifier.NORMAL_PREFIX)}.first
            assertTrue(event.contains("+0.026 Ah"))
            assertFalse(event.contains("+0.040 Ah"))
            val focus=EventFocus.of(pack,current.at,event)
            val raw=BmsArchiveStore.eventEvidence(c,pack,focus,HistoryWindow(old.at,current.at))
            assertEquals(prior.at,raw.before!!.at)
            assertEquals(.026,raw.counterGap!!.input,1e-9)
            assertFalse(raw.adjacent)
            val afterRestart=p(current.at+7400,201.916,"连接/恢复")
            BmsArchiveStore.saveTelemetry(c,pack,listOf(afterRestart),false,CounterGapContext(requirePhysicalClock=true))
            val afterRows=rows(afterRestart.at)
            assertTrue(afterRows.any{it.first==CounterGapClassifier.CLOCK_BREAK_EVENT})
            val unknown=afterRows.single{it.first.startsWith(CounterGapClassifier.UNKNOWN_PREFIX)}.first
            assertFalse(afterRows.any{it.first.startsWith(CounterGapClassifier.NORMAL_PREFIX)})
            assertNull(BmsArchiveStore.eventEvidence(c,pack,EventFocus.of(pack,afterRestart.at,unknown),
                HistoryWindow(current.at,afterRestart.at)).counterGap)
            BmsArchiveStore.saveTelemetry(c,pack,listOf(afterRestart),false,context)
            assertEquals(afterRows,rows(afterRestart.at))
        }finally{
            BmsArchiveStore.backupAccess(c){db->db.delete("telemetry","pack=?",arrayOf(pack))}
            BmsArchiveStore.refreshAfterRestore()
        }
    }
}