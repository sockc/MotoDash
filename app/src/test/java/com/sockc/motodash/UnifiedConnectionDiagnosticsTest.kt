package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class UnifiedConnectionDiagnosticsTest {
    @Test fun aggregateDoesNotRepeatRawIdentifiersAndPayloads(){
        val mac="AA:BB:CC:DD:EE:FF"
        val token="secret-access-credential-001"
        val bms=Dashboard(status="连接失败 $mac $token",chosen=mac,
            bmsHardwareVersion=token,bmsSoftwareVersion=token,bmsJkVariant=token,bmsModel=token,
            diagnostics=AntDiagnostics(lastFailure="GATT $mac $token",events=listOf(token),trace=listOf("$mac $token"),stage=token,services=token))
        val vehicle=VehicleState(status="等待连接 $mac $token",selectedAddress=mac,selectedName=token,
            events=listOf(token),frames=listOf(VehicleFrame(1,token,10,token,null)),
            subscriptions=setOf(token),received=1)
        val wake=WakeDiagnostic(source=token,stage=token,failure=token,lastDecision=token,phoneEvidence=token,
            receipts=mapOf(WakeSource.PHONE to WakeSourceReceipt(token,1,1,1)))
        val text=listOf(UnifiedConnectionDiagnostics.bms(bms,1000),UnifiedConnectionDiagnostics.vehicle(vehicle,1000),
            UnifiedConnectionDiagnostics.wake(wake),UnifiedConnectionDiagnostics.reason(token)).joinToString("\n")
        assertFalse(text.contains(mac))
        assertFalse(text.contains(token))
        assertTrue(text.contains("原始收发捕获=1"))
        assertTrue(text.contains("rx=1"))
        assertTrue(text.contains("targetSaved=true"))
    }
    @Test fun animationObservationsAreNotFrameCounts(){
        val c=SurfaceAnimationObservedCounter()
        val base=SurfaceLifecycleTrace(serviceAt=1,sessionAt=2,screenAt=3,surfaceAt=4,layoutAt=5)
        c.observe(base)
        repeat(9){c.observe(base.copy(animationInitAt=6))}
        assertEquals(1L to 0L,c.counts())
        repeat(9){c.observe(base.copy(animationInitAt=6,fallbackReason="FX lower rate"))}
        assertEquals(1L to 1L,c.counts())
        c.observe(base.copy(animationInitAt=6,fallbackReason="FX disabled"))
        assertEquals(1L to 2L,c.counts())
        c.observe(base.copy(surfaceAt=10,layoutAt=11,animationInitAt=12))
        assertEquals(2L to 2L,c.counts())
    }
}
