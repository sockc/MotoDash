package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** Database-layer refusal, not merely Android's normal APK downgrade protection.
 * All databases in this suite are isolated app-cache files. Never open the live stores.
 */
class AssetDowngradeBarrierTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val pack = "a".repeat(64)
    private val t = 1700000000000L

    // Exact old production helper bodies (including the inherited onDowngrade)
    // at RC8.36 b43b587f and official Build 91 29eebcfb; these bodies were identical.
    // Only the constructor name/path is replaced to use disposable databases.
    private class LegacySessionHelper(context:Context,name:String):SQLiteOpenHelper(context,name,null,5){
        override fun onCreate(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE sessions (id TEXT PRIMARY KEY,pack TEXT NOT NULL,kind TEXT NOT NULL,start INTEGER NOT NULL,end INTEGER NOT NULL,seconds REAL NOT NULL,km REAL NOT NULL,discharge REAL NOT NULL,charge REAL NOT NULL,ah REAL NOT NULL,soc0 INTEGER NOT NULL,soc1 INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,speed REAL NOT NULL,gps_missing INTEGER NOT NULL,discharge_ah REAL,covered_seconds REAL,moving_seconds REAL,paired_wh REAL,paired_ah REAL,estimated_seconds REAL,start_in REAL,end_in REAL,start_out REAL,end_out REAL,gap_end INTEGER NOT NULL DEFAULT 0,evidence TEXT)")
            db.execSQL("CREATE INDEX session_start ON sessions(start DESC)")
            db.execSQL("CREATE TABLE points (id TEXT NOT NULL,second INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,at REAL,voltage REAL,current REAL,power REAL,speed REAL,soc REAL,remaining REAL,PRIMARY KEY(id,second))")
        }
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){
            check(oldVersion in 1..4&&newVersion==5)
            if(oldVersion<4){
            if(oldVersion<3){
            if(oldVersion==1)db.execSQL("ALTER TABLE sessions ADD COLUMN discharge_ah REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN covered_seconds REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN moving_seconds REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN paired_wh REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN paired_ah REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN estimated_seconds REAL")
            }
            db.execSQL("ALTER TABLE sessions ADD COLUMN start_in REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN end_in REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN start_out REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN end_out REAL")
            db.execSQL("ALTER TABLE sessions ADD COLUMN gap_end INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE points ADD COLUMN at REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN voltage REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN current REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN power REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN speed REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN soc REAL")
            db.execSQL("ALTER TABLE points ADD COLUMN remaining REAL")
            }
            db.execSQL("ALTER TABLE sessions ADD COLUMN evidence TEXT")
        }
    }
    private class LegacyArchiveHelper(context:Context,name:String):SQLiteOpenHelper(context,name,null,3){
        override fun onCreate(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE logs(pack TEXT NOT NULL, fingerprint TEXT NOT NULL, idx INTEGER NOT NULL, event INTEGER NOT NULL, runtime INTEGER NOT NULL, snapshot TEXT NOT NULL, captured INTEGER NOT NULL, PRIMARY KEY(pack,fingerprint))")
            db.execSQL("CREATE INDEX logs_pack_captured ON logs(pack,captured DESC)")
            db.execSQL("CREATE TABLE cells(pack TEXT NOT NULL, at INTEGER NOT NULL, soc INTEGER NOT NULL, current REAL NOT NULL, voltages TEXT NOT NULL, PRIMARY KEY(pack,at))")
            db.execSQL("CREATE INDEX cells_pack_at ON cells(pack,at DESC)")
            createTelemetry(db)
        }
        private fun createTelemetry(db:SQLiteDatabase){
            db.execSQL("CREATE TABLE telemetry(pack TEXT NOT NULL,at INTEGER NOT NULL,voltage REAL NOT NULL,current REAL NOT NULL,power INTEGER NOT NULL,soc INTEGER NOT NULL,remaining REAL NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,mos INTEGER NOT NULL,cells TEXT NOT NULL,event TEXT NOT NULL,speed REAL,source TEXT NOT NULL,cum_in REAL,cum_out REAL,ah_change REAL,integrated_ah REAL,PRIMARY KEY(pack,at,event))")
            db.execSQL("CREATE INDEX telemetry_pack_at ON telemetry(pack,at DESC)")
        }
        override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){check(oldVersion in 1..2&&newVersion==3);if(oldVersion==1)createTelemetry(db) else {
            db.execSQL("ALTER TABLE telemetry ADD COLUMN cum_in REAL")
            db.execSQL("ALTER TABLE telemetry ADD COLUMN cum_out REAL")
            db.execSQL("ALTER TABLE telemetry ADD COLUMN ah_change REAL")
            db.execSQL("ALTER TABLE telemetry ADD COLUMN integrated_ah REAL")
        }}
    }

    private fun <T> withFiles(block:(File,File)->T):T {
        val dir=File(context.cacheDir,"asset-rc9-barrier-"+UUID.randomUUID())
        check(dir.mkdirs())
        val s=File(dir,"sessions.db")
        val a=File(dir,"archive.db")
        try{return block(s,a)}finally{dir.deleteRecursively()}
    }
    private fun <T> withHelper(helper:SQLiteOpenHelper,block:(SQLiteDatabase)->T):T =
        try{block(helper.writableDatabase)}finally{helper.close()}

    private fun q(name:String)="\"" + name.replace("\"","\"\"") + "\""
    private fun columns(db:SQLiteDatabase,table:String):List<String> =
        db.rawQuery("PRAGMA table_info("+q(table)+")",null).use{c->
            val names=mutableListOf<String>();while(c.moveToNext())names+=c.getString(1);names
        }
    private fun tables(db:SQLiteDatabase):List<String> =
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",null).use{c->
            val names=mutableListOf<String>();while(c.moveToNext())names+=c.getString(0);names
        }
    private fun schema(db:SQLiteDatabase):List<List<String?>> =
        db.rawQuery("SELECT type,name,tbl_name,sql FROM sqlite_master ORDER BY type,name",null).use{c->
            val out=mutableListOf<List<String?>>();while(c.moveToNext())out+=List(c.columnCount){i->if(c.isNull(i))null else c.getString(i)};out
        }
    private fun sample(db:SQLiteDatabase,table:String,cols:List<String>):List<List<String>> =
        db.rawQuery("SELECT "+cols.joinToString(","){q(it)}+" FROM "+q(table)+" ORDER BY rowid",null).use{c->
            val out=mutableListOf<List<String>>()
            while(c.moveToNext())out+=List(c.columnCount){i->
                when(c.getType(i)){
                    Cursor.FIELD_TYPE_NULL->"null"
                    Cursor.FIELD_TYPE_INTEGER->"i:"+c.getLong(i)
                    Cursor.FIELD_TYPE_FLOAT->"f:"+java.lang.Double.toHexString(c.getDouble(i))
                    Cursor.FIELD_TYPE_STRING->"s:"+c.getString(i)
                    Cursor.FIELD_TYPE_BLOB->"b:"+android.util.Base64.encodeToString(c.getBlob(i),android.util.Base64.NO_WRAP)
                    else->error("unsupported SQLite type")
                }
            }
            out
        }
    private data class Snapshot(val schema:List<List<String?>>,val cols:Map<String,List<String>>,val rows:Map<String,List<List<String>>>)
    private fun snapshot(db:SQLiteDatabase):Snapshot {
        val cols=tables(db).associateWith{columns(db,it)}
        return Snapshot(schema(db),cols,cols.mapValues{(k,v)->sample(db,k,v)})
    }
    private fun assertOriginalRows(db:SQLiteDatabase,before:Snapshot) {
        before.cols.forEach{(table,cols)->
            assertEquals("Existing typed rows in "+table,before.rows.getValue(table),sample(db,table,cols))
        }
        assertEquals("ok",db.rawQuery("PRAGMA integrity_check",null).use{c->check(c.moveToFirst());c.getString(0)})
    }
    private fun insert(db:SQLiteDatabase,table:String,content:ContentValues){
        val names=columns(db,table).toSet()
        ContentValues(content).apply{keySet().filter{it !in names}.forEach{remove(it)}}.also{db.insertOrThrow(table,null,it)}
    }
    private fun sessionRows(db:SQLiteDatabase){
        repeat(2){i->
            val id="fixture-"+i
            insert(db,"sessions",ContentValues().apply{
                put("id",id);put("pack",pack);put("kind",if(i==0)"RIDE" else "CHARGE");put("start",t+i*100000);put("end",t+i*100000+60000)
                put("seconds",60.0);put("km",if(i==0)1.234 else 0.0);put("discharge",45.67);put("charge",0.0);put("ah",i*0.125)
                put("soc0",79);put("soc1",78);put("delta",5);put("temp",19);put("speed",25.4);put("gps_missing",i)
                put("discharge_ah",0.123);put("covered_seconds",58.25);put("moving_seconds",57.25);put("paired_wh",2.56)
                put("paired_ah",0.021);put("estimated_seconds",0.25);put("start_in",0.1);put("end_in",0.5);put("start_out",0.8)
                put("end_out",0.9);put("gap_end",i);if(i==0)put("evidence","{\"legacy_raw\":1}")else putNull("evidence")
            })
            insert(db,"points",ContentValues().apply{
                put("id",id);put("second",1);put("delta",6);put("temp",20);put("at",(t+i*100000+1000).toDouble())
                put("voltage",76.54);put("current",-12.5);put("power",-956.75);put("speed",0.0);put("soc",80.0);if(i==0)put("remaining",101.25)else putNull("remaining")
            })
        }
    }
    private fun archiveRows(db:SQLiteDatabase){
        repeat(2){i->
            db.execSQL("INSERT INTO logs VALUES(?,?,?,?,?,?,?)",arrayOf<Any?>(pack,"log-"+i,i,2,10L,"original log "+i,t+i))
            db.execSQL("INSERT INTO cells VALUES(?,?,?,?,?)",arrayOf<Any?>(pack,t+i,80,-12.5,"4000,4005"))
            if("telemetry" in tables(db))insert(db,"telemetry",ContentValues().apply{
                put("pack",pack);put("at",t+i);put("voltage",76.54);put("current",-12.5);put("power",-957);put("soc",80)
                put("remaining",101.25+i);put("delta",5);put("temp",20);put("mos",21);put("cells","4000,4005")
                put("event",if(i==0)"连接/恢复" else "");putNull("speed");put("source","")
                put("cum_in",100.123+i);put("cum_out",200.567);putNull("ah_change");put("integrated_ah",0.01)
            })
        }
    }

    private fun reject(old:()->SQLiteOpenHelper) {
        listOf(false,true).forEach{write->
            val helper=old()
            try{
                val refusal=runCatching{if(write)helper.writableDatabase else helper.readableDatabase}.exceptionOrNull()
                assertTrue("Old "+(if(write)"write"else "read")+" helper must raise SQLiteException: "+refusal,refusal is SQLiteException)
                assertTrue(refusal?.message.orEmpty().contains("downgrade",ignoreCase=true))
            }finally{helper.close()}
        }
    }

    @Test fun official91AndRc836HelpersRejectRc9DatabasesWithoutDroppingRowsOrMetadata()=withFiles{s,a->
        // The base helper's current schema is also the official 0.34.2 schema.
        val sessionBefore=withHelper(LegacySessionHelper(context,s.absolutePath)){db->
            sessionRows(db);assertEquals(5,db.version)
            AssetSchema.prepare(db)
            val repo=AssetRepository(db)
            val vehicle=repo.createVehicle(VehicleAsset(name="迁移档案",createdAt=t))
            val battery=repo.createBattery(BatteryAsset(name="旧电池",createdAt=t))
            repo.install(BatteryInstallation(vehicle=vehicle,battery=battery,from=t))
            repo.select(AssetSelection(vehicle,battery,battery))
            AssetVehicleProfiles.save(db,vehicle,AssetVehicleProfiles.empty(),t)
            snapshot(db)
        }
        val archiveBefore=withHelper(LegacyArchiveHelper(context,a.absolutePath)){db->
            archiveRows(db);assertEquals(3,db.version)
            AssetCounterIndex.prepare(db)
            db.execSQL("INSERT INTO asset_counter_samples(pack,at,input,output,reset_flag,conflict_flag) VALUES(?,?,?,?,?,?)",arrayOf<Any?>(pack,t,100.125,201.25,0,0))
            snapshot(db)
        }
        withHelper(SessionStore.Db(context,s.absolutePath)){db->
            assertEquals(6,db.version);assertEquals(sessionBefore,snapshot(db));assertOriginalRows(db,sessionBefore)
        }
        withHelper(BmsArchiveStore.Db(context,a.absolutePath)){db->
            assertEquals(5,db.version);assertOriginalRows(db,archiveBefore)
            assertTrue(snapshot(db).schema.containsAll(archiveBefore.schema))
            assertTrue(CounterEnergyLedger.TABLE in tables(db))
        }
        reject{LegacySessionHelper(context,s.absolutePath)}
        reject{LegacyArchiveHelper(context,a.absolutePath)}
        // Recover by reopening the current helper. No destructive downgrade, no
        // resetting user_version, no raw database swap, original metadata intact.
        withHelper(SessionStore.Db(context,s.absolutePath)){db->
            assertEquals(6,db.version);assertEquals(sessionBefore,snapshot(db));assertOriginalRows(db,sessionBefore)
        }
        withHelper(BmsArchiveStore.Db(context,a.absolutePath)){db->
            assertEquals(5,db.version);assertOriginalRows(db,archiveBefore)
            assertTrue(snapshot(db).schema.containsAll(archiveBefore.schema))
            assertTrue(CounterEnergyLedger.TABLE in tables(db))
        }
    }

    private fun sessionSchema(version:Int,db:SQLiteDatabase){
        var cols="id TEXT PRIMARY KEY,pack TEXT NOT NULL,kind TEXT NOT NULL,start INTEGER NOT NULL,end INTEGER NOT NULL,seconds REAL NOT NULL,km REAL NOT NULL,discharge REAL NOT NULL,charge REAL NOT NULL,ah REAL NOT NULL,soc0 INTEGER NOT NULL,soc1 INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,speed REAL NOT NULL,gps_missing INTEGER NOT NULL"
        if(version>=2)cols+=",discharge_ah REAL"
        if(version>=3)cols+=",covered_seconds REAL,moving_seconds REAL,paired_wh REAL,paired_ah REAL,estimated_seconds REAL"
        if(version>=4)cols+=",start_in REAL,end_in REAL,start_out REAL,end_out REAL,gap_end INTEGER NOT NULL DEFAULT 0"
        if(version>=5)cols+=",evidence TEXT"
        db.execSQL("CREATE TABLE sessions ("+cols+")");db.execSQL("CREATE INDEX session_start ON sessions(start DESC)")
        val tail=if(version>=4)",at REAL,voltage REAL,current REAL,power REAL,speed REAL,soc REAL,remaining REAL" else ""
        db.execSQL("CREATE TABLE points (id TEXT NOT NULL,second INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL"+tail+",PRIMARY KEY(id,second))")
        db.version=version
    }
    private fun archiveSchema(version:Int,db:SQLiteDatabase){
        db.execSQL("CREATE TABLE logs(pack TEXT NOT NULL, fingerprint TEXT NOT NULL, idx INTEGER NOT NULL, event INTEGER NOT NULL, runtime INTEGER NOT NULL, snapshot TEXT NOT NULL, captured INTEGER NOT NULL, PRIMARY KEY(pack,fingerprint))")
        db.execSQL("CREATE INDEX logs_pack_captured ON logs(pack,captured DESC)")
        db.execSQL("CREATE TABLE cells(pack TEXT NOT NULL, at INTEGER NOT NULL, soc INTEGER NOT NULL, current REAL NOT NULL, voltages TEXT NOT NULL, PRIMARY KEY(pack,at))")
        db.execSQL("CREATE INDEX cells_pack_at ON cells(pack,at DESC)")
        if(version>=2){
            val tail=if(version>=3)",cum_in REAL,cum_out REAL,ah_change REAL,integrated_ah REAL" else ""
            db.execSQL("CREATE TABLE telemetry(pack TEXT NOT NULL,at INTEGER NOT NULL,voltage REAL NOT NULL,current REAL NOT NULL,power INTEGER NOT NULL,soc INTEGER NOT NULL,remaining REAL NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,mos INTEGER NOT NULL,cells TEXT NOT NULL,event TEXT NOT NULL,speed REAL,source TEXT NOT NULL"+tail+",PRIMARY KEY(pack,at,event))")
            db.execSQL("CREATE INDEX telemetry_pack_at ON telemetry(pack,at DESC)")
        }
        db.version=version
    }
    private fun makeFile(file:File,build:(SQLiteDatabase)->Unit):Snapshot=
        SQLiteDatabase.openOrCreateDatabase(file,null).use{db->build(db);snapshot(db)}

    @Test fun allOlderSessionSchemaUpgradePathsAreAdditive(){
        for(v in 1..5)withFiles{s,_->
            val before=makeFile(s){db->sessionSchema(v,db);sessionRows(db)}
            withHelper(SessionStore.Db(context,s.absolutePath)){db->
                assertEquals(6,db.version);assertOriginalRows(db,before)
                assertEquals(28,columns(db,"sessions").size);assertEquals(11,columns(db,"points").size)
                if(v<4)assertEquals(0L,db.rawQuery("SELECT SUM(gap_end) FROM sessions",null).use{c->c.moveToFirst();c.getLong(0)})
                if(v<5)assertEquals(0L,db.rawQuery("SELECT COUNT(evidence) FROM sessions",null).use{c->c.moveToFirst();c.getLong(0)})
            }
        }
    }
    @Test fun allOlderArchiveSchemaUpgradePathsAreAdditive(){
        for(v in 1..4)withFiles{_,a->
            val before=makeFile(a){db->archiveSchema(v,db);archiveRows(db)}
            withHelper(BmsArchiveStore.Db(context,a.absolutePath)){db->
                assertEquals(5,db.version);assertOriginalRows(db,before)
                val backup=a.parentFile!!.listFiles()!!.single{it.name.startsWith(a.name+".pre-rc6-v"+v+"-")&&it.name.endsWith(".db")}
                SQLiteDatabase.openDatabase(backup.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use{copy->
                    assertEquals(v,copy.version);assertEquals(before,snapshot(copy));assertOriginalRows(copy,before)
                }
                assertEquals(18,columns(db,"telemetry").size)
                val n=db.rawQuery("SELECT COUNT(*) FROM telemetry",null).use{c->c.moveToFirst();c.getInt(0)}
                assertEquals(if(v==1)0 else 2,n)
                if(v<3)assertEquals(0L,db.rawQuery("SELECT COUNT(cum_in) FROM telemetry",null).use{c->c.moveToFirst();c.getLong(0)})
            }
        }
    }

    @Test fun official91RawHistoryFingerprintAndStatisticsSurviveDirectUpgrade()=withFiles{s,a->
        withHelper(LegacySessionHelper(context,s.absolutePath)){sessionRows(it)}
        withHelper(LegacyArchiveHelper(context,a.absolutePath)){archiveRows(it)}
        fun fingerprint(session:SQLiteDatabase,archive:SQLiteDatabase)=LegacyDigest.manifest(
            LegacySqliteSource(session,archive,emptyMap(),LegacyDefaults(null,null,null,null,null,false)))
        val before=SQLiteDatabase.openDatabase(s.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use{session->
            SQLiteDatabase.openDatabase(a.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use{archive->fingerprint(session,archive)}
        }
        assertEquals("1.234",before.totals["ride_km"]);assertEquals("1",before.totals["rides"])
        assertEquals("0.125",before.totals["charge_ah"]);assertEquals("1",before.totals["charges"])
        withHelper(SessionStore.Db(context,s.absolutePath)){session->
            withHelper(BmsArchiveStore.Db(context,a.absolutePath)){archive->
                assertEquals(before,fingerprint(session,archive))
                assertEquals(6,session.version);assertEquals(5,archive.version)
            }
        }
    }

    @Test fun androidLocaleMetadataIsNotUserArchiveEvidence()=withFiles{_,a->
        SQLiteDatabase.openOrCreateDatabase(a,null).use{db->
            archiveSchema(4,db);archiveRows(db)
            db.execSQL("CREATE TABLE IF NOT EXISTS android_metadata(locale TEXT)")
            val before=CounterEnergyMigration.digest(db)
            db.execSQL("DELETE FROM android_metadata")
            db.execSQL("INSERT INTO android_metadata(locale) VALUES('test_locale')")
            assertEquals(before,CounterEnergyMigration.digest(db))
        }
    }
    @Test fun freshRc9FilesAreBornWithBarrierAndOldHelpersStillRefuse()=withFiles{s,a->
        withHelper(SessionStore.Db(context,s.absolutePath)){db->
            assertEquals(6,db.version);sessionRows(db)
        }
        withHelper(BmsArchiveStore.Db(context,a.absolutePath)){db->
            assertEquals(5,db.version);archiveRows(db)
        }
        reject{LegacySessionHelper(context,s.absolutePath)}
        reject{LegacyArchiveHelper(context,a.absolutePath)}
    }
}
