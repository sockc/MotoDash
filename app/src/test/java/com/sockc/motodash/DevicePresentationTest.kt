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
}
