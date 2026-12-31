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
    @Test fun vehicleDisplayCacheAndProfileBackupRoundTripAnimationAndWallpaper(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val suffix=UUID.randomUUID().toString()
        val directory=File(c.cacheDir,"profile-test-"+suffix).apply{check(mkdirs())}
        val prefName="profile-test-"+suffix
        // Use separate preference namespace and files directory. Exercise the
        // actual renderer's options readers without touching user settings.
        val isolated=object:android.content.ContextWrapper(c){
            override fun getSharedPreferences(name:String,mode:Int):android.content.SharedPreferences{
                check(name=="motodash"||name==AssetAutomationProfiles.PRESENCE_FILE)
                return c.getSharedPreferences(if(name=="motodash")prefName else "$prefName-presence",mode)
            }
            override fun getFilesDir():File=directory
        }
        val db=SQLiteDatabase.create(null);val restored=SQLiteDatabase.create(null)
        try{
            val prefs=isolated.getSharedPreferences("motodash",0)
            val fixtureBms="02:35:99:00:00:01";val fixtureVehicle="02:35:99:00:00:02"
            assertTrue(prefs.edit().putString("address",fixtureBms).putString(VehicleProbeService.SAVED_ADDRESS,fixtureVehicle)
                .putString("phone_bms_mode_"+fixtureBms,BmsPhoneMode.SMART.name).commit())
            val near=isolated.getSharedPreferences(AssetAutomationProfiles.PRESENCE_FILE,0)
            assertTrue(near.edit().putBoolean("enabled",true).putString("address","protected-association")
                .putString("binding","protected-binding").putString("presence_generation","protected-token").commit())
            AssetBackupMetadata.prepareSession(db)
            val repo=AssetRepository(db)
            val a=repo.createVehicle(VehicleAsset(name="动画 A",createdAt=1000))
            val b=repo.createVehicle(VehicleAsset(name="动画 B",createdAt=1000))
            val pa=AssetReleaseRehearsal.profileFixture(true)
            val pb=AssetReleaseRehearsal.profileFixture(false)
            AssetVehicleProfiles.save(db,a,pa,2000)
            assertNull(AssetVehicleProfiles.read(db,b))
            AssetVehicleProfiles.save(db,b,pb,2001)
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false,rows::add)
            AssetBackupMetadata.validate{out->rows.forEach(out)}
            AssetBackupMetadata.prepareSession(restored)
            repeat(2){AssetBackupMetadata.transaction(restored){AssetBackupMetadata.applySession(restored){out->rows.forEach(out)}}}
            assertTrue(AssetBackupMetadata.compatible(restored,false){out->rows.forEach(out)})
            assertEquals(pa,AssetVehicleProfiles.read(restored,a))
            assertEquals(pb,AssetVehicleProfiles.read(restored,b))
            fun checkDisplay(id:AssetId,aSide:Boolean,raw:String){
                AssetVehicleProfiles.applyCache(isolated,id,checkNotNull(AssetVehicleProfiles.read(restored,id)))
                assertEquals(id,AssetVehicleProfiles.cacheId(isolated))
                val automation=checkNotNull(AssetVehicleProfiles.decode(raw).automation)
                // Production wrapper must remain inaccessible before release.
                assertTrue(runCatching{AssetAutomationProfiles.applyVerifiedCache(isolated,id,automation)}.isFailure)
                // Exercise the exact commit codec in this isolated namespace,
                // with only the four non-consent settings of the real update.
                AssetAutomationProfiles.writeCache(isolated,id,automation){s->
                    check(near.edit().putInt("threshold",s.presenceThreshold).putInt("seconds",s.presenceConfirm)
                        .putBoolean("reboot",s.presenceReboot).putBoolean("aa_coop",s.presenceAa).commit())
                }
                assertEquals(id,AssetAutomationProfiles.cacheId(isolated))
                assertEquals(AssetAutomationProfiles.MODE_CACHE,AssetAutomationProfiles.modeCacheKey(id,id,id))
                assertNull(AssetAutomationProfiles.modeCacheKey(id,id,if(id==a)b else a))
                assertNull(AssetAutomationProfiles.modeCacheKey(id,if(id==a)b else a,id))
                assertNull(AssetAutomationProfiles.modeCacheKey(null,id,id))
                assertNull(AssetAutomationProfiles.modeCacheKey(isolated)) // real gates closed
                assertEquals(automation.phoneAuto,prefs.getBoolean("auto_connect",!automation.phoneAuto))
                assertEquals(automation.carAuto,prefs.getBoolean("aa_auto_wake",!automation.carAuto))
                assertEquals(automation.phoneMode.name,prefs.getString(AssetAutomationProfiles.MODE_CACHE,null))
                assertEquals(automation.presenceThreshold,near.getInt("threshold",0))
                assertEquals(automation.presenceConfirm,near.getInt("seconds",0))
                assertEquals(automation.presenceReboot,near.getBoolean("reboot",!automation.presenceReboot))
                assertEquals(automation.presenceAa,near.getBoolean("aa_coop",!automation.presenceAa))
                assertTrue(near.getBoolean("enabled",false))
                assertEquals("protected-association",near.getString("address",null))
                assertEquals("protected-binding",near.getString("binding",null))
                assertEquals("protected-token",near.getString("presence_generation",null))
                val actual=AssetVehicleProfiles.decode(AssetVehicleProfiles.capture(isolated))
                val expect=AssetVehicleProfiles.decode(raw)
                assertEquals(expect.settings,actual.settings)
                assertEquals(expect.images.keys,actual.images.keys)
                expect.images.forEach{(k,v)->assertArrayEquals(v,actual.images[k])}
                val options=SurfaceAnimationOptions.read(isolated)
                assertEquals(aSide,options.boot);assertEquals(!aSide,options.standby);assertEquals(aSide,options.charge)
                assertEquals(if(aSide)StandbyAnimationTheme.HALO else StandbyAnimationTheme.DIGITAL,options.standbyTheme)
                assertEquals(if(aSide)ChargeAnimationTheme.RING else ChargeAnimationTheme.BAR,options.chargeTheme)
                assertEquals(if(aSide)SurfaceAnimationRate.LOW else SurfaceAnimationRate.STATIC,options.rate)
                assertEquals(aSide,options.wallpaper);assertEquals(!aSide,options.random)
                val instrument=SurfaceOptions.read(isolated)
                assertEquals(if(aSide)SurfaceView.GT else SurfaceView.CYBER,instrument.theme)
                assertEquals(if(aSide)SurfaceMetric.CURRENT else SurfaceMetric.REMAIN,instrument.styledWideFields.first())
                assertEquals(if(aSide)SurfaceMetric.TRIP_DISTANCE else SurfaceMetric.CURRENT,instrument.styledCompactFields.first())
                listOf(true,false).forEach{day->val bmp=checkNotNull(SurfaceWallpaper.load(isolated,day));bmp.recycle()}
                assertEquals(fixtureBms,prefs.getString("address",null))
                assertEquals(fixtureVehicle,prefs.getString(VehicleProbeService.SAVED_ADDRESS,null))
                assertEquals(BmsPhoneMode.SMART,AutoWake.phoneMode(isolated)) // legacy mode read unchanged
                assertEquals(BmsPhoneMode.SMART,actual.automation?.phoneMode) // read-only legacy capture
                assertEquals(automation.phoneAuto,actual.automation?.phoneAuto)
                assertEquals(automation.carAuto,actual.automation?.carAuto)
                assertEquals(automation.presenceThreshold,actual.automation?.presenceThreshold)
            }
            checkDisplay(a,true,pa)
            checkDisplay(b,false,pb)
            checkDisplay(a,true,pa)
            // A new vehicle has no inherited image or animation choices.
            val empty=AssetId.new()
            AssetVehicleProfiles.applyCache(isolated,empty,AssetVehicleProfiles.empty())
            assertEquals(SurfaceAnimationOptions(),SurfaceAnimationOptions.read(isolated))
            assertNull(SurfaceWallpaper.load(isolated,true));assertNull(SurfaceWallpaper.load(isolated,false))
            val captured=AssetVehicleProfiles.capture(isolated)
            assertFalse(captured.contains(fixtureBms));assertFalse(captured.contains(fixtureVehicle));assertFalse(captured.contains("protected-"))
            assertNull(AssetVehicleProfiles.decode(AssetVehicleProfiles.empty()).automation)
            val tampered=JSONObject(pa)
            tampered.getJSONObject("automation").put("enabled",true)
            assertTrue(runCatching{AssetVehicleProfiles.decode(tampered.toString())}.isFailure)
            val invalid=JSONObject(pb)
            invalid.getJSONObject("automation").put("phone_mode","UNSUPPORTED")
            assertTrue(runCatching{AssetVehicleProfiles.decode(invalid.toString())}.isFailure)
        }finally{
            restored.close();db.close()
            c.deleteSharedPreferences(prefName);c.deleteSharedPreferences("$prefName-presence");directory.deleteRecursively()
        }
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
