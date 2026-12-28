package com.sockc.motodash
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class Rc7IntegrationTest{
    @Test fun groupIdentityAcrossDateBoundaryAndNoDoubleCount(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val pack="a".repeat(63)+"7"
        val t=1700000000000L
        fun p(at:Long,ah:Double,label:String="")=BatteryLogPoint(at,80.0,0.0,0,75,ah,5,20,21,"4000,4005",label,0.0,"GPS",10.0,20.0,ahChange=0.0,integratedAh=0.0)
        try{
            BmsArchiveStore.backupAccess(c){it.delete("telemetry","pack=?",arrayOf(pack))}
            BmsArchiveStore.saveTelemetry(c,pack,listOf(p(t-2000,100.0),p(t-1000,101.0,"Ah 异常"),p(t+1000,102.0,"Ah 异常")))
            BmsArchiveStore.backupAccess(c){it.rawQuery("SELECT COUNT(*) FROM telemetry WHERE pack=?",arrayOf(pack)).use{q->assertTrue(q.moveToFirst());assertEquals(3,q.getInt(0))}}
            val a=BmsArchiveStore.anomalies(c,pack,HistoryWindow(t-3000,t),emptyList()).single()
            val b=BmsArchiveStore.anomalies(c,pack,HistoryWindow(t+1,t+2000),emptyList()).single()
            assertEquals(SharedEvidence.ids(pack,a),SharedEvidence.ids(pack,b))
            assertEquals(2,a.jumps.size);assertEquals(1,a.selectedJumps.size);assertEquals(1,b.selectedJumps.size)
            assertEquals(1.0,CorrectionTotals.from(listOf(a)).net,1e-8)
            assertEquals(1.0,CorrectionTotals.from(listOf(b)).net,1e-8)
        }finally{BmsArchiveStore.backupAccess(c){it.delete("telemetry","pack=?",arrayOf(pack))}}
    }
    @Test fun notificationBackupPreservesReadAndRecoveryWithoutPublishing(){
        val pack="b".repeat(64)
        val a=NoticeEntry.of(pack,1000,NoticeKind.PROTECT,"BMS 保护","原始事件",event="BMS 触发 保护·总压过压",activeKey="保护·总压过压")
        val b=a.copy(read=true,resolvedAt=3000,lastSystemAt=2000,lastAttemptAt=2000,systemStatus="已提交系统")
        val combined=NoticeCenter.mergeBackup(JSONArray().put(a.encode()).toString(),JSONArray().put(b.encode()).toString())
        val entry=NoticeCenter.decodeBackup(combined).single()
        assertEquals(a.id,entry.id);assertTrue(entry.read);assertEquals(3000L,entry.resolvedAt);assertFalse(entry.open)
        assertEquals(a.focus,entry.focus)
    }
}
