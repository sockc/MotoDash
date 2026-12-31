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
            assertTrue(report.contains("双车辆 / 双电池 / 双 BMS / 双原车 BLE：隔离副本通过"))
            assertTrue(report.contains("合成骑行与充电归属、模型键、原始归属与来源指纹：通过"))
            assertTrue(report.contains("两车辆仪表 / 动画设置及昼夜壁纸载荷 A→B→A：隔离副本通过"))
            assertTrue(report.contains("双车辆自动连接与靠近参数载荷（不含布防授权）：隔离副本通过"))
            assertTrue(report.contains("结果：PASS"));assertTrue(report.contains("真实迁移与采集开关：关闭"))
            assertEquals(before,SessionStore.all(c))
            assertFalse(AssetMigration.RUNTIME_ENABLED);assertFalse(AssetCaptureRuntime.ENABLED);assertFalse(AssetActivationPolicy.READY)
            SessionStore.backupAccess(c){db->assertFalse(AssetBackupMetadata.hasCatalog(db))}
        }finally{assertTrue(directory.deleteRecursively())}
    }
}
