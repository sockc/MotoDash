package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class AssetRc7Test{
    @Test fun currentCarAndViewedBatteryNeverMix(){
        val db=SQLiteDatabase.create(null)
        try{
            AssetSchema.prepare(db)
            val r=AssetRepository(db)
            val v=r.createVehicle(VehicleAsset(name="FX",createdAt=1000))
            val v2=r.createVehicle(VehicleAsset(name="other",createdAt=1000))
            val a=r.createBattery(BatteryAsset(name="A",nominalMv=72000,ratedMah=135000,createdAt=1000))
            val b=r.createBattery(BatteryAsset(name="B",nominalMv=72000,ratedMah=80000,createdAt=1000))
            val d=r.createDevice(DeviceAsset(name="ANT",kind=HardwareKind.BMS,bluetoothAddress="AA:BB:CC:DD:EE:01",createdAt=1000))
            val d2=r.createDevice(DeviceAsset(name="ANT2",kind=HardwareKind.BMS,bluetoothAddress="AA:BB:CC:DD:EE:02",createdAt=1000))
            r.install(BatteryInstallation(vehicle=v,battery=a,from=2000))
            r.install(BatteryInstallation(vehicle=v2,battery=b,from=2000))
            r.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,a),from=2000))
            r.bind(DeviceBinding(device=d2,owner=AssetRef(AssetKind.BATTERY,b),from=2000))
            r.select(AssetSelection(v,a,b))
            val old=CaptureTopology.resolve(r,3000).bms!!.scope
            AssetCaptureRegistry.register(db,old,3000)
            val ride=SessionRecord("r1",old.storageKey,SessionKind.RIDE,3100,3300,seconds=100.0,km=4.0,dischargeWh=120.0,startSoc=90,maxDelta=5,maxTemp=20)
            r.rememberOwnership(CaptureSession(ride.id,ride.kind,old,ride.start).ownership())
            val p=AssetDashboardProjection(AssetCatalog.read(r),AssetHistoryIndex.read(db))
            assertEquals(b,p.viewedBattery);assertEquals(a,p.monitoredBattery)
            assertEquals(old.storageKey,p.carPack(Dashboard(active=true,pack=old.storageKey)))
            assertEquals(AssetModelKeys.range(v,a),p.rangeKey())
            assertEquals(p.rangeKey(),p.rangeKeyFor(old.storageKey));assertNull(p.rangeKeyFor("f".repeat(64)));assertNull(p.rangeKeyFor(null))
            assertEquals(30.0,p.historical(listOf(ride),null)!!,0.0001)
            r.select(AssetSelection(v2,b,a))
            val new=CaptureTopology.resolve(r,4000).bms!!.scope
            AssetCaptureRegistry.register(db,new,4000)
            val switched=AssetDashboardProjection(AssetCatalog.read(r),AssetHistoryIndex.read(db))
            assertNull(switched.carPack(Dashboard(active=true,pack=old.storageKey)))
            assertEquals(new.storageKey,switched.carPack(Dashboard(active=true,pack=new.storageKey)))
            assertNotEquals(p.rangeKey(),switched.rangeKey());assertNull(switched.historical(listOf(ride),null))
            assertNull(switched.rangeKeyFor(old.storageKey));assertEquals(switched.rangeKey(),switched.rangeKeyFor(new.storageKey))
            assertNotEquals(p.engineKey(old.storageKey),switched.engineKey(new.storageKey))
        }finally{db.close()}
    }
    @Test fun vehicleProfilesAllowOnlyDisplaySettingsAndExactBackup(){
        val db=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val r=AssetRepository(db);val v=r.createVehicle(VehicleAsset(name="FX",createdAt=1000))
            val raw=org.json.JSONObject().put("settings",org.json.JSONObject().put("aa_speed_scale",100).put("aa_dashboard_theme","GT").put("metric_order","RANGE,VOLTAGE")).put("images",org.json.JSONObject()).toString()
            AssetVehicleProfiles.save(db,v,raw,2000)
            assertEquals(raw,AssetVehicleProfiles.read(db,v))
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false,rows::add)
            assertTrue(rows.any{it.table==AssetVehicleProfiles.TABLE})
            AssetBackupMetadata.validate{out->rows.forEach(out)}
            val injected=org.json.JSONObject().put("settings",org.json.JSONObject().put("vehicle_saved_address","AA:BB:CC:DD:EE:01")).put("images",org.json.JSONObject()).toString()
            assertTrue(runCatching{AssetVehicleProfiles.decode(injected)}.isFailure)
            assertFalse(ConfigBackup.instrumentKey("niu_auto_init_local_v1"))
            assertFalse(ConfigBackup.instrumentKey("auto_connect"))
        }finally{db.close()}
    }
    @Test fun profileSwitchCachePreservesConnectionAndLocalGrant(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val before=AssetVehicleProfiles.capture(c);val prior=AssetVehicleProfiles.cacheId(c)
        val address=p.getString("address",null);val vehicleAddress=p.getString(VehicleProbeService.SAVED_ADDRESS,null)
        val localGrant=c.getSharedPreferences(NiuAutoSettings.FILE,Context.MODE_PRIVATE).all.toMap()
        try{
            val one=AssetId.new();val two=AssetId.new()
            val a=org.json.JSONObject().put("settings",org.json.JSONObject().put("aa_speed_scale",100).put("aa_dashboard_theme","GT")).put("images",org.json.JSONObject()).toString()
            val b=org.json.JSONObject().put("settings",org.json.JSONObject().put("aa_speed_scale",80).put("aa_dashboard_theme","POINTER")).put("images",org.json.JSONObject()).toString()
            AssetVehicleProfiles.applyCache(c,one,a);assertEquals(100,SurfaceOptions.read(c).speedLimit)
            AssetVehicleProfiles.applyCache(c,two,b);assertEquals(80,SurfaceOptions.read(c).speedLimit)
            AssetVehicleProfiles.applyCache(c,one,a);assertEquals(SurfaceView.GT,SurfaceOptions.read(c).theme)
            assertEquals(address,p.getString("address",null));assertEquals(vehicleAddress,p.getString(VehicleProbeService.SAVED_ADDRESS,null))
            assertEquals(localGrant,c.getSharedPreferences(NiuAutoSettings.FILE,Context.MODE_PRIVATE).all)
        }finally{AssetVehicleProfiles.applyCache(c,prior,before)}
    }
}
