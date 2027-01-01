package com.sockc.motodash

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray

/** A historical owner is independent of current selection and current bindings. */
internal data class AssetAttribution(
    val vehicle:AssetId?=null,val battery:AssetId?=null,val device:AssetId?=null,
    val confidence:OwnershipConfidence=OwnershipConfidence.UNKNOWN
){
    val confirmed get()=confidence==OwnershipConfidence.CONFIRMED
    companion object{
        fun of(r:RecordOwnership)=AssetAttribution(r.vehicle,r.battery,r.device,r.confidence)
    }
}
internal data class AssetHistoryFilter(val vehicle:AssetId?=null,val battery:AssetId?=null,val device:AssetId?=null){
    val all get()=vehicle==null&&battery==null&&device==null
    fun matches(a:AssetAttribution)=all||a.confirmed&&
        (vehicle==null||a.vehicle==vehicle)&&(battery==null||a.battery==battery)&&(device==null||a.device==device)
}
internal data class ScopeWindow(val scope:CaptureScope,val from:Long,val until:Long?,val excluded:List<Pair<Long,Long?>> = emptyList()){
    fun contains(at:Long)=at>=from&&(until==null||at<until)&&excluded.none{(a,b)->at>=a&&(b==null||at<b)}
    fun contains(start:Long,end:Long)=end>=start&&contains(start)&&contains(end)&&excluded.none{(a,b)->a<=end&&(b==null||b>start)}
    fun attribution()=AssetAttribution(scope.vehicle,scope.battery,scope.device,OwnershipConfidence.CONFIRMED)
}
internal data class OwnedSession(val record:SessionRecord,val owner:AssetAttribution)
internal data class OwnedEvidence<T>(val pack:String,val value:T,val owner:AssetAttribution)
internal data class AssetHistorySummary(
    val raw:List<OwnedSession>,val logical:List<SessionRecord>,val totals:ReportTotals,
    val confirmedRows:Int,val unconfirmedRows:Int,val unconfirmedTotals:ReportTotals
)
internal class AssetHistoryIndex(
    val scopes:Map<String,ScopeWindow>,private val owners:Map<Pair<AssetRecordType,String>,RecordOwnership>,
    val legacy:Map<String,LegacyHistoryOwner> = emptyMap()
){
    companion object{
        fun exists(db:SQLiteDatabase,table:String)=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",arrayOf(table)).use{it.moveToFirst()}
        fun read(db:SQLiteDatabase):AssetHistoryIndex{
            if(!exists(db,"asset_record_owners"))return AssetHistoryIndex(emptyMap(),emptyMap())
            val repo=AssetRepository(db)
            val bindings=repo.bindings().associateBy{it.id}
            val installations=repo.installations().associateBy{it.id}
            val scopeMap=linkedMapOf<String,ScopeWindow>()
            if(exists(db,"asset_capture_scopes")){
                db.rawQuery("SELECT storage_key,created_ms FROM asset_capture_scopes ORDER BY storage_key",null).use{q->
                    while(q.moveToNext()){
                        val key=q.getString(0)
                        val scope=AssetCaptureRegistry.read(db,key)?:continue
                        if(scope.storageKey!=key||scope.source!=CaptureSource.BMS||scope.device==null||scope.battery==null)continue
                        val binding=scope.binding?.let{bindings[it]}?:continue
                        if(binding.device!=scope.device||binding.owner!=AssetRef(AssetKind.BATTERY,scope.battery))continue
                        val install=scope.installation?.let{installations[it]}
                        if(scope.installation!=null&&(install==null||install.vehicle!=scope.vehicle||install.battery!=scope.battery))continue
                        if(scope.installation==null&&scope.vehicle!=null)continue
                        val from=maxOf(q.getLong(1),binding.from,install?.from?:0L)
                        val end=listOfNotNull(binding.until,install?.until).minOrNull()
                        if(end!=null&&end<=from)continue
                        val excluded=if(scope.installation==null)installations.values.filter{it.battery==scope.battery}.map{it.from to it.until}else emptyList()
                        scopeMap[key]=ScopeWindow(scope,from,end,excluded)
                    }
                }
            }
            // Imported point observations need not be loaded for session summaries.
            // Raw legacy evidence stays unassigned unless an exact confirmed row exists.
            val owners=linkedMapOf<Pair<AssetRecordType,String>,RecordOwnership>()
            db.rawQuery("""SELECT record_type,original_key,vehicle_id,battery_id,device_id,confidence,observed_ms
                FROM asset_record_owners WHERE (record_type IN ('RIDE','CHARGE') AND original_key NOT LIKE '["points",%')
                OR confidence='CONFIRMED'""",null).use{q->
                while(q.moveToNext()){
                    fun id(i:Int)=if(q.isNull(i))null else AssetId.parse(q.getString(i))
                    val o=RecordOwnership(AssetRecordType.valueOf(q.getString(0)),q.getString(1),id(2),id(3),id(4),OwnershipConfidence.valueOf(q.getString(5)),q.getLong(6))
                    owners[o.type to o.originalKey]=o
                }
            }
            return AssetHistoryIndex(scopeMap,owners,AssetLegacyRecovery.read(db))
        }
        fun key(vararg parts:String)=JSONArray(parts.toList()).toString()
    }
    fun raw(pack:String,at:Long,type:AssetRecordType,key:String):AssetAttribution{
        val explicit=owners[type to key]
        if(explicit!=null&&explicit.observedAt!=at)return AssetAttribution()
        val historical=legacy[pack]?.takeIf{it.contains(at)}
        val sw=scopes[pack]
        if(sw!=null&&!sw.contains(at))return AssetAttribution()
        val scoped=sw?.attribution()?.copy(vehicle=null)
        if(explicit!=null){
            val a=AssetAttribution.of(explicit)
            if(!a.confirmed)return historical?.takeIf{a.device==null||a.device==it.device}?.attribution()?:a
            if(historical!=null&&(a.battery!=historical.battery||a.device!=historical.device))return AssetAttribution()
            if(scoped!=null&&(a.battery!=scoped.battery||a.device!=scoped.device))return AssetAttribution()
            return a
        }
        return scoped?:historical?.attribution()?:AssetAttribution(confidence=OwnershipConfidence.LEGACY_UNCONFIRMED)
    }
    fun session(r:SessionRecord):AssetAttribution{
        val type=if(r.kind==SessionKind.RIDE)AssetRecordType.RIDE else AssetRecordType.CHARGE
        val exact=owners[type to r.id]
        val migrated=owners[type to key("sessions",r.id)]
        if(exact!=null&&migrated!=null)return AssetAttribution(confidence=OwnershipConfidence.LEGACY_UNCONFIRMED)
        val o=exact?:migrated
        val historical=legacy[r.pack]?.takeIf{it.contains(r.start)&&it.contains(r.end)&&r.end>=r.start}
        if(o==null)return historical?.attribution(r.kind==SessionKind.RIDE)?:AssetAttribution(confidence=OwnershipConfidence.LEGACY_UNCONFIRMED)
        if(o.observedAt!=r.start)return AssetAttribution()
        val a=AssetAttribution.of(o)
        if(!a.confirmed)return historical?.takeIf{exact==null&&(a.device==null||a.device==it.device)}?.attribution(r.kind==SessionKind.RIDE)?:a
        // Future confirmed legacy ownership is permitted only when explicitly recorded.
        // A live scoped row also has to match its immutable physical partition and interval.
        val sw=scopes[r.pack]
        if(sw!=null){
            if(!sw.contains(r.start,r.end)||a.battery!=sw.scope.battery||a.device!=sw.scope.device||
                r.kind==SessionKind.RIDE&&a.vehicle!=sw.scope.vehicle)return AssetAttribution()
        }else if(exact!=null)return AssetAttribution()
        if(a.battery==null||r.kind==SessionKind.RIDE&&a.vehicle==null)return AssetAttribution()
        return if(r.kind==SessionKind.CHARGE)a.copy(vehicle=null)else a
    }
    fun withOwnership(owner:RecordOwnership)=AssetHistoryIndex(scopes,owners+((owner.type to owner.originalKey) to owner),legacy)
    fun packKeys(battery:AssetId)=sourceKeys(battery).toSet()
    fun sourceKeys(battery:AssetId)=scopes.values.filter{it.scope.battery==battery}.sortedByDescending{it.from}.map{it.scope.storageKey}+
        legacy.values.filter{it.battery==battery}.sortedByDescending{it.before}.map{it.pack}
    fun containsEvidence(pack:String,start:Long,end:Long)=scopes[pack]?.contains(start,end)==true||
        legacy[pack]?.let{end>=start&&it.contains(start)&&it.contains(end)}==true
    fun rows(records:List<SessionRecord>,active:SessionRecord?=null):List<OwnedSession> =
        SessionStats.combined(records,active).map{OwnedSession(it,session(it))}
    fun summarize(records:List<SessionRecord>,filter:AssetHistoryFilter,bills:Map<String,ChargeBill> = emptyMap(),
        links:Map<String,ChargeLink> = emptyMap(),active:SessionRecord?=null):AssetHistorySummary{
        val allRows=rows(records,active)
        val selected=allRows.filter{filter.matches(it.owner)}
        // Reuse the exact existing grouping algorithm but never group across asset
        // identities or physical partitions. Unconfirmed legacy rows retain their
        // original pack grouping and are explicitly reported separately.
        val byId=selected.associateBy{it.record.id}
        val logical=ChargeContinuity.group(selected.map{it.record},links,bills.keys){a,b->
            val left=byId.getValue(a.id).owner;val right=byId.getValue(b.id).owner
            left.confidence==right.confidence&&left.battery==right.battery&&left.device==right.device&&
                allRows.none{it.record.pack==a.pack&&it.record.kind==SessionKind.RIDE&&it.record.start<b.start&&it.record.end>a.end}
        }
        val unknownIds=selected.filter{!it.owner.confirmed}.map{it.record.id}.toSet()
        val unknown=logical.filter{it.id in unknownIds}
        return AssetHistorySummary(selected,logical,StatsReports.totals(logical,bills),selected.size-unknownIds.size,unknownIds.size,StatsReports.totals(unknown,bills))
    }
    fun historical(records:List<SessionRecord>,vehicle:AssetId,battery:AssetId,active:SessionRecord?=null):Double? =
        SessionStats.recentConsumptionRows(rows(records,active).filter{AssetHistoryFilter(vehicle,battery).matches(it.owner)}.map{it.record})
    fun mileage(records:List<SessionRecord>,vehicle:VehicleAsset):Double =
        (vehicle.odometerBaselineMeters?:0L)/1000.0+rows(records).filter{it.owner.confirmed&&it.owner.vehicle==vehicle.id&&it.record.kind==SessionKind.RIDE&&(vehicle.odometerBaselineMeters==null||it.record.start>=vehicle.createdAt)}.sumOf{it.record.km}
}

