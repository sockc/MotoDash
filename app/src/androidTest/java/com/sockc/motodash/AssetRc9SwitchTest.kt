package com.sockc.motodash

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

/** Real SQLite journal + actual instrument/wallpaper/automation cache functions.
 * Namespace every preference and wallpaper; never call Bluetooth/Root/Presence arm. */
class AssetRc9SwitchTest{
    private class Scratch(private val base:Context):ContextWrapper(base),AutoCloseable{
        private val id="rc9-switch-"+UUID.randomUUID()
        private val names=mutableSetOf<String>()
        private val directory=File(base.cacheDir,id).also{check(it.mkdirs())}
        override fun getFilesDir()=directory
        override fun getSharedPreferences(name:String,mode:Int):SharedPreferences{
            val key=id+"-"+name
            names.add(key)
            return base.getSharedPreferences(key,mode)
        }
        val dbPath:File get()=File(directory,"switch.db")
        override fun close(){
            names.forEach{base.deleteSharedPreferences(it)}
            check(directory.deleteRecursively())
        }
    }
    private data class Kit(val vehicle:AssetId,val battery:AssetId,val bms:DeviceAsset,val ble:DeviceAsset)
    private fun kit(db:SQLiteDatabase,label:String,suffix:String,installed:Boolean):Kit{
        val repo=AssetRepository(db)
        val v=repo.createVehicle(VehicleAsset(name="车 "+label,nominalMv=72000,createdAt=1000))
        val b=repo.createBattery(BatteryAsset(name="电池 "+label,nominalMv=72000,ratedMah=135000,createdAt=1000))
        val bms=DeviceAsset(name="BMS "+label,kind=HardwareKind.BMS,bluetoothAddress="02:35:09:00:01:"+suffix,createdAt=1000)
        val ble=DeviceAsset(name="BLE "+label,kind=HardwareKind.VEHICLE_BLE,bluetoothAddress="02:35:09:00:02:"+suffix,createdAt=1000)
        repo.createDevice(bms);repo.createDevice(ble)
        repo.bind(DeviceBinding(device=bms.id,owner=AssetRef(AssetKind.BATTERY,b),from=2000))
        repo.bind(DeviceBinding(device=ble.id,owner=AssetRef(AssetKind.VEHICLE,v),from=2000))
        if(installed)repo.install(BatteryInstallation(vehicle=v,battery=b,from=2000))
        return Kit(v,b,bms,ble)
    }
    private fun select(db:SQLiteDatabase,kit:Kit,at:Long){
        val old=AssetCatalog.read(AssetRepository(db))
        AssetCatalogTransaction.apply(db,old.revision,AssetCommand.SelectVehicle(kit.vehicle),at,true){catalog,targets->
            AssetSwitchJournal.write(db,catalog,targets)
        }
    }
    private fun replay(c:Context,db:SQLiteDatabase,at:Long,fail:String?=null){
        AssetSwitchCacheReplay.replay(c,plan={AssetSwitchPlan.read(db,at)},
            beforeCache={assertTrue(AssetSwitchCacheReplay.pending(c))},
            applyAutomation={id,settings->
                if(fail=="automation")error("interrupted before completing automation cache")
                AssetAutomationProfiles.writeCache(c,id,settings?:AssetAutomationSettings()){s->
                    val p=c.getSharedPreferences(AssetAutomationProfiles.PRESENCE_FILE,Context.MODE_PRIVATE)
                    check(p.edit().putInt("threshold",s.presenceThreshold).putInt("seconds",s.presenceConfirm)
                        .putBoolean("reboot",s.presenceReboot).putBoolean("aa_coop",s.presenceAa).commit())
                }
            },
            publishAndAcknowledge={p->
                assertTrue(AssetSwitchCacheReplay.pending(c))
                p.acknowledge(db,at)
                if(fail=="after-ack")error("interrupted after SQLite acknowledgement")
            })
    }
    private fun assertCache(c:Context,db:SQLiteDatabase,kit:Kit,raw:String){
        val profile=AssetVehicleProfiles.decode(raw)
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        assertEquals(kit.bms.normalizedAddress,p.getString("address",null))
        assertEquals(kit.ble.normalizedAddress,p.getString(VehicleProbeService.SAVED_ADDRESS,null))
        assertEquals(kit.vehicle,AssetVehicleProfiles.cacheId(c))
        assertEquals(kit.vehicle,AssetAutomationProfiles.cacheId(c))
        assertEquals(profile.settings,p.all.filterKeys(ConfigBackup::instrumentKey))
        profile.images.forEach{(name,bytes)->assertArrayEquals(bytes,File(c.filesDir,name).readBytes())}
        val automation=requireNotNull(profile.automation)
        assertEquals(automation.phoneMode.name,p.getString(AssetAutomationProfiles.MODE_CACHE,null))
        assertFalse(c.getSharedPreferences(AssetAutomationProfiles.PRESENCE_FILE,Context.MODE_PRIVATE).getBoolean("enabled",false))
        assertFalse(AssetSwitchCacheReplay.pending(c))
        assertFalse(requireNotNull(AssetSwitchJournal.read(db)).pending)
    }
    @Test fun durableJournalAndRealCacheReplaySurviveInterruptionAndAtoBtoA(){
        val c=Scratch(InstrumentationRegistry.getInstrumentation().targetContext)
        var db=SQLiteDatabase.openOrCreateDatabase(c.dbPath,null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val a=kit(db,"A","A1",true);val b=kit(db,"B","B2",true)
            val pa=AssetReleaseRehearsal.profileFixture(true);val pb=AssetReleaseRehearsal.profileFixture(false)
            AssetVehicleProfiles.save(db,a.vehicle,pa,2500);AssetVehicleProfiles.save(db,b.vehicle,pb,2500)
            val grant=c.getSharedPreferences(NiuAutoSettings.FILE,Context.MODE_PRIVATE)
            assertTrue(grant.edit().putString("local-only-fixture","untouched").commit())
            val grantBefore=grant.all.toMap()
            select(db,a,3000);replay(c,db,3100);assertCache(c,db,a,pa)
            select(db,b,4000)
            assertTrue(runCatching{replay(c,db,4100,"automation")}.isFailure)
            assertTrue(AssetSwitchCacheReplay.pending(c));assertTrue(requireNotNull(AssetSwitchJournal.read(db)).pending)
            // Display identifier alone does not authorize unfinished automation.
            assertEquals(b.vehicle,AssetVehicleProfiles.cacheId(c))
            assertEquals(a.vehicle,AssetAutomationProfiles.cacheId(c))
            // Even apparently completed display cache is replayed after failure.
            File(c.filesDir,"aa_wall_day.jpg").writeBytes(byteArrayOf(0))
            db.close();db=SQLiteDatabase.openOrCreateDatabase(c.dbPath,null)
            replay(c,db,4200);assertCache(c,db,b,pb)
            select(db,a,5000)
            assertTrue(runCatching{replay(c,db,5100,"after-ack")}.isFailure)
            assertTrue(AssetSwitchCacheReplay.pending(c));assertFalse(requireNotNull(AssetSwitchJournal.read(db)).pending)
            db.close();db=SQLiteDatabase.openOrCreateDatabase(c.dbPath,null)
            replay(c,db,5200);assertCache(c,db,a,pa)
            assertEquals(grantBefore,grant.all)
            assertFalse(AssetCaptureRuntime.ENABLED);assertFalse(AssetActivationPolicy.READY)
        }finally{db.close();c.close()}
    }

