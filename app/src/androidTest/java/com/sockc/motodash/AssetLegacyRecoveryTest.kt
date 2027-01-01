package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test

class AssetLegacyRecoveryTest{
    @Test fun confirmedOldPartitionIsReadOnlyBoundedAndRestorable(){
        val db=SQLiteDatabase.create(null);val shadow=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db);AssetBackupMetadata.prepareSession(shadow)
            db.execSQL("CREATE TABLE sessions(id TEXT PRIMARY KEY,pack TEXT,kind TEXT,start INTEGER,end INTEGER,km REAL,ah REAL)")
            val repo=AssetRepository(db)
            val v=repo.createVehicle(VehicleAsset(name="FX",createdAt=1000))
            val b=repo.createBattery(BatteryAsset(name="135Ah",createdAt=1000))
            val address="AA:BB:CC:DD:EE:FF"
            val d=repo.createDevice(DeviceAsset(kind=HardwareKind.BMS,name="ANT",bluetoothAddress=address,createdAt=1000))
            repo.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,b),from=1000))
            repo.install(BatteryInstallation(vehicle=v,battery=b,from=2000))
            repo.select(AssetSelection(v,b,b))
            val scope=CaptureTopology.resolve(repo,3000).bms!!.scope
            AssetCaptureRegistry.register(db,scope,3000)
            val old=SessionStore.pack(address)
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
            val relations=repo.installations() to repo.bindings()
            AssetBackupMetadata.transaction(db){AssetLegacyRecovery.append(db,preview,4000)}
            AssetBackupMetadata.transaction(db){AssetLegacyRecovery.append(db,preview,5000)}
            assertEquals(original,raw());assertEquals(relations,repo.installations() to repo.bindings())
            assertEquals(OwnershipConfidence.LEGACY_UNCONFIRMED,repo.ownership(AssetRecordType.RIDE,AssetHistoryIndex.key("sessions",records.first().id))!!.confidence)
            val after=AssetHistoryIndex.read(db)
            assertEquals(113,records.count{after.session(it).confirmed})
            assertEquals(v,after.session(records.first()).vehicle)
            assertNull(after.session(records.last()).vehicle)
            assertEquals(b,after.session(records.last()).battery)
            assertTrue(after.session(fresh).confirmed)
            assertFalse(after.session(late).confirmed);assertFalse(after.session(other).confirmed)
            assertEquals(listOf(scope.storageKey,old),after.sourceKeys(b))
            assertEquals(b,after.raw(old,500,AssetRecordType.CELL,"sample").battery)
            assertFalse(after.raw(old,3000,AssetRecordType.CELL,"late").confirmed)
            assertNull(AssetLegacyRecovery.preview(db))
            assertTrue(runCatching{db.execSQL("DELETE FROM "+AssetLegacyRecovery.TABLE)}.isFailure)
            val exported=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false){exported+=it}
            AssetBackupMetadata.transaction(shadow){AssetBackupMetadata.applySession(shadow){emit->exported.forEach(emit)}}
            val restored=AssetHistoryIndex.read(shadow)
            assertEquals(after.legacy,restored.legacy)
            assertEquals(after.session(records.first()),restored.session(records.first()))
            val p=AssetCounterProjection(after.scopes,after.legacy)
            p.accept(CounterObservation(old,100,10.0,20.0));p.accept(CounterObservation(old,1100,10.01,20.01))
            p.accept(CounterObservation(scope.storageKey,3000,11.0,21.0))
            assertEquals(2,p.result().periods.size)
        }finally{db.close();shadow.close()}
    }
}
