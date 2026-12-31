package com.sockc.motodash

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase

/** Registry of immutable physical-source partitions in the original SessionStore.
 * Existing BMS tables retain their original schema and raw values. All their rows
 * using such a partition inherit this battery/device attribution. Legacy hashes
 * are never overwritten and the registry is not a second statistics database. */
internal object AssetCaptureRegistry{
    fun prepare(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS asset_capture_scopes(
            storage_key TEXT PRIMARY KEY NOT NULL CHECK(length(storage_key)=64),
            source TEXT NOT NULL,
            vehicle_id TEXT REFERENCES asset_vehicles(id),
            battery_id TEXT REFERENCES asset_batteries(id),
            device_id TEXT REFERENCES asset_devices(id),
            binding_id TEXT REFERENCES asset_bindings(id),
            installation_id TEXT REFERENCES asset_installations(id),
            created_ms INTEGER NOT NULL CHECK(created_ms>0))""")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS asset_capture_scope_no_update BEFORE UPDATE ON asset_capture_scopes BEGIN SELECT RAISE(ABORT,'immutable capture scope'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS asset_capture_scope_no_delete BEFORE DELETE ON asset_capture_scopes BEGIN SELECT RAISE(ABORT,'immutable capture scope'); END")
    }
    fun read(db:SQLiteDatabase,key:String):CaptureScope? =
        db.rawQuery("SELECT source,vehicle_id,battery_id,device_id,binding_id,installation_id FROM asset_capture_scopes WHERE storage_key=?",arrayOf(key)).use{q->
            if(!q.moveToFirst())null else{
                fun id(i:Int)=if(q.isNull(i))null else AssetId.parse(q.getString(i))
                CaptureScope(CaptureSource.valueOf(q.getString(0)),id(1),id(2),id(3),id(4),id(5))
            }
        }
    /** Called only for a scope resolved from the actual bound endpoint, on the existing DB worker. */
    fun register(db:SQLiteDatabase,scope:CaptureScope,at:Long){
        AssetRules.time(at)
        val current=CaptureTopology.resolve(AssetRepository(db),at).endpoint(scope.source)?.scope
        require(current==scope){"Capture scope no longer matches asset relations"}
        prepare(db)
        val prior=read(db,scope.storageKey)
        if(prior!=null){check(prior==scope);return}
        db.insertOrThrow("asset_capture_scopes",null,ContentValues().apply{
            put("storage_key",scope.storageKey);put("source",scope.source.name)
            put("vehicle_id",scope.vehicle?.value);put("battery_id",scope.battery?.value);put("device_id",scope.device?.value)
            put("binding_id",scope.binding?.value);put("installation_id",scope.installation?.value);put("created_ms",at)
        })
    }
    /** Session attribution and the original session checkpoint share one SQLite transaction. */
    fun rememberSession(db:SQLiteDatabase,record:SessionRecord,owner:CaptureSession){
        check(db.inTransaction())
        require(owner.id==record.id&&owner.kind==record.kind&&owner.start==record.start&&
            record.pack==owner.scope.storageKey&&read(db,record.pack)==owner.scope&&owner.scope.source==CaptureSource.BMS)
        if(owner.kind==SessionKind.RIDE)require(owner.scope.vehicle!=null&&owner.scope.installation!=null)
        // A queued checkpoint keeps its original relation, but must never span a later binding boundary.
        db.rawQuery("""SELECT c.created_ms,b.from_ms,b.until_ms,i.from_ms,i.until_ms FROM asset_capture_scopes c
            JOIN asset_bindings b ON b.id=c.binding_id LEFT JOIN asset_installations i ON i.id=c.installation_id WHERE c.storage_key=?""",arrayOf(record.pack)).use{q->
            require(q.moveToFirst())
            val from=maxOf(q.getLong(0),q.getLong(1),if(q.isNull(3))0L else q.getLong(3))
            val until=listOfNotNull(if(q.isNull(2))null else q.getLong(2),if(q.isNull(4))null else q.getLong(4)).minOrNull()
            require(record.start>=from&&record.end>=record.start&&(until==null||record.end<until))
        }
        if(owner.scope.installation==null){
            require(!db.rawQuery("SELECT 1 FROM asset_installations WHERE battery_id=? AND from_ms<=? AND (until_ms IS NULL OR until_ms>?)",arrayOf(requireNotNull(owner.scope.battery).value,record.end.toString(),record.start.toString())).use{it.moveToFirst()})
        }
        val repo=AssetRepository(db,true)
        val ownership=owner.ownership()
        val existing=repo.ownership(ownership.type,record.id)
        if(existing==null){
            // Never attach an unowned legacy row to an asset after the fact.
            require(!db.rawQuery("SELECT 1 FROM sessions WHERE id=?",arrayOf(record.id)).use{it.moveToFirst()})
        }
        repo.rememberOwnership(ownership)
    }
}

/** Per-runtime admission state. Retiring the router creates a new process
 * nonce on reopen, even for the same hardware/installation after A -> B -> A.
 * Existing captured session objects are immutable and queued writes retain
 * their original owner. The switch itself must wait for all sessions to end. */
internal class AssetCaptureBoundary{
    private var router:AssetCaptureRouter?=null
    private val active=mutableMapOf<CaptureSource,CaptureToken>()
    private val last=mutableMapOf<CaptureSource,CaptureStamp>()
    @Synchronized fun open(topology:CaptureTopology,source:CaptureSource,address:String?,at:Long):CaptureToken?{
        val r=router?:AssetCaptureRouter(topology).also{router=it}
        if(!r.transition(topology))return null
        val endpoint=r.current(source)?:return null
        val token=r.connect(source,endpoint.scope.device,address,at)?:return null
        active[source]=token;last.remove(source)
        return token
    }
    @Synchronized fun accepts(token:CaptureToken?,at:Long):Boolean{
        val actual=token?:return false
        val stamp=router?.stamp(actual,at)?:return false
        last[actual.scope.source]=stamp
        return true
    }
    @Synchronized fun close(token:CaptureToken?){
        if(token==null)return
        router?.disconnect(token)
        if(active[token.scope.source]==token){active.remove(token.scope.source);last.remove(token.scope.source)}
    }
    @Synchronized fun canUseVehicle()=router?.current(CaptureSource.BMS)?.scope?.installation!=null
    @Synchronized fun speedAllowed(source:SpeedSource):Boolean{
        val bms=last[CaptureSource.BMS]?:return false
        val speed=last[if(source==SpeedSource.VEHICLE)CaptureSource.VEHICLE_BLE else CaptureSource.GPS]?:return false
        return router?.paired(bms,speed)==true
    }
    @Synchronized fun pin(record:SessionRecord):CaptureSession?{
        val r=router?:return null
        r.activeSession(record.id)?.let{return it.takeIf{s->s.scope.storageKey==record.pack&&s.start==record.start&&s.kind==record.kind}}
        val observed=last[CaptureSource.BMS]?:return null
        if(observed.scope.storageKey!=record.pack)return null
        // The existing tracker timestamps its session at the sample tick.
        // The physical BMS frame can precede that tick.
        val stamp=r.stamp(observed.token,maxOf(observed.observedAt,record.start))?:return null
        return r.beginSession(record.id,record.kind,stamp,record.start)
    }
    @Synchronized fun finish(id:String){router?.finish(id)}
    @Synchronized fun hasOpenSessions()=router?.hasSessions()==true
    @Synchronized fun retire(){
        check(!hasOpenSessions()){"活动会话尚未结束"}
        router=null;active.clear();last.clear()
    }
}

/** Candidate adapter attached at the existing ingress points. Intentionally closed
 * until quiesced migration, backup, switching and real-device acceptance. */
internal object AssetCaptureRuntime{
    val ENABLED get()=AssetRuntimeCutover.usesAssetPaths
    private val boundary=AssetCaptureBoundary()
    // Main-thread service coordination; the DB worker receives only immutable owners.
    fun open(c:Context,source:CaptureSource,address:String?,at:Long):CaptureToken?{
        if(!ENABLED)return null
        if(!AssetSwitchCoordinator.connectionAllowed(c))return null
        check(AssetMigration.RUNTIME_ENABLED&&AssetActivationPolicy.READY){"Asset capture requires verified cutover and backup acceptance"}
        val topology=SessionStore.backupAccess(c){db->
            val verified=db.rawQuery("SELECT state FROM asset_migration_run WHERE id=1",null).use{it.moveToFirst()&&it.getString(0)=="VERIFIED"}
            check(verified)
            check(AssetSwitchJournal.read(db)?.pending!=true){"上次切换待恢复"}
            val next=CaptureTopology.resolve(AssetRepository(db),at)
            val endpoint=next.endpoint(source)
            if(endpoint!=null&&endpoint.address==address?.uppercase(java.util.Locale.ROOT))AssetCaptureRegistry.register(db,endpoint.scope,at)
            AssetProjectionCache.install(db)
            next
        }
        if(!AssetSwitchCoordinator.connectionAllowed(c))return null
        return boundary.open(topology,source,address,at)
    }
    fun accepts(token:CaptureToken?,at:Long):Boolean =
        !ENABLED||AssetRuntimeCutover.active&&!AssetOperationFence.blocksConnections()&&boundary.accepts(token,at)
    fun close(token:CaptureToken?){if(ENABLED)boundary.close(token)}
    fun pack(token:CaptureToken?,legacy:String):String =
        if(!ENABLED)legacy else requireNotNull(token).scope.storageKey
    fun canUseVehicle():Boolean=!ENABLED||boundary.canUseVehicle()
    fun speedAllowed(source:SpeedSource):Boolean=!ENABLED||boundary.speedAllowed(source)
    fun pin(record:SessionRecord):CaptureSession?=if(ENABLED)boundary.pin(record)else null
    fun finish(id:String){if(ENABLED)boundary.finish(id)}
    fun hasOpenSessions()=ENABLED&&boundary.hasOpenSessions()
    internal fun retireForSwitch(){
        check(AssetOperationFence.held()&&AssetOperationFence.quiescent())
        boundary.retire()
    }
}
