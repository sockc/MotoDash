package com.sockc.motodash

import android.content.Context
import java.util.Locale

/** Asset identity is available only after the asset cutover gates pass.
 * Existing single-car settings remain legacy while the architecture is closed. */
internal object NiuVehicleScope {
    const val LEGACY="legacy"
    data class Scope(val profile:String,val binding:String)
    fun fromTopology(topology:CaptureTopology,address:String?):Scope?{
        val endpoint=topology.endpoint(CaptureSource.VEHICLE_BLE)?:return null
        val s=endpoint.scope
        if(address==null||endpoint.address!=address.uppercase(Locale.ROOT)||s.vehicle!=topology.selection.vehicle)return null
        val vehicle=s.vehicle?:return null
        val binding=s.binding?:return null
        val device=s.device?:return null
        // Changing a battery or browsing another pack must not change vehicle consent.
        // Rebinding/replacing the vehicle BLE device must require a new explicit consent.
        return Scope(vehicle.value,binding.value+":"+device.value)
    }
    private data class Cached(val address:String,val scope:Scope)
    @Volatile private var cached:Cached?=null
    internal fun invalidate(){cached=null}
    /** Only published by the existing serialized SessionStore worker after
     * topology validation. No query during BLE callbacks or root polling. */
    internal fun install(db:android.database.sqlite.SQLiteDatabase,topology:CaptureTopology){
        cached=null
        if(!AssetCaptureRuntime.ENABLED||!AssetActivationPolicy.READY||!AssetMigration.RUNTIME_ENABLED)return
        if(!AssetHistoryIndex.exists(db,"asset_migration_run"))return
        if(!db.rawQuery("SELECT state FROM asset_migration_run WHERE id=1",null).use{it.moveToFirst()&&it.getString(0)=="VERIFIED"})return
        val address=topology.vehicle?.address?:return
        val scope=fromTopology(topology,address)?:return
        cached=Cached(address,scope)
    }
    fun resolve(c:Context,address:String?):Scope?{
        if(!AssetCaptureRuntime.ENABLED)return Scope(LEGACY,LEGACY)
        if(!AssetActivationPolicy.READY||!AssetMigration.RUNTIME_ENABLED||AssetRestoreGuard.pending(c)!=null)return null
        val snap=cached?:return null
        return snap.scope.takeIf{address?.uppercase(Locale.ROOT)==snap.address}
    }
    fun selected(c:Context)=resolve(c,c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null))
}