internal data class AssetHistorySnapshot(val index:AssetHistoryIndex,val records:List<SessionRecord>)
/** Read helpers for the future screens; call on an IO worker. No current selection
 * is changed by reads. Do not nest the archive worker and session worker. */
internal object AssetHistoryReader{
    fun snapshot(c:Context)=SessionStore.assetHistory(c)
    fun health(c:Context,s:AssetHistorySnapshot,battery:AssetId,now:Long):List<OwnedEvidence<CellSnapshot>> =
        s.index.packKeys(battery).flatMap{pack->
            BmsArchiveStore.cells(c,pack,now).mapNotNull{p->
                val a=s.index.raw(pack,p.at,AssetRecordType.CELL,AssetHistoryIndex.key("cells",pack,p.at.toString()))
                if(a.confirmed&&a.battery==battery)OwnedEvidence(pack,p,a)else null
            }
        }.distinctBy{it.pack to it.value.at}.sortedByDescending{it.value.at}
    fun corrections(c:Context,s:AssetHistorySnapshot,battery:AssetId,window:HistoryWindow):List<OwnedEvidence<BatteryAnomaly>> =
        s.index.packKeys(battery).flatMap{pack->
            val owned=s.index.rows(s.records).filter{it.owner.confirmed&&it.owner.battery==battery&&it.record.pack==pack}.map{it.record}
            BmsArchiveStore.anomalies(c,pack,window,sessionRows=owned,includeLive=false).mapNotNull{a->
                val point=a.point
                val type=when{CapacityCorrection.jumpLabel(point)->AssetRecordType.CORRECTION;point.event.startsWith("BMS 累计")->AssetRecordType.COUNTER;else->AssetRecordType.TELEMETRY}
                val owner=s.index.raw(pack,point.at,type,AssetHistoryIndex.key("telemetry",pack,point.at.toString(),point.event))
                if(owner.confirmed&&owner.battery==battery&&s.index.containsEvidence(pack,a.start,a.end))OwnedEvidence(pack,a,owner)else null
            }
        }.distinctBy{Triple(it.pack,it.value.point.at,it.value.point.event)}.sortedByDescending{it.value.end}
    fun correctionTotals(rows:List<OwnedEvidence<BatteryAnomaly>>)=CorrectionTotals.from(rows.map{it.value})
    fun visitTelemetry(c:Context,s:AssetHistorySnapshot,battery:AssetId,window:HistoryWindow,visit:(OwnedEvidence<BatteryLogPoint>)->Unit){
        s.index.packKeys(battery).forEach{pack->BmsArchiveStore.visitTelemetry(c,pack,window){p->
            val type=when{CapacityCorrection.jumpLabel(p)->AssetRecordType.CORRECTION;p.event.startsWith("BMS 累计")->AssetRecordType.COUNTER;else->AssetRecordType.TELEMETRY}
            val a=s.index.raw(pack,p.at,type,AssetHistoryIndex.key("telemetry",pack,p.at.toString(),p.event))
            if(a.confirmed&&a.battery==battery)visit(OwnedEvidence(pack,p,a))
        }}
    }
    fun notices(s:AssetHistorySnapshot,rows:List<NoticeEntry>,filter:AssetHistoryFilter):List<OwnedEvidence<NoticeEntry>> =
        rows.distinctBy{it.id}.mapNotNull{n->
            // Legacy notice IDs were migrated with a source index; don't invent
            // attribution from display name or current pack selection.
            val raw=s.index.raw(n.pack,n.at,AssetRecordType.NOTICE,n.id)
            val linked=s.records.singleOrNull{it.id==n.sessionId&&it.pack==n.pack}?.let{s.index.session(it)}?.takeIf{it.confirmed}
            val a=if(raw.confirmed&&linked!=null&&raw.battery==linked.battery&&raw.device==linked.device)linked else raw
            if(filter.matches(a))OwnedEvidence(n.pack,n,a)else null
        }.sortedByDescending{it.value.at}
}
