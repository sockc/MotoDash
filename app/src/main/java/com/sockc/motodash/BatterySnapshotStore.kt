package com.sockc.motodash

import android.content.Context
import android.util.Base64

/** Only a validated, read-only display snapshot. Never fed to MonitorService.data. */
data class OfflineBattery(val battery:Battery,val capturedAt:Long)
object BatterySnapshotStore {
    private const val FILE="motodash_battery_snapshot"
    private fun validPack(pack:String?)=pack!=null&&pack.matches(Regex("[0-9a-f]{64}"))
    fun save(context:Context,pack:String?,frame:ByteArray,wall:Long){
        if(!validPack(pack)||wall<=0||frame.size>4096||AntProtocol.decode(frame)==null)return
        runCatching{
            context.getSharedPreferences(FILE,Context.MODE_PRIVATE).edit()
                .putString(pack,Base64.encodeToString(frame,Base64.NO_WRAP)).putLong(pack+"_at",wall).apply()
        }
    }
    fun read(context:Context,pack:String?):OfflineBattery?{
        if(!validPack(pack))return null
        return runCatching{
            val p=context.getSharedPreferences(FILE,Context.MODE_PRIVATE)
            val raw=p.getString(pack,null)?:return null
            if(raw.length>8192)return null
            val at=p.getLong(pack+"_at",0)
            val b=AntProtocol.decode(Base64.decode(raw,Base64.DEFAULT))?:return null
            if(at<=0)null else OfflineBattery(b,at)
        }.getOrNull()
    }
}
