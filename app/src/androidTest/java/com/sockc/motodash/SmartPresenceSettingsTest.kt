package com.sockc.motodash

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*

/** Does not require a real BLE device, start a foreground service, or modify vehicle consent. */
class SmartPresenceSettingsTest {
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val p get()=c.getSharedPreferences("smart_presence_local_v1",Context.MODE_PRIVATE)
    @Before fun clear(){SmartPresence.disable(c);p.edit().clear().commit()}
    @After fun reset(){SmartPresence.disable(c);p.edit().clear().commit()}
    @Test fun phoneConnectionModeIsRememberedForEachSavedBms(){
        val dash=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val a="AA:BB:CC:DD:EE:11";val b="AA:BB:CC:DD:EE:12"
        val keys=listOf("address",VehicleProbeService.SAVED_ADDRESS,"phone_bms_mode_"+a,"phone_bms_mode_"+b)
        val before=keys.associateWith{dash.getString(it,null)}
        try{
            dash.edit().putString(VehicleProbeService.SAVED_ADDRESS,"AA:BB:CC:DD:EE:13").putString("address",a).remove("phone_bms_mode_"+a).remove("phone_bms_mode_"+b).commit()
            assertEquals(BmsPhoneMode.SMART,AutoWake.phoneMode(c))
            AutoWake.setPhoneMode(c,a,BmsPhoneMode.SIGNAL)
            dash.edit().putString("address",b).commit()
            assertEquals(BmsPhoneMode.SMART,AutoWake.phoneMode(c))
            AutoWake.setPhoneMode(c,b,BmsPhoneMode.DIRECT)
            dash.edit().putString("address",a).commit()
            assertEquals(BmsPhoneMode.SIGNAL,AutoWake.phoneMode(c))
            dash.edit().remove(VehicleProbeService.SAVED_ADDRESS).commit()
            assertEquals(BmsPhoneMode.DIRECT,AutoWake.phoneMode(c))
        }finally{
            val edit=dash.edit();before.forEach{(key,value)->if(value==null)edit.remove(key)else edit.putString(key,value)};edit.commit()
            AutoWake.phoneClosed()
        }
    }
    @Test fun defaultsAreOptInAndSettingsStayBounded(){
        assertEquals(SmartPresence.Settings(false,-70,3,true,true),SmartPresence.settings(c))
        SmartPresence.update(c,-111,88,false,false)
        assertEquals(SmartPresence.Settings(false,-90,15,false,false),SmartPresence.settings(c))
        SmartPresence.update(c,-1,0,true,true)
        assertEquals(SmartPresence.Settings(false,-45,1,true,true),SmartPresence.settings(c))
    }
    @Test fun disabledOrBogusDeliveryCannotEnterServicePath(){
        val i=Intent(c,MonitorService::class.java).setAction(MonitorService.AUTO_CONNECT)
            .putExtra("wake_source",WakeSource.PRESENCE.name)
            .putExtra(SmartPresence.GENERATION,"old").putExtra(SmartPresence.REQUEST,"forged")
            .putExtra(SmartPresence.TARGET,"00:11:22:33:44:55")
        assertFalse(SmartPresence.beginDelivery(c,i))
        p.edit().putBoolean("enabled",true).putString(SmartPresence.GENERATION,"new").commit()
        assertFalse(SmartPresence.beginDelivery(c,i))
    }
    @Test fun legacyConsentWithoutPinnedBmsCannotWake(){
        p.edit().putBoolean("enabled",true).putBoolean("scan_registered",true)
            .putString("generation","old").commit()
        SmartPresence.vehicleBindingChanged(c)
        assertFalse(SmartPresence.settings(c).enabled)
        assertFalse(p.getBoolean("scan_registered",true))
    }
    @Test fun disabledRebootRestorationRetainsConservativeVisit(){
        if(Build.VERSION.SDK_INT<31)return
        p.edit().putBoolean("enabled",true).putBoolean("reboot",false)
            .putString("visit_state","COMPLETED").putLong("request_at",123).putLong("absent",321).commit()
        SmartPresence.restored(c,true)
        assertTrue(p.getBoolean("boot_suspended",false))
        assertEquals("UNCERTAIN",p.getString("visit_state",null))
        assertEquals(-1L,p.getLong("request_at",0))
        assertEquals(-1L,p.getLong("absent",0))
    }
    @Test fun repeatedRadioOffPreservesVisitAndLogsOnce(){
        if(Build.VERSION.SDK_INT<31)return
        p.edit().putBoolean("enabled",true).putBoolean("scan_registered",true)
            .putBoolean("cdm_observing",true).putString("visit_state","COMPLETED")
            .putInt("requests",1).putLong("absent",1000).putLong("returned",32000).commit()
        SmartPresence.radioOff(c)
        val events=p.getString("events","")
        SmartPresence.radioOff(c)
        assertEquals(events,p.getString("events",""))
        assertEquals("COMPLETED",p.getString("visit_state",null))
        assertEquals(1,p.getInt("requests",0))
        assertEquals(-1L,p.getLong("absent",0))
        assertEquals(-1L,p.getLong("returned",0))
        assertFalse(p.getBoolean("scan_registered",true))
        assertFalse(p.getBoolean("cdm_observing",true))
    }
    @Test fun completedRadioCyclePersistsRecoveryWithoutResettingVisit(){
        if(Build.VERSION.SDK_INT<31)return
        p.edit().putBoolean("enabled",true).putBoolean("scan_registered",true)
            .putString("visit_state","COMPLETED").putString("request_token","receipt")
            .putInt("requests",1).commit()
        SmartPresence.radioOff(c)
        assertEquals(-2L,p.getLong("restart_at",-1))
        assertEquals("RADIO",p.getString("restart_source",null))
        assertEquals(1,p.getInt("requests",0))
        SmartPresence.radioOff(c)
        assertEquals(-2L,p.getLong("restart_at",-1))
        SmartPresence.suppressCurrentVisit(c)
        assertEquals(-1L,p.getLong("restart_at",0))
        assertEquals("",p.getString("request_token",null))
    }
}

