package com.sockc.motodash

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

class SmartHomeLayoutSettingsTest{
    @get:Rule val compose=createComposeRule()
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs get()=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    private var old:String?=null
    @Before fun prepare(){
        old=prefs.all[SmartHomeLayoutStore.KEY] as? String
        prefs.edit().remove(SmartHomeLayoutStore.KEY).commit()
    }
    @After fun restore(){
        ConfigBackup.finish(c,null)
        val edit=prefs.edit()
        val prior=old
        if(prior==null)edit.remove(SmartHomeLayoutStore.KEY)else edit.putString(SmartHomeLayoutStore.KEY,prior)
        edit.commit()
    }
    @Test fun selectModeReorderHideAndRestoreDefaults(){
        compose.setContent{
            MaterialTheme{
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){
                    SmartHomeLayoutSettings{}
                }
            }
        }
        compose.onNodeWithTag("home-layout-smart").assertIsSelected()
        compose.onNodeWithTag("home-layout-fixed").performClick()
        compose.onNodeWithTag("home-layout-fixed").assertIsSelected()
        compose.onNodeWithTag("home-layout-module-BATTERY-down").performScrollTo().performClick()
        compose.runOnIdle{
            assertFalse(SmartHomeLayoutStore.read(c).smart)
            assertEquals(SmartHomeModule.SHORTCUTS,SmartHomeLayoutStore.read(c).fixedOrder.first())
        }
        compose.onNodeWithTag("home-layout-module-TODAY-check").performScrollTo().performClick().assertIsOff()
        compose.runOnIdle{assertTrue(SmartHomeModule.TODAY in SmartHomeLayoutStore.read(c).hidden)}
        compose.onNodeWithTag("home-layout-shortcut-OVERLAY-check").performScrollTo().performClick().assertIsOff()
        compose.onNodeWithTag("home-layout-shortcut-HISTORY-check").performScrollTo().performClick().assertIsOn()
        compose.runOnIdle{
            assertEquals(listOf(SmartHomeShortcut.INSTRUMENT,SmartHomeShortcut.CURVES,SmartHomeShortcut.DEVICES,SmartHomeShortcut.HISTORY),SmartHomeLayoutStore.read(c).shortcuts)
        }
        compose.onNodeWithTag("home-layout-reset").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(SmartHomeLayout(),SmartHomeLayoutStore.read(c))}
    }
    private fun waitFor(condition:()->Boolean){
        val deadline=System.currentTimeMillis()+20000L
        while(!condition()&&System.currentTimeMillis()<deadline)Thread.sleep(100)
        assertTrue(condition())
    }
    @Test fun preferenceExportPreviewAndRestoreUsesSamePortableFormat(){
        val uriFile=File.createTempFile("smart-home-layout",".json",c.cacheDir)
        try{
            val custom=SmartHomeLayout(smart=false).toggle(SmartHomeModule.RECENT)
                .toggle(SmartHomeShortcut.OVERLAY).toggle(SmartHomeShortcut.HISTORY)
            SmartHomeLayoutStore.update(c){custom}
            ConfigBackup.start(c,Uri.fromFile(uriFile),false)
            waitFor{!ConfigBackup.state.value.busy}
            assertTrue(uriFile.length()>0)
            assertTrue(uriFile.readText().contains(SmartHomeLayoutStore.KEY))
            SmartHomeLayoutStore.update(c){SmartHomeLayout()}
            ConfigBackup.start(c,Uri.fromFile(uriFile),true)
            waitFor{ConfigBackup.state.value.preview!=null||!ConfigBackup.state.value.busy}
            assertNotNull(ConfigBackup.state.value.preview)
            assertEquals(SmartHomeLayout(),SmartHomeLayoutStore.read(c))
            ConfigBackup.finish(c,true)
            waitFor{!ConfigBackup.state.value.busy}
            assertEquals(custom,SmartHomeLayoutStore.read(c))
        }finally{
            ConfigBackup.finish(c,null)
            uriFile.delete()
        }
    }
}
