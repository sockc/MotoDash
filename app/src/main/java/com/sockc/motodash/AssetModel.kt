package com.sockc.motodash

import java.util.UUID
import java.util.Locale

/** Permanent local identities are never derived from a Bluetooth address/name or a BMS pack hash. */
@JvmInline internal value class AssetId private constructor(val value:String){
    companion object{
        fun new():AssetId=AssetId(UUID.randomUUID().toString())
        fun parse(raw:String):AssetId{
            val canonical=UUID.fromString(raw).toString()
            require(raw==canonical){"Invalid asset UUID"}
            return AssetId(canonical)
        }
    }
}
internal enum class AssetKind { VEHICLE,BATTERY,DEVICE }
internal enum class HardwareKind { VEHICLE_BLE,BMS,CHARGER,METER,TPMS,ANDROID_AUTO,SENSOR,OTHER }
internal data class AssetRef(val kind:AssetKind,val id:AssetId)
internal data class VehicleAsset(
    val id:AssetId=AssetId.new(),val name:String,val brand:String="",val model:String="",
    val nominalMv:Int?=null,val odometerBaselineMeters:Long?=null,val createdAt:Long,val archivedAt:Long?=null
)
internal data class BatteryAsset(
    val id:AssetId=AssetId.new(),val name:String,val brand:String="",val model:String="",val chemistry:String="",
    val nominalMv:Int?=null,val ratedMah:Int?=null,val nominalWh:Int?=null,val series:Int?=null,val parallel:Int?=null,
    val manufacturedAt:Long?=null,val enabledAt:Long?=null,val createdAt:Long,val archivedAt:Long?=null
)
internal data class DeviceAsset(
    val id:AssetId=AssetId.new(),val kind:HardwareKind,val name:String,val protocol:String="",
    val bluetoothAddress:String?=null,val verifiedIdentity:String?=null,val createdAt:Long,val archivedAt:Long?=null
){
    // This identity is a local connection hint, not an asset identifier or permission.
    val normalizedAddress get()=bluetoothAddress?.uppercase(Locale.ROOT)
}
internal data class AssetSelection(val vehicle:AssetId?=null,val monitoredBattery:AssetId?=null,val viewedBattery:AssetId?=null)
internal data class BatteryInstallation(val id:AssetId=AssetId.new(),val vehicle:AssetId,val battery:AssetId,val slot:String="main",val from:Long,val until:Long?=null)
internal data class DeviceBinding(val id:AssetId=AssetId.new(),val device:AssetId,val owner:AssetRef,val slot:String="main",val from:Long,val until:Long?=null)
internal enum class OwnershipConfidence { CONFIRMED,LEGACY_UNCONFIRMED,UNKNOWN }
internal enum class AssetRecordType { RIDE,CHARGE,TELEMETRY,CELL,RAW_BMS_EVENT,CORRECTION,NOTICE,HEALTH,COUNTER,RANGE_MODEL,ENGINE_MODEL }
internal data class RecordOwnership(
    val type:AssetRecordType,val originalKey:String,val vehicle:AssetId?=null,val battery:AssetId?=null,val device:AssetId?=null,
    val confidence:OwnershipConfidence,val observedAt:Long
)
internal data class LegacyPackAlias(
    val id:AssetId=AssetId.new(),val pack:String,val battery:AssetId?=null,val device:AssetId?=null,
    val from:Long,val until:Long?=null,val confidence:OwnershipConfidence,val evidence:String
)
internal object AssetRules{
    fun name(value:String)=value.trim().also{require(it.isNotEmpty()&&it.length<=120)}
    fun text(value:String,max:Int=120)=value.trim().also{require(it.length<=max)}
    fun slot(value:String)=value.trim().also{require(it.matches(Regex("[A-Za-z0-9_-]{1,40}")))}
    fun time(at:Long)=at.also{require(it>0)}
    fun interval(from:Long,until:Long?){require(from>=0&&(until==null||until>from))}
    fun validPack(pack:String)=pack.matches(Regex("[0-9a-f]{64}"))
    fun validAddress(addr:String?)=addr==null||addr.matches(Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}"))
    fun ownerAllowed(kind:HardwareKind,owner:AssetKind)=when(kind){
        HardwareKind.BMS->owner==AssetKind.BATTERY
        HardwareKind.VEHICLE_BLE,HardwareKind.ANDROID_AUTO,HardwareKind.TPMS->owner==AssetKind.VEHICLE
        else->owner==AssetKind.VEHICLE||owner==AssetKind.BATTERY
    }
}

/** Stable names for the existing settings adapters in RC2/RC3. No credentials, addresses
 * or Root grants are exported or duplicated by these keys. */
internal object AssetProfileKeys{
    fun vehicleDashboard(id:AssetId)="vehicle_"+id.value+"_dashboard"
    fun vehicleSmartBleSettings(id:AssetId)="vehicle_"+id.value+"_smart_ble_settings"
    fun batteryProfile(id:AssetId)="battery_"+id.value+"_profile"
    fun deviceConnection(id:AssetId)="device_"+id.value+"_connection"
    fun combinationRange(vehicle:AssetId,battery:AssetId)="range_asset_"+vehicle.value+"_"+battery.value
}
