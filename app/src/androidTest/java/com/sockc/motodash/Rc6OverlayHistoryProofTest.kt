package com.sockc.motodash

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * The same candidate instrumentation APK runs against the actual RC5 debug APK
 * and then the covered-installed RC6 debug APK. Fixtures intentionally live in
 * dedicated test-only private databases, not the user's live storage.
 */
class Rc6OverlayHistoryProofTest {
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val sessionName="rc6-overlay-fixture-sessions.db"
    private val archiveName="rc6-overlay-fixture-archive.db"
    private val receipt get()=File(c.filesDir,"rc6-overlay-raw-fingerprint.txt")
    private val p="a".repeat(64)
    private val sessionTables=mapOf("sessions" to "id","points" to "id,second")
    private val archiveTables=mapOf("logs" to "pack,fingerprint","cells" to "pack,at","telemetry" to "pack,at,event","asset_counter_samples" to "pack,at")

    private fun fingerprint(db:SQLiteDatabase,tables:Map<String,String>):String{
        val md=MessageDigest.getInstance("SHA-256")
        val counts=mutableListOf<String>()
        fun add(s:String){val b=s.toByteArray(Charsets.UTF_8);md.update(b.size.toString().toByteArray());md.update(0.toByte());md.update(b)}
        tables.forEach{(table,ordered)->
            add(table)
            db.rawQuery("SELECT sql FROM sqlite_master WHERE type='table' AND name=?",arrayOf(table)).use{q->assertTrue(q.moveToFirst());add(q.getString(0))}
            db.rawQuery("SELECT * FROM $table ORDER BY $ordered",null).use{q->
                q.columnNames.forEach{add(it)}
                counts+="$table=${q.count}"
                while(q.moveToNext())for(i in 0 until q.columnCount){
                    val type=q.getType(i);add(type.toString())
                    when(type){
                        Cursor.FIELD_TYPE_NULL->Unit
                        Cursor.FIELD_TYPE_INTEGER->add(q.getLong(i).toString())
                        Cursor.FIELD_TYPE_FLOAT->add(java.lang.Double.toHexString(q.getDouble(i)))
                        Cursor.FIELD_TYPE_STRING->add(q.getString(i))
                        Cursor.FIELD_TYPE_BLOB->add(q.getBlob(i).joinToString(""){"%02x".format(it.toInt() and 255)})
                    }
                }
            }
        }
        return counts.joinToString(",")+" sha256="+md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun proof():String {
        val sessions=SessionStore.Db(c,sessionName)
        val archive=BmsArchiveStore.Db(c,archiveName)
        try {
            return fingerprint(sessions.writableDatabase,sessionTables)+"\n"+fingerprint(archive.writableDatabase,archiveTables)
        } finally { sessions.close();archive.close() }
    }
    @Test fun seedRc5(){
        assertEquals("Run seed only against installed RC5",164,c.packageManager.getPackageInfo(c.packageName,0).longVersionCode.toInt())
        c.deleteDatabase(sessionName);c.deleteDatabase(archiveName);receipt.delete()
        val sessions=SessionStore.Db(c,sessionName)
        val archive=BmsArchiveStore.Db(c,archiveName)
        try{
            val s=sessions.writableDatabase
            val a=archive.writableDatabase
            assertEquals(6,s.version);assertEquals(4,a.version)
            s.execSQL("""INSERT INTO sessions(id,pack,kind,start,end,seconds,km,discharge,charge,ah,soc0,soc1,delta,temp,speed,gps_missing,discharge_ah,start_in,end_in,start_out,end_out)
                VALUES('ride',?,'RIDE',10000,70000,60,1.25,52.5,1.25,0.7,80,79,9,25,45,0,0.8,10.0,10.01,20.0,20.8)""",arrayOf(p))
            s.execSQL("""INSERT INTO sessions(id,pack,kind,start,end,seconds,km,discharge,charge,ah,soc0,soc1,delta,temp,speed,gps_missing,discharge_ah,start_in,end_in,start_out,end_out)
                VALUES('charge',?,'CHARGE',80000,140000,60,0,0,40,-0.5,79,80,7,24,0,0,0,10.01,10.51,20.8,20.8)""",arrayOf(p))
            s.execSQL("INSERT INTO points(id,second,delta,temp,at,voltage,current,power,speed,soc,remaining) VALUES('ride',0,9,25,10000,74.1,32,2371,28,80,108.0)")
            s.execSQL("INSERT INTO points(id,second,delta,temp,at,voltage,current,power,speed,soc,remaining) VALUES('charge',0,7,24,80000,74.8,-30,-2244,0,79,106.65)")
            a.execSQL("INSERT INTO logs(pack,fingerprint,idx,event,runtime,snapshot,captured) VALUES(?, 'history',1,2,123,'fixture',80000)",arrayOf(p))
            a.execSQL("INSERT INTO cells(pack,at,soc,current,voltages) VALUES(?,10000,80,32,'3705,3704')",arrayOf(p))
            a.execSQL("""INSERT INTO telemetry(pack,at,voltage,current,power,soc,remaining,delta,temp,mos,cells,event,speed,source,cum_in,cum_out,ah_change,integrated_ah)
                VALUES(?,10000,74.1,32,2371,80,108.0,9,25,26,'3705,3704','连接/恢复',28,'GPS',10.0,20.0,NULL,NULL)""",arrayOf(p))
            a.execSQL("""INSERT INTO telemetry(pack,at,voltage,current,power,soc,remaining,delta,temp,mos,cells,event,speed,source,cum_in,cum_out,ah_change,integrated_ah)
                VALUES(?,80000,74.8,-30,-2244,79,106.65,7,24,25,'3740,3739','',0,'GPS',10.01,20.8,NULL,NULL)""",arrayOf(p))
            AssetCounterIndex.prepare(a)
            a.execSQL("INSERT INTO asset_counter_samples(pack,at,input,output,reset_flag,conflict_flag) VALUES(?,10000,10,20,0,0)",arrayOf(p))
            a.execSQL("INSERT INTO asset_counter_samples(pack,at,input,output,reset_flag,conflict_flag) VALUES(?,80000,10.01,20.8,0,0)",arrayOf(p))
        } finally { sessions.close();archive.close() }
        val before=proof()
        assertTrue(before.contains("sessions=2,points=2"))
        assertTrue(before.contains("logs=1,cells=1,telemetry=2,asset_counter_samples=2"))
        receipt.writeText(before)
        println("RC5 raw fixture "+before)
    }
    @Test fun verifyRc6(){
        assertEquals("Run verification only after RC6 overlay",165,c.packageManager.getPackageInfo(c.packageName,0).longVersionCode.toInt())
        assertTrue("RC5 fixture receipt survived",receipt.isFile)
        val expected=receipt.readText()
        val first=proof()
        assertEquals("Raw tables and rows must be unchanged after overlay",expected,first)
        assertEquals(first,proof())
        val original=c.getDatabasePath(archiveName)
        val backups=original.parentFile!!.listFiles().orEmpty().filter{it.name.startsWith(original.name+".pre-rc6-v4-")&&it.name.endsWith(".db")}
        assertEquals("Exactly one verified private pre-upgrade archive",1,backups.size)
        val beforeArchive=SQLiteDatabase.openDatabase(backups.single().absolutePath,null,SQLiteDatabase.OPEN_READONLY)
        try{
            assertEquals(4,beforeArchive.version)
            assertEquals(expected.substringAfter('\n'),fingerprint(beforeArchive,archiveTables))
            beforeArchive.rawQuery("PRAGMA integrity_check",null).use{q->assertTrue(q.moveToFirst());assertEquals("ok",q.getString(0))}
        }finally{beforeArchive.close()}
        val upgraded=BmsArchiveStore.Db(c,archiveName)
        try{assertEquals(5,upgraded.writableDatabase.version)}finally{upgraded.close()}
        println("RC6 raw fixture "+first)
        println("RC6 verified private archive backup: schema 4, unchanged raw fingerprint and integrity_check ok")
        c.deleteDatabase(sessionName);c.deleteDatabase(archiveName);backups.single().delete();receipt.delete()
    }
}
