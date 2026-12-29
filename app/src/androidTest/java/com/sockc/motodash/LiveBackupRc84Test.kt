package com.sockc.motodash

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LiveBackupRc84Test {
    private fun waitFor(done:()->Boolean){
        val end=System.currentTimeMillis()+60000
        while(!done()&&System.currentTimeMillis()<end)Thread.sleep(25)
        assertTrue("Timed out",done())
    }
    @Test fun legacyHistoryAndConfigurationExportWhileMonitoringDoNotStopMonitoring(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val before=MonitorService.data.value
        val history=File.createTempFile("rc84-live-history-",".mdbackup",c.cacheDir)
        val config=File.createTempFile("rc84-live-config-",".json",c.cacheDir)
        try{
            assertFalse(AssetCaptureRuntime.ENABLED)
            MonitorService.data.value=before.copy(active=true)
            LocalBackup.start(c,Uri.fromFile(history),false)
            waitFor{!LocalBackup.state.value.busy&&!AssetOperationFence.held()}
            assertTrue(LocalBackup.state.value.message,LocalBackup.state.value.message.contains("监控中备份完成"))
            val lines=history.readLines()
            assertEquals(9,JSONObject(lines.first()).getInt("version"))
            val end=JSONObject(lines.last())
            val digest=java.security.MessageDigest.getInstance("SHA-256").digest(lines.dropLast(1).joinToString("\n",postfix="\n").toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
            assertEquals(end.getString("sha256"),digest)
            assertEquals(lines.size-2,end.getInt("end"))
            assertTrue(MonitorService.data.value.active)
            ConfigBackup.start(c,Uri.fromFile(config),false)
            waitFor{!ConfigBackup.state.value.busy&&!AssetOperationFence.held()}
            assertEquals("MotoDashConfig",JSONObject(config.readText()).getString("format"))
            assertTrue(MonitorService.data.value.active)
            LocalBackup.start(c,Uri.fromFile(history),true)
            assertFalse(LocalBackup.state.value.busy)
            assertTrue(LocalBackup.state.value.message.contains("停止"))
            assertTrue(MonitorService.data.value.active)
        }finally{
            MonitorService.data.value=before
            history.delete();config.delete()
        }
    }
}
