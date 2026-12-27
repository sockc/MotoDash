package com.sockc.motodash

import android.content.Context
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ConfigBackup020Test{
    private fun waitFor(condition:()->Boolean){
        val deadline=System.currentTimeMillis()+20000
        while(!condition()&&System.currentTimeMillis()<deadline)Thread.sleep(100)
        assertTrue(condition())
    }
    @Test fun exportPreviewCancelAndExplicitOverwrite(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val old=prefs.all["aa_curve_seconds"] as? Int
        val file=File.createTempFile("config020",".json",c.cacheDir)
        try{
            prefs.edit().putInt("aa_curve_seconds",30).commit()
            ConfigBackup.start(c,Uri.fromFile(file),false)
            waitFor{!ConfigBackup.state.value.busy}
            assertTrue(file.length()>0)
            prefs.edit().putInt("aa_curve_seconds",180).commit()
            ConfigBackup.start(c,Uri.fromFile(file),true)
            waitFor{ConfigBackup.state.value.preview!=null||!ConfigBackup.state.value.busy}
            assertTrue((ConfigBackup.state.value.preview?.conflicts?:0)>=1)
            assertEquals(180,prefs.getInt("aa_curve_seconds",0))
            ConfigBackup.finish(c,null)
            assertEquals(180,prefs.getInt("aa_curve_seconds",0))
            ConfigBackup.start(c,Uri.fromFile(file),true)
            waitFor{!ConfigBackup.state.value.busy}
            assertNotNull(ConfigBackup.state.value.preview)
            ConfigBackup.finish(c,true)
            waitFor{!ConfigBackup.state.value.busy}
            assertEquals(30,prefs.getInt("aa_curve_seconds",0))
        }finally{
            val edit=prefs.edit();if(old==null)edit.remove("aa_curve_seconds") else edit.putInt("aa_curve_seconds",old)
            edit.commit();file.delete()
        }
    }
    @Test fun historyRestorePreviewsAndCancelKeepsExisting(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val file=File.createTempFile("history020",".mdbackup",c.cacheDir)
        try{
            LocalBackup.start(c,Uri.fromFile(file),false)
            waitFor{!LocalBackup.state.value.busy}
            assertTrue(file.length()>0)
            LocalBackup.start(c,Uri.fromFile(file),true)
            waitFor{LocalBackup.state.value.preview!=null||!LocalBackup.state.value.busy}
            assertNotNull(LocalBackup.state.value.preview)
            LocalBackup.confirm(false)
            waitFor{!LocalBackup.state.value.busy}
            assertTrue(LocalBackup.state.value.message.contains("已取消"))
        }finally{LocalBackup.confirm(false);file.delete()}
    }
}
