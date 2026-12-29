package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test

class AssetRc3Test {
    private class Fixture(val db:SQLiteDatabase){
        val repo=AssetRepository(db)
        val v=repo.createVehicle(VehicleAsset(name="FX",createdAt=1000))
        val v2=repo.createVehicle(VehicleAsset(name="FX2",createdAt=1000))
        val a=repo.createBattery(BatteryAsset(name="A",createdAt=1000))
        val b=repo.createBattery(BatteryAsset(name="B",createdAt=1000))
        val antAddress="AA:BB:CC:DD:EE:01"
        val vehicleAddress="AA:BB:CC:DD:EE:02"
        val d=repo.createDevice(DeviceAsset(name="ANT",kind=HardwareKind.BMS,bluetoothAddress=antAddress,createdAt=1000))
        val d2=repo.createDevice(DeviceAsset(name="ANT",kind=HardwareKind.BMS,bluetoothAddress="AA:BB:CC:DD:EE:03",createdAt=1000))
        val vd=repo.createDevice(DeviceAsset(name="NIU",kind=HardwareKind.VEHICLE_BLE,bluetoothAddress=vehicleAddress,createdAt=1000))
        val install=repo.install(BatteryInstallation(vehicle=v,battery=a,from=2000))
        val bind=repo.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,a),from=2000))
        init{
            repo.bind(DeviceBinding(device=vd,owner=AssetRef(AssetKind.VEHICLE,v),from=2000))
            repo.bind(DeviceBinding(device=d2,owner=AssetRef(AssetKind.BATTERY,b),from=2000))
            repo.select(AssetSelection(v,a,a))
        }
        fun topology(at:Long=3000)=CaptureTopology.resolve(repo,at)
        fun ant(r:AssetCaptureRouter,at:Long=3000)=r.connect(CaptureSource.BMS,d,antAddress,at)!!
    }
    private fun fixture(block:(Fixture)->Unit){
        val db=SQLiteDatabase.create(null)
        try{
            AssetSchema.prepare(db)
            db.execSQL("CREATE TABLE sessions(id TEXT PRIMARY KEY,pack TEXT NOT NULL)")
            block(Fixture(db))
        }finally{db.close()}
    }
    @Test fun staleCallbackAndReconnectUseSameImmutableScope(){
        fixture{f->
            val r=AssetCaptureRouter(f.topology())
            assertNull(r.connect(CaptureSource.BMS,f.d,"AA:BB:CC:DD:EE:FF",3000))
            assertNull(r.connect(CaptureSource.BMS,f.d2,f.antAddress,3000))
            val first=f.ant(r)
            val captured=r.stamp(first,3100)!!
            assertNull(r.stamp(first,2999))
            // Long parking silence is not a transport loss.
            assertNotNull(r.stamp(first,120000))
            r.disconnect(first)
            assertNull(r.stamp(first,120001))
            val next=f.ant(r,121000)
            assertNotEquals(first,next);assertEquals(first.scope,next.scope)
            r.disconnect(first)
            assertNotNull(r.stamp(next,121001))
            assertEquals(f.a,captured.scope.battery)
            assertEquals(f.d,captured.scope.device)
        }
    }
    @Test fun viewingHistoryDoesNotSwitchAndActiveRideBlocksTransfer(){
        fixture{f->
            val r=AssetCaptureRouter(f.topology())
            val token=f.ant(r)
            val ride=r.beginSession("ride1",SessionKind.RIDE,r.stamp(token,3100)!!,3100)!!
            f.repo.select(AssetSelection(f.v,f.a,f.b))
            assertTrue(r.transition(f.topology(3200)))
            assertNotNull(r.stamp(token,3201))
            // Fixture makes a mutation behind the router to simulate the future
            // switch coordinator proposing a changed topology.
            f.repo.detach(f.install,4000)
            f.repo.install(BatteryInstallation(vehicle=f.v2,battery=f.a,from=4000))
            f.repo.select(AssetSelection(f.v2,f.a,f.a))
            val next=f.topology(4000)
            assertFalse(r.transition(next))
            r.disconnect(token)
            assertNotNull(r.activeSession("ride1"))
            assertEquals(ride,r.finish("ride1"))
            assertTrue(r.transition(next))
            val re=f.ant(r,4001)
            assertEquals(f.v2,re.scope.vehicle)
            assertNotEquals(token.scope.storageKey,re.scope.storageKey)
            assertNull(r.stamp(token,4002))
            assertEquals(f.v,ride.ownership().vehicle)
        }
    }
    @Test fun standaloneBatteryHasNoVehicleOrGpsAndChargeProtectsScope(){
        fixture{f->
            f.repo.select(AssetSelection(f.v,f.b,f.a))
            val t=f.topology()
            assertTrue(t.standalone);assertNull(t.vehicle);assertNull(t.gps)
            val r=AssetCaptureRouter(t)
            assertNull(r.connect(CaptureSource.VEHICLE_BLE,f.vd,f.vehicleAddress,3100))
            assertNull(r.connect(CaptureSource.GPS,null,null,3100))
            val token=r.connect(CaptureSource.BMS,f.d2,"AA:BB:CC:DD:EE:03",3100)!!
            val stamp=r.stamp(token,3200)!!
            assertNull(r.beginSession("ride",SessionKind.RIDE,stamp,3200))
            val charge=r.beginSession("charge",SessionKind.CHARGE,stamp,3200)!!
            assertNull(charge.ownership().vehicle);assertEquals(f.b,charge.ownership().battery)
            f.repo.select(AssetSelection(f.v,f.a,f.a))
            assertFalse(r.transition(f.topology(3300)))
            r.finish("charge");assertTrue(r.transition(f.topology(3300)))
        }
    }
    @Test fun speedPairRequiresCurrentMatchingInstallationAndSource(){
        fixture{f->
            val r=AssetCaptureRouter(f.topology())
            val b=f.ant(r)
            val v=r.connect(CaptureSource.VEHICLE_BLE,f.vd,f.vehicleAddress,3000)!!
            val gps=r.connect(CaptureSource.GPS,null,null,3000)!!
            val bs=r.stamp(b,3100)!!
            val vs=r.stamp(v,3100)!!
            assertTrue(r.paired(bs,vs));assertTrue(r.paired(bs,r.stamp(gps,3100)!!))
            r.disconnect(v)
            assertFalse(r.paired(bs,vs))
            val newV=r.connect(CaptureSource.VEHICLE_BLE,f.vd,f.vehicleAddress,3200)!!
            assertTrue(r.paired(bs,r.stamp(newV,3200)!!))
            val otherRouter=AssetCaptureRouter(f.topology())
            assertFalse(r.paired(otherRouter.stamp(f.ant(otherRouter),3200)!!,r.stamp(gps,3200)!!))
        }
    }
    @Test fun repeatedMacIsAmbiguousAndDeviceReplacementHasNewPartition(){
        fixture{f->
            val old=f.topology().bms!!.scope
            AssetCaptureRegistry.register(f.db,old,3000)
            val duplicate=f.repo.createDevice(DeviceAsset(name="ANT",kind=HardwareKind.BMS,bluetoothAddress=f.antAddress,createdAt=1000))
            f.repo.unbind(f.bind,4000)
            f.repo.bind(DeviceBinding(device=duplicate,owner=AssetRef(AssetKind.BATTERY,f.a),from=4000))
            val new=f.topology(4000).bms!!.scope
            assertEquals(old.battery,new.battery);assertNotEquals(old.device,new.device)
            assertNotEquals(old.storageKey,new.storageKey)
            AssetCaptureRegistry.register(f.db,new,4000)
            assertEquals(old,AssetCaptureRegistry.read(f.db,old.storageKey))
            assertEquals(new,AssetCaptureRegistry.read(f.db,new.storageKey))
            f.repo.bind(DeviceBinding(device=f.d,owner=AssetRef(AssetKind.BATTERY,f.b),slot="secondary",from=4000))
            assertNull(f.topology(4100).bms)
        }
    }
    @Test fun ownershipAndCheckpointAreAtomicAndCannotReassign(){
        fixture{f->
            val r=AssetCaptureRouter(f.topology())
            val token=f.ant(r)
            val scope=token.scope
            AssetCaptureRegistry.register(f.db,scope,3000)
            val pin=r.beginSession("ride1",SessionKind.RIDE,r.stamp(token,3100)!!,3100)!!
            val record=SessionRecord("ride1",scope.storageKey,SessionKind.RIDE,3100,4100,startSoc=90,maxDelta=5,maxTemp=20)
            fun write(owner:CaptureSession,ok:Boolean){
                f.db.beginTransaction()
                try{
                    AssetCaptureRegistry.rememberSession(f.db,record,owner)
                    f.db.execSQL("INSERT OR REPLACE INTO sessions VALUES(?,?)",arrayOf(record.id,record.pack))
                    if(ok)f.db.setTransactionSuccessful()
                }finally{f.db.endTransaction()}
            }
            write(pin,false)
            assertNull(f.repo.ownership(AssetRecordType.RIDE,"ride1"))
            write(pin,true);write(pin,true)
            val stored=f.repo.ownership(AssetRecordType.RIDE,"ride1")
            assertEquals(pin.ownership(),stored)
            assertTrue(runCatching{write(pin.copy(scope=scope.copy(battery=f.b)),true)}.isFailure)
            assertEquals(stored,f.repo.ownership(AssetRecordType.RIDE,"ride1"))
            assertTrue(runCatching{f.db.execSQL("DELETE FROM asset_capture_scopes WHERE storage_key=?",arrayOf(scope.storageKey))}.isFailure)
        }
    }
    @Test fun gateStaysClosedAndLegacyPackUnchanged(){
        assertFalse(AssetCaptureRuntime.ENABLED)
        assertFalse(AssetMigration.RUNTIME_ENABLED)
        assertTrue(AssetCaptureRuntime.accepts(null,3000))
        assertTrue(AssetCaptureRuntime.canUseVehicle())
        assertEquals("old-pack",AssetCaptureRuntime.pack(null,"old-pack"))
    }
}
