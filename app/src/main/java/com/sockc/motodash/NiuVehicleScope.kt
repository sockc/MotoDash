package com.sockc.motodash

import android.content.Context

/** Legacy mode has no asset database. The independent asset branch supplies the
 * actual selected vehicle and binding identity here before enabling asset mode. */
internal object NiuVehicleScope {
    const val LEGACY="legacy"
    data class Scope(val profile:String,val binding:String)
    fun resolve(c:Context,address:String?):Scope?=Scope(LEGACY,LEGACY)
    fun selected(c:Context)=resolve(c,c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(VehicleProbeService.SAVED_ADDRESS,null))
}
