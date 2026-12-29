package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Context
import org.junit.Assert.*
import org.junit.Test

class AssetRc4Test{
    private class Fixture(val db:SQLiteDatabase){
        val repo=AssetRepository(db)
        val v=repo.createVehicle(VehicleAsset(name="FX",createdAt=1000,odometerBaselineMeters=100000))
        val v2=repo.createVehicle(VehicleAsset(name="other",createdAt=1000))
        val a=repo.createBattery(BatteryAsset(name="A",createdAt=1000))
        val b=repo.createBattery(BatteryAsset(name="B",createdAt=1000))
        val d=repo.createDevice(DeviceAsset(name="ANT",kind=HardwareKind.BMS,bluetoothAddress="AA:BB:CC:DD:EE:01",createdAt=1000))
        val d2=repo.createDevice(DeviceAsset(name="ANT2",kind=HardwareKind.BMS,bluetoothAddress="AA:BB:CC:DD:EE:02",createdAt=1000))
        val d3=repo.createDevice(DeviceAsset(name="ANT3",kind=HardwareKind.BMS,bluetoothAddress="AA:BB:CC:DD:EE:03",createdAt=1000))
        val install=repo.install(BatteryInstallation(vehicle=v,battery=a,from=2000))
        val bind=repo.bind(DeviceBinding(device=d,owner=AssetRef(AssetKind.BATTERY,a),from=2000))
        val otherInstall=repo.install(BatteryInstallation(vehicle=v2,battery=b,from=2000))
        init{
            repo.bind(DeviceBinding(device=d3,owner=AssetRef(AssetKind.BATTERY,b),from=2000))
            repo.select(AssetSelection(v,a,a))
        }
        fun scope(at:Long):CaptureScope=CaptureTopology.resolve(repo,at).bms!!.scope.also{AssetCaptureRegistry.register(db,it,at)}
        fun ride(id:String,s:CaptureScope,start:Long,end:Long,km:Double,wh:Double)=SessionRecord(id,s.storageKey,SessionKind.RIDE,start,end,seconds=100.0,km=km,dischargeWh=wh,startSoc=90,maxDelta=5,maxTemp=20,dischargeAh=wh/72).also{remember(it,s)}
        fun charge(id:String,s:CaptureScope,start:Long,end:Long,ah:Double,wh:Double)=SessionRecord(id,s.storageKey,SessionKind.CHARGE,start,end,seconds=60.0,chargeAh=ah,chargeWh=wh,startSoc=80,maxDelta=5,maxTemp=20).also{remember(it,s)}
        private fun remember(r:SessionRecord,s:CaptureScope){
            repo.rememberOwnership(CaptureSession(r.id,r.kind,s,r.start).ownership())
        }
    }
    private fun fixture(block:(Fixture)->Unit){
        val db=SQLiteDatabase.create(null)
        try{AssetSchema.prepare(db);block(Fixture(db))}finally{db.close()}
    }
    @Test fun transferReplacementAndAllHistoryPartitionWithoutDuplication(){
        fixture{f->
            val old=f.scope(3000)
            val r1=f.ride("ride1",old,4000,4500,4.0,120.0)
            val c1=f.charge("charge1",old,4600,4900,2.0,144.0)
            f.repo.replaceDevice(f.bind,f.d2,5000)
            val newBms=f.scope(5100)
            val r2=f.ride("ride2",newBms,5200,5500,6.0,180.0)
            f.repo.detach(f.install,6000);f.repo.detach(f.otherInstall,6000)
            f.repo.install(BatteryInstallation(vehicle=f.v2,battery=f.a,from=6000))
            f.repo.select(AssetSelection(f.v2,f.a,f.b))
            val transferred=f.scope(6100)
            val r3=f.ride("ride3",transferred,6200,6500,8.0,400.0)
            val c2=f.charge("charge2",transferred,6600,6900,3.0,216.0)
            val rows=listOf(r1,c1,r2,r3,c2,r1) // repeated checkpoint ID
            val index=AssetHistoryIndex.read(f.db)
            assertEquals(18.0,index.summarize(rows,AssetHistoryFilter(battery=f.a)).totals.km,0.0001)
            assertEquals(360.0,index.summarize(rows,AssetHistoryFilter(battery=f.a)).totals.chargedWh,0.0001)
            assertEquals(10.0,index.summarize(rows,AssetHistoryFilter(vehicle=f.v)).totals.km,0.0001)
            assertEquals(110.0,index.mileage(rows,f.repo.vehicles().first{it.id==f.v}),0.0001)
            assertEquals(8.0,index.summarize(rows,AssetHistoryFilter(vehicle=f.v2,battery=f.a)).totals.km,0.0001)
            assertEquals(0,index.summarize(rows,AssetHistoryFilter(battery=f.b)).raw.size)
            assertEquals(5,index.summarize(rows,AssetHistoryFilter()).confirmedRows)
            assertEquals(30.0,index.historical(rows,f.v,f.a)!!,0.0001)
            assertEquals(50.0,index.historical(rows,f.v2,f.a)!!,0.0001)
            assertNull(index.historical(rows,f.v2,f.b))
            assertEquals(f.d,index.session(r1).device);assertEquals(f.d2,index.session(r2).device)
            assertEquals(f.v,index.session(r1).vehicle);assertNull(index.session(c2).vehicle)
            assertEquals(3,index.packKeys(f.a).size)
        }
    }
    @Test fun legacyUnconfirmedIsVisibleGloballyButNeverAssignedByCurrentPack(){
        fixture{f->
            val scope=f.scope(3000)
            val proven=f.ride("known",scope,4000,4500,4.0,120.0)
            val legacy=proven.copy(id="legacy",pack="a".repeat(64),km=7.0,dischargeWh=350.0)
            val legacyKey=AssetHistoryIndex.key("sessions",legacy.id)
            f.repo.rememberOwnership(RecordOwnership(AssetRecordType.RIDE,legacyKey,device=f.d,confidence=OwnershipConfidence.LEGACY_UNCONFIRMED,observedAt=legacy.start))
            val index=AssetHistoryIndex.read(f.db)
            val all=index.summarize(listOf(legacy,proven),AssetHistoryFilter())
            assertEquals(11.0,all.totals.km,0.00001);assertEquals(7.0,all.unconfirmedTotals.km,0.00001)
            assertEquals(1,all.unconfirmedRows)
            assertEquals(4.0,index.summarize(listOf(legacy,proven),AssetHistoryFilter(battery=f.a)).totals.km,0.00001)
            assertNull(index.session(legacy).battery)
            assertFalse(index.session(legacy.copy(id="invented",pack=scope.storageKey)).confirmed)
        }
    }
    @Test fun chargeGroupsDoNotCrossDeviceOrInterveningRide(){
        fixture{f->
            val old=f.scope(3000)
            val a=f.charge("a",old,4000,5000,1.0,72.0)
            val moving=f.ride("moving",old,5200,5400,1.0,30.0)
            val b=f.charge("b",old,5500,6000,1.0,72.0)
            f.repo.replaceDevice(f.bind,f.d2,7000)
            val next=f.scope(7100)
            val c=f.charge("c",next,7200,8000,1.0,72.0)
            val rows=listOf(a,moving,b,c)
            val links=mapOf("b" to ChargeLink("a",true),"c" to ChargeLink("b",true))
            val result=AssetHistoryIndex.read(f.db).summarize(rows,AssetHistoryFilter(battery=f.a),links=links)
            assertEquals(3,result.logical.count{it.kind==SessionKind.CHARGE})
            assertEquals(216.0,result.totals.chargedWh,0.0001)
        }
    }
    @Test fun scopeWindowPreservesOldRawSourcesAndRejectsOutsideRelation(){
        fixture{f->
            val a=f.scope(3000)
            f.repo.replaceDevice(f.bind,f.d2,5000)
            val b=f.scope(5100)
            val index=AssetHistoryIndex.read(f.db)
            val old=index.raw(a.storageKey,4999,AssetRecordType.CELL,"cell-old")
            assertTrue(old.confirmed);assertEquals(f.a,old.battery);assertEquals(f.d,old.device)
            assertFalse(index.raw(a.storageKey,5000,AssetRecordType.CELL,"late").confirmed)
            assertFalse(index.raw(b.storageKey,5099,AssetRecordType.TELEMETRY,"early").confirmed)
            assertEquals(f.d2,index.raw(b.storageKey,5200,AssetRecordType.CORRECTION,"new").device)
            assertFalse(index.raw("b".repeat(64),5200,AssetRecordType.CORRECTION,"legacy").confirmed)
        }
    }
    private fun point(at:Long,i:Double?,o:Double?,event:String="",remaining:Double=100.0)=
        BatteryLogPoint(at,77.0,0.0,0,80,remaining,5,20,22,"3800,3805",event,cumIn=i,cumOut=o)
    @Test fun counterIndexDeduplicatesLabelsAndResetStartsAtNewBaseline(){
        fixture{f->
            val s=f.scope(3000);val pack=s.storageKey
            f.db.beginTransaction()
            try{
                AssetCounterIndex.ingest(f.db,pack,listOf(point(60000,100.0,80.0),point(120000,101.0,80.0),point(120000,101.0,80.0,"Ah 异常",100.0)))
                AssetCounterIndex.ingest(f.db,pack,listOf(point(180000,1.0,2.0,"BMS 累计计数器重置/回退"),point(240000,2.0,2.5),point(120000,101.0,80.0,"跳变前")))
                f.db.setTransactionSuccessful()
            }finally{f.db.endTransaction()}
            val w=AssetHistoryIndex.read(f.db).scopes.getValue(pack)
            val builder=CounterPeriodBuilder(w)
            AssetCounterIndex.visit(f.db,pack,builder::accept)
            val r=builder.result()
            assertEquals(2,r.periods.size);assertEquals(2.0,r.reportedInAh,0.0001);assertEquals(.5,r.reportedOutAh,0.0001)
            assertEquals(CounterBoundary.RESET_OR_ROLLBACK,r.periods.last().reason)
            assertEquals(1.0,r.periods.last().baseIn,0.0001)
            assertEquals(0.5,r.periods.last().outputAh,0.0001)
        }
    }
    @Test fun conflictingCounterAndImpossibleDeltaDoNotManufactureCharge(){
        fixture{f->
            val s=f.scope(3000);val pack=s.storageKey
            f.db.beginTransaction()
            try{
                AssetCounterIndex.ingest(f.db,pack,listOf(point(60000,10.0,2.0),point(120000,11.0,2.0)))
                AssetCounterIndex.ingest(f.db,pack,listOf(point(120000,12.0,2.0,"Ah 异常"),point(180000,13.0,2.0),point(181000,999.0,2.0),point(241000,1000.0,2.0)))
                f.db.setTransactionSuccessful()
            }finally{f.db.endTransaction()}
            val builder=CounterPeriodBuilder(AssetHistoryIndex.read(f.db).scopes.getValue(pack))
            AssetCounterIndex.visit(f.db,pack,builder::accept)
            val r=builder.result()
            assertEquals(3,r.periods.size);assertEquals(2,r.unknown);assertEquals(1.0,r.reportedInAh,0.0001)
            val stats=AssetHistoryIndex.read(f.db).summarize(emptyList(),AssetHistoryFilter(battery=f.a))
            assertEquals(0.0,stats.totals.chargedWh,0.0)
        }
    }
    @Test fun modelKeyAndIndependentBatteryEngineSurviveBoardReplacementWithoutBridgingCounters(){
        fixture{f->
            val a=f.scope(3000)
            f.repo.replaceDevice(f.bind,f.d2,5000)
            val b=f.scope(5100)
            assertEquals(AssetModelKeys.range(a),AssetModelKeys.range(b))
            assertEquals(AssetModelKeys.engine(a),AssetModelKeys.engine(b))
            assertNotEquals(AssetModelKeys.range(f.v,f.a),AssetModelKeys.range(f.v2,f.a))
            assertNotEquals(AssetModelKeys.engine(f.a),AssetModelKeys.engine(f.b))
            val sample=EngineSample(4000,1000,0.0,77.0,80,100.0,135.0,500.0,300.0,20,20)
            val evidence=CapacityEvidence(1000,3000,130.0,130.0,0.0,135.0)
            val old=BatteryEngine.initial(sample,135.0).copy(measured=EngineAmounts(12.0,10.0,850.0,750.0),verifiedIn=true,verifiedOut=true,sinceFull=true,capacityEvidence=listOf(evidence),cycle=EngineCycle(2000))
            val switched=sample.copy(wall=6000,at=3000,inAh=999.0,outAh=900.0)
            val next=AssetBatteryEngine.rebase(old,switched,135.0)
            assertEquals(old.measured,next.measured);assertEquals(old.capacityEvidence,next.capacityEvidence)
            assertEquals(old.recovered,next.recovered);assertFalse(next.verifiedIn);assertFalse(next.sinceFull);assertNull(next.cycle)
            assertEquals(999.0,next.last.inAh!!,0.0);assertEquals(1,next.unknownGaps)
            assertNull(AssetRangeModels.classify(null,null).prediction.consumption)
        }
    }
    @Test fun actualModelStorePersistsNewOriginAndNoCounterBridge(){
        fixture{f->
            val ctx=InstrumentationRegistry.getInstrumentation().targetContext
            val a=f.scope(3000);val key=AssetModelKeys.engine(a)!!
            val p=ctx.getSharedPreferences(BatteryEngineStore.FILE,Context.MODE_PRIVATE)
            try{
                val sample=EngineSample(4000,1000,0.0,77.0,80,100.0,135.0,500.0,300.0,20,20)
                BatteryEngineStore.sampleAsset(ctx,a,sample,135.0)
                BatteryEngineStore.pause(ctx)
                f.repo.replaceDevice(f.bind,f.d2,5000);val b=f.scope(5100)
                BatteryEngineStore.invalidate()
                BatteryEngineStore.sampleAsset(ctx,b,sample.copy(wall=6000,at=3000,inAh=999.0,outAh=900.0),135.0)
                BatteryEngineStore.pause(ctx);BatteryEngineStore.invalidate()
                val state=BatteryEngineStore.load(ctx,key)!!
                assertEquals(0.0,state.recovered.input,0.0);assertEquals(0.0,state.measured.input,0.0)
                assertEquals(b.storageKey,org.json.JSONObject(p.getString(key,"{}")!!).getString("assetSource"))
                assertEquals(1,state.unknownGaps)
            }finally{BatteryEngineStore.invalidate();p.edit().remove(key).apply()}
        }
    }
    @Test fun transferredScopeNeverCountsAcrossInterveningSource(){
        fixture{f->
            val installed=f.scope(3000)
            f.repo.detach(f.install,150000)
            val standalone=f.scope(160000)
            val index=AssetHistoryIndex.read(f.db)
            val p=AssetCounterProjection(index.scopes)
            listOf(CounterObservation(installed.storageKey,60000,10.0,2.0),CounterObservation(installed.storageKey,120000,11.0,2.0),
                CounterObservation(standalone.storageKey,180000,12.0,2.0),CounterObservation(standalone.storageKey,240000,13.0,2.0),
                CounterObservation(installed.storageKey,300000,14.0,2.0)).forEach(p::accept)
            val r=p.result()
            assertEquals(2.0,r.reportedInAh,0.0001);assertEquals(1,r.unknown)
        }
    }
    @Test fun releaseGatesRemainClosed(){
        assertFalse(AssetMigration.RUNTIME_ENABLED)
        assertFalse(AssetCaptureRuntime.ENABLED)
        assertFalse(AssetActivationPolicy.READY)
    }
}
