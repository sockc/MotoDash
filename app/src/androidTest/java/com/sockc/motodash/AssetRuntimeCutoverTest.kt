package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class AssetRuntimeCutoverTest{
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
