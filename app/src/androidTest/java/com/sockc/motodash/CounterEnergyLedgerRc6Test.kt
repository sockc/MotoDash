package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test

/** Real isolated SQLite; never accesses the user's live history/monitor. */
class CounterEnergyLedgerRc6Test{
    private val t=1_700_000_000_000L
    private val device="b".repeat(64)
    private fun frame(pack:String,s:Long,input:Double=100.0,output:Double=200.0,current:Double=0.0,process:String="first")=
        CounterEnergyFrame(pack,device,BmsFamily.ANT,t+s*1000,s*1000,7L,process,current,76.0,input,output,null,null,70,94.5,135.0,null,null)
    private fun batch(db:SQLiteDatabase,frames:List<CounterEnergyFrame>,close:String?=null,process:String?=null,invalid:Boolean=false){
        AssetBackupMetadata.transaction(db){CounterEnergyLedger.recordBatch(db,frames,close,process,invalid)}
    }
    @Test fun persistedBatchIdempotentAndPortableScopedBackupRetainsAllRows(){
        val session=SQLiteDatabase.create(null);val archive=SQLiteDatabase.create(null);val restore=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(session);AssetBackupMetadata.prepareArchive(archive);AssetBackupMetadata.prepareArchive(restore)
            val repo=AssetRepository(session)
            val v=repo.createVehicle(VehicleAsset(name="FX",createdAt=t-5000))
            val b=repo.createBattery(BatteryAsset(name="A",createdAt=t-5000))
            val d=repo.createDevice(DeviceAsset(kind=HardwareKind.BMS,name="ANT",bluetoothAddress="AA:BB:CC:DD:EE:01",createdAt=t-5000))
            repo.install(BatteryInstallation(vehicle=v,battery=b,from=t-1000));repo.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,b),from=t-1000))
            repo.select(AssetSelection(v,b,b))
            val scope=CaptureTopology.resolve(repo,t).bms!!.scope;AssetCaptureRegistry.register(session,scope,t)
            val pack=scope.storageKey
            val first=(0L..60L).map{frame(pack,it)}
            first.chunked(20).forEach{batch(archive,it)}
            batch(archive,emptyList(),pack,"first")
            val second=(3600L..3720L).map{frame(pack,it,110.0,203.0,process="restart")}
            second.chunked(20).forEach{batch(archive,it)}
            val before=CounterEnergyLedger.read(archive,setOf(pack))
            assertEquals(10.0,before.compensatedInAh,1e-7);assertEquals(3.0,before.compensatedOutAh,1e-7)
            assertEquals(1,before.compensatedCount)
            batch(archive,second)
            assertEquals(before,CounterEnergyLedger.read(archive,setOf(pack)))
            CounterEnergyLedger.validate(archive,AssetHistoryIndex.read(session))
            val rows=mutableListOf<AssetBackupMetadata.Row>();AssetBackupMetadata.export(session,false,rows::add);AssetBackupMetadata.export(archive,true,rows::add)
            val parsed=rows.map{AssetBackupMetadata.parse(org.json.JSONObject(it.json().toString()))}
            fun each(out:(AssetBackupMetadata.Row)->Unit)=parsed.forEach(out)
            val restoredIndex=AssetBackupMetadata.validate(::each)
            repeat(2){AssetBackupMetadata.transaction(restore){AssetBackupMetadata.applyArchive(restore,::each)}}
            CounterEnergyLedger.validate(restore,restoredIndex)
            assertEquals(before,CounterEnergyLedger.read(restore,setOf(pack)))
            assertTrue(parsed.none{it.table==CounterEnergyLedger.CHECKPOINT})
            restore.rawQuery("SELECT COUNT(*) FROM "+CounterEnergyLedger.CHECKPOINT,null).use{q->q.moveToFirst();assertEquals(0,q.getInt(0))}
            // Old backup without RC6 rows may preserve existing durable data;
            // no migration or duplicate accounting and no process witness export.
            fun oldBackup(out:(AssetBackupMetadata.Row)->Unit)=parsed.filter{it.table!=CounterEnergyLedger.TABLE}.forEach(out)
            AssetBackupMetadata.transaction(restore){AssetBackupMetadata.applyArchive(restore,::oldBackup)}
            assertEquals(before,CounterEnergyLedger.read(restore,setOf(pack)))
            // Earlier samples restored from old equipment are not new energy.
            batch(restore,first);batch(restore,second)
            assertEquals(before,CounterEnergyLedger.read(restore,setOf(pack)))
            batch(restore,listOf(frame(pack,4000,111.0,204.0,process="restored")))
            assertEquals(before.compensatedInAh,CounterEnergyLedger.read(restore,setOf(pack)).compensatedInAh,0.0)
            assertEquals(CounterEnergySummary(),CounterEnergyLedger.read(restore,setOf("c".repeat(64))))
        }finally{restore.close();archive.close();session.close()}
    }
    @Test fun priorChargeReceiptIsDeductedExactlyAndAmbiguousOverlapIsReference(){
        for(exact in listOf(true,false)){
            val d=SQLiteDatabase.create(null);val a="a".repeat(64)
            try{
                batch(d,(0L..60L).map{frame(a,it)})
                batch(d,listOf(frame(a,3600,110.0)))
                AssetBackupMetadata.transaction(d){
                    val receipt=CounterEnergyChargeCover(t+(if(exact)60_000 else 59_000),t+3_600_000,2.0,"existing-charge")
                    repeat(2){CounterEnergyLedger.noteChargeCoverage(d,a,receipt,"first")}
                }
                batch(d,(3601L..3720L).map{frame(a,it,110.0)})
                val s=CounterEnergyLedger.read(d,setOf(a))
                if(exact){
                    assertEquals(8.0,s.compensatedInAh,1e-8);assertEquals(2.0,s.coveredChargeAh,1e-8)
                    assertEquals("existing-charge",s.rows.single().sessionId)
                }else{
                    assertEquals(0.0,s.compensatedInAh,0.0);assertEquals(CounterEnergyKind.REFERENCE,s.rows.single().kind)
                }
            }finally{d.close()}
        }
    }
    @Test fun reboundSamePhysicalBoardCannotReuseEarlierScopeOrCounters(){
        val d=SQLiteDatabase.create(null)
        try{
            val a="a".repeat(64);val b="c".repeat(64)
            batch(d,(0L..60L).map{frame(a,it)});batch(d,emptyList(),a,"first")
            batch(d,(100L..160L).map{frame(b,it,105.0)});batch(d,emptyList(),b,"first")
            batch(d,(200L..320L).map{frame(a,it,110.0)})
            assertEquals(0.0,CounterEnergyLedger.read(d,setOf(a)).compensatedInAh,0.0)
            assertEquals(0.0,CounterEnergyLedger.read(d,setOf(b)).compensatedInAh,0.0)
        }finally{d.close()}
    }
    @Test fun backwardWallAfterCleanRestartFencesPendingCounterEvidence(){
        val d=SQLiteDatabase.create(null)
        val a="a".repeat(64)
        try{
            batch(d,(0L..60L).map{frame(a,it)})
            batch(d,emptyList(),a,"first")
            // A new physical observation has a later elapsed time but a wall
            // time before the durable endpoint. Once the clock is corrected,
            // that clean-close witness no longer proves offline coverage.
            batch(d,listOf(frame(a,30,101.0,process="restart").copy(elapsed=100_000L)))
            batch(d,(3600L..3720L).map{frame(a,it,110.0,process="restart")})
            val summary=CounterEnergyLedger.read(d,setOf(a))
            assertEquals(0.0,summary.compensatedInAh,0.0)
            assertEquals(CounterEnergyKind.REFERENCE,summary.rows.single().kind)
        }finally{d.close()}
    }
    @Test fun rollbackLeavesNoPartialEvidenceOrCheckpoint(){
        val d=SQLiteDatabase.create(null)
        try{
            CounterEnergyLedger.prepare(d);val a="a".repeat(64)
            d.beginTransaction()
            try{CounterEnergyLedger.recordBatch(d,(0L..10L).map{frame(a,it,current=10.0)})}
            finally{d.endTransaction()}
            assertEquals(CounterEnergySummary(),CounterEnergyLedger.read(d,setOf(a)))
            d.rawQuery("SELECT COUNT(*) FROM "+CounterEnergyLedger.CHECKPOINT,null).use{q->q.moveToFirst();assertEquals(0,q.getInt(0))}
        }finally{d.close()}
    }
}
