package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class AssetPreflightTest{
    @Test fun actualAppDatabaseRehearsalPreservesLegacyAndKeepsGatesClosed(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val directory=File(c.cacheDir,"preflight-test-"+UUID.randomUUID().toString())
        require(directory.mkdirs())
        try{
            val before=SessionStore.all(c)
            val report=AssetPreflightRunner.verify(c,directory)
            assertTrue(report.contains("结果：PASS"));assertTrue(report.contains("真实迁移与采集开关：关闭"))
            assertEquals(before,SessionStore.all(c))
            assertFalse(AssetMigration.RUNTIME_ENABLED);assertFalse(AssetCaptureRuntime.ENABLED);assertFalse(AssetActivationPolicy.READY)
            SessionStore.backupAccess(c){db->assertFalse(AssetBackupMetadata.hasCatalog(db))}
        }finally{assertTrue(directory.deleteRecursively())}
    }
}
