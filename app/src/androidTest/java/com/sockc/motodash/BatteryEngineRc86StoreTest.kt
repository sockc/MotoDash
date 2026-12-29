package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class BatteryEngineRc86StoreTest{
    @Test fun legacyRc85CheckpointReadsAndNewEvidenceRoundTrips(){
        // Literal RC8.5 v1 checkpoint: no new sample, rest or event fields.
        val raw="""{"v":1,"last":{"wall":1798300000000,"at":1000,"current":0,"voltage":78.4,"soc":74,"remaining":100,"capacity":135,"i":100,"o":200,"cells":20,"temp":20,"protection":false},"rated":135,"remaining":100,"basis":"INTEGRAL","confidence":"MEDIUM","measured":[1,2,78,157],"recovered":[0,0,0,0],"reference":[0,0,0,0],"verifiedIn":true,"verifiedOut":true,"unknownGaps":0,"sinceFull":true,"witness":null,"cycle":{"start":1798299000000,"measured":[1,2,78,157],"recovered":[0,0,0,0],"invalid":false,"gaps":0},"rest":[1798300000000,78.4,20],"capacityEvidence":[],"restEvidence":[[1798299990000,1798299000000,78.4,20,100]],"events":[{"at":1798299000000,"kind":"确认满充锚点","reason":"用户确认正常充满","before":134,"after":135,"input":null,"output":null,"previousAt":null}]}"""
        val old=BatteryEngineCodec.decode(raw)
        assertEquals(100.0,old.remaining!!,1e-9)
        assertEquals(1798299000000L,old.latestFull)
        assertEquals(1,old.restEvidence.size)
        assertFalse(old.restEvidence[0].qualified)
        assertEquals(0L,old.correctionSteps)
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val key="86".repeat(32);val file=c.getSharedPreferences(BatteryEngineStore.FILE,0)
        try{
            BatteryEngineStore.invalidate()
            file.edit().putString(key,raw).commit()
            assertEquals(old,BatteryEngineStore.load(c,key))
            // The first post-restart sample remains a gap; a following adjacent reading is independently observed.
            val first=old.last.copy(wall=old.last.wall+1000,at=old.last.at+1000,deltaMv=5,speed=0.0)
            BatteryEngineStore.sample(c,key,first,135.0)
            BatteryEngineStore.sample(c,key,first.copy(wall=first.wall+1000,at=first.at+1000,remaining=104.0,soc=77),135.0)
            val next=BatteryEngineStore.load(c,key)!!
            assertEquals(1L,next.correctionSteps)
            assertEquals(4.0,next.correctionNetAh,1e-9)
            assertEquals(100.0,next.remaining!!,1e-9)
            assertEquals(next,BatteryEngineCodec.decode(BatteryEngineCodec.encode(next)))
            BatteryEngineStore.pause(c);BatteryEngineStore.invalidate()
            assertEquals(next,BatteryEngineStore.load(c,key))
        }finally{
            BatteryEngineStore.invalidate();file.edit().remove(key).commit()
        }
    }
}
