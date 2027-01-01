package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class JkBatterySnapshotTest {
    @Test fun normalizedSnapshotRoundTripAndBrandFence(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val p=java.util.UUID.randomUUID().toString().replace("-","").repeat(2)
        val q=java.util.UUID.randomUUID().toString().replace("-","").repeat(2)
        val prefs=c.getSharedPreferences("motodash_battery_snapshot",0)
        try{
            val cells=listOf(3750,3752,3748,3750)
            val jbd=JbdBatteryFactory.from(JbdBasic(15.0,20.0,70,20.0,14.0,3,4,listOf(25.0),0L,0,true,true,3,1,true,1),JbdCells(cells))!!
            val jk=JkBatteryFactory.from(JkLive(variant=JkVariant.JK02_24S,voltage=15.0,current=-20.0,soc=70,capacity=20.0,remaining=14.0,
                cycleCount=12L,cells=cells,temperatures=listOf(30.0),mosTemperature=null,balanceState=2,balanceCurrent=-0.12,
                protectionMask=(1L shl 4),chargeMos=true,dischargeMos=null,cellMask=0xfL,cycleCapacity=123.456,temperatureDataComplete=false))!!
            BatterySnapshotStore.save(c,p,byteArrayOf(),1000L,jbd)
            BatterySnapshotStore.save(c,q,byteArrayOf(),2000L,jk)
            assertEquals(jbd,BatterySnapshotStore.read(c,p,BmsFamily.JBD)?.battery)
            assertNull(BatterySnapshotStore.read(c,p,BmsFamily.JK))
            assertNull(BatterySnapshotStore.read(c,q,BmsFamily.JBD))
            val cached=BatterySnapshotStore.read(c,q,BmsFamily.JK)!!
            assertEquals(jk,cached.battery)
            assertEquals(2000L,cached.capturedAt)
            assertNull(cached.battery.maxTemperature)
            assertNull(cached.battery.counters.chargeAh)
            assertFalse(cached.battery.hasProtection)
            BatterySnapshotStore.save(c,p,byteArrayOf(),3000L,jk)
            assertNull(BatterySnapshotStore.read(c,p,BmsFamily.JBD))
            assertEquals(jk,BatterySnapshotStore.read(c,p,BmsFamily.JK)?.battery)
            assertEquals(2000L,BatterySnapshotStore.read(c,q,BmsFamily.JK)?.capturedAt)
        }finally{
            prefs.edit().remove(p).remove(p+"_at").remove(p+"_family").remove(q).remove(q+"_at").remove(q+"_family").commit()
        }
    }
}
