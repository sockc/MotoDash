package com.sockc.motodash

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AssetRc2Test{
    private val t=1700000000000L
    private val addr="AA:BB:CC:DD:EE:01"
    private val vehicle="AA:BB:CC:DD:EE:02"
    private val pack=SessionStore.pack(addr)
    private val other="f".repeat(64)
    private val defaults=LegacyDefaults(vehicle,"FX",addr,72000,135000,true)
    private val prefs=mapOf<String,Map<String,Any?>>(
        "motodash" to mapOf("address" to addr,"vehicle_saved_address" to vehicle,"vehicle_saved_name" to "FX","nominal_v" to 72f,"rated_ah" to 135f,"aa_curve_seconds" to 60,"ant_channel_"+pack to "BACKUP_A"),
        "motodash_battery_snapshot" to mapOf(pack to "fixture snapshot",pack+"_at" to t),
        "motodash_advanced_v1" to mapOf(pack to "{\"reports\":[]}"),
        "motodash_battery_engine_v1" to mapOf(pack to "{\"remaining\":100}",pack+"_mode" to "FUSION"),
        "range_learning" to mapOf("range4_"+pack+"_VEHICLE" to "{\"bins\":[],\"recent\":[]}"),
        "motodash_charge_bills" to mapOf("charge-id" to "fixture bill"),
        "motodash_charge_grouping" to mapOf("charge-id" to "fixture relation"),
        "motodash_alarm_history" to mapOf("events" to JSONArray().put(JSONObject().put("pack",pack).put("at",t+2000).put("kind","DELTA")).toString()),
        NoticeCenter.FILE to mapOf("rows" to JSONArray().put(JSONObject().put("id","old-notice").put("pack",pack).put("at",t+3000).put("kind","JUMP")).toString()),
        NiuAutoSettings.FILE to mapOf("authorized_vehicle" to vehicle,"manual_pause" to false,"launch_window" to "fixture-private-budget")
    )
    private val wall=mapOf("aa_wall_day.jpg" to byteArrayOf(1,2,3,4))
    private fun dbs():Pair<SQLiteDatabase,SQLiteDatabase>{
        val s=SQLiteDatabase.create(null);val a=SQLiteDatabase.create(null)
        s.execSQL("""CREATE TABLE sessions (id TEXT PRIMARY KEY,pack TEXT NOT NULL,kind TEXT NOT NULL,start INTEGER NOT NULL,end INTEGER NOT NULL,seconds REAL NOT NULL,km REAL NOT NULL,discharge REAL NOT NULL,charge REAL NOT NULL,ah REAL NOT NULL,soc0 INTEGER NOT NULL,soc1 INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,speed REAL NOT NULL,gps_missing INTEGER NOT NULL,discharge_ah REAL,covered_seconds REAL,moving_seconds REAL,paired_wh REAL,paired_ah REAL,estimated_seconds REAL,start_in REAL,end_in REAL,start_out REAL,end_out REAL,gap_end INTEGER NOT NULL DEFAULT 0,evidence TEXT)""")
        s.execSQL("""CREATE TABLE points (id TEXT NOT NULL,second INTEGER NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,at REAL,voltage REAL,current REAL,power REAL,speed REAL,soc REAL,remaining REAL,PRIMARY KEY(id,second))""")
        a.execSQL("""CREATE TABLE logs(pack TEXT NOT NULL, fingerprint TEXT NOT NULL, idx INTEGER NOT NULL, event INTEGER NOT NULL, runtime INTEGER NOT NULL, snapshot TEXT NOT NULL, captured INTEGER NOT NULL, PRIMARY KEY(pack,fingerprint))""")
        a.execSQL("""CREATE TABLE cells(pack TEXT NOT NULL, at INTEGER NOT NULL, soc INTEGER NOT NULL, current REAL NOT NULL, voltages TEXT NOT NULL, PRIMARY KEY(pack,at))""")
        a.execSQL("""CREATE TABLE telemetry(pack TEXT NOT NULL,at INTEGER NOT NULL,voltage REAL NOT NULL,current REAL NOT NULL,power INTEGER NOT NULL,soc INTEGER NOT NULL,remaining REAL NOT NULL,delta INTEGER NOT NULL,temp INTEGER NOT NULL,mos INTEGER NOT NULL,cells TEXT NOT NULL,event TEXT NOT NULL,speed REAL,source TEXT NOT NULL,cum_in REAL,cum_out REAL,ah_change REAL,integrated_ah REAL,PRIMARY KEY(pack,at,event))""")
        s.version=5;a.version=3
        return s to a
    }
    private fun seed(s:SQLiteDatabase,a:SQLiteDatabase){
        val sql="INSERT INTO sessions(id,pack,kind,start,end,seconds,km,discharge,charge,ah,soc0,soc1,delta,temp,speed,gps_missing,discharge_ah) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"
        s.execSQL(sql,arrayOf<Any?>("ride-id",pack,"RIDE",t,t+60000,60.0,1.25,45.0,3.0,0.05,80,79,5,20,25.0,0,0.6))
        s.execSQL(sql,arrayOf("charge-id",other,"CHARGE",t+100000,t+200000,100.0,0.0,0.0,50.0,0.7,70,75,6,21,0.0,1,null))
        s.execSQL("INSERT INTO points(id,second,delta,temp,at,voltage,current,power,speed,soc,remaining) VALUES(?,?,?,?,?,?,?,?,?,?,?)",arrayOf<Any?>("ride-id",1,5,20,(t+1000).toDouble(),80.0,3.0,240.0,25.0,80.0,100.0))
        s.execSQL("INSERT INTO points(id,second,delta,temp) VALUES(?,?,?,?)",arrayOf<Any?>("ride-id",2,5,20))
        a.execSQL("INSERT INTO logs VALUES(?,?,?,?,?,?,?)",arrayOf<Any?>(pack,"fixture-fingerprint",1,2,10,"original log",t))
        a.execSQL("INSERT INTO cells VALUES(?,?,?,?,?)",arrayOf<Any?>(pack,t,80,0.0,"4000,4005"))
        for((i,e) in listOf("","Ah 异常","BMS 累计计数器重置").withIndex()){
            a.execSQL("INSERT INTO telemetry VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",arrayOf<Any?>(pack,t+i*1000,80.0,0.0,0,80,100.0+i,5,20,21,"4000,4005",e,0.0,"GPS",10.0,20.0,if(i==0)0.0 else 1.0,0.0))
        }
    }
    private fun directory():File=File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"asset-rc2-"+java.util.UUID.randomUUID()).apply{mkdirs()}
    private fun cnt(d:SQLiteDatabase,table:String):Long=d.rawQuery("SELECT COUNT(*) FROM "+table,null).use{it.moveToFirst();it.getLong(0)}
    @Test fun wholeMigrationLeavesLegacyDataAndTotalsUnmodified(){
        val (s,a)=dbs();val dir=directory()
        try{
            seed(s,a);val source=LegacySqliteSource(s,a,prefs,defaults,wall)
            val before=LegacyDigest.manifest(source)
            val r=AssetMigration.stage(s,source,dir,t+300000)
            assertEquals(before,r.manifest);assertEquals(before,LegacyDigest.manifest(source))
            assertEquals("1.25",r.manifest.totals["ride_km"]);assertEquals("45",r.manifest.totals["ride_discharge"])
            assertEquals("0.7",r.manifest.totals["charge_ah"]);assertEquals("1",r.manifest.totals["rides"]);assertEquals("1",r.manifest.totals["charges"])
            assertEquals(2L,cnt(s,"sessions"));assertEquals(3L,cnt(a,"telemetry"));assertEquals(5,s.version);assertEquals(3,a.version)
            val repo=AssetRepository(s)
            assertEquals(AssetSelection(r.vehicle,r.battery,r.battery),repo.selection())
            assertEquals(1,repo.vehicles().size);assertEquals(1,repo.batteries().size);assertEquals(2,repo.devices().size);assertEquals(0,repo.installations().size)
            assertTrue(r.originalGrantReference);assertEquals(9720,repo.batteries().single().nominalWh)
            val legacy=repo.ownership(AssetRecordType.RIDE,JSONArray(listOf("sessions","ride-id")).toString())!!
            assertNull(legacy.vehicle);assertNull(legacy.battery);assertEquals(r.batteryDevice,legacy.device);assertEquals(OwnershipConfidence.LEGACY_UNCONFIRMED,legacy.confidence)
            val otherRide=repo.ownership(AssetRecordType.CHARGE,JSONArray(listOf("sessions","charge-id")).toString())!!
            assertNull(otherRide.device);assertNull(otherRide.battery)
            assertNull(repo.legacyAt(pack,t))
            assertEquals(before.counts.values.sum(),r.owned+r.references)
            assertEquals(r,AssetMigration.stage(s,source,dir,t+400000))
            LegacyMigrationBackup.verify(File(dir,r.backupName),before)
            assertFalse(File(dir,r.backupName).readText().contains("fixture-private-budget"))
        }finally{s.close();a.close();dir.deleteRecursively()}
    }
    @Test fun interruptedStageRollsBackAllNewAssetsAndRetryIsExactlyOnce(){
        val (s,a)=dbs();val dir=directory()
        try{
            seed(s,a);val source=LegacySqliteSource(s,a,prefs,defaults,wall);val before=LegacyDigest.manifest(source)
            assertTrue(runCatching{AssetMigration.stage(s,source,dir,t+300000,4)}.isFailure)
            assertEquals(before,LegacyDigest.manifest(source))
            assertEquals(0L,cnt(s,"asset_vehicles"));assertEquals(0L,cnt(s,"asset_record_owners"))
            assertEquals(0L,cnt(s,"asset_migration_packs"));assertEquals(0L,cnt(s,"asset_migration_refs"))
            val run=s.rawQuery("SELECT run_id,state FROM asset_migration_run",null).use{it.moveToFirst();assertEquals("PREPARED",it.getString(1));it.getString(0)}
            val r=AssetMigration.stage(s,source,dir,t+301000)
            assertEquals(run,r.run.value);assertEquals(before,LegacyDigest.manifest(source))
            assertEquals(r,AssetMigration.stage(s,source,dir,t+302000))
            assertEquals(1L,cnt(s,"asset_vehicles"));assertEquals(r.owned,cnt(s,"asset_record_owners"))
        }finally{s.close();a.close();dir.deleteRecursively()}
    }
    @Test fun changedSourceAndTamperedBackupAreRejectedWithoutRewritingLegacy(){
        val (s,a)=dbs();val dir=directory()
        try{
            seed(s,a);val source=LegacySqliteSource(s,a,prefs,defaults,wall)
            val r=AssetMigration.stage(s,source,dir,t+300000)
            val file=File(dir,r.backupName)
            file.appendText("tampered\n")
            assertTrue(runCatching{AssetMigration.stage(s,source,dir,t+301000)}.isFailure)
            assertEquals(r.manifest,LegacyDigest.manifest(source));assertEquals(r.owned,cnt(s,"asset_record_owners"))
            file.delete()
            s.execSQL("UPDATE sessions SET km=2.0 WHERE id='ride-id'")
            assertTrue(runCatching{AssetMigration.stage(s,source,dir,t+301000)}.isFailure)
            assertEquals(2.0,s.rawQuery("SELECT km FROM sessions WHERE id='ride-id'",null).use{it.moveToFirst();it.getDouble(0)},0.0)
            assertEquals(r.owned,cnt(s,"asset_record_owners"))
        }finally{s.close();a.close();dir.deleteRecursively()}
    }
    @Test fun backupReplaysTypedRowsAndPreferencesIntoAnEmptyIsolatedCopy(){
        val (s,a)=dbs();val (rs,ra)=dbs();val dir=directory()
        try{
            seed(s,a);val source=LegacySqliteSource(s,a,prefs,defaults,wall)
            val r=AssetMigration.stage(s,source,dir,t+300000);val f=File(dir,r.backupName)
            LegacyMigrationBackup.verify(f,r.manifest)
            val recovered=linkedMapOf<String,MutableMap<String,Any?>>()
            val pics=linkedMapOf<String,ByteArray>()
            f.bufferedReader().useLines{lines->lines.drop(1).forEach{line->
                val o=JSONObject(line);if(o.has("end"))return@forEach
                val table=o.getString("source")
                val body=o.get("payload")
                when{
                    table in setOf("sessions","points","logs","cells","telemetry")->{
                        val j=body as JSONObject;val v=ContentValues()
                        j.keys().forEach{k->
                            if(k.startsWith("_source_"))return@forEach
                            val field=j.getJSONArray(k)
                            when(field.getString(0)){
                                "null"->v.putNull(k)
                                "i"->v.put(k,field.getString(1).toLong())
                                "f"->v.put(k,java.lang.Double.valueOf(field.getString(1)).toDouble())
                                "s"->v.put(k,field.getString(1))
                                "blob"->v.put(k,Base64.decode(field.getString(1),Base64.NO_WRAP))
                            }
                        }
                        val db=if(table=="sessions"||table=="points")rs else ra
                        db.insertOrThrow(table,null,v)
                    }
                    table.startsWith("pref:")->{
                        val file=table.removePrefix("pref:")
                        val k=JSONArray(o.getString("key")).getString(1)
                        val j=body as JSONArray
                        val value:Any?=when(j.getString(0)){
                            "local-only-sha256"->prefs[file]?.get(k) // same original phone, no credential written by backup
                            "null"->null
                            "b"->j.getBoolean(1)
                            "i"->j.getString(1).toInt()
                            "l"->j.getString(1).toLong()
                            "f"->java.lang.Float.valueOf(j.getString(1))
                            "s"->j.getString(1)
                            "set"->j.getJSONArray(1).let{a->(0 until a.length()).map{a.getString(it)}.toSet()}
                            else->error("unknown backup value")
                        }
                        recovered.getOrPut(file){linkedMapOf()}[k]=value
                    }
                    table=="wallpaper"->pics[JSONArray(o.getString("key")).getString(1)]=Base64.decode((body as JSONArray).getString(1),Base64.NO_WRAP)
                }
            }}
            val restored=LegacySqliteSource(rs,ra,recovered,defaults,pics)
            assertEquals(r.manifest,LegacyDigest.manifest(restored));assertEquals(2L,cnt(rs,"sessions"));assertEquals(3L,cnt(ra,"telemetry"))
        }finally{s.close();a.close();rs.close();ra.close();dir.deleteRecursively()}
    }
}
