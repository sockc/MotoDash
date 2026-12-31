package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.math.BigDecimal
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Exercises the exact controlled-stage and rollback implementations, using
 * disposable on-disk SQLite and journal files. No global app store, capture,
 * BLE, user settings or hardware grants are touched. */
class AssetControlledStageTest{
    private val t=1700000000000L
    private val address="AA:BB:CC:DD:EE:01"
    private val pack=SessionStore.pack(address)
    private val defaults=LegacyDefaults("AA:BB:CC:DD:EE:02","FX",address,72000,135000,true)
    private val profile=JSONObject(AssetVehicleProfiles.empty()).put("automation",AssetAutomationSettings().encode()).toString()
    private val presence=LegacyDigest.sha("fixture presence")
    private fun dir()=File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "controlled-stage-test-"+UUID.randomUUID()).apply{check(mkdirs())}
    private fun db(f:File)=SQLiteDatabase.openOrCreateDatabase(f,null)
    private fun seed(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE sessions (id TEXT PRIMARY KEY, km REAL NOT NULL)")
        db.execSQL("INSERT INTO sessions VALUES ('ride',4.25)")
        db.version=6
    }
    private fun source(db:SQLiteDatabase,setting:String="legacy"):LegacyAssetSource=object:LegacyAssetSource{
        override val defaults=this@AssetControlledStageTest.defaults
        override fun scan(visit:(LegacyRow)->Unit){
            db.rawQuery("SELECT id,km FROM sessions ORDER BY id",null).use{q->
                while(q.moveToNext()){
                    val id=q.getString(0);val km=q.getDouble(1)
                    val key=JSONArray(listOf("sessions",id)).toString()
                    val row=JSONObject().put("source","sessions").put("key",key).put("payload",JSONObject().put("km",km)).toString()
                    visit(LegacyRow("sessions",key,row,AssetRecordType.RIDE,pack,t,true,
                        mapOf("rides" to BigDecimal.ONE,"ride_km" to BigDecimal.valueOf(km))))
                }
            }
            val key=JSONArray(listOf("pref:motodash","setting")).toString()
            visit(LegacyRow("pref:motodash",key,JSONObject().put("source","pref:motodash").put("key",key).put("payload",setting).toString()))
        }
    }
    private fun intent(source:LegacyAssetSource)=AssetControlledStage.proof(source).let{p->
        AssetControlledIntent(AssetId.new(),p.manifest.digest,p.rawSha,LegacyDigest.sha(profile),presence)
    }
    @Test fun actualStageCommitIsOwnedAndRetryAfterProcessReopenIsIdempotentThenRollbackPreservesCurrentRaw(){
        val d=dir();val f=File(d,"real.db");val journalFile=File(d,"hold.json");val backup=File(d,"backup")
        try{
            lateinit var original:AssetControlledIntent
            lateinit var receipt:AssetMigrationReceipt
            db(f).use{s->
                seed(s);assertTrue(AssetControlledStage.pristine(s))
                val source=source(s);original=intent(source)
                val j=AssetControlledJournal(journalFile)
                assertFalse(j.held());j.write(original);assertTrue(j.held())
                receipt=AssetControlledStage.stage(s,source,original,profile,backup,t+1000)
                assertEquals(original.run,receipt.run);assertEquals(source.defaults.sameLocalVehicleGrant,receipt.originalGrantReference)
                assertEquals(profile,AssetVehicleProfiles.read(s,receipt.vehicle!!))
                assertEquals(0,AssetRepository(s).installations().size)
                assertEquals(original.sourceSha,LegacyDigest.manifest(source).digest)
            }
            // A new reader simulates reentry after a process restart, not a second migration.
            db(f).use{s->
                val j=AssetControlledJournal(journalFile)
                assertEquals(original,j.read());assertTrue(j.held())
                val source=source(s)
                assertEquals(receipt,AssetControlledStage.stage(s,source,original,profile,backup,t+2000))
                assertEquals(1,AssetRepository(s).vehicles().size)
                LegacyMigrationBackup.verify(File(backup,receipt.backupName),receipt.manifest)
                j.write(original.copy(report="PASS"));assertEquals("PASS",j.read()?.report)
                // A legitimate raw/settings change must not be rolled back to an old backup;
                // retry is refused, but explicit metadata-only rollback preserves the current rows.
                s.execSQL("INSERT INTO sessions VALUES ('newer',1.5)")
                val changed=this@AssetControlledStageTest.source(s,"newer-setting")
                assertTrue(runCatching{AssetControlledStage.stage(s,changed,original,profile,backup,t+3000)}.isFailure)
                val before=AssetControlledStage.proof(changed)
                assertEquals(before,AssetControlledStage.rollback(s,changed,original))
                assertTrue(AssetControlledStage.pristine(s));assertEquals(before,AssetControlledStage.proof(changed));assertEquals(6,s.version)
                j.release();assertFalse(j.held());assertNull(j.read())
                assertTrue(File(backup,receipt.backupName).isFile)
            }
        }finally{d.deleteRecursively()}
    }
    @Test fun failureBeforeCommitPreservesOriginalAndPreparedRetryMayUseOnlyJournalRun(){
        val d=dir();val f=File(d,"real.db");val backup=File(d,"backup")
        try{
            lateinit var original:AssetControlledIntent
            db(f).use{s->
                seed(s);val source=source(s);original=intent(source)
                AssetControlledJournal(File(d,"hold.json")).write(original)
                assertTrue(runCatching{AssetControlledStage.stage(s,source,original,profile,backup,t+1000,faultBeforeCommit=true)}.isFailure)
                assertEquals(original.sourceSha,LegacyDigest.manifest(source).digest)
                assertFalse(AssetBackupMetadata.hasCatalog(s))
                assertFalse(AssetHistoryIndex.exists(s,"asset_controlled_stage"))
                assertEquals("PREPARED",s.rawQuery("SELECT state FROM asset_migration_run",null).use{it.moveToFirst();it.getString(0)})
            }
            db(f).use{s->
                val j=AssetControlledJournal(File(d,"hold.json"));assertTrue(j.held());assertEquals(original,j.read())
                val source=source(s)
                val other=original.copy(run=AssetId.new())
                assertTrue(runCatching{AssetControlledStage.stage(s,source,other,profile,backup,t+2000)}.isFailure)
                assertTrue(runCatching{AssetControlledStage.rollback(s,source,other)}.isFailure)
                assertEquals(original.run,AssetControlledStage.stage(s,source,original,profile,backup,t+2000).run)
                AssetControlledStage.rollback(s,source,original);j.release()
                assertEquals(original.sourceSha,LegacyDigest.manifest(source).digest)
                assertTrue(AssetControlledStage.pristine(s))
            }
        }finally{d.deleteRecursively()}
    }
    @Test fun preparedAbortAndCorruptJournalNeverDropForeignOrChangedMetadata(){
        val d=dir();val f=File(d,"real.db")
        try{db(f).use{s->
            seed(s);val source=source(s);val original=intent(source);val backup=File(d,"backup")
            val jf=File(d,"hold.json")
            jf.writeText("partial")
            val j=AssetControlledJournal(jf);assertTrue(j.held());assertTrue(runCatching{j.read()}.isFailure)
            // An interrupted marker write before the first database write can be explicitly cleared.
            assertTrue(AssetControlledStage.pristine(s));AssetControlledStage.rollback(s,source,null);j.release()
            j.write(original)
            assertTrue(runCatching{AssetControlledStage.stage(s,source,original,profile,backup,t+1000,faultAt=1)}.isFailure)
            assertTrue(runCatching{AssetControlledStage.rollback(s,source,null)}.isFailure)
            AssetControlledStage.rollback(s,source,original);j.release();assertTrue(AssetControlledStage.pristine(s))
            j.write(original)
            val r=AssetControlledStage.stage(s,source,original,profile,backup,t+2000)
            // Foreign table and changed profile are independent fail-closed rollback checks.
            s.execSQL("CREATE TABLE asset_foreign_fixture(id INTEGER)")
            assertTrue(runCatching{AssetControlledStage.rollback(s,source,original)}.isFailure)
            s.execSQL("DROP TABLE asset_foreign_fixture")
            AssetVehicleProfiles.save(s,r.vehicle!!,AssetVehicleProfiles.empty(),t+3000)
            assertTrue(runCatching{AssetControlledStage.rollback(s,source,original)}.isFailure)
            assertTrue(j.held());assertEquals(original.sourceSha,LegacyDigest.manifest(source).digest)
        }}finally{d.deleteRecursively()}
    }
    @Test fun releaseUncommittedHoldWithoutArchiveOrRawWrites(){
        val d=dir()
        try{db(File(d,"real.db")).use{s->
            seed(s);val src=source(s);val before=AssetControlledStage.proof(src)
            val j=AssetControlledJournal(File(d,"hold.json"));j.write(intent(src))
            assertTrue(runCatching{AssetControlledStage.releaseUncommitted(s,j){error("not quiescent")}}.isFailure)
            assertTrue(j.held())
            assertTrue(AssetControlledStage.releaseUncommitted(s,j))
            assertFalse(j.held());assertEquals(before,AssetControlledStage.proof(src));assertEquals(6,s.version)
            j.write(intent(src));s.execSQL("CREATE TABLE asset_foreign_fixture(id INTEGER)")
            assertFalse(AssetControlledStage.releaseUncommitted(s,j));assertTrue(j.held())
        }}finally{d.deleteRecursively()}
    }
    @Test fun confirmedInstallationIsAtomicIdempotentAndRollbackKeepsLegacyRows(){
        val d=dir()
        try{db(File(d,"real.db")).use{db->
            seed(db)
            val src=source(db);val original=intent(src);val before=AssetControlledStage.proof(src)
            val receipt=AssetControlledStage.stage(db,src,original,profile,File(d,"backup"),t+1000)
            val old=AssetCatalog.read(AssetRepository(db))
            var guards=0
            assertTrue(runCatching{AssetControlledStage.confirmInstallation(db,src,original,t+2000){
                if(++guards==2)error("interrupted before commit")
            }}.isFailure)
            assertEquals(old,AssetCatalog.read(AssetRepository(db)))
            val topology=AssetControlledStage.confirmInstallation(db,src,original,t+3000)
            assertTrue(topology.canRide)
            val install=AssetRepository(db).installations().single()
            assertEquals(t+3000,install.from)
            assertEquals(receipt.vehicle,install.vehicle);assertEquals(receipt.battery,install.battery)
            assertEquals(topology,AssetControlledStage.confirmInstallation(db,src,original,t+4000))
            assertEquals(listOf(install),AssetRepository(db).installations())
            val ownership=AssetRepository(db).ownership(AssetRecordType.RIDE,JSONArray(listOf("sessions","ride")).toString())
            assertEquals(OwnershipConfidence.LEGACY_UNCONFIRMED,ownership?.confidence)
            assertEquals(before,AssetControlledStage.proof(src))
            // Actual backup codec + actual cache replay functions on a private namespace.
            val base=InstrumentationRegistry.getInstrumentation().targetContext
            val prefix="rc10-fixture-"+UUID.randomUUID()
            val ctx=object:android.content.ContextWrapper(base){
                override fun getSharedPreferences(name:String,mode:Int)=base.getSharedPreferences(prefix+name,mode)
                override fun deleteSharedPreferences(name:String)=base.deleteSharedPreferences(prefix+name)
            }
            val p=ctx.getSharedPreferences("motodash",0)
            try{
                assertTrue(p.edit().putString("address",defaults.batteryAddress).putString(VehicleProbeService.SAVED_ADDRESS,defaults.vehicleAddress).commit())
                val originalCache=p.all.toMap()
                val trial=File(d,"trial").apply{check(mkdirs())}
                val digest=AssetRc10Admission.backupAndRehearse(ctx,db,topology,original.run,t+4000,File(d,"backup"),trial)
                assertTrue(AssetRules.validPack(digest))
                assertEquals(originalCache,p.all)
                assertTrue(File(d,"backup/rc10-"+original.run.value+"-assets.jsonl").isFile)
                assertEquals(before,AssetControlledStage.proof(src))
            }finally{ctx.deleteSharedPreferences("motodash")}
            AssetControlledStage.rollback(db,src,original)
            assertTrue(AssetControlledStage.pristine(db));assertEquals(before,AssetControlledStage.proof(src))
        }}finally{d.deleteRecursively()}
    }

}
