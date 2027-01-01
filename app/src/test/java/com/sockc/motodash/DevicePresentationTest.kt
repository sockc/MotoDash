package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test

class DevicePresentationTest{
    @Test fun normalSleepDisconnectedAreNotAlerts(){
        assertEquals(DeviceTone.IDLE,DevicePresentation.bms("离车休眠",false,false).tone)
        assertEquals(DeviceTone.IDLE,DevicePresentation.vehicle("未连接",false,false,false).tone)
        assertEquals(DeviceTone.IDLE,DevicePresentation.aa(false).tone)
        assertEquals(DeviceTone.ONLINE,DevicePresentation.bms("BMS 已连接",true,true).tone)
        assertEquals(DeviceTone.ONLINE,DevicePresentation.vehicle("被动监听中 · 等待车辆数据",true,false,false).tone)
        assertEquals(DeviceTone.CONNECTING,DevicePresentation.bms("连接中…",true,false).tone)
        assertEquals(DeviceTone.WARNING,DevicePresentation.bms("通知订阅失败",true,false).tone)
        assertEquals(DeviceTone.WARNING,DevicePresentation.vehicle("小牛连接失败",false,false,false).tone)
        assertEquals(DeviceTone.IDLE,DevicePresentation.bms("未发现蚂蚁设备",true,false).tone)
    }
    @Test fun actualVehicleLinkAndBmsRecoveryDriveIconTones(){
        val silent=VehicleState(status="被动监听中 · 等待车辆数据",connected=true,subscriptions=setOf("speed"))
        assertEquals(DeviceTone.ONLINE,DevicePresentation.vehicle(silent).iconTone)
        assertEquals(DeviceTone.ONLINE,DevicePresentation.vehicle(silent.copy(status="原车探测失败 · 保留原订阅",pending=true)).iconTone)
        assertEquals(DeviceTone.CONNECTING,DevicePresentation.vehicle(VehicleState(status="小牛连接中…",discovering=true)).iconTone)
        val failed=Dashboard(status="通知订阅失败",active=true,chosen="AA:BB:CC:DD:EE:01",diagnostics=AntDiagnostics(stage="FAILED"))
        assertEquals(DeviceTone.WARNING,DevicePresentation.bms(failed,false).tone)
        assertEquals(DeviceTone.CONNECTING,DevicePresentation.bms(failed,false).iconTone)
        assertEquals(DeviceTone.IDLE,DevicePresentation.bms(failed.copy(status="离车休眠",active=false),false).iconTone)
        assertEquals(DeviceTone.ONLINE,DevicePresentation.aa(true).iconTone)
    }
    @Test fun scanResultsBelongToActiveScanOrSelection(){
        assertTrue(DevicePresentation.bmsScanResults("扫描中…"))
        assertTrue(DevicePresentation.bmsScanResults("请选择保护板"))
        assertFalse(DevicePresentation.bmsScanResults("BMS 已连接"))
        assertTrue(DevicePresentation.vehicleScanResults("扫描小牛蓝牙…"))
        assertTrue(DevicePresentation.vehicleScanResults("请选择自己的小牛车辆"))
        assertFalse(DevicePresentation.vehicleScanResults("被动监听中 · 等待车辆数据"))
    }

