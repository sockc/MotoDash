package com.sockc.motodash

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Emulator only, no Bluetooth or actual Android Auto host required.
 * The same callbacks used by the car Screen must publish state without
 * MonitorService, and a disabled car wake cannot dispatch a BMS request. */
class Rc4WakeIntegrationTest{
    @Test fun screenEvidencePublishesWithoutCollectorAndHandlesMultipleTokens(){
        val i=InstrumentationRegistry.getInstrumentation()
        val c=i.targetContext
        val prefs=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val old=prefs.getBoolean("aa_auto_wake",true)
        val had=prefs.contains("aa_auto_wake")
        val first=Any();val second=Any()
        try{
            prefs.edit().putBoolean("aa_auto_wake",false).commit()
            i.runOnMainSync{
                assertFalse(MonitorService.data.value.active)
                AutoWake.carOpened(c,first)
                AutoWake.carOpened(c,second)
                assertTrue(AutoWake.carVisible.value)
                assertTrue(MonitorService.data.value.aaConnected)
                AutoWake.carClosed(first)
                assertTrue(MonitorService.data.value.aaConnected)
            }
            i.waitForIdleSync()
            assertFalse(MonitorService.data.value.active)
            assertEquals("DISABLED",AutoWake.diagnostics.value.receipts[WakeSource.CAR]?.decision)
            i.runOnMainSync{
                AutoWake.carClosed(second)
                assertFalse(AutoWake.carVisible.value)
                // A real system projection, if any, would correctly keep the state online.
                assertEquals(AutoWake.diagnostics.value.projection=="CONNECTED",MonitorService.data.value.aaConnected)
            }
        }finally{
            i.runOnMainSync{AutoWake.carClosed(first);AutoWake.carClosed(second)}
            prefs.edit().apply{if(had)putBoolean("aa_auto_wake",old)else remove("aa_auto_wake")}.commit()
        }
    }
}
