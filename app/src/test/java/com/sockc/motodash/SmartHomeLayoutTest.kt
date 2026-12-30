package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SmartHomeLayoutTest{
    @Test fun smartProfilesShareRelatedScenesAndFixedDoesNotReorder(){
        val initial=SmartHomeLayout()
        assertEquals(SmartHomeModule.PREPARATION,initial.modules("APPROACHING").first())
        assertEquals(initial.modules("APPROACHING"),initial.modules("PREPARING"))
        assertEquals(SmartHomeModule.BATTERY,initial.modules("RIDING").first())
        assertEquals(SmartHomeModule.RIDE,initial.modules("RIDING")[2])
        assertEquals(initial.modules("RIDING"),initial.modules("TEMPORARY_STOP"))
        assertEquals(SmartHomeModule.BATTERY,initial.modules("CHARGING").first())
        assertEquals(SmartHomeModule.CHARGE,initial.modules("CHARGING")[2])
        assertEquals(initial.modules("CHARGING"),initial.modules("CHARGE_PAUSED"))
        assertEquals(SmartHomeModule.BATTERY,initial.modules("PARKED").first())
        assertEquals(SmartHomeModule.PARKING,initial.modules("PARKED")[2])
        assertEquals(SmartHomeModule.BATTERY,initial.modules("UNKNOWN").first())
        val fixed=initial.copy(smart=false)
        assertEquals(fixed.modules("OFFLINE"),fixed.modules("RIDING"))
        assertEquals(fixed.modules("OFFLINE"),fixed.modules("CHARGING"))
    }
    @Test fun customizationsRoundTripWithoutCrossSceneReorderOrDuplicateShortcuts(){
        val initial=SmartHomeLayout()
        val edited=initial.moveModule(SmartHomeLayoutGroup.RIDING,SmartHomeModule.BATTERY,1)
            .toggle(SmartHomeModule.TODAY).toggle(SmartHomeMetric.DELTA)
            .moveMetric(SmartHomeMetric.CURRENT,-1)
            .toggle(SmartHomeShortcut.OVERLAY).toggle(SmartHomeShortcut.HISTORY)
            .moveShortcut(SmartHomeShortcut.HISTORY,-1)
        assertEquals(initial.modules("OFFLINE").filterNot{it==SmartHomeModule.TODAY},edited.modules("OFFLINE"))
        assertEquals(SmartHomeModule.SHORTCUTS,edited.modules("RIDING").first())
        assertFalse(SmartHomeModule.TODAY in edited.modules("PARKED"))
        assertEquals(SmartHomeMetric.CURRENT,edited.metrics.first())
        assertFalse(SmartHomeMetric.DELTA in edited.metrics)
        assertEquals(4,edited.shortcuts.size)
        assertEquals(edited,edited.toggle(SmartHomeShortcut.CHARGE))
        assertEquals(edited,SmartHomeLayout.decode(edited.encode()))
        val fixed=edited.copy(smart=false).moveModule(SmartHomeLayoutGroup.RIDING,SmartHomeModule.BATTERY,1)
        assertEquals(SmartHomeModule.SHORTCUTS,fixed.modules("CHARGING").first())
        assertEquals(edited.sceneOrders,fixed.sceneOrders)
        assertEquals(fixed,SmartHomeLayout.decode(fixed.encode()))
    }
    @Test fun malformedOrOutOfBoundsConfigurationFailsClosed(){
        assertNull(SmartHomeLayout.decode(null))
        assertNull(SmartHomeLayout.decode("v2|smart"))
        assertNull(SmartHomeLayout.decode("X".repeat(2049)))
        val valid=SmartHomeLayout().encode()
        assertNull(SmartHomeLayout.decode(valid.replaceFirst("BATTERY,SHORTCUTS","BATTERY,BATTERY")))
        assertNull(SmartHomeLayout.decode(valid.replaceFirst("smart","other")))
        assertNull(SmartHomeLayout.decode(valid.replaceFirst("INSTRUMENT,CURVES,DEVICES,OVERLAY","INSTRUMENT,CURVES,DEVICES,OVERLAY,ENERGY")))
        assertNull(SmartHomeLayout.decode(valid.replaceFirst("VOLTAGE,CURRENT","made_up,CURRENT")))
        assertEquals(SmartHomeLayout(),SmartHomeLayout.decode(valid))
    }
}
