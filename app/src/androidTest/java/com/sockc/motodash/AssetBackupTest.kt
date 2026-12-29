package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class AssetBackupTest{
    @Test fun fullMetadataReplayPreservesClosedRelationsAndCounterSources(){
        val session=SQLiteDatabase.create(null);val archive=SQLiteDatabase.create(null)
        val fresh=SQLiteDatabase.create(null);val freshArchive=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(session);AssetBackupMetadata.prepareArchive(archive)
            val repo=AssetRepository(session)
            val v=repo.createVehicle(VehicleAsset(name="FX",createdAt=1000))
            val a=repo.createBattery(BatteryAsset(name="A",createdAt=1000))
            val d=repo.createDevice(DeviceAsset(kind=HardwareKind.BMS,name="ANT",bluetoothAddress="AA:BB:CC:DD:EE:01",createdAt=1000))
            val install=repo.install(BatteryInstallation(vehicle=v,battery=a,from=2000))
            val binding=repo.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,a),from=2000))
            repo.select(AssetSelection(v,a,a))
            val scope=CaptureTopology.resolve(repo,3000).bms!!.scope
            AssetCaptureRegistry.register(session,scope,3000)
            val own=RecordOwnership(AssetRecordType.RIDE,"ride1",vehicle=v,battery=a,device=d,confidence=OwnershipConfidence.CONFIRMED,observedAt=3100)
            repo.rememberOwnership(own)
            AssetBackupMetadata.transaction(archive){
                val point=BatteryLogPoint(3200,77.0,0.0,0,80,100.0,5,20,22,"3800,3805",cumIn=30.0,cumOut=10.0)
                AssetCounterIndex.ingest(archive,scope.storageKey,listOf(point,point.copy(event="Ah 异常")))
            }
            repo.detach(install,4000);repo.unbind(binding,4000);repo.select(AssetSelection(viewedBattery=a))
            repo.archive(AssetRef(AssetKind.VEHICLE,v),5000);repo.archive(AssetRef(AssetKind.BATTERY,a),5000);repo.archive(AssetRef(AssetKind.DEVICE,d),5000)
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(session,false,rows::add);AssetBackupMetadata.export(archive,true,rows::add)
            // The stream round trip exercises JSON row types and ID validation.
            val parsed=rows.map{AssetBackupMetadata.parse(org.json.JSONObject(it.json().toString()))}
            fun each(emit:(AssetBackupMetadata.Row)->Unit)=parsed.forEach(emit)
            val index=AssetBackupMetadata.validate(::each)
            assertEquals(a,index.scopes.getValue(scope.storageKey).scope.battery)
            AssetBackupMetadata.prepareSession(fresh);AssetBackupMetadata.prepareArchive(freshArchive)
            repeat(2){
                AssetBackupMetadata.transaction(fresh){AssetBackupMetadata.applySession(fresh,::each)}
                AssetBackupMetadata.transaction(freshArchive){AssetBackupMetadata.applyArchive(freshArchive,::each)}
            }
            val restored=AssetRepository(fresh)
            assertEquals(AssetCatalog.read(repo),AssetCatalog.read(restored))
            assertEquals(own,restored.ownership(own.type,own.originalKey))
            assertEquals(scope,AssetCaptureRegistry.read(fresh,scope.storageKey))
            val observations=mutableListOf<CounterObservation>()
            AssetCounterIndex.visit(freshArchive,scope.storageKey,observations::add)
            assertEquals(1,observations.size);assertEquals(30.0,observations.single().input!!,0.0)
            assertTrue(rows.none{it.table in setOf("asset_migration_run","asset_switch_journal")})
            fresh.rawQuery("SELECT COUNT(*) FROM asset_migration_run",null).use{q->q.moveToFirst();assertEquals(0,q.getInt(0))}
            assertTrue(AssetBackupMetadata.compatible(fresh,false,::each))
            // Conflicting same identity is not silently merged.
            val altered=parsed.map{r->if(r.table=="asset_vehicles")AssetBackupMetadata.Row(r.table,org.json.JSONArray(r.row.toString()).put(1,"异名"))else r}
            fun other(emit:(AssetBackupMetadata.Row)->Unit)=altered.forEach(emit)
            assertFalse(AssetBackupMetadata.compatible(fresh,false,::other))
            assertTrue(runCatching{AssetBackupMetadata.transaction(fresh){AssetBackupMetadata.applySession(fresh,::other)}}.isFailure)
            assertEquals(AssetCatalog.read(repo),AssetCatalog.read(restored))
        }finally{freshArchive.close();fresh.close();archive.close();session.close()}
    }
    @Test fun foreignCounterAndMalformedMetadataFailBeforeLiveWrite(){
        val db=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val repo=AssetRepository(db)
            repo.createBattery(BatteryAsset(name="A",createdAt=1000))
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false,rows::add)
            val forged=AssetBackupMetadata.Row("asset_counter_samples",org.json.JSONArray().put("a".repeat(64)).put(3000).put(1.0).put(1.0).put(0).put(0))
            assertTrue(runCatching{AssetBackupMetadata.validate{out->(rows+forged).forEach(out)}}.isFailure)
            assertTrue(runCatching{AssetBackupMetadata.parse(org.json.JSONObject().put("asset_table","niu_auto_init_local_v1").put("row",org.json.JSONArray()))}.isFailure)
        }finally{db.close()}
    }
    @Test fun partialRestoreMarkerRequiresExactRetry(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val a="a".repeat(64);val b="b".repeat(64)
        assertNull(AssetRestoreGuard.pending(c))
        try{
            AssetRestoreGuard.begin(c,a);AssetRestoreGuard.begin(c,a)
            assertEquals(a,AssetRestoreGuard.pending(c))
            assertTrue(runCatching{AssetRestoreGuard.begin(c,b)}.isFailure)
            assertTrue(runCatching{AssetRestoreGuard.complete(c,b)}.isFailure)
        }finally{AssetRestoreGuard.complete(c,a)}
        assertNull(AssetRestoreGuard.pending(c))
    }
}
