package com.sockc.motodash

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class NiuAutoSettingsTest {
    private val first="AA:BB:CC:DD:EE:01"
    private val other="AA:BB:CC:DD:EE:02"
    @Test fun persistentOptInSameBondedVehicleOnly(){
        val i=InstrumentationRegistry.getInstrumentation()
        val c=i.targetContext
        val local=c.getSharedPreferences(NiuAutoSettings.FILE,Context.MODE_PRIVATE)
        val dash=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val prior=dash.getString(VehicleProbeService.SAVED_ADDRESS,null)
        i.runOnMainSync{
            try {
                local.edit().clear().commit()
                assertEquals(2,NiuAutoSettings.stopSeconds(c))
                assertTrue(NiuAutoSettings.aaLinked(c))
                assertTrue(NiuAutoSettings.setStopSeconds(c,5))
                assertEquals(5,NiuAutoSettings.stopSeconds(c))
                assertTrue(NiuAutoSettings.setAaLinked(c,false))
                assertFalse(NiuAutoSettings.aaLinked(c))
                assertTrue(NiuAutoSettings.reserveTimed(c,1000000))
                assertFalse(NiuAutoSettings.reserveTimed(c,1000001))
                assertTrue(NiuAutoSettings.reserveTimed(c,1060000))
                assertTrue(NiuAutoSettings.reserveTimed(c,1120000))
                assertFalse(NiuAutoSettings.reserveTimed(c,1180000))
                assertFalse(NiuAutoSettings.reserveTimed(c,999999))
                assertTrue(NiuAutoSettings.reserveTimed(c,1300000))
                dash.edit().putString(VehicleProbeService.SAVED_ADDRESS,first).commit()
                NiuAutoSession.revokeRuntime("reset")
                NiuAutoSession.prepare(c,first,true)
                assertFalse(NiuAutoSession.valid(NiuAutoSession.grant))
                assertTrue(NiuAutoSettings.enable(c,first))
                NiuAutoSession.prepare(c,first,true)
                assertTrue(NiuAutoSession.valid(NiuAutoSession.grant))
                assertEquals("STABLE",NiuAutoSession.grant!!.policy.mode())
                NiuAutoSession.revokeRuntime("simulate process loss")
                NiuAutoSession.prepare(c,first,true)
                assertTrue(NiuAutoSession.valid(NiuAutoSession.grant))
                NiuAutoSettings.pause(c)
                NiuAutoSession.revokeRuntime("explicit disconnect")
                NiuAutoSession.prepare(c,first,true)
                assertTrue(NiuAutoSettings.paused(c))
                assertFalse(NiuAutoSession.valid(NiuAutoSession.grant))
                NiuAutoSettings.resume(c,first,true)
                NiuAutoSession.prepare(c,first,true)
                assertTrue(NiuAutoSession.valid(NiuAutoSession.grant))
                NiuAutoSession.revokeRuntime("stop")
                NiuAutoSession.prepare(c,first,false)
                assertFalse(NiuAutoSession.valid(NiuAutoSession.grant))
                assertNull(NiuAutoSettings.address(c))
                assertTrue(NiuAutoSettings.enable(c,first))
                dash.edit().putString(VehicleProbeService.SAVED_ADDRESS,other).commit()
                NiuAutoSession.prepare(c,other,true)
                assertNull(NiuAutoSettings.address(c))
                assertFalse(NiuAutoSession.valid(NiuAutoSession.grant))
                assertTrue(NiuAutoSettings.enable(c,other))
                NiuAutoSession.prepare(c,other,true)
                NiuAutoSession.disable(c)
                assertNull(NiuAutoSettings.address(c))
                assertFalse(NiuAutoSession.valid(NiuAutoSession.grant))
                assertTrue(NiuAutoSettings.reserveLaunch(c))
                assertFalse(NiuAutoSettings.reserveLaunch(c))
            }finally{
                NiuAutoSession.disable(c)
                local.edit().clear().commit()
                dash.edit().putString(VehicleProbeService.SAVED_ADDRESS,prior).commit()
            }
        }
    }
}

