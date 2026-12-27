package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class RidePreferencesTest {
    @Test fun configurableRange(){
        assertEquals(124.56,SessionStats.range(100.0,50.0)!!,0.001)
        assertEquals(87.6,SessionStats.range(100.0,50.0,60.0,20)!!,0.001)
        assertNull(SessionStats.range(100.0,Double.NaN,72.0,10))
        assertNull(SessionStats.range(100.0,50.0,Double.NaN,10))
        val p=RidePreferences(nominalV=Double.NaN,ratedAh=-1.0,reserve=999,deltaMv=0,temperatureC=200,lowSoc=100).normalized()
        assertEquals(72.0,p.nominalV,0.0);assertEquals(135.0,p.ratedAh,0.0);assertEquals(40,p.reserve);assertEquals(5,p.deltaMv);assertEquals(100,p.temperatureC);assertEquals(50,p.lowSoc)
    }
    @Test fun demoSignAndCellCount(){
        val p=RidePreferences()
        val cruise=DemoEngine.sample(DemoScene.CRUISE,5,p)
        val charge=DemoEngine.sample(DemoScene.CHARGE,5,p)
        val bad=DemoEngine.sample(DemoScene.IMBALANCE,0,p)
        assertEquals(20,cruise.battery.cells.size);assertTrue(cruise.speed>0&&cruise.battery.power>0)
        assertEquals(0.0,charge.speed,0.0);assertTrue(charge.battery.power<0)
        assertTrue(bad.battery.delta>=p.deltaMv);assertTrue(bad.battery.mos>=p.temperatureC)
    }
    @Test fun remindersRequireSustainedDataAndNoRepeats(){
        val p=RidePreferences(alerts=true)
        val b=DemoEngine.sample(DemoScene.LOW,0,p).battery
        val engine=ReminderEngine()
        for(i in 0..4)assertTrue(engine.step(i*1000L,b,p).active.isEmpty())
        assertEquals(setOf(Reminder.SOC),engine.step(5000,b,p).raised)
        assertTrue(engine.step(6000,b,p).raised.isEmpty())
        assertTrue(engine.step(7000,null,p).active.isEmpty())
        for(i in 8..13)assertTrue(engine.step(i*1000L,b,p).raised.isEmpty())
        assertTrue(engine.step(15000,b,p.copy(alerts=false)).active.isEmpty())
    }
    @Test fun missingIntervalsDontTrigger(){
        val p=RidePreferences(alerts=true);val b=DemoEngine.sample(DemoScene.LOW,0,p).battery
        val e=ReminderEngine()
        e.step(1000,b,p)
        assertTrue(e.step(9000,b,p).active.isEmpty())
        for(i in 10..13)assertTrue(e.step(i*1000L,b,p).active.isEmpty())
        assertEquals(setOf(Reminder.SOC),e.step(14000,b,p).raised)
    }
}

