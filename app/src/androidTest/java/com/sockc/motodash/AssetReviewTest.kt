package com.sockc.motodash

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AssetReviewTest{
    @Test fun largeWallpaperProfileReadsAndRoundTripsBeyondCursorWindow(){
        val db=SQLiteDatabase.create(null);val other=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val v=AssetRepository(db).createVehicle(VehicleAsset(name="壁纸",createdAt=1000))
            val bitmap=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
            val bytes=ByteArrayOutputStream().use{out->bitmap.compress(Bitmap.CompressFormat.JPEG,90,out);out.toByteArray()}
            bitmap.recycle()
            // A valid JPEG with trailing bytes deliberately exceeds the normal
            // CursorWindow row limit, while remaining inside our image limit.
            val large=bytes.copyOf(3*1024*1024)
            val raw=JSONObject().put("settings",JSONObject()).put("images",JSONObject().put("aa_wall_day.jpg",Base64.encodeToString(large,Base64.NO_WRAP))).toString()
            AssetVehicleProfiles.save(db,v,raw,2000)
            assertEquals(raw,AssetVehicleProfiles.read(db,v))
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false,rows::add)
            AssetBackupMetadata.validate{out->rows.forEach(out)}
            AssetBackupMetadata.prepareSession(other)
            AssetBackupMetadata.transaction(other){AssetBackupMetadata.applySession(other){out->rows.forEach(out)}}
            assertEquals(raw,AssetVehicleProfiles.read(other,v))
        }finally{other.close();db.close()}
    }
    @Test fun restoreRejectsDuplicateKeysAndChangedRawRows(){
        val db=SQLiteDatabase.create(null)
        try{
            AssetRestoreRows.prepareKeys(db)
            AssetRestoreRows.rememberKey(db,"telemetry",listOf("p","7",""))
            AssetRestoreRows.rememberKey(db,"telemetry",listOf("p","7","SOC/Ah 跳变"))
            AssetRestoreRows.rememberKey(db,"cells",listOf("p","7",""))
            assertTrue(runCatching{AssetRestoreRows.rememberKey(db,"telemetry",listOf("p","7",""))}.isFailure)
            AssetRestoreRows.rememberKey(db,"model:range_learning",listOf("x"))
            assertTrue(runCatching{AssetRestoreRows.rememberKey(db,"model:range_learning",listOf("x"))}.isFailure)
            db.execSQL("CREATE TABLE raw(id TEXT PRIMARY KEY,amount REAL,source TEXT)")
            fun row(amount:Double?)=ContentValues().apply{put("id","same");if(amount==null)putNull("amount")else put("amount",amount);put("source","BMS")}
            fun match(v:ContentValues)=AssetRestoreRows.exactExisting(db,"raw",listOf("id","amount","source"),"SRS",listOf("id"),v)
            assertFalse(match(row(3.528)))
            db.insertOrThrow("raw",null,row(3.528));assertTrue(match(row(3.528)))
            assertTrue(runCatching{match(row(0.0))}.isFailure)
            assertTrue(runCatching{match(row(null))}.isFailure)
            assertTrue(match(row(3.528)))
        }finally{db.close()}
    }
    @Test fun replayUsesTypedPortableBackupAndCleansOnlyOwnedTemporaryCopies(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val dir=File(c.cacheDir,"review-test-"+UUID.randomUUID()).apply{mkdirs()}
        try{
            val abandoned=File(dir,"asset-preflight-"+UUID.randomUUID()).apply{mkdirs()}
            File(abandoned,"private.db").writeText("test")
            val other=File(dir,"asset-preflight-keep").apply{mkdirs()}
            val file=File(dir,"backup.jsonl")
            val lines=mutableListOf("{}")
            fun pref(key:String,body:JSONArray){lines+=JSONObject().put("source","pref:motodash").put("key",JSONArray(listOf("pref:motodash",key)).toString()).put("payload",body).toString()}
            pref("review_string",JSONArray().put("s").put("from-backup"))
            pref("review_float",JSONArray().put("f").put(java.lang.Float.toHexString(135.25f)))
            pref("review_long",JSONArray().put("l").put("1730000000000"))
            pref("review_set",JSONArray().put("set").put(JSONArray(listOf("A","B"))))
            val pixels=byteArrayOf(1,2,3,4)
            lines+=JSONObject().put("source","wallpaper").put("key",JSONArray(listOf("wallpaper","aa_wall_day.jpg")).toString()).put("payload",JSONArray().put("blob").put(Base64.encodeToString(pixels,Base64.NO_WRAP))).toString()
            lines+=JSONObject().put("end","ignored-in-replay-settings").toString()
            file.writeText(lines.joinToString("\n",postfix="\n"))
            val r=AssetPreflightRunner.replaySettings(c,file)
            val v=r.values.getValue("motodash")
            assertEquals("from-backup",v["review_string"]);assertEquals(135.25f,v["review_float"]);assertEquals(1730000000000L,v["review_long"]);assertEquals(setOf("A","B"),v["review_set"])
            assertArrayEquals(pixels,r.images["aa_wall_day.jpg"])
            assertTrue(AssetPreflightRunner.cleanAbandoned(dir));assertFalse(abandoned.exists());assertTrue(other.exists());assertTrue(file.exists())
        }finally{dir.deleteRecursively()}
    }
    @Test fun scopeHashCannotSubstituteForCorrectHardwareBinding(){
        val db=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val r=AssetRepository(db)
            val b=r.createBattery(BatteryAsset(name="A",createdAt=1000))
            val d=r.createDevice(DeviceAsset(kind=HardwareKind.CHARGER,name="charger",bluetoothAddress="AA:BB:CC:DD:EE:99",createdAt=1000))
            val bind=r.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,b),from=2000))
            val scope=CaptureScope(CaptureSource.BMS,null,b,d,bind,null)
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false,rows::add)
            val i=rows.indexOfFirst{it.table=="asset_selection"}
            rows.add(i,AssetBackupMetadata.Row("asset_capture_scopes",JSONArray().put(scope.storageKey).put("BMS").put(JSONObject.NULL).put(b.value).put(d.value).put(bind.value).put(JSONObject.NULL).put(3000)))
            assertTrue(runCatching{AssetBackupMetadata.validate{out->rows.forEach(out)}}.isFailure)
        }finally{db.close()}
    }
}
