package com.sockc.motodash

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.util.AtomicFile
import java.io.File
import java.util.Locale
import org.json.JSONObject

/** A controlled real catalog backup and restoration rehearsal. The production
 * cache and hardware are READ ONLY; the existing cache replay kernel writes to
 * a separate local namespace, never to the operational prefs or wallpapers. */
internal object AssetRc10Admission{
    private val names=listOf("motodash",AssetAutomationProfiles.PRESENCE_FILE,"asset_switch_local")
    private fun key(run:AssetId,name:String)="asset_rc10_trial_"+run.value+"_"+name
    fun cleanScratch(c:Context,run:AssetId){
        names.forEach{n->c.deleteSharedPreferences(key(run,n))}
    }
    private class Scratch(base:Context,private val run:AssetId,private val directory:File):ContextWrapper(base){
        override fun getFilesDir()=directory
        override fun getSharedPreferences(name:String,mode:Int):SharedPreferences{
            require(name in names)
            return baseContext.getSharedPreferences(key(run,name),mode)
        }
    }
    fun summary(catalog:AssetCatalog):String{
        val v=catalog.vehicles.singleOrNull{it.id==catalog.selection.vehicle}
        val b=catalog.batteries.singleOrNull{it.id==catalog.selection.monitoredBattery}
        fun suffix(kind:HardwareKind,owner:AssetRef?):String=
            catalog.devices.singleOrNull{it.kind==kind&&owner!=null&&catalog.bound(it.id)?.owner==owner}
                ?.normalizedAddress?.takeLast(5)?:"未保存"
        return "待核对当前车辆："+(v?.name?:"未保存")+"；电池："+(b?.name?:"未保存")+
            " "+(b?.nominalMv?.let{(it/1000.0).toString()}?:"—")+" V / "+(b?.ratedMah?.let{(it/1000.0).toString()}?:"—")+" Ah"+
            "\n原车蓝牙尾号："+suffix(HardwareKind.VEHICLE_BLE,v?.let{AssetRef(AssetKind.VEHICLE,it.id)})+
            "；BMS 尾号："+suffix(HardwareKind.BMS,b?.let{AssetRef(AssetKind.BATTERY,it.id)})
    }
    private fun currentTargets(c:Context,topology:CaptureTopology){
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        check(p.getString("address",null)?.uppercase(Locale.ROOT)==topology.bms?.address&&
            p.getString(VehicleProbeService.SAVED_ADDRESS,null)?.uppercase(Locale.ROOT)==topology.vehicle?.address){"当前保存的连接目标已经变化"}
    }
    fun backupAndRehearse(c:Context,db:SQLiteDatabase,topology:CaptureTopology,run:AssetId,at:Long,
        backupDir:File,directory:File,guard:()->Unit={}):String{
        require(topology.canRide&&topology.bms!=null&&topology.vehicle!=null)
        guard();currentTargets(c,topology)
        val catalog=AssetCatalog.read(AssetRepository(db))
        check(CaptureTopology.resolve(AssetRepository(db),at)==topology)
        val expected=AssetSwitchPlan.read(db,at)
        check(!expected.intent.pending)
        require(backupDir.isDirectory||backupDir.mkdirs())
        val file=File(backupDir,"rc10-"+run.value+"-assets.jsonl")
        val atomic=AtomicFile(file)
        val stream=atomic.startWrite()
        try{
            val w=stream.bufferedWriter(Charsets.UTF_8)
            AssetBackupMetadata.export(db,false){r->w.write(r.json().toString());w.newLine()}
            w.flush();stream.fd.sync();guard();atomic.finishWrite(stream)
        }catch(t:Throwable){atomic.failWrite(stream);throw t}
        fun each(emit:(AssetBackupMetadata.Row)->Unit){
            atomic.openRead().bufferedReader(Charsets.UTF_8).useLines{lines->lines.forEach{emit(AssetBackupMetadata.parse(JSONObject(it)))}}
        }
        check(AssetBackupMetadata.compatible(db,false,::each))
        AssetBackupMetadata.validate(::each)
        val digest=LegacyDigest.newDigest()
        atomic.openRead().use{input->
            val bytes=ByteArray(64*1024)
            while(true){val n=input.read(bytes);if(n<0)break;digest.update(bytes,0,n)}
        }
        val shadowFile=File(directory,"rc10-restored-assets.db")
        val cacheDir=File(directory,"rc10-cache").apply{check(mkdirs())}
        cleanScratch(c,run)
        val scratch=Scratch(c,run,cacheDir)
        try{
            SQLiteDatabase.openOrCreateDatabase(shadowFile,null).use{restored->
                AssetBackupMetadata.prepareSession(restored)
                repeat(2){AssetBackupMetadata.transaction(restored){AssetBackupMetadata.applySession(restored,::each)}}
                check(AssetBackupMetadata.compatible(restored,false,::each))
                check(AssetCatalog.read(AssetRepository(restored))==catalog)
                val selected=CaptureTopology.resolve(AssetRepository(restored),at)
                check(selected==topology)
                check(AssetSwitchPlan.read(restored,at)==expected)
                // Write/acknowledge the real target plan only in the restored DB.
                AssetBackupMetadata.transaction(restored){AssetSwitchJournal.write(restored,catalog,expected.intent.targets)}
                AssetSwitchCacheReplay.replay(scratch,plan={AssetSwitchPlan.read(restored,at)},forceProfile=true,
                    beforeCache={check(AssetSwitchCacheReplay.pending(scratch));guard()},
                    applyAutomation={id,settings->
                        AssetAutomationProfiles.writeCache(scratch,id,settings?:AssetAutomationSettings()){s->
                            val p=scratch.getSharedPreferences(AssetAutomationProfiles.PRESENCE_FILE,Context.MODE_PRIVATE)
                            check(p.edit().putInt("threshold",s.presenceThreshold).putInt("seconds",s.presenceConfirm)
                                .putBoolean("reboot",s.presenceReboot).putBoolean("aa_coop",s.presenceAa).commit())
                        }
                    },publishAndAcknowledge={plan->plan.acknowledge(restored,at)})
                check(!AssetSwitchCacheReplay.pending(scratch)&&AssetSwitchJournal.read(restored)?.pending==false)
                check(!scratch.getSharedPreferences(AssetAutomationProfiles.PRESENCE_FILE,Context.MODE_PRIVATE).getBoolean("enabled",false))
                currentTargets(scratch,selected)
                val boundary=AssetCaptureBoundary()
                val first=checkNotNull(boundary.open(selected,CaptureSource.BMS,selected.bms?.address,at))
                check(boundary.accepts(first,at+1))
                boundary.retire()
                val next=checkNotNull(boundary.open(selected,CaptureSource.BMS,selected.bms?.address,at+2))
                check(!boundary.accepts(first,at+3)&&boundary.accepts(next,at+3))
                boundary.retire()
            }
            guard();currentTargets(c,topology)
            check(AssetBackupMetadata.compatible(db,false,::each))
            check(AssetSwitchPlan.read(db,at)==expected)
            return LegacyDigest.hex(digest.digest())
        }finally{
            cleanScratch(c,run)
            SQLiteDatabase.deleteDatabase(shadowFile)
        }
    }
}
