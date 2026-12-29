package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CounterGapArchiveRc85Test{
    @Test fun archiveWriterPreservesRawCounterEvidenceAndDedupesRecovery(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val pack=SessionStore.pack(UUID.randomUUID().toString())
        val other=SessionStore.pack(UUID.randomUUID().toString())
        val at=System.currentTimeMillis()-60000
        fun p(t:Long,cin:Double,event:String="")=BatteryLogPoint(t,76.67,-12.5,-958,66,88.996,6,16,18,"3830,3836",
            event,0.0,"GPS",cin,213.090)
        val a=p(at,201.864)
        val b=p(at+7400,201.890,"连接/恢复").copy(voltage=76.68,remaining=89.022)
        val ctx=CounterGapContext(BatteryLogRecoveryReason.SAMPLE_GAP,
            CounterGapCharge(pack,"charge-1",at-30000,at,b.at,1000,1007),CounterGapClock(a.at,7400))
        fun events(pack:String,t:Long)=BmsArchiveStore.backupAccess(c){db->
            val rows=mutableListOf<Pair<String,Double>>()
            db.rawQuery("SELECT event,cum_in FROM telemetry WHERE pack=? AND at=? ORDER BY event",arrayOf(pack,t.toString())).use{q->
                while(q.moveToNext())rows+=q.getString(0) to q.getDouble(1)
            }
            rows
        }
        try{
            BmsArchiveStore.saveTelemetry(c,pack,listOf(a))
            BmsArchiveStore.saveTelemetry(c,other,listOf(a.copy(cumIn=20.0)))
            BmsArchiveStore.saveTelemetry(c,pack,listOf(b),false,ctx)
            val original=events(pack,b.at)
            assertEquals(2,original.size)
            assertTrue(original.any{it.first=="连接/恢复"})
            assertTrue(original.any{it.first.startsWith(CounterGapClassifier.NORMAL_PREFIX)&&it.first.contains("+0.026 Ah")})
            assertTrue(original.all{it.second==201.890})
            assertTrue(events(other,b.at).isEmpty())
            // Replaying the same acquisition after losing session context is no new event.
            BmsArchiveStore.saveTelemetry(c,pack,listOf(b),false,CounterGapContext())
            assertEquals(original,events(pack,b.at))
            val raw=BmsArchiveStore.eventEvidence(c,pack,EventFocus.of(pack,b.at,original.first{it.first.startsWith(CounterGapClassifier.NORMAL_PREFIX)}.first),HistoryWindow(a.at,b.at))
            assertFalse(raw.adjacent);assertEquals(.026,raw.counterGap!!.input,1e-9)
            // Another pack with contradictory copies cannot donate a baseline.
            val d=p(at+8000,20.03)
            BmsArchiveStore.saveTelemetry(c,other,listOf(d,d.copy(event="冲突证据",cumIn=20.07)))
            val e=p(at+16000,20.06,"连接/恢复")
            BmsArchiveStore.saveTelemetry(c,other,listOf(e),false,CounterGapContext())
            assertEquals(listOf("连接/恢复" to 20.06),events(other,e.at))
        }finally{
            BmsArchiveStore.backupAccess(c){db->
                db.delete("telemetry","pack IN (?,?)",arrayOf(pack,other))
            }
            BmsArchiveStore.refreshAfterRestore()
        }
    }
}
