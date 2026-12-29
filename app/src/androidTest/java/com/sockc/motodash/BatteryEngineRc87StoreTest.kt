package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class BatteryEngineRc87StoreTest {
    @Test fun legacyGapQualificationIsNotProofButHistoryAndAnchorAreKept(){
        val sample=EngineSample(1798300001000L,1000,0.0,78.4,74,100.0,135.0,100.0,200.0,20,20,bootCount=7)
        val state=BatteryEngine.initial(sample,135.0).copy(
            basis=BatteryBasis.INTEGRAL,confidence=BatteryConfidence.MEDIUM,sinceFull=true,
            verifiedIn=true,verifiedOut=true,measured=EngineAmounts(input=1.0),
            recovered=EngineAmounts(output=0.5),reference=EngineAmounts(input=.3),lastFullAt=sample.wall-1000)
        val legacy=org.json.JSONObject(BatteryEngineCodec.encode(state)).also{it.remove("gapProofPolicy")}.toString()
        val upgraded=BatteryEngineCodec.decode(legacy)
        assertFalse(upgraded.verifiedIn);assertFalse(upgraded.verifiedOut);assertNull(upgraded.witness)
        assertEquals(state.remaining,upgraded.remaining)
        assertEquals(state.lastFullAt,upgraded.lastFullAt)
        assertEquals(state.measured,upgraded.measured)
        assertEquals(state.reference,upgraded.reference)
        assertEquals(state.recovered,upgraded.recovered)
        assertEquals(state.events,upgraded.events)
        assertTrue(upgraded.anchoredEstimate)
        assertEquals(state,BatteryEngineCodec.decode(BatteryEngineCodec.encode(state)))
    }
    @Test fun rejectedSampleBreaksPersistedProofAndLiveContinuity(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val key="87".repeat(32);val file=c.getSharedPreferences(BatteryEngineStore.FILE,0)
        val sample=EngineSample(1798300001000L,1000,-12.5,78.4,74,100.0,135.0,100.0,200.0,20,20,bootCount=7)
        val original=BatteryEngine.initial(sample,135.0).copy(
            basis=BatteryBasis.INTEGRAL,confidence=BatteryConfidence.MEDIUM,sinceFull=true,
            verifiedIn=true,verifiedOut=true,cycle=EngineCycle(sample.wall))
        try{
            BatteryEngineStore.invalidate()
            assertTrue(file.edit().putString(key,BatteryEngineCodec.encode(original)).commit())
            val endpoint=sample.copy(wall=sample.wall+1000,at=sample.at+1000,inAh=100.003)
            BatteryEngineStore.sample(c,key,endpoint,135.0)
            val accepted=BatteryEngineStore.load(c,key)!!
            assertTrue(accepted.verifiedIn)
            BatteryEngineStore.invalidateInterval(c,key)
            val held=BatteryEngineStore.load(c,key)!!
            assertEquals(accepted.last,held.last)
            assertEquals(accepted.remaining,held.remaining)
            assertEquals(accepted.measured,held.measured)
            assertFalse(held.verifiedIn);assertTrue(held.cycle!!.invalid)
            val next=endpoint.copy(wall=endpoint.wall+1000,at=endpoint.at+1000,inAh=100.006)
            BatteryEngineStore.sample(c,key,next,135.0)
            val recovered=BatteryEngineStore.load(c,key)!!
            assertEquals(BatteryBasis.COUNTER_REFERENCE,recovered.basis)
            assertFalse(recovered.sinceFull)
            assertEquals(accepted.measured,recovered.measured)
            assertEquals(accepted.recovered,recovered.recovered)
            assertEquals(.003,recovered.reference.input,1e-9)
            BatteryEngineStore.pause(c);BatteryEngineStore.invalidate()
            assertEquals(recovered,BatteryEngineStore.load(c,key))
        }finally{
            BatteryEngineStore.invalidate();file.edit().remove(key).commit()
        }
    }
}
