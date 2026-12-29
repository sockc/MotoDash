package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test

class AssetFinalGuardTest{
    @Test fun onlyUnusedEmptyArchiveCanBeDeletedAndIdentityNeverReused(){
        val db=SQLiteDatabase.create(null);val restored=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val repo=AssetRepository(db)
            val v=repo.createVehicle(VehicleAsset(name="无关联空档案",createdAt=1000))
            val b=repo.createBattery(BatteryAsset(name="已有历史",createdAt=1000))
            val ref=AssetRef(AssetKind.VEHICLE,v);val br=AssetRef(AssetKind.BATTERY,b)
            repo.rememberOwnership(RecordOwnership(AssetRecordType.CHARGE,"old",battery=b,confidence=OwnershipConfidence.CONFIRMED,observedAt=1200))
            assertTrue(repo.canDeleteEmpty(ref));assertFalse(repo.canDeleteEmpty(br))
            var catalog=AssetCatalog.read(repo)
            assertTrue(ref in catalog.emptyDeletable);assertFalse(br in catalog.emptyDeletable)
            assertTrue(runCatching{AssetCatalogTransaction.apply(db,catalog.revision,AssetCommand.DeleteEmpty(br),2000,true)}.isFailure)
            catalog=AssetCatalogTransaction.apply(db,catalog.revision,AssetCommand.DeleteEmpty(ref),2000,true)
            assertTrue(catalog.vehicles.isEmpty());assertFalse(repo.canDeleteEmpty(ref))
            assertTrue(runCatching{repo.createVehicle(VehicleAsset(id=v,name="重复身份",createdAt=3000))}.isFailure)
            assertNotNull(repo.ownership(AssetRecordType.CHARGE,"old"))
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false,rows::add)
            assertTrue(rows.any{it.table=="asset_empty_tombstones"})
            AssetBackupMetadata.validate{out->rows.forEach(out)}
            AssetBackupMetadata.prepareSession(restored)
            repeat(2){AssetBackupMetadata.transaction(restored){AssetBackupMetadata.applySession(restored){out->rows.forEach(out)}}}
            assertEquals(AssetCatalog.read(repo),AssetCatalog.read(AssetRepository(restored)))
            assertTrue(runCatching{AssetRepository(restored).createVehicle(VehicleAsset(id=v,name="重复",createdAt=4000))}.isFailure)
        }finally{restored.close();db.close()}
    }
    @Test fun longOriginalLogKeyRetainsExactProvenance(){
        val db=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val r=AssetRepository(db)
            val b=r.createBattery(BatteryAsset(name="A",createdAt=1000))
            val d=r.createDevice(DeviceAsset(name="ANT",kind=HardwareKind.BMS,createdAt=1000))
            r.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,b),from=2000))
            val key=AssetHistoryIndex.key("logs","a".repeat(64),"1|2|3|"+"12345:67890;".repeat(61))
            assertTrue(key.length>512)
            val o=RecordOwnership(AssetRecordType.RAW_BMS_EVENT,key,battery=b,device=d,confidence=OwnershipConfidence.CONFIRMED,observedAt=3000)
            r.rememberOwnership(o)
            assertEquals(o,r.ownership(o.type,key))
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false,rows::add)
            AssetBackupMetadata.validate{out->rows.forEach(out)}
        }finally{db.close()}
    }
}
