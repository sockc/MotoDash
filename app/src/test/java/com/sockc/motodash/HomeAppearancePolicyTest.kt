package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class HomeAppearancePolicyTest{
    @Test fun settingsRoundTripAndRejectInvalidRanges(){
        val a=HomeVehicleAppearance(standby=HomeFxTheme.OFF,ride=HomeFxTheme.ARC,scale=87,offset=-6,brightness=70,thickness=120,speed=65,color=HomeFxColor.BLUE)
        assertEquals(a,HomeVehicleAppearance.decode(a.encode()))
        assertNull(HomeVehicleAppearance.decode(a.copy(scale=500).encode()))
        assertNull(HomeVehicleAppearance.decode(a.copy(speed=0).encode()))
        assertNull(HomeVehicleAppearance.decode(a.copy(offset=50).encode()))
        assertNull(HomeVehicleAppearance.decode("v1|unknown"))
        assertEquals(a.ride,a.withTheme(HomeFxMode.CHARGE,HomeFxTheme.OFF).ride)
    }
    @Test fun scopeNamesRejectTraversalAndSeparateVehicles(){
        val a=HomeAppearanceStore.scope(AssetId.new())
        val b=HomeAppearanceStore.scope(AssetId.new())
        assertNotEquals(a,b)
        assertNotEquals(HomeAppearanceStore.imageName(a),HomeAppearanceStore.imageName(b))
        assertTrue(HomeAppearanceStore.isImageName(HomeAppearanceStore.imageName(a)))
        assertTrue(HomeAppearanceStore.isProfileKey(HomeAppearanceStore.profileKey(b)))
        assertFalse(HomeAppearanceStore.isImageName("home_vehicle_image_v1_../../foo.png"))
        assertFalse(HomeAppearanceStore.isProfileKey("home_vehicle_appearance_v1_../../foo"))
        assertFalse(HomeAppearanceStore.isImageName("aa_wall_day.jpg"))
        assertEquals("legacy",HomeAppearanceStore.scope(null))
    }
    @Test fun readinessAndPriorityRespectEvidenceAndUserOrder(){
        val e=SmartHomeEvidence(now=1000,assetKey="v",monitorActive=true,bmsLive=true,vehicleConnected=true,vehicleRx=true,motion=SmartHomeMotion.STATIONARY)
        assertTrue(HomeSceneUi.ready(e))
        assertEquals("待骑行",HomeSceneUi.title(SmartHomeScene.UNKNOWN,e,null))
        assertFalse(HomeSceneUi.ready(e.copy(bmsLive=false)))
        assertFalse(HomeSceneUi.ready(e.copy(chargeActive=true)))
        val ride=e.copy(rideActive=true)
        val layout=SmartHomeLayout()
        assertEquals(SmartHomeModule.RIDE,HomeSceneUi.modules(layout,SmartHomeScene.RIDING,ride,null).first())
        val fixed=SmartHomeLayout(smart=false)
        assertEquals(fixed.modules("RIDING"),HomeSceneUi.modules(fixed,SmartHomeScene.RIDING,ride,null))
        assertFalse(SmartHomeModule.RIDE in HomeSceneUi.modules(layout.toggle(SmartHomeModule.RIDE),SmartHomeScene.RIDING,ride,null))
        val custom=layout.moveModule(SmartHomeLayoutGroup.RIDING,SmartHomeModule.RIDE,1)
        assertEquals(custom.modules("RIDING"),HomeSceneUi.modules(custom,SmartHomeScene.RIDING,ride,null))
    }
}
