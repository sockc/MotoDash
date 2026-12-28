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
    @Test fun scanResultsBelongToActiveScanOrSelection(){
        assertTrue(DevicePresentation.bmsScanResults("扫描中…"))
        assertTrue(DevicePresentation.bmsScanResults("请选择保护板"))
        assertFalse(DevicePresentation.bmsScanResults("BMS 已连接"))
        assertTrue(DevicePresentation.vehicleScanResults("扫描小牛蓝牙…"))
        assertTrue(DevicePresentation.vehicleScanResults("请选择自己的小牛车辆"))
        assertFalse(DevicePresentation.vehicleScanResults("被动监听中 · 等待车辆数据"))
    }
}
