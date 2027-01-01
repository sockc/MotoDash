package com.sockc.motodash

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DeviceOverviewTest{
    @get:Rule val compose=createComposeRule()
    @Test fun cardsAndDiagnosticsPreserveConnectionAndNavigationCallbacks(){
        val address="AA:BB:CC:DD:EE:01"
        var connected:String?=null
        var scanCount=0
        var stopCount=0
        var vehicleAction=""
        var aaNavigation=0
        lateinit var setDashboard:(Dashboard)->Unit
        compose.setContent{
            var d by remember{mutableStateOf(Dashboard(status="离车休眠",chosen=address,antChannel=AntChannel.A))}
            SideEffect{setDashboard={d=it}}
            MaterialTheme{
                val scroll=rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll)){
                    DeviceOverview(d,VehicleState(),d.status=="BMS 已连接",DashboardSettings(),{},
                        {scanCount++},{addr,channel,_,_->connected=addr;assertEquals(AntChannel.A,channel)},{stopCount++},{act,_->vehicleAction=act},0L,{aaNavigation++},parentScroll=scroll)
                }
            }
        }
        compose.onNodeWithTag("device-card-bms").assertExists()
        compose.onNodeWithTag("device-card-vehicle").assertExists()
        compose.onNodeWithTag("device-card-aa").assertExists()
        compose.onNodeWithTag("device-assets").performScrollTo().performClick()
        compose.onNodeWithTag("asset-controlled-start").assertExists()
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onAllNodesWithText("蚂蚁 BMS").assertCountEquals(1)
        compose.onNodeWithText("连接上次设备").assertDoesNotExist()
        val quickBms=compose.onNodeWithTag("device-quick-action-bms")
        quickBms.performScrollTo()
        val quickBounds=quickBms.fetchSemanticsNode().boundsInRoot
        val stateBounds=compose.onNodeWithText("离车休眠").fetchSemanticsNode().boundsInRoot
        assertEquals(stateBounds.center.y,quickBounds.center.y,1f)
        assertTrue(quickBounds.center.x>stateBounds.center.x)
        quickBms.performClick()
        compose.runOnIdle{assertEquals(address,connected)}
        compose.onNodeWithText("扫描设备").assertDoesNotExist()
        compose.onNodeWithText("扫描并连接").assertDoesNotExist()
        compose.onNodeWithTag("device-bms-settings").performScrollTo().performClick()
        compose.onNodeWithText("连接通道与详情").assertExists()
        compose.onNodeWithTag("bms-phone-mode").assertExists()
        compose.onNodeWithText("连接上次设备").assertExists()
        compose.onNodeWithTag("device-quick-action-bms").assertDoesNotExist()
        compose.onNodeWithText("扫描设备").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,scanCount)}
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithTag("device-quick-action-vehicle").performScrollTo().performClick()
        compose.runOnIdle{assertEquals("",vehicleAction)}
        compose.onNodeWithText("自动初始化").assertExists()
        compose.onNodeWithText("扫描并连接").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(VehicleProbeService.SCAN,vehicleAction)}
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithTag("device-aa-settings").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,aaNavigation)}
        compose.onNodeWithText("复制全部诊断").assertDoesNotExist()
        compose.onNodeWithTag("device-diagnostics").performScrollTo().performClick()
        compose.onNodeWithText("复制全部诊断").assertExists()
        compose.onNodeWithTag("diag-aa").performScrollTo().performClick()
        compose.onNodeWithText("复制全部车机诊断").assertExists()
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithText("复制全部车机诊断").assertDoesNotExist()
        compose.runOnIdle{setDashboard(Dashboard(status="BMS 已连接",active=true,chosen=address,antChannel=AntChannel.A))}
        compose.onNodeWithText("断开监控").assertDoesNotExist()
        compose.onNodeWithTag("device-quick-action-bms").performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,stopCount)}
    }
    @Test fun quickWakeRowsHaveEqualHeightsAndSeparateSettingsNavigation(){
        var updates=0
        compose.setContent{
            var settings by remember{mutableStateOf(DashboardSettings(autoConnect=true))}
            MaterialTheme{
                val scroll=rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll)){
                    DeviceOverview(Dashboard(),VehicleState(),false,settings,{settings=it;updates++},
                        {},{_,_,_,_->},{},{_,_->},0L,{},parentScroll=scroll)
                }
            }
        }
        compose.onNodeWithText("靠近信号阈值").assertDoesNotExist()
        savePagePreview("RC826-device-overview.png")
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val presenceBefore=SmartPresence.settings(context)
        val carBefore=context.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE).getBoolean("aa_auto_wake",true)
        fun rowHeight(tag:String):Float{
            val row=compose.onNodeWithTag(tag+"-row")
            row.performScrollTo()
            return row.fetchSemanticsNode().boundsInRoot.height
        }
        val phone=rowHeight("wake-phone")
        assertTrue(phone>0)
        assertEquals(phone,rowHeight("wake-car"),1f)
        assertEquals(phone,rowHeight("wake-presence"),1f)
        compose.onNodeWithTag("wake-phone-switch",useUnmergedTree=true).performScrollTo().performClick()
        compose.runOnIdle{assertEquals(1,updates)}
        compose.onNodeWithTag("device-detail-back").assertDoesNotExist()
        compose.onNodeWithTag("wake-presence-label",useUnmergedTree=true).performScrollTo().performClick()
        compose.onNodeWithText("靠近信号阈值").assertExists()
        compose.onNodeWithText("靠近确认时间").assertExists()
        compose.onNodeWithText("Android Auto 协同").assertExists()
        listOf("presence-master","presence-conditions","presence-recovery","presence-status").forEach{compose.onNodeWithTag(it).assertExists()}
        listOf("wake-phone-row","wake-car-row","device-wake-permissions").forEach{compose.onNodeWithTag(it).assertDoesNotExist()}
        savePagePreview("RC826-presence.png")
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithText("靠近信号阈值").assertDoesNotExist()
        compose.onNodeWithTag("device-wake-permissions").performScrollTo().performClick()
        compose.onNodeWithText("后台权限与定位").assertExists()
        compose.onNodeWithTag("device-detail-back").assertExists()
        listOf("wake-permission-bms","wake-permission-location","wake-permission-retry").forEach{compose.onNodeWithTag(it).assertExists()}
        listOf("wake-phone-row","wake-car-row","wake-presence-row","presence-conditions").forEach{compose.onNodeWithTag(it).assertDoesNotExist()}
        savePagePreview("RC826-wake-permissions.png")
        compose.runOnIdle{
            assertEquals(1,updates)
            assertEquals(presenceBefore,SmartPresence.settings(context))
            assertEquals(carBefore,context.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE).getBoolean("aa_auto_wake",true))
        }
        compose.onNodeWithTag("device-detail-back").performScrollTo().performClick()
        compose.onNodeWithTag("wake-phone-row").assertExists()
    }
    private fun savePagePreview(name:String){
        if(android.os.Build.VERSION.SDK_INT<29)return
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val values=android.content.ContentValues().apply{
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"image/png")
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,"Download/MotoDashV182")
            put(android.provider.MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri=checkNotNull(resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
        checkNotNull(resolver.openOutputStream(uri)).use{assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
        resolver.update(uri,android.content.ContentValues().apply{put(android.provider.MediaStore.MediaColumns.IS_PENDING,0)},null,null)
    }
    @Test fun sharedHeaderGlyphsAreCompactAlignedAndIndividuallyClickable(){
        val opened=mutableListOf<String>()
        compose.setContent{
            MaterialTheme{
                Row(Modifier.background(Color(0xff11151a)).testTag("compact-header-preview")){
                    DeviceStatusIcons(Dashboard(),VehicleState(),false,{opened.add(it)},"compact-test")
                }
            }
        }
        val kinds=listOf("vehicle","bms","aa")
        val glyphs=kinds.map{kind->
            compose.onNodeWithTag("compact-test-$kind-glyph",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        }
        val targets=kinds.map{kind->
            compose.onNodeWithTag("compact-test-$kind",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        }
        glyphs.forEachIndexed{i,g->
            assertEquals(glyphs.first().center.y,g.center.y,1f)
            assertEquals(glyphs.first().width,g.width,1f)
            assertEquals(targets[i].center.y,g.center.y,1f)
            assertTrue(targets[i].height>=g.height*1.8f-1f)
        }
        val step=glyphs[1].center.x-glyphs[0].center.x
        assertEquals(step,glyphs[2].center.x-glyphs[1].center.x,1f)
        assertTrue(step<=glyphs[0].width*1.15f+1f)
        if(android.os.Build.VERSION.SDK_INT>=29){
            val bitmap=compose.onNodeWithTag("compact-header-preview").captureToImage().asAndroidBitmap()
            val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
            val values=android.content.ContentValues().apply{
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,"RC820-device-status.png")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"image/png")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,"Download/MotoDashV182")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING,1)
            }
            val uri=checkNotNull(resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
            checkNotNull(resolver.openOutputStream(uri)).use{assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
            resolver.update(uri,android.content.ContentValues().apply{put(android.provider.MediaStore.MediaColumns.IS_PENDING,0)},null,null)
        }
        kinds.forEach{kind->compose.onNodeWithTag("compact-test-$kind",useUnmergedTree=true).performClick()}
        compose.runOnIdle{assertEquals(kinds,opened)}
    }
    @Test fun visibleGlyphOutlinesShareHeightAndCenter(){
        val kinds=listOf("vehicle","bms","aa")
        compose.setContent{
            MaterialTheme{
                Row{
                    kinds.forEach{kind->
                        DeviceGlyph(kind,DeviceTone.ONLINE,Modifier.background(Color.Black).testTag("outline-"+kind),26.dp)
                    }
                }
            }
        }
        data class Bounds(val top:Int,val bottom:Int,val left:Int,val right:Int){
            val height:Int get()=bottom-top+1
            val center:Float get()=(top+bottom)/2f
        }
        val bounds=kinds.map{kind->
            val pixels=compose.onNodeWithTag("outline-"+kind).captureToImage().toPixelMap()
            var top=pixels.height;var bottom=-1;var left=pixels.width;var right=-1
            for(y in 0 until pixels.height)for(x in 0 until pixels.width){
                val p=pixels[x,y]
                if(p.alpha>.5f&&(p.red+p.green+p.blue)>.3f){
                    top=minOf(top,y);bottom=maxOf(bottom,y);left=minOf(left,x);right=maxOf(right,x)
                }
            }
            assertTrue("Rendered outline must be visible",bottom>=top&&right>=left)
            Bounds(top,bottom,left,right)
        }
        val first=bounds.first()
        bounds.forEach{b->
            assertTrue("Visible outline height must match",kotlin.math.abs(b.height-first.height)<=2)
            assertTrue("Visible vertical center must match",kotlin.math.abs(b.center-first.center)<=1.5f)
        }
    }


    @Test fun unknownCandidateRequiresExplicitBrandAndJbdDoesNotExposeAntChannel(){
        val address="AA:BB:CC:DD:EE:22"
        var selected:BmsFamily?=null
        compose.setContent{
            MaterialTheme{
                val scroll=rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll)){
                    DeviceOverview(Dashboard(status="请选择保护板",chosen=address,bmsFamily=BmsFamily.JBD,devices=listOf(Device("Unknown BMS",address,-45))),
                        VehicleState(),false,DashboardSettings(),{}, {},{_,_,family,_->selected=family},{},{_,_->},0L,{},parentScroll=scroll)
                }
            }
        }
        compose.onNodeWithTag("device-bms-settings").performScrollTo().performClick()
        compose.onNodeWithText("默认 FFE1").assertDoesNotExist()
        compose.onNodeWithText("Unknown BMS · 品牌待确认 · -45 dBm").performScrollTo().performClick()
        compose.onNodeWithTag("bms-brand-auto").assertIsNotEnabled()
        compose.onNodeWithTag("bms-brand-connect").assertIsNotEnabled()
        compose.onNodeWithTag("bms-brand-JBD").performClick()
        compose.onNodeWithTag("bms-brand-connect").performClick()
        compose.runOnIdle{assertEquals(BmsFamily.JBD,selected)}
    }

    @Test fun jkBrandUsesExplicitVariantWithoutAntChannel(){
        val address="AA:BB:CC:DD:EE:23"
        var selected:BmsFamily?=null
        var variant:String?=null
        compose.setContent{
            MaterialTheme{
                val scroll=rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll)){
                    DeviceOverview(Dashboard(status="请选择保护板",chosen=address,bmsFamily=BmsFamily.JK,
                        devices=listOf(Device("JK-TEST",address,-42,BmsFamily.JK))),
                        VehicleState(),false,DashboardSettings(),{}, {},{_,_,family,v->selected=family;variant=v},{},{_,_->},0L,{},parentScroll=scroll)
                }
            }
        }
        compose.onNodeWithTag("device-bms-settings").performScrollTo().performClick()
        compose.onNodeWithText("默认 FFE1").assertDoesNotExist()
        compose.onNodeWithText("JK-TEST · 极空 JK · 实验性 · -42 dBm").performScrollTo().performClick()
        compose.onNodeWithTag("bms-brand-auto").assertIsEnabled()
        compose.onNodeWithTag("jk-variant-auto").assertExists()
        compose.onNodeWithTag("jk-variant-JK02_32S").performClick()
        compose.onNodeWithTag("bms-brand-connect").performClick()
        compose.runOnIdle{assertEquals(BmsFamily.JK,selected);assertEquals("JK02_32S",variant)}
    }

    @Test fun jkConfirmedIdentityAndRefusalPersistOnlyForExactHardware(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val address="FA:11:22:33:44:93"
        val other="FA:11:22:33:44:94"
        val prefs=context.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE)
        val key="bms_read_family_"+SessionStore.pack(address)
        fun clean(){val edit=prefs.edit();prefs.all.keys.filter{it.startsWith(key)}.forEach{edit.remove(it)};assertTrue(edit.commit())}
        clean()
        try{
            val info=JkDeviceInfo("JK-B2A24S20P","10.XG","10.07",JkVariant.JK02_24S)
            assertTrue(BmsDeviceProfile.save(context,address,BmsFamily.JK,null))
            assertNull(BmsDeviceProfile.savedJkIdentity(context,address))
            assertTrue(BmsDeviceProfile.markVerified(context,address,BmsFamily.JK,info.variant,info))
            assertEquals(info,BmsDeviceProfile.savedJkIdentity(context,address))
            assertNull(BmsDeviceProfile.savedJkIdentity(context,other))
            assertFalse(BmsDeviceProfile.save(context,address,BmsFamily.JK,JkVariant.JK02_32S))
            assertFalse(BmsDeviceProfile.save(context,address,BmsFamily.ANT))
            assertTrue(BmsDeviceProfile.rejectJk(context,address,JkIdentityRefusal.CHANGED))
            assertFalse(BmsDeviceProfile.rejectJk(context,address,"private raw value"))
            assertEquals(JkIdentityRefusal.CHANGED,BmsDeviceProfile.blockedJkReason(context,address))
            assertNull(BmsDeviceProfile.blockedJkReason(context,other))
            val offline=Dashboard(chosen=address,bmsFamily=BmsFamily.JK).withSavedJkIdentity(context,address)
            assertTrue(offline.bmsJkIdentityHistorical);assertFalse(offline.bmsFamilyVerified)
            assertEquals(info.model,offline.bmsModel);assertEquals(info.softwareVersion,offline.bmsSoftwareVersion)
            assertEquals(JkIdentityRefusal.CHANGED,offline.bmsJkRefusal)
            assertTrue(BmsDeviceProfile.clearJkRefusal(context,address))
            assertNull(BmsDeviceProfile.blockedJkReason(context,address))
            assertEquals(info,BmsDeviceProfile.savedJkIdentity(context,address))
        }finally{clean()}
    }

    @Test fun bmsHeaderOffersReconnectForBlockedButDisconnectForSubscribedLink(){
        val address="AA:BB:CC:DD:EE:99"
        var reconnects=0;var stops=0
        lateinit var setDashboard:(Dashboard)->Unit
        val refused=Dashboard(status="连接拒绝 · 协议未核验",active=true,chosen=address,
            bmsFamily=BmsFamily.JK,bmsLink=BmsLinkState.BLOCKED,bmsJkRefusal=JkIdentityRefusal.UNSUPPORTED)
        compose.setContent{
            var dashboard by remember{mutableStateOf(refused)}
            SideEffect{setDashboard={dashboard=it}}
            MaterialTheme{
                val scroll=rememberScrollState()
                Column(Modifier.fillMaxSize().verticalScroll(scroll)){
                    DeviceOverview(dashboard,VehicleState(),false,DashboardSettings(),{},
                        {},{a,_,_,_->assertEquals(address,a);reconnects++},{stops++},{_,_->},0L,{},parentScroll=scroll)
                }
            }
        }
        compose.onNodeWithTag("device-quick-action-bms").assert(hasContentDescription("连接上次设备")).performClick()
        compose.runOnIdle{assertEquals(1,reconnects);assertEquals(0,stops)}
        compose.runOnIdle{setDashboard(refused.copy(status="等待 BMS 响应",bmsJkRefusal=null,bmsLink=BmsLinkState.SUBSCRIBED))}
        compose.onNodeWithTag("device-quick-action-bms").assert(hasContentDescription("断开监控")).performClick()
        compose.runOnIdle{assertEquals(1,reconnects);assertEquals(1,stops)}
    }
}
