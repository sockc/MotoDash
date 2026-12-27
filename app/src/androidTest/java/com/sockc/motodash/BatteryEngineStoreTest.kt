package com.sockc.motodash
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class BatteryEngineStoreTest{
    @Test fun checkpointRoundTripAndPackIsolation(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val p="a".repeat(64);val q="b".repeat(64)
        val start=1798300000000L
        val a=EngineSample(start,100,0.0,78.0,90,120.0,135.0,100.0,200.0,20,20)
        BatteryEngineStore.invalidate()
        c.getSharedPreferences(BatteryEngineStore.FILE,0).edit().remove(p).remove(q).commit()
        BatteryEngineStore.sample(c,p,a,135.0)
        BatteryEngineStore.pause(c)
        BatteryEngineStore.invalidate()
        assertEquals(120.0,BatteryEngineStore.load(c,p)!!.remaining!!,1e-9)
        assertNull(BatteryEngineStore.load(c,q))
        BatteryEngineStore.sample(c,p,a.copy(wall=start+86400000,at=50,inAh=135.0,outAh=280.0),135.0)
        val resumed=BatteryEngineStore.load(c,p)!!
        assertEquals(75.0,resumed.remaining!!,1e-9)
        assertEquals(BatteryBasis.COUNTER_REFERENCE,resumed.basis)
        assertEquals(resumed,BatteryEngineCodec.decode(BatteryEngineCodec.encode(resumed)))
        BatteryEngineStore.setMode(c,p,BatterySource.DASH)
        assertEquals(BatterySource.DASH,BatteryEngineStore.mode(c,p))
        assertEquals(BatterySource.FUSION,BatteryEngineStore.mode(c,q))
        BatteryEngineStore.pause(c);BatteryEngineStore.invalidate()
        c.getSharedPreferences(BatteryEngineStore.FILE,0).edit().remove(p).remove(q).remove(p+"_mode").commit()
    }
}
