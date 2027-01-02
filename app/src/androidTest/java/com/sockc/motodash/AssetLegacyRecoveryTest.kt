package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class AssetLegacyRecoveryTest{
    @Test fun batterySnapshotNeverSelectsVehicleOrGpsPartition(){
        val db=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db)
            db.execSQL("CREATE TABLE sessions(id TEXT PRIMARY KEY,pack TEXT,kind TEXT,start INTEGER,end INTEGER,km REAL,ah REAL)")
            val repo=AssetRepository(db)
            val v=repo.createVehicle(VehicleAsset(name="FX",createdAt=1000))
            val b=repo.createBattery(BatteryAsset(name="A",createdAt=1000))
            val d=repo.createDevice(DeviceAsset(kind=HardwareKind.BMS,name="ANT",bluetoothAddress="AA:BB:CC:DD:EE:01",createdAt=1000))
            val vd=repo.createDevice(DeviceAsset(kind=HardwareKind.VEHICLE_BLE,name="FX BLE",bluetoothAddress="AA:BB:CC:DD:EE:02",createdAt=1000))
            repo.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,b),from=1000))
            repo.bind(DeviceBinding(device=vd,owner=AssetRef(AssetKind.VEHICLE,v),from=1000))
            repo.install(BatteryInstallation(vehicle=v,battery=b,from=2000))
            repo.select(AssetSelection(v,b,b))
            val topology=CaptureTopology.resolve(repo,3000)
            val bms=topology.bms!!.scope;val vehicle=topology.vehicle!!.scope;val gps=topology.gps!!.scope
            fun projection()=AssetDashboardProjection(AssetCatalog.read(repo),AssetHistoryIndex.read(db))
            AssetCaptureRegistry.register(db,vehicle,4000)
            AssetCaptureRegistry.register(db,gps,5000)
            assertNull(projection().currentPack(Dashboard()))
            AssetCaptureRegistry.register(db,bms,3000)
            val normal=projection()
            assertEquals(setOf(bms.storageKey),normal.index.scopes.keys)
            // Repository already filters out non-BMS scopes. Exercise the new
            // projection-level fence independently with an overbroad index.
            val view=normal.copy(index=AssetHistoryIndex(normal.index.scopes+mapOf(
                vehicle.storageKey to ScopeWindow(vehicle,4000,null),
                gps.storageKey to ScopeWindow(gps,5000,null)),emptyMap()))
            assertEquals(bms.storageKey,view.currentPack(Dashboard()))
            assertEquals(bms.storageKey,view.carPack(Dashboard()))
            for(other in listOf(vehicle,gps)){
                assertNull(view.currentPack(Dashboard(active=true,pack=other.storageKey)))
                assertEquals(bms.storageKey,view.currentPack(Dashboard(pack=other.storageKey)))
                assertNull(view.engineKey(other.storageKey))
            }
            assertEquals(bms.storageKey,view.currentPack(Dashboard(active=true,pack=bms.storageKey)))
        }finally{db.close()}
    }

    @Test fun confirmedOldPartitionIsReadOnlyBoundedAndRestorable(){
        val db=SQLiteDatabase.create(null);val shadow=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db);AssetBackupMetadata.prepareSession(shadow)
            db.execSQL("CREATE TABLE sessions(id TEXT PRIMARY KEY,pack TEXT,kind TEXT,start INTEGER,end INTEGER,km REAL,ah REAL)")
            val repo=AssetRepository(db)
            val v=repo.createVehicle(VehicleAsset(name="FX",createdAt=1000))
            val b=repo.createBattery(BatteryAsset(name="135Ah",nominalMv=72000,ratedMah=135000,createdAt=1000))
            val address="AA:BB:CC:DD:EE:FF"
            val d=repo.createDevice(DeviceAsset(kind=HardwareKind.BMS,name="ANT",bluetoothAddress=address,createdAt=1000))
            repo.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,b),from=1000))
            repo.install(BatteryInstallation(vehicle=v,battery=b,from=2000))
            repo.select(AssetSelection(v,b,b))
            val scope=CaptureTopology.resolve(repo,3000).bms!!.scope
            AssetCaptureRegistry.register(db,scope,3000)
            val old=SessionStore.pack(address)
            assertNotEquals(old,scope.storageKey)
            val unrelated="f".repeat(64)
            repo.addLegacyAlias(LegacyPackAlias(pack=old,device=d,from=0,confidence=OwnershipConfidence.LEGACY_UNCONFIRMED,evidence="migration"))
            db.execSQL("INSERT INTO asset_migration_packs VALUES(?,?,'LEGACY_UNCONFIRMED')",arrayOf(old,d.value))
            db.execSQL("""INSERT INTO asset_migration_run(id,run_id,source_sha,manifest,backup_name,created_ms,state,vehicle_id,battery_id,battery_device_id)
                VALUES(1,?,?,?,?,1000,'VERIFIED',?,?,?)""",arrayOf(AssetId.new().value,"a".repeat(64),"{}","fixture",v.value,b.value,d.value))
            val records=(0 until 113).map{i->
                val kind=if(i<85)SessionKind.RIDE else SessionKind.CHARGE
                SessionRecord("old-$i",old,kind,100L+i*10,105L+i*10,seconds=60.0,km=if(kind==SessionKind.RIDE)1.0 else 0.0,
                    chargeAh=if(kind==SessionKind.CHARGE)2.0 else 0.0,startSoc=80,maxDelta=5,maxTemp=25)
            }
            val fresh=SessionRecord("new",scope.storageKey,SessionKind.RIDE,3000,3100,seconds=60.0,km=2.0,startSoc=80,maxDelta=5,maxTemp=25)
            val late=records.first().copy(id="late",start=2999,end=3001)
            val other=records.first().copy(id="other",pack=unrelated)
            (records+fresh+late+other).forEach{r->
                db.execSQL("INSERT INTO sessions VALUES(?,?,?,?,?,?,?)",arrayOf(r.id,r.pack,r.kind.name,r.start,r.end,r.km,r.chargeAh))
            }
            records.forEach{r->repo.rememberOwnership(RecordOwnership(if(r.kind==SessionKind.RIDE)AssetRecordType.RIDE else AssetRecordType.CHARGE,
                AssetHistoryIndex.key("sessions",r.id),device=d,confidence=OwnershipConfidence.LEGACY_UNCONFIRMED,observedAt=r.start))}
            repo.rememberOwnership(CaptureSession(fresh.id,fresh.kind,scope,fresh.start).ownership())
            val before=AssetHistoryIndex.read(db)
            assertFalse(before.session(records.first()).confirmed)
            assertEquals(setOf(scope.storageKey),before.packKeys(b))
            val preview=AssetLegacyRecovery.preview(db)!!
            assertEquals(85,preview.rides);assertEquals(28,preview.charges)
            fun raw()=db.rawQuery("SELECT * FROM sessions ORDER BY id",null).use{q->
                val out=mutableListOf<List<String>>();while(q.moveToNext())out+=(0 until q.columnCount).map{q.getString(it)};out
            }
            val original=raw()
            fun fingerprint()=LegacyDigest.sha(JSONArray(raw().map{JSONArray(it)}).toString())
            val originalSha=fingerprint()
            val relations=repo.installations() to repo.bindings()
            AssetBackupMetadata.transaction(db){AssetLegacyRecovery.append(db,preview,4000)}
            AssetBackupMetadata.transaction(db){AssetLegacyRecovery.append(db,preview,5000)}
            assertEquals(original,raw());assertEquals(originalSha,fingerprint());assertEquals(relations,repo.installations() to repo.bindings())
            assertEquals(OwnershipConfidence.LEGACY_UNCONFIRMED,repo.ownership(AssetRecordType.RIDE,AssetHistoryIndex.key("sessions",records.first().id))!!.confidence)
            val after=AssetHistoryIndex.read(db)
            assertEquals(113,records.count{after.session(it).confirmed})
            assertEquals(v,after.session(records.first()).vehicle)
            assertNull(after.session(records.last()).vehicle)
            assertEquals(b,after.session(records.last()).battery)
            assertTrue(after.session(fresh).confirmed)
            assertFalse(after.session(late).confirmed);assertFalse(after.session(other).confirmed)
            // Confirmation covers only the original source before its first
            // asset BMS registration. New rows using the old partition must
            // not receive ownership merely because that partition is known.
            val atCutoff=records.first().copy(id="at-cutoff",start=3000,end=3010)
            val later=records.first().copy(id="later",start=5000,end=5100)
            assertFalse(after.session(atCutoff).confirmed)
            assertFalse(after.session(later).confirmed)
            val wrongDevice=AssetId.new()
            val mismatched=records.first().copy(id="wrong-device")
            assertFalse(after.withOwnership(RecordOwnership(AssetRecordType.RIDE,AssetHistoryIndex.key("sessions",mismatched.id),device=wrongDevice,
                confidence=OwnershipConfidence.LEGACY_UNCONFIRMED,observedAt=mismatched.start)).session(mismatched).confirmed)
            assertFalse(after.withOwnership(RecordOwnership(AssetRecordType.RIDE,later.id,vehicle=v,battery=b,device=d,
                confidence=OwnershipConfidence.CONFIRMED,observedAt=later.start)).session(later).confirmed)
            assertEquals(listOf(scope.storageKey,old),after.sourceKeys(b))
            assertEquals(b,after.raw(old,500,AssetRecordType.CELL,"sample").battery)
            listOf(AssetRecordType.CELL,AssetRecordType.TELEMETRY,AssetRecordType.CORRECTION,AssetRecordType.NOTICE).forEach{type->
                assertFalse(after.raw(old,3000,type,"at-cutoff").confirmed)
                assertFalse(after.raw(old,5000,type,"later").confirmed)
                assertFalse(after.raw(unrelated,500,type,"wrong-partition").confirmed)
            }
            assertFalse(after.containsEvidence(old,2999,3000))
            assertFalse(after.containsEvidence(old,3000,3001))
            assertTrue(after.containsEvidence(old,500,600))
            assertNull(AssetLegacyRecovery.preview(db))
            assertTrue(runCatching{db.execSQL("DELETE FROM "+AssetLegacyRecovery.TABLE)}.isFailure)
            val exported=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false){exported+=it}
            AssetBackupMetadata.validate{emit->exported.forEach(emit)}
            repeat(2){AssetBackupMetadata.transaction(shadow){AssetBackupMetadata.applySession(shadow){emit->exported.forEach(emit)}}}
            assertTrue(AssetBackupMetadata.compatible(shadow,false){emit->exported.forEach(emit)})
            val invalid=exported.map{row->if(row.table==AssetLegacyRecovery.TABLE){
                val changed=JSONArray(row.row.toString());changed.put(4,3001L)
                AssetBackupMetadata.Row(row.table,changed)
            }else row}
            assertTrue(runCatching{AssetBackupMetadata.validate{emit->invalid.forEach(emit)}}.isFailure)
            val restored=AssetHistoryIndex.read(shadow)
            assertEquals(after.legacy,restored.legacy)
            assertEquals(after.session(records.first()),restored.session(records.first()))
            val p=AssetCounterProjection(after.scopes,after.legacy)
            p.accept(CounterObservation(old,100,10.0,20.0));p.accept(CounterObservation(old,1100,10.01,20.01))
            p.accept(CounterObservation(scope.storageKey,3000,11.0,21.0))
            p.accept(CounterObservation(old,4000,20.0,30.0)) // post-cutoff old source excluded
            val counts=p.result()
            assertEquals(2,counts.periods.size)
            assertTrue(counts.periods.none{it.pack==old&&it.end>=3000})
            // Same retained data, now browse and switch a separate physical kit.
            // Neither selection nor active-source token may use an old key.
            val otherV=repo.createVehicle(VehicleAsset(name="Other vehicle",createdAt=4200))
            val otherB=repo.createBattery(BatteryAsset(name="Other battery",nominalMv=60000,ratedMah=40000,createdAt=4200))
            val otherAddress="02:35:00:00:00:03"
            val otherD=repo.createDevice(DeviceAsset(kind=HardwareKind.BMS,name="Other BMS",bluetoothAddress=otherAddress,createdAt=4200))
            repo.bind(DeviceBinding(device=otherD,owner=AssetRef(AssetKind.BATTERY,otherB),from=4201))
            repo.install(BatteryInstallation(vehicle=otherV,battery=otherB,from=4202))
            val boundary=AssetCaptureBoundary()
            fun topology(at:Long)=CaptureTopology.resolve(repo,at)
            fun catalog()=AssetCatalog.read(repo)
            val initialTopology=topology(4300)
            val tokenA=checkNotNull(boundary.open(initialTopology,CaptureSource.BMS,address,4300))
            assertEquals(scope.storageKey,tokenA.scope.storageKey)
            assertTrue(boundary.accepts(tokenA,4310))
            val liveA=Dashboard(active=true,pack=scope.storageKey)
            val legacyOnly=Dashboard(active=true,pack=old)
            val beforeView=AssetDashboardProjection(catalog(),AssetHistoryIndex.read(db))
            assertEquals(scope.storageKey,beforeView.currentPack(liveA))
            assertNull(beforeView.currentPack(legacyOnly))
            assertNull(beforeView.engineKey(old));assertNull(beforeView.rangeKeyFor(old))
            assertEquals(AssetModelKeys.engine(b),beforeView.engineKey(scope.storageKey))
            assertEquals(AssetModelKeys.range(v,b),beforeView.rangeKeyFor(scope.storageKey))
            AssetCatalogTransaction.apply(db,catalog().revision,AssetCommand.ViewBattery(otherB),4400,false)
            val viewed=AssetDashboardProjection(catalog(),AssetHistoryIndex.read(db))
            assertEquals(b,viewed.monitoredBattery);assertEquals(otherB,viewed.viewedBattery)
            assertTrue(topology(4401).sameCapture(initialTopology));assertTrue(boundary.accepts(tokenA,4401))
            assertEquals(scope.storageKey,viewed.carPack(liveA))
            assertTrue(runCatching{AssetCatalogTransaction.apply(db,catalog().revision,AssetCommand.SelectVehicle(otherV),4500,false)}.isFailure)
            boundary.retire()
            AssetCatalogTransaction.apply(db,catalog().revision,AssetCommand.SelectVehicle(otherV),4600,true)
            val tokenB=checkNotNull(boundary.open(topology(4601),CaptureSource.BMS,otherAddress,4601))
            AssetCaptureRegistry.register(db,tokenB.scope,4601)
            assertNotEquals(old,tokenB.scope.storageKey);assertNotEquals(scope.storageKey,tokenB.scope.storageKey)
            assertFalse(boundary.accepts(tokenA,4610));assertTrue(boundary.accepts(tokenB,4610))
            val projectedB=AssetDashboardProjection(catalog(),AssetHistoryIndex.read(db))
            assertNull(projectedB.carPack(liveA))
            assertFalse(old in projectedB.sourceKeys(otherB))
            assertNull(projectedB.rangeKeyFor(scope.storageKey))
            assertEquals(b,projectedB.index.session(records.first()).battery)
            assertEquals(v,projectedB.index.session(records.first()).vehicle)
            assertFalse(AssetHistoryFilter(otherV,otherB).matches(projectedB.index.session(records.first())))
            boundary.retire()
            AssetCatalogTransaction.apply(db,catalog().revision,AssetCommand.SelectVehicle(v),4700,true)
            val again=checkNotNull(boundary.open(topology(4701),CaptureSource.BMS,address,4701))
            assertEquals(tokenA.scope,again.scope);assertNotEquals(tokenA.process,again.process)
            assertFalse(boundary.accepts(tokenA,4710));assertFalse(boundary.accepts(tokenB,4710));assertTrue(boundary.accepts(again,4710))
            val final=AssetDashboardProjection(catalog(),AssetHistoryIndex.read(db))
            assertEquals(listOf(scope.storageKey,old),final.sourceKeys(b))
            assertEquals(original,raw());assertEquals(originalSha,fingerprint())
        }finally{db.close();shadow.close()}
    }
}
