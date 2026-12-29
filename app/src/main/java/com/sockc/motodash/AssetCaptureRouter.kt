package com.sockc.motodash

import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** Immutable connection-time identity. A Bluetooth address is only a check on an
 * explicitly bound device, never an asset ID, and never a discovery heuristic. */
internal enum class CaptureSource { BMS, VEHICLE_BLE, GPS, CHARGER }
internal data class CaptureScope(
    val source:CaptureSource,val vehicle:AssetId?,val battery:AssetId?,val device:AssetId?,
    val binding:AssetId?,val installation:AssetId?
){
    // Existing stores accept a 64-hex pack partition. The originating asset IDs
    // and relation IDs are stored separately, not inferred from this hash.
    val storageKey:String get(){
        val canonical=listOf("asset-capture-v1",source.name,vehicle?.value,battery?.value,device?.value,binding?.value,installation?.value).joinToString("|"){it?:"-"}
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8)).joinToString(""){String.format(Locale.ROOT,"%02x",it.toInt() and 255)}
    }
}
internal data class CaptureEndpoint(val scope:CaptureScope,val address:String?)
internal data class CaptureTopology(
    val selection:AssetSelection,
    val bms:CaptureEndpoint?,val vehicle:CaptureEndpoint?,val gps:CaptureEndpoint?,
    val charger:CaptureEndpoint?
){
    fun endpoint(source:CaptureSource)=when(source){
        CaptureSource.BMS->bms
        CaptureSource.VEHICLE_BLE->vehicle
        CaptureSource.GPS->gps
        CaptureSource.CHARGER->charger
    }
    val standalone get()=bms!=null&&bms.scope.vehicle==null
    val canRide get()=bms?.scope?.installation!=null&&(vehicle!=null||gps!=null)
    // Browsing another battery's history is not a capture topology change.
    fun sameCapture(other:CaptureTopology)=copy(selection=selection.copy(viewedBattery=null))==other.copy(selection=other.selection.copy(viewedBattery=null))

    companion object{
        fun resolve(repo:AssetRepository,at:Long):CaptureTopology{
            AssetRules.time(at)
            val selection=repo.selection()
            val battery=repo.batteries().singleOrNull{it.id==selection.monitoredBattery&&it.archivedAt==null}
            val vehicle=repo.vehicles().singleOrNull{it.id==selection.vehicle&&it.archivedAt==null}
            val installations=repo.installations().filter{it.from<=at&&(it.until==null||at<it.until)}
            val installed=battery?.let{b->installations.singleOrNull{it.battery==b.id}}
            val ridingInstall=installed?.takeIf{it.vehicle==vehicle?.id&&it.slot=="main"}
            // An installed battery belonging to another vehicle cannot be used as
            // either the selected vehicle's battery or an independent battery.
            val admittedBattery=battery?.takeIf{installed==null||ridingInstall!=null}
            val devices=repo.devices().filter{it.archivedAt==null}
            val allBindings=repo.bindings().filter{it.from<=at&&(it.until==null||at<it.until)}
            val bindings=allBindings.filter{it.slot=="main"}
            fun endpoint(source:CaptureSource,kind:HardwareKind,owner:AssetRef?,v:AssetId?,b:AssetId?,i:AssetId?):CaptureEndpoint?{
                if(owner==null)return null
                val matches=bindings.filter{it.owner==owner&&devices.any{d->d.id==it.device&&d.kind==kind}}
                val binding=matches.singleOrNull()?:return null
                val dev=devices.single{it.id==binding.device}
                val address=dev.normalizedAddress?:return null
                // Ambiguous physical endpoint must not be silently resolved.
                if(devices.count{it.kind==kind&&it.normalizedAddress==address&&allBindings.any{binding->binding.device==it.id}}>1)return null
                return CaptureEndpoint(CaptureScope(source,v,b,dev.id,binding.id,i),address)
            }
            val bRef=admittedBattery?.id?.let{AssetRef(AssetKind.BATTERY,it)}
            val vRef=vehicle?.id?.let{AssetRef(AssetKind.VEHICLE,it)}
            val vi=ridingInstall?.vehicle
            val bi=admittedBattery?.id
            val bms=endpoint(CaptureSource.BMS,HardwareKind.BMS,bRef,vi,bi,ridingInstall?.id)
            // Standalone monitoring never enables vehicle initialization or vehicle GPS capture.
            val vehicleLink=if(ridingInstall!=null)endpoint(CaptureSource.VEHICLE_BLE,HardwareKind.VEHICLE_BLE,vRef,vi,bi,ridingInstall.id)else null
            val gps=if(ridingInstall!=null&&bms!=null)CaptureEndpoint(CaptureScope(CaptureSource.GPS,vi,bi,null,null,ridingInstall.id),null)else null
            val charger=endpoint(CaptureSource.CHARGER,HardwareKind.CHARGER,bRef,vi,bi,ridingInstall?.id)
            return CaptureTopology(selection,bms,vehicleLink,gps,charger)
        }
    }
}
internal data class CaptureToken internal constructor(
    val process:UUID,val generation:Long,val scope:CaptureScope,val openedAt:Long
)
internal data class CaptureStamp internal constructor(val token:CaptureToken,val observedAt:Long){
    val scope get()=token.scope
}
internal data class CaptureSession internal constructor(
    val id:String,val kind:SessionKind,val scope:CaptureScope,val start:Long
){
    fun ownership()=RecordOwnership(
        if(kind==SessionKind.RIDE)AssetRecordType.RIDE else AssetRecordType.CHARGE,
        id,vehicle=if(kind==SessionKind.RIDE)scope.vehicle else null,battery=scope.battery,device=scope.device,
        confidence=OwnershipConfidence.CONFIRMED,observedAt=start)
}
/** Serializes capture boundary decisions. A successful old callback may finish
 * an already queued write with its immutable stamp; a late callback cannot
 * obtain a new stamp after detach/switch. No clock interval is treated as a link loss. */
