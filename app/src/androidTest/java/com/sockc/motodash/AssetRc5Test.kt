package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test

class AssetRc5Test{
    private class Fixture(val db:SQLiteDatabase){
        val repo=AssetRepository(db)
        val v=repo.createVehicle(VehicleAsset(name="FX",nominalMv=72000,createdAt=1000))
        val v2=repo.createVehicle(VehicleAsset(name="备用",nominalMv=72000,createdAt=1000))
        val a=repo.createBattery(BatteryAsset(name="A",nominalMv=72000,createdAt=1000))
        val b=repo.createBattery(BatteryAsset(name="B",nominalMv=72000,createdAt=1000))
        val bad=repo.createBattery(BatteryAsset(name="不匹配",nominalMv=60000,createdAt=1000))
        val d=repo.createDevice(DeviceAsset(name="ANT",kind=HardwareKind.BMS,bluetoothAddress="AA:BB:CC:DD:EE:01",createdAt=1000))
        val d2=repo.createDevice(DeviceAsset(name="ANT2",kind=HardwareKind.BMS,bluetoothAddress="AA:BB:CC:DD:EE:02",createdAt=1000))
        val vd=repo.createDevice(DeviceAsset(name="NIU",kind=HardwareKind.VEHICLE_BLE,bluetoothAddress="AA:BB:CC:DD:EE:03",createdAt=1000))
        val install=repo.install(BatteryInstallation(vehicle=v,battery=a,from=2000))
        val binding=repo.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,a),from=2000))
        init{
            repo.bind(DeviceBinding(device=vd,owner=AssetRef(AssetKind.VEHICLE,v),from=2000))
            repo.select(AssetSelection(v,a,a))
        }
        fun catalog()=AssetCatalog.read(repo)
    }
    // Keep the journal writer in the exact transaction for tests.
    private fun fixture(block:(Fixture)->Unit){
        val db=SQLiteDatabase.create(null)
        try{AssetSchema.prepare(db);block(Fixture(db))}finally{db.close()}
    }
    @Test fun viewingDoesNotChangeConnectionOrPermissionScope(){
        fixture{f->
            val before=f.catalog()
            val grant=NiuVehicleScope.fromTopology(CaptureTopology.resolve(f.repo,3000),"AA:BB:CC:DD:EE:03")
            val next=AssetCatalogTransaction.apply(f.db,before.revision,AssetCommand.ViewBattery(f.b),3000,false)
            assertEquals(f.b,next.selection.viewedBattery);assertEquals(f.a,next.selection.monitoredBattery);assertEquals(f.v,next.selection.vehicle)
            assertEquals(grant,NiuVehicleScope.fromTopology(CaptureTopology.resolve(f.repo,3001),"AA:BB:CC:DD:EE:03"))
            assertNull(AssetSwitchJournal.read(f.db))
            assertTrue(runCatching{AssetCatalogTransaction.apply(f.db,before.revision,AssetCommand.SelectVehicle(f.v2),4000,true)}.isFailure)
            assertTrue(runCatching{AssetCatalogTransaction.apply(f.db,next.revision,AssetCommand.SelectVehicle(f.v2),4000,false)}.isFailure)
        }
    }
    @Test fun installReplaceAndCompatibilityAtomic(){
        fixture{f->
            val start=f.catalog()
            fun change(cmd:AssetCommand,at:Long)=AssetCatalogTransaction.apply(f.db,f.catalog().revision,cmd,at,true){cat,t->AssetSwitchJournal.write(f.db,cat,t)}
            assertTrue(runCatching{change(AssetCommand.Install(f.v,f.bad,f.install,true),3000)}.isFailure)
            assertEquals(start,f.catalog());assertNull(AssetSwitchJournal.read(f.db))
            assertTrue(runCatching{change(AssetCommand.Install(f.v,f.b,f.install,false),3000)}.isFailure)
            val beforeGrant=NiuVehicleScope.fromTopology(CaptureTopology.resolve(f.repo,3000),"AA:BB:CC:DD:EE:03")
            val after=change(AssetCommand.Install(f.v,f.b,f.install,true),4000)
            assertEquals(f.b,after.selection.monitoredBattery);assertEquals(f.b,after.installed(f.v)?.battery)
            assertEquals(f.a,f.repo.installedAt(f.v,3999).single().battery)
            assertEquals(beforeGrant,NiuVehicleScope.fromTopology(CaptureTopology.resolve(f.repo,4001),"AA:BB:CC:DD:EE:03"))
            val intent=AssetSwitchJournal.read(f.db)!!
            assertTrue(intent.pending);assertEquals(after.revision,intent.revision);assertNull(intent.targets.bmsAddress)
            assertEquals("AA:BB:CC:DD:EE:03",intent.targets.vehicleAddress)
            AssetSwitchJournal.acknowledge(f.db,intent.revision)
            assertFalse(AssetSwitchJournal.read(f.db)!!.pending)
        }
    }
    @Test fun independentBatteryAndDeviceReplacementPreserveHistories(){
        fixture{f->
            fun change(cmd:AssetCommand,at:Long)=AssetCatalogTransaction.apply(f.db,f.catalog().revision,cmd,at,true)
            val oldOwner=RecordOwnership(AssetRecordType.TELEMETRY,"old",battery=f.a,device=f.d,confidence=OwnershipConfidence.CONFIRMED,observedAt=2500)
            f.repo.rememberOwnership(oldOwner)
            val replaced=change(AssetCommand.Bind(f.d2,AssetRef(AssetKind.BATTERY,f.a),f.binding),3000)
            assertEquals(f.a,replaced.bound(f.d2)?.owner?.id);assertNull(replaced.bound(f.d))
            assertEquals(oldOwner,f.repo.ownership(AssetRecordType.TELEMETRY,"old"))
            val independent=change(AssetCommand.MonitorBattery(f.b),4000)
            assertEquals(f.v,independent.selection.vehicle);assertEquals(f.a,independent.installed(f.v)?.battery)
            val topology=CaptureTopology.resolve(f.repo,4001);assertNull(topology.vehicle);assertNull(topology.gps)
            val selected=change(AssetCommand.SelectVehicle(f.v2),5000)
            assertNull(selected.selection.monitoredBattery)
            assertEquals(f.b,selected.selection.viewedBattery)
        }
    }
    @Test fun editArchiveRestoreNeverRewritesIdentity(){
        fixture{f->
            fun change(cmd:AssetCommand,at:Long)=AssetCatalogTransaction.apply(f.db,f.catalog().revision,cmd,at,true)
            val before=f.catalog().vehicles.single{it.id==f.v}
            val after=change(AssetCommand.EditVehicle(before.copy(name="FX 风速",brand="小牛")),3000)
            assertEquals(f.v,after.vehicles.single{it.name=="FX 风速"}.id)
            assertTrue(runCatching{change(AssetCommand.Archive(AssetRef(AssetKind.BATTERY,f.a)),4000)}.isFailure)
            val archived=change(AssetCommand.Archive(AssetRef(AssetKind.BATTERY,f.b)),4000)
            assertNotNull(archived.batteries.single{it.id==f.b}.archivedAt)
            val restored=change(AssetCommand.Restore(AssetRef(AssetKind.BATTERY,f.b)),5000)
            assertNull(restored.batteries.single{it.id==f.b}.archivedAt)
        }
    }
    @Test fun journalRollsBackWithRelationOnFailure(){
        fixture{f->
            val before=f.catalog()
            assertTrue(runCatching{AssetCatalogTransaction.apply(f.db,before.revision,AssetCommand.SelectVehicle(f.v2),3000,true){cat,t->
                AssetSwitchJournal.write(f.db,cat,t);error("injected crash before commit")
            }}.isFailure)
            assertEquals(before,f.catalog());assertNull(AssetSwitchJournal.read(f.db))
            assertFalse(AssetCatalogService.available())
        }
    }
}
