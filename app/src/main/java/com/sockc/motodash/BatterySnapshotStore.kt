package com.sockc.motodash

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/** Only a validated, read-only display snapshot. Never fed to MonitorService.data. */
data class OfflineBattery(val battery:Battery,val capturedAt:Long)
object BatterySnapshotStore {
    private const val FILE="motodash_battery_snapshot"
    private fun validPack(pack:String?)=pack!=null&&pack.matches(Regex("[0-9a-f]{64}"))
    fun save(context:Context,pack:String?,frame:ByteArray,wall:Long,battery:Battery?=null){
        if(!validPack(pack)||wall<=0||frame.size>4096)return
        val family=battery?.family?:BmsFamily.ANT
        val payload=when(family){
            BmsFamily.ANT->frame.takeIf{AntProtocol.decode(it)!=null}?.let{Base64.encodeToString(it,Base64.NO_WRAP)}
            BmsFamily.JBD->battery?.let(::jbdJson)?.toString()
            BmsFamily.JK->battery?.let(::jkJson)?.toString()
        }?:return
        if(payload.length>8192)return
        runCatching{
            context.getSharedPreferences(FILE,Context.MODE_PRIVATE).edit()
                .putString(pack,payload).putLong(pack+"_at",wall).putString(pack+"_family",family.name).apply()
        }
    }
    fun read(context:Context,pack:String?,expectedFamily:BmsFamily?=null):OfflineBattery?{
        if(!validPack(pack))return null
        return runCatching{
            val p=context.getSharedPreferences(FILE,Context.MODE_PRIVATE)
            val raw=p.getString(pack,null)?:return null
            if(raw.length>8192)return null
            val family=BmsFamily.valueOf(p.getString(pack+"_family",BmsFamily.ANT.name)?:return null)
            if(expectedFamily!=null&&family!=expectedFamily)return null
            val at=p.getLong(pack+"_at",0)
            val b=when(family){
                BmsFamily.ANT->AntProtocol.decode(Base64.decode(raw,Base64.DEFAULT))
                BmsFamily.JBD->jbdBattery(JSONObject(raw))
                BmsFamily.JK->jkBattery(JSONObject(raw))
            }?:return null
            if(at<=0)null else OfflineBattery(b,at)
        }.getOrNull()
    }
    internal fun jkJson(b:Battery):JSONObject?{
        if(b.family!=BmsFamily.JK)return null
        val j=b.jk?:return null
        return JSONObject().put("variant",j.variant).put("cellMask",j.cellMask).put("v",b.voltage).put("a",b.current).put("soc",b.soc)
            .put("cap",b.capacity).put("ah",b.remaining).put("cells",JSONArray(b.cells)).put("temps",JSONArray(j.observedTemperatures))
            .put("cycles",j.cycleCount?:JSONObject.NULL).put("cycleCapacity",j.cycleCapacity?:JSONObject.NULL)
            .put("balanceState",j.balanceState?:JSONObject.NULL).put("balanceCurrent",j.balanceCurrent?:JSONObject.NULL)
            .put("protect",j.protectionMask?:JSONObject.NULL).put("mosTemp",b.mosTemperature?:JSONObject.NULL)
            .put("chargeMos",b.chargeMos).put("dischargeMos",b.dischargeMos).put("tempComplete",j.temperatureDataComplete)
    }
    internal fun jkBattery(o:JSONObject):Battery?=runCatching{
        val cells=o.getJSONArray("cells");val temps=o.getJSONArray("temps")
        if(cells.length() !in 1..32||temps.length()>5)return null
        fun long(k:String)=if(o.isNull(k))null else o.getLong(k)
        fun int(k:String)=if(o.isNull(k))null else o.getInt(k)
        fun double(k:String)=if(o.isNull(k))null else o.getDouble(k)
        fun fet(k:String)=int(k)?.takeIf{it in 0..1}?.let{it==1}
        JkBatteryFactory.from(JkLive(variant=JkVariant.valueOf(o.getString("variant")),voltage=o.getDouble("v"),current=o.getDouble("a"),
            soc=o.getInt("soc"),capacity=o.getDouble("cap"),remaining=o.getDouble("ah"),cycleCount=long("cycles"),
            cells=List(cells.length()){cells.getInt(it)},temperatures=List(temps.length()){temps.getDouble(it)},mosTemperature=double("mosTemp"),
            balanceState=int("balanceState"),balanceCurrent=double("balanceCurrent"),protectionMask=long("protect"),chargeMos=fet("chargeMos"),
            dischargeMos=fet("dischargeMos"),cellMask=o.getLong("cellMask"),cycleCapacity=double("cycleCapacity"),temperatureDataComplete=o.getBoolean("tempComplete")))
    }.getOrNull()
    internal fun jbdJson(b:Battery):JSONObject?{
        if(b.family!=BmsFamily.JBD)return null
        val j=b.jbd?:return null
        return JSONObject().put("v",b.voltage).put("a",b.current).put("soc",b.soc).put("cap",b.capacity).put("ah",b.remaining)
            .put("cells",JSONArray(b.cells)).put("temps",JSONArray(j.observedTemperatures))
            .put("cycles",j.cycleCount?:JSONObject.NULL).put("balance",j.balanceMask?:JSONObject.NULL)
            .put("protect",j.protectionMask?:JSONObject.NULL).put("chargeMos",b.chargeMos).put("dischargeMos",b.dischargeMos)
            .put("tempN",j.temperatureSensorCount).put("tempComplete",j.temperatureDataComplete).put("software",j.softwareVersionRaw).put("fet",j.rawFetStatus)
    }
    internal fun jbdBattery(o:JSONObject):Battery?=runCatching{
        val cells=o.getJSONArray("cells");val temps=o.getJSONArray("temps")
        if(cells.length() !in 1..32||temps.length()>6)return null
        val basic=JbdBasic(o.getDouble("v"),o.getDouble("a"),o.getInt("soc"),o.getDouble("cap"),o.getDouble("ah"),
            if(o.isNull("cycles"))null else o.getInt("cycles"),cells.length(),List(temps.length()){temps.getDouble(it)},
            if(o.isNull("balance"))null else o.getLong("balance"),if(o.isNull("protect"))null else o.getInt("protect"),
            o.getInt("chargeMos").takeIf{it in 0..1}?.let{it==1},o.getInt("dischargeMos").takeIf{it in 0..1}?.let{it==1},
            o.getInt("fet"),o.getInt("tempN"),o.getBoolean("tempComplete"),o.getInt("software"))
        JbdBatteryFactory.from(basic,JbdCells(List(cells.length()){cells.getInt(it)}))
    }.getOrNull()
}
