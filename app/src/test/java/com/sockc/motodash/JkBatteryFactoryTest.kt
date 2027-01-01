package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class JkBatteryFactoryTest {
    private fun live()=JkLive(
        variant=JkVariant.JK02_24S,voltage=15.0,current=20.0,soc=70,capacity=20.0,remaining=14.0,cycleCount=12L,
        cells=listOf(3750,3752,3748,3750),temperatures=listOf(28.4,29.1),mosTemperature=30.0,
        balanceState=1,balanceCurrent=0.124,protectionMask=0L,chargeMos=true,dischargeMos=false,cellMask=0xfL,
        cycleCapacity=123.456,temperatureDataComplete=true)

    @Test fun normalizesReadOnlyMetadataAndKeepsCountersUnknown(){
        val b=JkBatteryFactory.from(live())!!
        assertEquals(BmsFamily.JK,b.family)
        assertEquals(300,b.power)
        assertEquals(20.0,b.current,0.0)
        assertEquals(4,b.delta)
        assertEquals(30,b.mosTemperature)
        assertEquals(30,b.maxTemperature)
        assertNull(b.balanceTemperature)
        assertEquals(1,b.chargeMos)
        assertEquals(0,b.dischargeMos)
        assertEquals(12L,b.jk?.cycleCount)
        assertEquals(123.456,b.jk?.cycleCapacity!!,1e-9)
        assertEquals(0.124,b.jk?.balanceCurrent!!,1e-9)
        assertNull(b.counters.cycleAh)
        assertNull(b.counters.chargeAh)
        assertNull(b.counters.dischargeAh)
        assertNull(b.counters.chargeSeconds)
        assertFalse(EngineSample.from(1000,100,b).hasCounters)
        assertEquals(-300,JkBatteryFactory.from(live().copy(current=-20.0))!!.power)
    }

    @Test fun missingOptionalValuesAndPartialTempsNeverBecomePhysicalZeros(){
        val b=JkBatteryFactory.from(live().copy(temperatures=emptyList(),temperatureDataComplete=false,mosTemperature=null,
            cycleCount=null,cycleCapacity=null,balanceState=null,balanceCurrent=null,chargeMos=null,dischargeMos=null,protectionMask=null))!!
        assertNull(b.mosTemperature)
        assertNull(b.maxTemperature)
        assertNull(b.jk?.balanceCurrent)
        assertNull(b.jk?.cycleCount)
        assertFalse(b.protectionKnown)
        assertEquals(-1,b.chargeMos)
        val row=BatteryLogPoint.from(1000,b)
        assertEquals(BMS_UNKNOWN_TEMPERATURE,row.temp)
        assertNull(BatteryHistoryMetric.TEMP.value(row))
        assertNull(BatteryHistoryMetric.MOS.value(row))
        assertNull(row.cumIn);assertNull(row.cumOut)
        assertNull(EngineSample.from(1000,100,b).temp)
        assertTrue(UnifiedBatteryStatus.reported(b).contains("告警·保护状态未知"))
        val partial=JkBatteryFactory.from(live().copy(temperatureDataComplete=false,temperatures=listOf(79.0),mosTemperature=null))!!
        assertNull(partial.maxTemperature)
        val independentMos=JkBatteryFactory.from(live().copy(temperatureDataComplete=false,temperatures=listOf(26.0),mosTemperature=35.0))!!
        assertNull(independentMos.maxTemperature)
        assertEquals(35,independentMos.mosTemperature)
        assertEquals(35,independentMos.observedMaxTemperature)
        assertTrue(Reminder.TEMP in ReminderEngine.conditions(partial,RidePreferences(temperatureC=60)))
    }

    @Test fun excludesNonFaultAndUnknownBitsWithoutAntInterpretation(){
        val b=JkBatteryFactory.from(live().copy(variant=JkVariant.JK02_32S,
            protectionMask=(1L shl 4) or (1L shl 18) or (1L shl 19) or (1L shl 29)))!!
        assertFalse(b.hasProtection)
        assertTrue(BmsFlags.alarms(b).isEmpty())
        assertEquals(1L shl 29,b.jk?.unknownStatusMask)
        assertEquals(3,b.jk?.ordinaryStatus?.size)
        val fault=JkBatteryFactory.from(live().copy(protectionMask=(1L shl 11) or (1L shl 4)))!!
        assertEquals(setOf("保护·单体欠压"),BmsFlags.alarms(fault))
        assertEquals(0L,fault.antProtection)
        assertEquals(0L,fault.antWarning)
        assertTrue(fault.hasProtection)
    }

    @Test fun refusesMissingCoreInvalidDataAndAmbiguousCellMask(){
        assertNull(JkBatteryFactory.from(live().copy(capacity=null)))
        assertNull(JkBatteryFactory.from(live().copy(soc=null)))
        assertNull(JkBatteryFactory.from(live().copy(remaining=null)))
        assertNull(JkBatteryFactory.from(live().copy(current=100000.0)))
        assertNull(JkBatteryFactory.from(live().copy(voltage=655.35)))
        assertNull(JkBatteryFactory.from(live().copy(voltage=100.0)))
        assertNull(JkBatteryFactory.from(live().copy(voltage=18.0)))
        assertNull(JkBatteryFactory.from(live().copy(cells=listOf(0,3750,3750,3750))))
        assertNull(JkBatteryFactory.from(live().copy(cellMask=0x1dL)))
        assertNull(JkBatteryFactory.from(live().copy(protectionMask=1L shl 18)))
    }

    @Test fun usesExistingEnergyAndDistancePipelineWithoutOfflineGapCompensation(){
        val b=JkBatteryFactory.from(live())!!
        val tracker=SessionTracker{"jk-test"}
        val wall=100000L
        fun sample(t:Long)=SessionSample("test",t,wall+t,36.0,b.power.toDouble(),b.current,b.soc,b.delta,
            b.maxTemperature?:BMS_UNKNOWN_TEMPERATURE,SpeedSource.GPS,b.counters.chargeAh,b.counters.dischargeAh,b.voltage,b.remaining)
        (0..12).forEach{tracker.step(sample(it*1000L))}
        val ride=tracker.active!!
        assertEquals(12.0,ride.seconds,1e-9)
        assertEquals(0.12,ride.km,1e-9)
        assertEquals(1.0,ride.dischargeWh,1e-9)
        assertEquals(20.0*12/3600,ride.dischargeAh!!,1e-9)
        assertNull(ride.endIn);assertNull(ride.endOut)
        tracker.step(null,keepRide=true)
        tracker.step(sample(72000),keepRide=true)
        tracker.step(sample(73000),keepRide=true)
        assertEquals(13.0,tracker.active!!.seconds,1e-9)
        assertEquals(20.0*13/3600,tracker.active!!.dischargeAh!!,1e-9)
        val before=BatteryLogPoint.from(wall,b)
        val after=BatteryLogPoint.from(wall+60000,b)
        assertNull(CounterGapClassifier.classify("test",before,after,CounterGapContext(reason=BatteryLogRecoveryReason.TRANSPORT_CLOSED)))
    }
}
