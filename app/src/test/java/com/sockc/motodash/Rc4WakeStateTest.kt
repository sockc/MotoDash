package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class Rc4WakeStateTest{
    @Test fun activeScreenIsConnectionEvenWithoutSystemProjection(){
        val screen=AaWakeState(projected=false).update(screen=true)
        assertTrue(screen.connected)
        assertEquals(1L,screen.epoch)
        val lateFalse=screen.update(projected=false)
        assertTrue(lateFalse.connected)
        assertEquals(screen.epoch,lateFalse.epoch)
        assertFalse(lateFalse.update(screen=false).connected)
    }
    @Test fun hostAndScreenShareOneOpportunityAndStaleTicketsFail(){
        val projected=AaWakeState().update(projected=true)
        val both=projected.update(screen=true)
        assertEquals(projected.epoch,both.epoch)
        val hostOnly=both.update(screen=false)
        assertTrue(hostOnly.accepts(projected.epoch))
        val disconnected=hostOnly.update(projected=false)
        assertFalse(disconnected.accepts(projected.epoch))
        val reconnected=disconnected.update(screen=true)
        assertFalse(reconnected.accepts(projected.epoch))
        assertTrue(reconnected.accepts(reconnected.epoch))
    }
    @Test fun boundedStartupRetry(){
        val delays=(0..20).mapNotNull{AaWakeState.startupDelay(it)}
        assertEquals(5,delays.size)
        assertEquals(11500L,delays.sum())
        assertNull(AaWakeState.startupDelay(-1))
        assertNull(AaWakeState.startupDelay(5))
    }
    @Test fun phoneWaitingDoesNotOverwriteCarDelivery(){
        var r=emptyMap<WakeSource,WakeSourceReceipt>()
        r=r.recordWake(WakeSource.CAR,"SERVICE_REQUESTED",1,request=true)
        r=r.recordWake(WakeSource.CAR,"SERVICE_CONNECT_PATH",2)
        r=r.recordWake(WakeSource.PHONE,"PHONE_WAIT_SMART",3)
        r=r.recordWake(WakeSource.PRESENCE,"DENIED",4)
        assertEquals("SERVICE_CONNECT_PATH",r[WakeSource.CAR]?.decision)
        assertEquals(1,r[WakeSource.CAR]?.requests)
        assertEquals("PHONE_WAIT_SMART",r[WakeSource.PHONE]?.decision)
        assertEquals("DENIED",r[WakeSource.PRESENCE]?.decision)
    }
    @Test fun onlyExplicitlyVerifiedStartupMayStageVehicleScope(){
        val starting=AssetRuntimeCutover.Phase.STARTING
        assertFalse(NiuVehicleScope.canStage(true,false,true,false,starting))
        assertTrue(NiuVehicleScope.canStage(true,false,true,true,starting))
        assertFalse(NiuVehicleScope.canStage(false,false,true,true,starting))
        assertFalse(NiuVehicleScope.canStage(true,false,false,true,starting))
        assertFalse(NiuVehicleScope.canStage(true,false,true,true,AssetRuntimeCutover.Phase.PAUSED))
        assertFalse(NiuVehicleScope.canStage(true,false,true,true,AssetRuntimeCutover.Phase.RECOVERY))
        assertTrue(NiuVehicleScope.canStage(true,true,true,false,AssetRuntimeCutover.Phase.ACTIVE))
    }
}
