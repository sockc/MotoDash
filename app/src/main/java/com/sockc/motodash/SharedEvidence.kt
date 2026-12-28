package com.sockc.motodash

import java.security.MessageDigest

/** References point to existing evidence, never create new accounting transactions. */
internal object SharedEvidence {
    fun eventId(pack:String,at:Long,kind:String):String {
        val bytes=MessageDigest.getInstance("SHA-256").digest("$pack|$at|$kind".toByteArray(Charsets.UTF_8))
        return bytes.take(12).joinToString(""){ "%02x".format(it.toInt() and 255) }
    }
    fun ids(pack:String,event:BatteryAnomaly):List<String> =
        event.jumps.map{eventId(pack,it.after.at,it.after.event)}.ifEmpty{listOf(eventId(pack,event.point.at,event.point.event))}
    fun chargeReports(session:SessionRecord,reports:List<CapacityRun>)=reports.filter {
        session.kind==SessionKind.CHARGE&&it.charge&&it.start<session.end&&session.start<it.end
    }.distinctBy{it.start to it.end}.sortedByDescending{it.end}
    /** Only moving speed bins are evidence of return during movement, not proof of its hardware source. */
    fun movingReturnWh(r:SessionRecord):Double? {
        if(r.kind!=SessionKind.RIDE||!r.chargeWh.isFinite()||r.chargeWh<0)return null
        val e=r.evidence?:return null
        if(!e.centeredBins)return null
        val bins=e.bins.filter{(n,b)->n>=10&&b.count>0&&b.km>0&&b.inWh.isFinite()&&b.inWh>=0}.values
        return bins.takeIf{it.isNotEmpty()}?.sumOf{it.inWh}?.coerceAtMost(r.chargeWh)
    }
}