    @Test fun allBrandsRequireCurrentVerifiedDataAndNeverGreenForStaleOrWrongFamily(){
        for(family in BmsFamily.entries){
            val sample=Battery(72.0,2.0,70,100.0,70.0,144,listOf(3600,3600),listOf(20),21,22,0L,0L,0,1,1,family=family)
            val d=Dashboard(status="BMS 已连接",active=true,chosen="AA:BB:CC:DD:EE:01",pack="p",battery=sample,batteryAt=1000,
                bmsFamily=family,bmsFamilyVerified=true,bmsLink=BmsLinkState.DATA_READY)
            assertEquals(sample,UnifiedEnergy.live(d,"p",3999L))
            assertEquals(DeviceTone.ONLINE,DevicePresentation.bms(d,true).iconTone)
            assertNull(UnifiedEnergy.live(d,"p",4000L))
            assertEquals("数据过期",DevicePresentation.bms(d,false).label)
            assertEquals(DeviceTone.CONNECTING,DevicePresentation.bms(d,false).iconTone)
            assertNull(UnifiedEnergy.live(d.copy(bmsFamilyVerified=false),"p",1100L))
            assertNull(UnifiedEnergy.live(d.copy(bmsFamily=BmsFamily.entries.first{it!=family}),"p",1100L))
            assertNull(UnifiedEnergy.live(d,"other",1100L))
            assertNull(UnifiedEnergy.live(d.copy(active=false),"p",1100L))
            assertNull(UnifiedEnergy.live(d.copy(bmsLink=BmsLinkState.SUBSCRIBED),"p",1100L))
            assertEquals(DeviceTone.IDLE,DevicePresentation.bms(d.copy(active=false),true).iconTone)
        }
    }
    @Test fun actualTransportPhasesDoNotInferRetryFromStaleDiagnostics(){
        val d=Dashboard(status="通知订阅失败",active=true,chosen="AA:BB:CC:DD:EE:01",diagnostics=AntDiagnostics(stage="FAILED"))
        val blocked=d.copy(bmsLink=BmsLinkState.BLOCKED)
        assertEquals(DeviceTone.WARNING,DevicePresentation.bms(blocked,false).tone)
        assertEquals(DeviceTone.IDLE,DevicePresentation.bms(blocked,false).iconTone)
        assertFalse(DevicePresentation.bmsCanStop(blocked))
        assertFalse(DevicePresentation.bmsTransportConnected(blocked,false))
        val retry=d.copy(bmsLink=BmsLinkState.RETRY_WAIT)
        assertEquals(DeviceTone.CONNECTING,DevicePresentation.bms(retry,false).iconTone)
        assertTrue(DevicePresentation.bmsCanStop(retry))
        assertFalse(DevicePresentation.bmsTransportConnected(retry,false))
        val subscribed=d.copy(status="等待 BMS 响应",bmsLink=BmsLinkState.SUBSCRIBED)
        assertEquals("已订阅待帧",DevicePresentation.bms(subscribed,false).label)
        assertTrue(DevicePresentation.bmsTransportConnected(subscribed,false))
        assertTrue(DevicePresentation.bmsCanStop(subscribed))
        assertFalse(DevicePresentation.bmsCanStop(d.copy(bmsLink=BmsLinkState.SELECTING)))
        assertFalse(DevicePresentation.bmsCanStop(d.copy(bmsLink=BmsLinkState.IDLE)))
        assertTrue(DevicePresentation.bmsScanResults(d.copy(bmsLink=BmsLinkState.SCANNING)))
        assertTrue(DevicePresentation.bmsScanResults(d.copy(bmsLink=BmsLinkState.SELECTING)))
        assertFalse(DevicePresentation.bmsScanResults(blocked))
    }
    @Test fun setupCallbacksAndOwnerCountsAreBoundedAndPhaseFenced(){
        assertTrue(BmsLinkState.CONNECTING.acceptsConnectedCallback)
        assertFalse(BmsLinkState.BLE_CONNECTED.acceptsConnectedCallback)
        assertTrue(BmsLinkState.BLE_CONNECTED.canBeginDiscovery)
        assertFalse(BmsLinkState.DISCOVERING.canBeginDiscovery)
        assertTrue(BmsLinkState.DISCOVERING.acceptsServicesCallback)
        assertFalse(BmsLinkState.SUBSCRIBING.acceptsServicesCallback)
        assertTrue(BmsLinkState.SUBSCRIBING.acceptsSubscriptionCallback(false))
        assertFalse(BmsLinkState.SUBSCRIBING.acceptsSubscriptionCallback(true))
        assertFalse(BmsLinkState.SUBSCRIBED.acceptsSubscriptionCallback(false))
        assertFalse(BmsLinkState.SUBSCRIBING.acceptsNotifications(true))
        assertFalse(BmsLinkState.SUBSCRIBED.acceptsNotifications(false))
        assertTrue(BmsLinkState.SUBSCRIBED.acceptsNotifications(true))
        assertTrue(BmsLinkState.DATA_READY.acceptsNotifications(true))
        assertFalse(BmsLinkState.BLOCKED.acceptsNotifications(true))
        assertFalse(BmsLinkState.DATA_READY.acceptsWriteCallback(true,false))
        assertTrue(BmsLinkState.SUBSCRIBED.acceptsWriteCallback(true,true))
        assertEquals(BmsRuntimeCounts(1,1,0,0),BmsRuntimeCounts.fromFlags(true,false,false,false))
        assertEquals(BmsRuntimeCounts(1,0,0,0),BmsRuntimeCounts.fromFlags(true,true,false,false))
        assertEquals(BmsRuntimeCounts(0,0,1,0),BmsRuntimeCounts.fromFlags(false,false,true,false))
        assertEquals(BmsRuntimeCounts(0,0,0,1),BmsRuntimeCounts.fromFlags(false,false,false,true))
        assertEquals(BmsRuntimeCounts(),BmsRuntimeCounts.fromFlags(false,false,false,false))
    }
}
