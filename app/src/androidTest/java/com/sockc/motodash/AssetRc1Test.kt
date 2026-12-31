package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class AssetRc1Test {
    private fun withRepo(block:(SQLiteDatabase,AssetRepository)->Unit){
        val db=SQLiteDatabase.create(null)
        try{AssetSchema.prepare(db);block(db,AssetRepository(db))}finally{db.close()}
    }
    private fun vehicle(r:AssetRepository,name:String="FX")=r.createVehicle(VehicleAsset(name=name,nominalMv=72000,createdAt=1000))
    private fun battery(r:AssetRepository,name:String="135Ah")=r.createBattery(BatteryAsset(name=name,nominalMv=72000,ratedMah=135000,nominalWh=9720,series=20,createdAt=1000))
    private fun device(r:AssetRepository,name:String="ANT",kind:HardwareKind=HardwareKind.BMS,verified:String?=null)=
        r.createDevice(DeviceAsset(kind=kind,name=name,bluetoothAddress="AA:BB:CC:DD:EE:FF",verifiedIdentity=verified,createdAt=1000))
    private fun rejects(block:()->Unit){assertTrue("Expected a failed constraint",runCatching(block).isFailure)}
    @Test fun identityAndProfilesAreIndependentOfMacAndName(){
        withRepo{db,r->
            val v=vehicle(r);val a=battery(r);val b=battery(r);val d=device(r);val d2=device(r)
            assertEquals(5,listOf(v,a,b,d,d2).distinct().size)
            assertEquals(2,r.devices().size);assertEquals(r.devices()[0].bluetoothAddress,r.devices()[1].bluetoothAddress)
            rejects{AssetId.parse("AA:BB:CC:DD:EE:FF")}
            rejects{r.createBattery(BatteryAsset(id=v,name="collision",createdAt=1000))}
            device(r,verified="verified-unit-1");rejects{device(r,verified="verified-unit-1")}
            assertNotEquals(AssetProfileKeys.vehicleDashboard(v),AssetProfileKeys.batteryProfile(a))
            assertNotEquals(AssetProfileKeys.combinationRange(v,a),AssetProfileKeys.combinationRange(v,b))
            assertEquals(135000,r.batteries().first().ratedMah)
            db.rawQuery("PRAGMA foreign_key_check",null).use{assertFalse(it.moveToFirst())}
        }
    }
    @Test fun replacementRollbackTransferAndHistoricalIntervals(){
        withRepo{db,r->
            val v=vehicle(r,"one");val v2=vehicle(r,"two");val a=battery(r,"A");val b=battery(r,"B")
            val install=r.install(BatteryInstallation(vehicle=v,battery=a,from=2000))
            val other=r.install(BatteryInstallation(vehicle=v2,battery=b,from=2000))
            rejects{r.install(BatteryInstallation(vehicle=v2,battery=a,slot="second",from=3000))}
            rejects{r.replaceBattery(install,b,3000)}
            assertEquals(a,r.installedAt(v,3000).single().battery)
            assertNull(r.installations().first{it.id==install}.until)
            r.detach(other,4000)
            val next=r.replaceBattery(install,b,4000)
            assertEquals(b,r.installedAt(v,4000).single().battery)
            assertEquals(a,r.installedAt(v,3999).single().battery)
            assertEquals(4000L,r.installations().first{it.id==install}.until)
            r.install(BatteryInstallation(vehicle=v2,battery=a,from=4000))
            assertEquals(a,r.installedAt(v2,4000).single().battery)
            rejects{db.execSQL("UPDATE asset_installations SET until_ms=5000 WHERE id=?",arrayOf(install.value))}
            rejects{db.execSQL("DELETE FROM asset_installations WHERE id=?",arrayOf(next.value))}
            assertEquals(4,r.installations().size)
        }
    }
    @Test fun independentBmsReplacementDoesNotReassignHistory(){
        withRepo{_,r->
            val v=vehicle(r);val a=battery(r);val b=battery(r,"B");val d=device(r);val d2=device(r,"New ANT");val wrong=device(r,"Vehicle BLE",HardwareKind.VEHICLE_BLE)
            r.install(BatteryInstallation(vehicle=v,battery=a,from=2000))
            rejects{r.bind(DeviceBinding(device=wrong,owner=AssetRef(AssetKind.BATTERY,a),from=2000))}
            val bind=r.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,a),from=2000))
            val bRef=AssetRef(AssetKind.BATTERY,b)
            rejects{r.bind(DeviceBinding(device=d,owner=bRef,from=2500))}
            val raw=RecordOwnership(AssetRecordType.TELEMETRY,"pack:2500:Ah异常",battery=a,device=d,confidence=OwnershipConfidence.CONFIRMED,observedAt=2500)
            r.rememberOwnership(raw);r.rememberOwnership(raw)
            val ride=RecordOwnership(AssetRecordType.RIDE,"ride1",vehicle=v,battery=a,confidence=OwnershipConfidence.CONFIRMED,observedAt=2500)
            r.rememberOwnership(ride)
            r.replaceDevice(bind,d2,3000)
            r.bind(DeviceBinding(device=d,owner=bRef,from=3000))
            assertEquals(raw,r.ownership(raw.type,raw.originalKey));assertEquals(ride,r.ownership(ride.type,ride.originalKey))
            rejects{r.rememberOwnership(raw.copy(battery=b))}
            rejects{r.rememberOwnership(raw.copy(originalKey="wrong-new",observedAt=3500))}
            r.rememberOwnership(raw.copy(originalKey="new",battery=b,observedAt=3500))
            assertEquals(b,r.ownership(raw.type,"new")!!.battery)
            assertEquals(a,r.installedAt(v,3500).single().battery)
        }
    }
    @Test fun selectionIsNotInstallationAndArchivedHistoryRemainsViewable(){
        withRepo{db,r->
            val v=vehicle(r);val a=battery(r);val b=battery(r,"B")
            r.install(BatteryInstallation(vehicle=v,battery=a,from=2000))
            r.select(AssetSelection(v,a,b))
            assertEquals(AssetSelection(v,a,b),r.selection())
            assertEquals(a,r.installedAt(v,3000).single().battery)
            rejects{r.archive(AssetRef(AssetKind.BATTERY,a),3000)}
            r.archive(AssetRef(AssetKind.BATTERY,b),3000)
            assertEquals(3000L,r.batteries().first{it.id==b}.archivedAt)
            assertEquals(b,r.selection().viewedBattery)
            rejects{r.select(AssetSelection(v,b,b))}
            rejects{r.install(BatteryInstallation(vehicle=v,battery=b,slot="other",from=4000))}
            rejects{db.execSQL("DELETE FROM asset_batteries WHERE id=?",arrayOf(b.value))}
            r.restore(AssetRef(AssetKind.BATTERY,b),4000)
            assertNull(r.batteries().first{it.id==b}.archivedAt)
            assertEquals(a,r.selection().monitoredBattery)
            assertEquals(1,r.installations().size)
        }
    }
    @Test fun aliasIntervalsDoNotSilentlyResolveUnknownOrReassignOldKeys(){
        withRepo{db,r->
            val a=battery(r);val b=battery(r,"B");val d=device(r);val pack="a".repeat(64)
            val first=LegacyPackAlias(pack=pack,battery=a,device=d,from=1000,until=2000,confidence=OwnershipConfidence.CONFIRMED,evidence="fixture verified")
            r.addLegacyAlias(first);r.addLegacyAlias(first)
            r.addLegacyAlias(LegacyPackAlias(pack=pack,battery=b,device=d,from=2000,confidence=OwnershipConfidence.CONFIRMED,evidence="fixture verified replacement"))
            assertEquals(a,r.legacyAt(pack,1999)?.battery);assertEquals(b,r.legacyAt(pack,2000)?.battery)
            assertNull(r.legacyAt(pack,999))
            rejects{r.addLegacyAlias(first.copy(id=AssetId.new(),from=1500,until=2500))}
            r.addLegacyAlias(LegacyPackAlias(pack=pack,from=2500,until=2600,confidence=OwnershipConfidence.LEGACY_UNCONFIRMED,evidence="ambiguous imported observation"))
            assertNull(r.legacyAt(pack,2550));assertEquals(b,r.legacyAt(pack,2600)?.battery)
            val old=RecordOwnership(AssetRecordType.RIDE,"legacy-ride",battery=a,confidence=OwnershipConfidence.LEGACY_UNCONFIRMED,observedAt=1500)
            r.rememberOwnership(old);r.rememberOwnership(old)
            assertNull(r.ownership(old.type,old.originalKey)!!.vehicle)
            rejects{db.execSQL("UPDATE asset_record_owners SET confidence='CONFIRMED' WHERE original_key='legacy-ride'")}
            assertEquals(old,r.ownership(old.type,old.originalKey))
        }
    }
    @Test fun schemaIsAdditiveIdempotentAndRealSessionDbUnchanged(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        fun snapshot()=SessionStore.backupAccess(c){d->
            val version=d.version
            val schema=mutableListOf<String>()
            d.rawQuery("SELECT sql FROM sqlite_master WHERE name IN ('sessions','points') ORDER BY name",null).use{q->while(q.moveToNext())schema.add(q.getString(0))}
            val rows=mutableListOf<String>()
            for(table in listOf("sessions","points"))d.rawQuery("SELECT * FROM "+table+" ORDER BY rowid",null).use{q->
                while(q.moveToNext())rows.add((0 until q.columnCount).joinToString("|"){i->if(q.isNull(i))"<NULL>"else q.getString(i)})
            }
            Triple(version,schema,rows)
        }
        val before=snapshot()
        AssetStore.withRepository(c){assertEquals(AssetSelection(),it.selection());assertTrue(it.vehicles().isEmpty())}
        AssetStore.withRepository(c){assertEquals(AssetSelection(),it.selection());assertTrue(it.batteries().isEmpty())}
        assertEquals(before,snapshot())
        SessionStore.backupAccess(c){d->
            assertEquals(SessionStore.SCHEMA_VERSION,d.version)
            for(table in AssetSchema.tables)d.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?",arrayOf(table)).use{assertTrue(it.moveToFirst())}
            d.rawQuery("PRAGMA foreign_key_check",null).use{assertFalse(it.moveToFirst())}
        }
    }
}