internal class AssetCaptureRouter(initial:CaptureTopology){
    private val process=UUID.randomUUID()
    private var generation=0L
    private var topology=initial
    private val links=mutableMapOf<CaptureSource,CaptureToken>()
    private val sessions=mutableMapOf<String,CaptureSession>()
    @Synchronized fun transition(next:CaptureTopology):Boolean{
        if(topology.sameCapture(next)){topology=next;return true}
        if(sessions.isNotEmpty())return false
        links.clear();topology=next;return true
    }
    @Synchronized fun connect(source:CaptureSource,expectedDevice:AssetId?,actualAddress:String?,at:Long):CaptureToken?{
        AssetRules.time(at)
        val endpoint=topology.endpoint(source)?:return null
        if(endpoint.scope.device!=expectedDevice||endpoint.address!=actualAddress?.uppercase(Locale.ROOT))return null
        val scope=endpoint.scope
        if(source==CaptureSource.BMS&&sessions.values.any{it.scope!=scope})return null
        val token=CaptureToken(process,++generation,scope,at)
        links[source]=token
        return token
    }
    @Synchronized fun disconnect(token:CaptureToken){
        if(links[token.scope.source]==token)links.remove(token.scope.source)
    }
    @Synchronized fun stamp(token:CaptureToken,observedAt:Long):CaptureStamp? =
        token.takeIf{links[it.scope.source]==it&&observedAt>=it.openedAt}?.let{CaptureStamp(it,observedAt)}
    @Synchronized fun beginSession(id:String,kind:SessionKind,stamp:CaptureStamp,start:Long):CaptureSession?{
        if(id.isBlank()||start<=0||start>stamp.observedAt||stamp.scope.source!=CaptureSource.BMS||
            links[CaptureSource.BMS]!=stamp.token||stamp.scope.battery==null)return null
        sessions[id]?.let{return it.takeIf{s->s.scope==stamp.scope&&s.kind==kind&&s.start==start}}
        if(sessions.isNotEmpty())return null
        if(kind==SessionKind.RIDE&&(stamp.scope.installation==null||stamp.scope.vehicle==null))return null
        // Charge/ride use the original logical session ID, not a BLE link ID.
        return CaptureSession(id,kind,stamp.scope,start).also{sessions[id]=it}
    }
    @Synchronized fun paired(bms:CaptureStamp,speed:CaptureStamp):Boolean =
        bms.scope.source==CaptureSource.BMS&&speed.scope.source in setOf(CaptureSource.VEHICLE_BLE,CaptureSource.GPS)&&
            links[CaptureSource.BMS]==bms.token&&links[speed.scope.source]==speed.token&&
            bms.scope.installation!=null&&bms.scope.installation==speed.scope.installation&&
            bms.scope.vehicle==speed.scope.vehicle&&bms.scope.battery==speed.scope.battery
    @Synchronized fun finish(id:String)=sessions.remove(id)
    @Synchronized fun activeSession(id:String)=sessions[id]
    @Synchronized fun hasSessions()=sessions.isNotEmpty()
    @Synchronized fun current(source:CaptureSource)=topology.endpoint(source)
}
