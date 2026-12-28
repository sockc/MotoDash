package com.sockc.motodash
import android.content.Context
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class Rc8IntegrationTest{
    private fun waitFor(condition:()->Boolean){
        val deadline=System.currentTimeMillis()+30000
        while(!condition()&&System.currentTimeMillis()<deadline)Thread.sleep(100)
        assertTrue(condition())
    }
    @Test fun sessionNoticeTimeMayChangeButRawConflictCannot(){
        val pack="8".repeat(64)
        val r=SessionRecord(UUID.randomUUID().toString(),pack,SessionKind.CHARGE,1000,32000,seconds=30.0,startSoc=60,maxDelta=5,maxTemp=20)
        val a=NoticeRules.session(r,NoticeKind.CHARGE_END)
        val b=NoticeRules.session(r.copy(end=50000),NoticeKind.CHARGE_END).copy(read=true)
        val merged=NoticeCenter.decodeBackup(NoticeCenter.mergeBackup(JSONArray().put(a.encode()).toString(),JSONArray().put(b.encode()).toString())).single()
        assertEquals(a.id,merged.id);assertEquals(50000L,merged.at);assertTrue(merged.read);assertEquals(r.id,merged.sessionId)
        val raw=NoticeEntry.of(pack,1000,NoticeKind.JUMP,"Ah 异常","原始",event="Ah 异常")
        assertTrue(runCatching{NoticeCenter.mergeBackup(JSONArray().put(raw.encode()).toString(),JSONArray().put(raw.copy(at=2000,lastAt=2000).encode()).toString())}.isFailure)
    }
    @Test fun historyBackupActualExportImportAndRepeatIsIdempotent(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val pack="8".repeat(63)+"9"
        val at=System.currentTimeMillis()-10000
        val id=UUID.randomUUID().toString()
        val r=SessionRecord(id,pack,SessionKind.RIDE,at-60000,at,seconds=60.0,km=1.0,dischargeWh=40.0,
            startSoc=80,endSoc=79,maxDelta=5,maxTemp=20)
        val p=BatteryLogPoint(at,80.0,0.0,0,79,100.0,5,20,21,"4000,4005","Ah 异常",0.0,"GPS",10.0,20.0,1.0,0.0)
        val n=NoticeRules.raw(pack,p)!!.copy(read=true)
        val prefs=c.getSharedPreferences(NoticeCenter.FILE,Context.MODE_PRIVATE)
        val old=prefs.getString("rows",null)
        val file=File.createTempFile("rc8-roundtrip",".mdbackup",c.cacheDir)
        fun deleteFixture(){
            SessionStore.backupAccess(c){db->db.delete("points","id=?",arrayOf(id));db.delete("sessions","id=?",arrayOf(id))}
            BmsArchiveStore.backupAccess(c){db->db.delete("telemetry","pack=?",arrayOf(pack))}
        }
        fun count():Int=BmsArchiveStore.backupAccess(c){db->db.rawQuery("SELECT COUNT(*) FROM telemetry WHERE pack=?",arrayOf(pack)).use{q->q.moveToFirst();q.getInt(0)}}
        fun restore(){
            LocalBackup.start(c,Uri.fromFile(file),true)
            waitFor{LocalBackup.state.value.preview!=null||!LocalBackup.state.value.busy}
            assertNotNull(LocalBackup.state.value.preview)
            LocalBackup.confirm(true)
            waitFor{!LocalBackup.state.value.busy}
            assertTrue(LocalBackup.state.value.message,LocalBackup.state.value.message.contains("恢复完成"))
        }
        try{
            deleteFixture()
            SessionStore.save(c,r,null)
            assertTrue(SessionStore.all(c).any{it.id==id})
            BmsArchiveStore.saveTelemetry(c,pack,listOf(p))
            assertEquals(1,count())
            NoticeCenter.invalidate();NoticeCenter.record(c,n,allowSystem=false)
            LocalBackup.start(c,Uri.fromFile(file),false)
            waitFor{!LocalBackup.state.value.busy}
            assertTrue(file.length()>0)
            deleteFixture()
            val e=prefs.edit();if(old==null)e.remove("rows")else e.putString("rows",old);e.commit();NoticeCenter.invalidate()
            restore()
            assertEquals(1,count());assertEquals(1,SessionStore.all(c).count{it.id==id})
            val restored=NoticeCenter.resolveNotice(n.id)!!
            assertEquals(n.focus,restored.focus);assertTrue(restored.read);assertNull(restored.lastSystemAt)
            restore()
            assertEquals(1,count());assertEquals(1,SessionStore.all(c).count{it.id==id});assertEquals(1,NoticeCenter.state.value.rows.count{it.id==n.id})
        }finally{
            LocalBackup.confirm(false);deleteFixture();file.delete()
            val e=prefs.edit();if(old==null)e.remove("rows")else e.putString("rows",old);e.commit()
            NoticeCenter.invalidate();SessionStore.load(c)
        }
    }
    @Test fun finalRideReclassifiesAndSplitsPriorCorrectionWithoutRenotifying(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val pack="8".repeat(63)+"a"
        val t=System.currentTimeMillis()-20000
        fun p(at:Long,ah:Double,event:String="")=BatteryLogPoint(at,80.0,0.0,0,75,ah,5,20,21,"4000,4005",event,0.0,"GPS",10.0,20.0,0.0,0.0)
        val prefs=c.getSharedPreferences(NoticeCenter.FILE,Context.MODE_PRIVATE)
        val old=prefs.getString("rows",null)
        val ride=SessionRecord(UUID.randomUUID().toString(),pack,SessionKind.RIDE,t-30000,t+1000,seconds=31.0,km=.3,startSoc=75,maxDelta=5,maxTemp=20)
        try{
            BmsArchiveStore.saveTelemetry(c,pack,listOf(p(t,100.0),p(t+1000,101.0,"Ah 异常"),p(t+2000,101.0),p(t+3000,102.0,"Ah 异常")))
            BmsArchiveStore.backupAccess(c){it.rawQuery("SELECT COUNT(*) FROM telemetry WHERE pack=?",arrayOf(pack)).use{q->q.moveToFirst();assertEquals(4,q.getInt(0))}}
            val initial=BmsArchiveStore.anomalies(c,pack,HistoryWindow(t,t+3000),emptyList()).single()
            assertEquals(2,initial.jumps.size)
            NoticeCenter.invalidate();NoticeCenter.recordCorrection(c,pack,initial,allowSystem=false)
            val first=NoticeCenter.state.value.rows.single{it.pack==pack}.id
            NoticeCenter.read(c,first)
            SessionStore.save(c,ride,null)
            NoticeCenter.reconcileHistorical(c,ride)
            val rows=NoticeCenter.state.value.visibleRows.filter{it.pack==pack}
            assertEquals(2,rows.size);assertTrue(rows.all{it.read&&it.lastSystemAt==null&&it.count==1})
            assertTrue(rows.any{it.detail.contains("骑行会话内")})
            assertTrue(rows.any{it.detail.contains("骑行结束后")})
        }finally{
            SessionStore.backupAccess(c){it.delete("sessions","id=?",arrayOf(ride.id))}
            BmsArchiveStore.backupAccess(c){it.delete("telemetry","pack=?",arrayOf(pack))}
            val e=prefs.edit();if(old==null)e.remove("rows")else e.putString("rows",old);e.commit()
            NoticeCenter.invalidate();SessionStore.load(c)
        }
    }
    @Test fun gtAndTelemetryRendererFitDifferentActualDrawingBounds(){
        for((w,h) in listOf(800 to 480,1024 to 600,1280 to 720))for(wide in listOf(false,true))for(theme in listOf(SurfaceView.GT,SurfaceView.CURVE)){
            val g=SurfaceGeometry.sample(wide,w,h,160);val o=SurfaceOptions().withTheme(theme)
            val a=SurfaceThemePreview.render(wide,o,false,null,0,g)
            val b=SurfaceThemePreview.render(wide,o,true,null,6,g)
            try{
                assertEquals(a.hits,b.hits);assertTrue(a.hits.isNotEmpty())
                a.hits.forEach{assertTrue(it.rect.usable&&it.rect.left>=0&&it.rect.top>=0&&it.rect.right<=a.bitmap.width&&it.rect.bottom<=a.bitmap.height)}
            }finally{a.bitmap.recycle();b.bitmap.recycle()}
        }
    }
}