    @Test fun staleJournalAndChangedPlanNeverAcknowledgeOrClearPending(){
        val c=Scratch(InstrumentationRegistry.getInstrumentation().targetContext)
        val db=SQLiteDatabase.openOrCreateDatabase(c.dbPath,null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val a=kit(db,"A","A1",true);val b=kit(db,"B","B2",true)
            AssetVehicleProfiles.save(db,a.vehicle,AssetReleaseRehearsal.profileFixture(true),2500)
            AssetVehicleProfiles.save(db,b.vehicle,AssetReleaseRehearsal.profileFixture(false),2500)
            select(db,a,3000)
            val original=AssetSwitchPlan.read(db,3100)
            AssetRepository(db).select(AssetSelection(b.vehicle,b.battery,b.battery))
            assertTrue(runCatching{original.acknowledge(db,3200)}.isFailure)
            assertTrue(runCatching{replay(c,db,3300)}.isFailure)
            assertTrue(AssetSwitchCacheReplay.pending(c));assertEquals(original.intent,AssetSwitchJournal.read(db))
            assertNull(c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString("address",null))
        }finally{db.close();c.close()}
    }

    @Test fun captureEpochRejectsOldCallbacksAndUnconfirmedInstallation(){
        val db=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db)
            val a=kit(db,"A","A1",false);val b=kit(db,"B","B2",true)
            val repo=AssetRepository(db)
            repo.select(AssetSelection(a.vehicle,a.battery,a.battery))
            val standalone=CaptureTopology.resolve(repo,3000)
            assertTrue(standalone.standalone);assertNull(standalone.vehicle);assertNull(standalone.gps)
            val boundary=AssetCaptureBoundary()
            val independent=requireNotNull(boundary.open(standalone,CaptureSource.BMS,a.bms.normalizedAddress,3000))
            assertTrue(boundary.accepts(independent,3010))
            val ride=SessionRecord("unconfirmed",independent.scope.storageKey,SessionKind.RIDE,3010,3020,startSoc=90,maxDelta=5,maxTemp=20)
            assertNull(boundary.pin(ride))
            boundary.retire()
            val old=AssetCatalog.read(repo)
            assertTrue(runCatching{AssetCatalogTransaction.apply(db,old.revision,AssetCommand.Install(a.vehicle,a.battery),4000,true)}.isFailure)
            AssetCatalogTransaction.apply(db,old.revision,AssetCommand.Install(a.vehicle,a.battery,confirmedCompatible=true),4000,true)
            val topologyA=CaptureTopology.resolve(repo,4100)
            val first=requireNotNull(boundary.open(topologyA,CaptureSource.BMS,a.bms.normalizedAddress,4100))
            assertFalse(boundary.accepts(independent,4110));assertTrue(boundary.accepts(first,4110))
            val live=ride.copy(id="ride-A",pack=first.scope.storageKey,start=4110,end=4120)
            assertNotNull(boundary.pin(live))
            assertTrue(runCatching{boundary.retire()}.isFailure)
            assertTrue(boundary.accepts(first,4120))
            boundary.finish(live.id);boundary.retire()
            select(db,b,5000)
            val topologyB=CaptureTopology.resolve(repo,5100)
            assertNull(boundary.open(topologyB,CaptureSource.BMS,a.bms.normalizedAddress,5100))
            val second=requireNotNull(boundary.open(topologyB,CaptureSource.BMS,b.bms.normalizedAddress,5101))
            assertFalse(boundary.accepts(first,5110));assertTrue(boundary.accepts(second,5110))
            boundary.retire();select(db,a,6000)
            val again=requireNotNull(boundary.open(CaptureTopology.resolve(repo,6100),CaptureSource.BMS,a.bms.normalizedAddress,6100))
            assertEquals(first.scope,again.scope);assertNotEquals(first.process,again.process)
            assertFalse(boundary.accepts(first,6110));assertFalse(boundary.accepts(second,6110))
            boundary.close(first);assertTrue(boundary.accepts(again,6110))
        }finally{db.close()}
    }
}
