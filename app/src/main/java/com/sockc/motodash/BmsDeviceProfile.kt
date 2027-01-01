package com.sockc.motodash

import android.content.Context
import java.util.Locale

/** An advertisement only suggests a candidate read-only protocol. It never
 * establishes a verified device identity or permits a protocol fallback. */
internal object BmsDiscovery {
    fun hint(name:String):BmsFamily?=when{
        AntReadDriver().matchesAdvertisement(name)->BmsFamily.ANT
        JbdReadDriver().matchesAdvertisement(name)->BmsFamily.JBD
        else->null
    }
}

/** Scope the brand choice to the selected hardware asset; legacy users retain
 * their existing per-address configuration without schema migration. */
internal object BmsDeviceProfile {
    fun family(protocol:String):BmsFamily?=when(protocol.trim().uppercase(Locale.ROOT)){
        "ANT","ANT_LEGACY","ANT_BLE"->BmsFamily.ANT
        "JBD","JBD_BLE","JBD_READ_ONLY"->BmsFamily.JBD
        "JK","JK_BLE"->BmsFamily.JK
        else->null
    }
    private fun device(c:Context,address:String?):DeviceAsset?{
        if(address==null||!AssetCatalogService.available())return null
        return runCatching{
            val catalog=AssetCatalogService.read(c)?:return null
            catalog.devices.singleOrNull{it.archivedAt==null&&it.kind==HardwareKind.BMS&&it.normalizedAddress==address.uppercase(Locale.ROOT)}
        }.getOrNull()
    }
    fun assetFamily(c:Context,address:String?):BmsFamily?=device(c,address)?.protocol?.let(::family)
    private fun key(address:String,device:DeviceAsset?)="bms_read_family_"+(device?.id?.value?:SessionStore.pack(address.uppercase(Locale.ROOT)))
    fun saved(c:Context,address:String?):BmsFamily{
        if(address==null)return BmsFamily.ANT
        val d=device(c,address)
        d?.protocol?.let(::family)?.let{return it}
        val raw=c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString(key(address,d),null)
        return BmsFamily.entries.firstOrNull{it.name==raw}?:BmsFamily.ANT
    }
    fun save(c:Context,address:String,family:BmsFamily){
        require(family!=BmsFamily.JK)
        val d=device(c,address)
        require(d?.protocol?.let(::family)?.let{it==family}!=false)
        c.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit().putString(key(address,d),family.name).apply()
    }
}
