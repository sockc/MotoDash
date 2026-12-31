package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class AssetRuntimeCutoverTest{
    /** CI creates a PAUSED RC10.1 receipt before the actual APK replacement.
     * It is intentionally not a live hardware or database migration fixture. */
    @Test fun pausedReceiptSurvivesCoverUpgrade(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val fixture=File(c.filesDir,"asset_release_upgrade_fixture")
        if(InstrumentationRegistry.getArguments().getString("requireUpgradeFixture")=="true")assertTrue("RC10.1 fixture missing",fixture.exists())
        else org.junit.Assume.assumeTrue(fixture.exists())
        val marker=File(c.filesDir,"asset-runtime-cutover-v1.json")
        val before=marker.readText()
        repeat(100){
            if(AssetRuntimeCutover.status==AssetRuntimeCutover.Phase.STARTING)Thread.sleep(50)
        }
        assertEquals(AssetRuntimeCutover.Phase.PAUSED,AssetRuntimeCutover.status)
        assertTrue(AssetRuntimeCutover.usesAssetPaths)
        assertFalse(AssetRuntimeCutover.active)
        assertTrue(AssetControlledMigration.connectionBlocked(c))
        assertEquals(before,marker.readText())
    }

    @Test fun localReceiptStatesAndCorruption(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val file=File.createTempFile("cutover-test-",".json",c.cacheDir)
        file.delete()
        val journal=AssetControlledJournal(file)
        val i=AssetControlledIntent(AssetId.parse("00000000-0000-4000-8000-000000000001"),"a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64),"RC10")
        try{
            assertFalse(journal.held())
            for(p in listOf("INITIAL","PREPARING","ACTIVE","PAUSED")){
                val marker=i.copy(report=p)
                journal.write(marker)
                assertTrue(journal.held())
                assertEquals(marker,journal.read())
                AssetRuntimeCutover.validateReceipt(marker,i)
            }
            assertTrue(runCatching{AssetRuntimeCutover.validateReceipt(i.copy(report="ACTIVE",rawSha="e".repeat(64)),i)}.isFailure)
            assertTrue(runCatching{AssetRuntimeCutover.validateReceipt(i.copy(report="UNKNOWN"),i)}.isFailure)
            file.writeText("{broken")
            assertTrue(journal.held())
            assertTrue(runCatching{journal.read()}.isFailure)
        }finally{journal.release()}
    }
}
