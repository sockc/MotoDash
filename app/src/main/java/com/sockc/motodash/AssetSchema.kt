package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase

/**
 * Additive schema for the existing sessions database; not a third database.
 * RC1 never calls this from Android lifecycle/collectors. RC2 will own the
 * version upgrade and data migration. All original tables and user_version stay untouched.
 */
internal object AssetSchema{
    const val VERSION=1
    val tables=listOf("asset_meta","asset_vehicles","asset_batteries","asset_devices","asset_installations","asset_bindings","asset_selection","asset_events","asset_legacy_pack_aliases","asset_record_owners","asset_empty_tombstones")
    fun prepare(db:SQLiteDatabase){
        check(!db.inTransaction())
        db.setForeignKeyConstraintsEnabled(true)
        db.beginTransaction()
        try{
            ddl.forEach{db.execSQL(it)}
            // Replace only the asset-row guard, not immutable relation/event guards.
            for((table,kind) in listOf("asset_vehicles" to "VEHICLE","asset_batteries" to "BATTERY","asset_devices" to "DEVICE")){
                db.execSQL("DROP TRIGGER IF EXISTS "+table+"_no_delete")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS "+table+"_no_delete BEFORE DELETE ON "+table+" WHEN NOT EXISTS(SELECT 1 FROM asset_empty_tombstones WHERE asset_id=OLD.id AND asset_kind='"+kind+"') BEGIN SELECT RAISE(ABORT,'asset history cannot be deleted'); END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS "+table+"_deleted_id_guard BEFORE INSERT ON "+table+" WHEN EXISTS(SELECT 1 FROM asset_empty_tombstones WHERE asset_id=NEW.id) BEGIN SELECT RAISE(ABORT,'deleted identity cannot be reused'); END")
            }
            db.execSQL("INSERT OR IGNORE INTO asset_meta(id,schema_version) VALUES(1,1)")
            db.execSQL("INSERT OR IGNORE INTO asset_selection(id) VALUES(1)")
            db.rawQuery("SELECT schema_version FROM asset_meta WHERE id=1",null).use{check(it.moveToFirst()&&it.getInt(0)==VERSION)}
            db.rawQuery("PRAGMA foreign_key_check",null).use{check(!it.moveToFirst())}
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    private val ddl=listOf(
        """CREATE TABLE IF NOT EXISTS asset_meta(id INTEGER PRIMARY KEY CHECK(id=1),schema_version INTEGER NOT NULL CHECK(schema_version>0))""",
        """CREATE TABLE IF NOT EXISTS asset_vehicles(id TEXT PRIMARY KEY NOT NULL CHECK(length(id)=36),name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 120),brand TEXT NOT NULL,model TEXT NOT NULL,nominal_mv INTEGER CHECK(nominal_mv>0),odometer_baseline_m INTEGER CHECK(odometer_baseline_m>=0),created_ms INTEGER NOT NULL CHECK(created_ms>0),archived_ms INTEGER CHECK(archived_ms>=created_ms))""",
        """CREATE TABLE IF NOT EXISTS asset_batteries(id TEXT PRIMARY KEY NOT NULL CHECK(length(id)=36),name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 120),brand TEXT NOT NULL,model TEXT NOT NULL,chemistry TEXT NOT NULL,nominal_mv INTEGER CHECK(nominal_mv>0),rated_mah INTEGER CHECK(rated_mah>0),nominal_wh INTEGER CHECK(nominal_wh>0),series INTEGER CHECK(series BETWEEN 1 AND 256),parallel INTEGER CHECK(parallel BETWEEN 1 AND 256),manufactured_ms INTEGER CHECK(manufactured_ms>0),enabled_ms INTEGER CHECK(enabled_ms>0),created_ms INTEGER NOT NULL CHECK(created_ms>0),archived_ms INTEGER CHECK(archived_ms>=created_ms),CHECK(manufactured_ms IS NULL OR enabled_ms IS NULL OR enabled_ms>=manufactured_ms))""",
        """CREATE TABLE IF NOT EXISTS asset_devices(id TEXT PRIMARY KEY NOT NULL CHECK(length(id)=36),kind TEXT NOT NULL CHECK(kind IN ('VEHICLE_BLE','BMS','CHARGER','METER','TPMS','ANDROID_AUTO','SENSOR','OTHER')),name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 120),protocol TEXT NOT NULL,bluetooth_address TEXT,verified_identity TEXT,created_ms INTEGER NOT NULL CHECK(created_ms>0),archived_ms INTEGER CHECK(archived_ms>=created_ms))""",
        // Unverified addresses/names are never used to merge identities. A verified identity, if supplied, cannot silently identify two devices.
        """CREATE UNIQUE INDEX IF NOT EXISTS asset_device_verified_identity ON asset_devices(kind,verified_identity) WHERE verified_identity IS NOT NULL""",
        """CREATE TABLE IF NOT EXISTS asset_installations(id TEXT PRIMARY KEY NOT NULL,vehicle_id TEXT NOT NULL REFERENCES asset_vehicles(id),battery_id TEXT NOT NULL REFERENCES asset_batteries(id),slot TEXT NOT NULL CHECK(length(slot) BETWEEN 1 AND 40),from_ms INTEGER NOT NULL CHECK(from_ms>0),until_ms INTEGER CHECK(until_ms>from_ms))""",
        """CREATE UNIQUE INDEX IF NOT EXISTS asset_one_active_battery ON asset_installations(battery_id) WHERE until_ms IS NULL""",
        """CREATE UNIQUE INDEX IF NOT EXISTS asset_one_active_slot ON asset_installations(vehicle_id,slot) WHERE until_ms IS NULL""",
        """CREATE INDEX IF NOT EXISTS asset_install_history ON asset_installations(battery_id,from_ms,until_ms)""",
        """CREATE TABLE IF NOT EXISTS asset_bindings(id TEXT PRIMARY KEY NOT NULL,device_id TEXT NOT NULL REFERENCES asset_devices(id),vehicle_id TEXT REFERENCES asset_vehicles(id),battery_id TEXT REFERENCES asset_batteries(id),kind TEXT NOT NULL,slot TEXT NOT NULL CHECK(length(slot) BETWEEN 1 AND 40),from_ms INTEGER NOT NULL CHECK(from_ms>0),until_ms INTEGER CHECK(until_ms>from_ms),CHECK((vehicle_id IS NULL)!=(battery_id IS NULL)),CHECK(kind NOT IN ('VEHICLE_BLE','ANDROID_AUTO','TPMS') OR vehicle_id IS NOT NULL),CHECK(kind!='BMS' OR battery_id IS NOT NULL))""",
        """CREATE UNIQUE INDEX IF NOT EXISTS asset_one_active_device ON asset_bindings(device_id) WHERE until_ms IS NULL""",
        """CREATE UNIQUE INDEX IF NOT EXISTS asset_one_vehicle_role ON asset_bindings(vehicle_id,kind,slot) WHERE until_ms IS NULL AND vehicle_id IS NOT NULL""",
        """CREATE UNIQUE INDEX IF NOT EXISTS asset_one_battery_role ON asset_bindings(battery_id,kind,slot) WHERE until_ms IS NULL AND battery_id IS NOT NULL""",
        """CREATE INDEX IF NOT EXISTS asset_bind_history ON asset_bindings(device_id,from_ms,until_ms)""",
        """CREATE TABLE IF NOT EXISTS asset_selection(id INTEGER PRIMARY KEY CHECK(id=1),vehicle_id TEXT REFERENCES asset_vehicles(id),monitored_battery_id TEXT REFERENCES asset_batteries(id),viewed_battery_id TEXT REFERENCES asset_batteries(id))""",
        """CREATE TABLE IF NOT EXISTS asset_events(id TEXT PRIMARY KEY NOT NULL,kind TEXT NOT NULL,asset_kind TEXT NOT NULL,asset_id TEXT NOT NULL,related_id TEXT,relation_id TEXT,at_ms INTEGER NOT NULL CHECK(at_ms>0))""",
        """CREATE INDEX IF NOT EXISTS asset_event_timeline ON asset_events(asset_kind,asset_id,at_ms)""",
        """CREATE TABLE IF NOT EXISTS asset_legacy_pack_aliases(id TEXT PRIMARY KEY NOT NULL,legacy_pack TEXT NOT NULL CHECK(length(legacy_pack)=64),battery_id TEXT REFERENCES asset_batteries(id),device_id TEXT REFERENCES asset_devices(id),from_ms INTEGER NOT NULL CHECK(from_ms>=0),until_ms INTEGER CHECK(until_ms>from_ms),confidence TEXT NOT NULL CHECK(confidence IN ('CONFIRMED','LEGACY_UNCONFIRMED','UNKNOWN')),evidence TEXT NOT NULL CHECK(length(trim(evidence))>0),CHECK(confidence!='CONFIRMED' OR (battery_id IS NOT NULL AND device_id IS NOT NULL AND from_ms>0)))""",
        """CREATE INDEX IF NOT EXISTS asset_legacy_lookup ON asset_legacy_pack_aliases(legacy_pack,from_ms,until_ms)""",
        """CREATE TABLE IF NOT EXISTS asset_record_owners(record_type TEXT NOT NULL,original_key TEXT NOT NULL,vehicle_id TEXT REFERENCES asset_vehicles(id),battery_id TEXT REFERENCES asset_batteries(id),device_id TEXT REFERENCES asset_devices(id),confidence TEXT NOT NULL CHECK(confidence IN ('CONFIRMED','LEGACY_UNCONFIRMED','UNKNOWN')),observed_ms INTEGER NOT NULL CHECK(observed_ms>0),PRIMARY KEY(record_type,original_key),CHECK(confidence!='CONFIRMED' OR (vehicle_id IS NOT NULL OR battery_id IS NOT NULL OR device_id IS NOT NULL)))""",
        """CREATE INDEX IF NOT EXISTS asset_record_vehicle ON asset_record_owners(vehicle_id,observed_ms)""",
        """CREATE INDEX IF NOT EXISTS asset_record_battery ON asset_record_owners(battery_id,observed_ms)""",
        """CREATE TABLE IF NOT EXISTS asset_empty_tombstones(asset_id TEXT PRIMARY KEY NOT NULL,asset_kind TEXT NOT NULL CHECK(asset_kind IN ('VEHICLE','BATTERY','DEVICE')),deleted_ms INTEGER NOT NULL CHECK(deleted_ms>0))""",
        """CREATE TRIGGER IF NOT EXISTS asset_empty_tombstone_guard BEFORE INSERT ON asset_empty_tombstones BEGIN
            SELECT CASE WHEN EXISTS(SELECT 1 FROM asset_vehicles WHERE id=NEW.asset_id) OR EXISTS(SELECT 1 FROM asset_batteries WHERE id=NEW.asset_id) OR EXISTS(SELECT 1 FROM asset_devices WHERE id=NEW.asset_id)
                THEN CASE WHEN (SELECT COUNT(*) FROM asset_events WHERE asset_id=NEW.asset_id OR related_id=NEW.asset_id)!=1 OR NOT EXISTS(SELECT 1 FROM asset_events WHERE asset_id=NEW.asset_id AND asset_kind=NEW.asset_kind AND kind='CREATE') THEN RAISE(ABORT,'not an empty asset') END
                ELSE CASE WHEN (SELECT COUNT(*) FROM asset_events WHERE asset_id=NEW.asset_id OR related_id=NEW.asset_id)!=2 OR NOT EXISTS(SELECT 1 FROM asset_events WHERE asset_id=NEW.asset_id AND asset_kind=NEW.asset_kind AND kind='CREATE') OR NOT EXISTS(SELECT 1 FROM asset_events WHERE asset_id=NEW.asset_id AND asset_kind=NEW.asset_kind AND kind='DELETE_EMPTY' AND at_ms=NEW.deleted_ms) THEN RAISE(ABORT,'invalid empty tombstone') END
            END;
        END""",
        """CREATE TRIGGER IF NOT EXISTS asset_empty_tombstone_no_update BEFORE UPDATE ON asset_empty_tombstones BEGIN SELECT RAISE(ABORT,'immutable empty tombstone'); END""",
        """CREATE TRIGGER IF NOT EXISTS asset_empty_tombstone_no_delete BEFORE DELETE ON asset_empty_tombstones BEGIN SELECT RAISE(ABORT,'immutable empty tombstone'); END""",
        // Half-open [from,until) intervals: no historical overlap, including completed records.
        """CREATE TRIGGER IF NOT EXISTS asset_install_guard BEFORE INSERT ON asset_installations BEGIN
            SELECT CASE WHEN (SELECT archived_ms FROM asset_vehicles WHERE id=NEW.vehicle_id) IS NOT NULL OR (SELECT archived_ms FROM asset_batteries WHERE id=NEW.battery_id) IS NOT NULL THEN RAISE(ABORT,'archived asset') END;
            SELECT CASE WHEN EXISTS(SELECT 1 FROM asset_installations r WHERE (r.battery_id=NEW.battery_id OR (r.vehicle_id=NEW.vehicle_id AND r.slot=NEW.slot)) AND r.from_ms<COALESCE(NEW.until_ms,9223372036854775807) AND NEW.from_ms<COALESCE(r.until_ms,9223372036854775807)) THEN RAISE(ABORT,'install overlap') END;
        END""",
        """CREATE TRIGGER IF NOT EXISTS asset_bind_guard BEFORE INSERT ON asset_bindings BEGIN
            SELECT CASE WHEN (SELECT kind FROM asset_devices WHERE id=NEW.device_id)!=NEW.kind THEN RAISE(ABORT,'device kind mismatch') END;
            SELECT CASE WHEN (SELECT archived_ms FROM asset_devices WHERE id=NEW.device_id) IS NOT NULL OR (SELECT archived_ms FROM asset_vehicles WHERE id=NEW.vehicle_id) IS NOT NULL OR (SELECT archived_ms FROM asset_batteries WHERE id=NEW.battery_id) IS NOT NULL THEN RAISE(ABORT,'archived asset') END;
            SELECT CASE WHEN EXISTS(SELECT 1 FROM asset_bindings r WHERE (r.device_id=NEW.device_id OR (r.kind=NEW.kind AND r.slot=NEW.slot AND (r.vehicle_id=NEW.vehicle_id OR r.battery_id=NEW.battery_id))) AND r.from_ms<COALESCE(NEW.until_ms,9223372036854775807) AND NEW.from_ms<COALESCE(r.until_ms,9223372036854775807)) THEN RAISE(ABORT,'binding overlap') END;
        END""",
        """CREATE TRIGGER IF NOT EXISTS asset_alias_guard BEFORE INSERT ON asset_legacy_pack_aliases WHEN NEW.confidence='CONFIRMED' BEGIN
            SELECT CASE WHEN (SELECT kind FROM asset_devices WHERE id=NEW.device_id)!='BMS' THEN RAISE(ABORT,'legacy pack requires BMS') END;
            SELECT CASE WHEN EXISTS(SELECT 1 FROM asset_legacy_pack_aliases r WHERE r.legacy_pack=NEW.legacy_pack AND r.confidence='CONFIRMED' AND r.from_ms<COALESCE(NEW.until_ms,9223372036854775807) AND NEW.from_ms<COALESCE(r.until_ms,9223372036854775807)) THEN RAISE(ABORT,'legacy alias overlap') END;
        END""",
        // Identity and start/end history cannot be edited. Only close an open relation once.
        """CREATE TRIGGER IF NOT EXISTS asset_install_close_only BEFORE UPDATE ON asset_installations WHEN OLD.until_ms IS NOT NULL OR NEW.until_ms IS NULL OR NEW.id!=OLD.id OR NEW.vehicle_id!=OLD.vehicle_id OR NEW.battery_id!=OLD.battery_id OR NEW.slot!=OLD.slot OR NEW.from_ms!=OLD.from_ms BEGIN SELECT RAISE(ABORT,'immutable installation'); END""",
        """CREATE TRIGGER IF NOT EXISTS asset_bind_close_only BEFORE UPDATE ON asset_bindings WHEN OLD.until_ms IS NOT NULL OR NEW.until_ms IS NULL OR NEW.id!=OLD.id OR NEW.device_id!=OLD.device_id OR NEW.vehicle_id IS NOT OLD.vehicle_id OR NEW.battery_id IS NOT OLD.battery_id OR NEW.kind!=OLD.kind OR NEW.slot!=OLD.slot OR NEW.from_ms!=OLD.from_ms BEGIN SELECT RAISE(ABORT,'immutable binding'); END""",
        """CREATE TRIGGER IF NOT EXISTS asset_alias_close_only BEFORE UPDATE ON asset_legacy_pack_aliases WHEN OLD.until_ms IS NOT NULL OR NEW.until_ms IS NULL OR NEW.id!=OLD.id OR NEW.legacy_pack!=OLD.legacy_pack OR NEW.battery_id IS NOT OLD.battery_id OR NEW.device_id IS NOT OLD.device_id OR NEW.from_ms!=OLD.from_ms OR NEW.confidence!=OLD.confidence OR NEW.evidence!=OLD.evidence BEGIN SELECT RAISE(ABORT,'immutable alias'); END""",
        """CREATE TRIGGER IF NOT EXISTS asset_selection_guard BEFORE UPDATE ON asset_selection BEGIN
            SELECT CASE WHEN (SELECT archived_ms FROM asset_vehicles WHERE id=NEW.vehicle_id) IS NOT NULL OR (SELECT archived_ms FROM asset_batteries WHERE id=NEW.monitored_battery_id) IS NOT NULL THEN RAISE(ABORT,'archived selection') END;
        END""",
        """CREATE TRIGGER IF NOT EXISTS asset_vehicle_archive_guard BEFORE UPDATE OF archived_ms ON asset_vehicles WHEN NEW.archived_ms IS NOT NULL BEGIN
            SELECT CASE WHEN EXISTS(SELECT 1 FROM asset_installations WHERE vehicle_id=OLD.id AND until_ms IS NULL) OR EXISTS(SELECT 1 FROM asset_bindings WHERE vehicle_id=OLD.id AND until_ms IS NULL) OR EXISTS(SELECT 1 FROM asset_selection WHERE vehicle_id=OLD.id) THEN RAISE(ABORT,'vehicle in use') END;
        END""",
        """CREATE TRIGGER IF NOT EXISTS asset_battery_archive_guard BEFORE UPDATE OF archived_ms ON asset_batteries WHEN NEW.archived_ms IS NOT NULL BEGIN
            SELECT CASE WHEN EXISTS(SELECT 1 FROM asset_installations WHERE battery_id=OLD.id AND until_ms IS NULL) OR EXISTS(SELECT 1 FROM asset_bindings WHERE battery_id=OLD.id AND until_ms IS NULL) OR EXISTS(SELECT 1 FROM asset_selection WHERE monitored_battery_id=OLD.id) THEN RAISE(ABORT,'battery in use') END;
        END""",
        """CREATE TRIGGER IF NOT EXISTS asset_device_archive_guard BEFORE UPDATE OF archived_ms ON asset_devices WHEN NEW.archived_ms IS NOT NULL BEGIN
            SELECT CASE WHEN EXISTS(SELECT 1 FROM asset_bindings WHERE device_id=OLD.id AND until_ms IS NULL) THEN RAISE(ABORT,'device in use') END;
        END"""
    )+listOf("asset_installations","asset_bindings","asset_events","asset_legacy_pack_aliases","asset_record_owners","asset_vehicles","asset_batteries","asset_devices","asset_selection").map{
        "CREATE TRIGGER IF NOT EXISTS "+it+"_no_delete BEFORE DELETE ON "+it+" BEGIN SELECT RAISE(ABORT,'asset history cannot be deleted'); END"
    }+listOf("asset_events","asset_record_owners").map{
        "CREATE TRIGGER IF NOT EXISTS "+it+"_no_update BEFORE UPDATE ON "+it+" BEGIN SELECT RAISE(ABORT,'immutable historical attribution'); END"
    }+listOf("asset_vehicles","asset_batteries","asset_devices").map{table->
        val peers=listOf("asset_vehicles","asset_batteries","asset_devices").filter{it!=table}
        "CREATE TRIGGER IF NOT EXISTS "+table+"_unique_asset_id BEFORE INSERT ON "+table+" WHEN "+peers.joinToString(" OR "){"EXISTS(SELECT 1 FROM "+it+" WHERE id=NEW.id)"}+" BEGIN SELECT RAISE(ABORT,'asset identity already exists'); END"
    }+listOf("asset_vehicles","asset_batteries","asset_devices").map{
        "CREATE TRIGGER IF NOT EXISTS "+it+"_immutable_id BEFORE UPDATE OF id,created_ms ON "+it+" WHEN NEW.id!=OLD.id OR NEW.created_ms!=OLD.created_ms BEGIN SELECT RAISE(ABORT,'immutable asset identity'); END"
    }
}
