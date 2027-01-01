package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class JbdBatteryFactoryTest {
    private val cells=JbdCells(listOf(3750,3752,3748,3750))
    private fun basic()=JbdBasic(15.0,12.5,70,20.0,14.0,42,4,listOf(28.4),3L,0,true,false,1,1,true,0x10)
    @Test fun normalizedCurrentAndMetadataWithoutAntFields(){
        val b=JbdBatteryFactory.from(basic(),cells)!!
        assertEquals(BmsFamily.JBD,b.family)
        assertEquals(188,b.power)
        assertEquals(12.5,b.current,0.0)
        assertEquals(4,b.delta)
        assertEquals(42,b.jbd?.cycleCount)
        assertEquals(3L,b.jbd?.balanceMask)
        assertEquals(1,b.chargeMos)
        assertEquals(0,b.dischargeMos)
        assertNull(b.mosTemperature)
        assertNull(b.balanceTemperature)
        assertNull(b.counters.chargeAh)
        assertNull(b.counters.dischargeAh)
        assertNull(b.counters.cycleAh)
        assertEquals(28,b.maxTemperature)
        val charging=JbdBatteryFactory.from(basic().copy(current=-20.0),cells)!!
        assertEquals(-300,charging.power)
    }
    @Test fun noFabricationForUnavailableFields(){
        val b=JbdBatteryFactory.from(basic().copy(temperatures=emptyList(),temperatureSensorCount=0,
            protectionMask=null,balanceMask=null,chargeMos=null,dischargeMos=null,cycleCount=null),cells)!!
        assertNull(b.maxTemperature)
        assertFalse(b.protectionKnown)
        assertEquals(-1,b.chargeMos)
        assertTrue(UnifiedBatteryStatus.reported(b).contains("告警·保护状态未知"))
        val row=BatteryLogPoint.from(1000,b)
        assertEquals(BMS_UNKNOWN_TEMPERATURE,row.temp)
        assertNull(BatteryHistoryMetric.TEMP.value(row))
        assertNull(BatteryHistoryMetric.MOS.value(row))
        assertNull(row.cumIn)
        assertNull(row.cumOut)
        assertNull(EngineSample.from(1000,100,b).temp)
        assertFalse(EngineSample.from(1000,100,b).hasCounters)
    }
    @Test fun jbdLabelsNotAntAndPartialTemperatureStillAlerts(){
        val b=JbdBatteryFactory.from(basic().copy(protectionMask=1,temperatureSensorCount=2,
            temperatures=listOf(79.0),temperatureDataComplete=false),cells)!!
        assertEquals(setOf("保护·单体过压"),BmsFlags.alarms(b))
        assertEquals(0L,b.antProtection)
        assertNull(b.maxTemperature)
        assertEquals(79,b.observedMaxTemperature)
        assertTrue(Reminder.TEMP in ReminderEngine.conditions(b,RidePreferences(temperatureC=60)))
    }
    @Test fun rejectMissingCoreOrMismatchedPhysicalData(){
        assertNull(JbdBatteryFactory.from(basic().copy(soc=null),cells))
        assertNull(JbdBatteryFactory.from(basic().copy(remaining=null),cells))
        assertNull(JbdBatteryFactory.from(basic().copy(capacity=null),cells))
        assertNull(JbdBatteryFactory.from(basic().copy(voltage=655.35),cells))
        assertNull(JbdBatteryFactory.from(basic().copy(voltage=80.0),cells))
        assertNull(JbdBatteryFactory.from(basic(),JbdCells(listOf(3750))))
        assertNull(JbdBatteryFactory.from(basic(),JbdCells(listOf(0,3750,3750,3750))))
    }
}
