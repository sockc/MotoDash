package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase

/** Current riding/monitoring context only. Browsing another battery never
 * mutates these keys or the car renderer's source. */
internal data class AssetDashboardProjection(val catalog:AssetCatalog,val index:AssetHistoryIndex){
    val selectedVehicle get()=catalog.selection.vehicle
    val monitoredBattery get()=catalog.selection.monitoredBattery
    val viewedBattery get()=catalog.selection.viewedBattery?:monitoredBattery
    fun scope(pack:String?)=pack?.let{index.scopes[it]}
    fun currentPack(d:Dashboard):String?{
        val battery=monitoredBattery?:return null
        val live=scope(d.pack)
        val relation=catalog.installedOn(battery)
        val activeBinding=live?.scope?.device?.let(catalog::bound)
        if(live!=null&&live.scope.source==CaptureSource.BMS&&live.scope.battery==battery&&activeBinding?.id==live.scope.binding&&
            relation?.id==live.scope.installation&&(relation==null||relation.vehicle==selectedVehicle))return d.pack
        // A mismatched active frame is not an offline battery snapshot.
        if(d.active)return null
        // Vehicle/GPS scopes may carry the same battery ID, but do not contain battery snapshots.
        return index.scopes.values.filter{it.scope.source==CaptureSource.BMS&&it.scope.battery==battery}.maxByOrNull{it.from}?.scope?.storageKey
    }
    fun carPack(d:Dashboard):String?{
        val v=selectedVehicle?:return null;val b=monitoredBattery?:return null
        return currentPack(d).takeIf{catalog.installed(v)?.battery==b}
    }
    fun sourceKeys(battery:AssetId)=index.sourceKeys(battery)
    fun rangeKey():String?{
        val v=selectedVehicle?:return null;val b=monitoredBattery?:return null
        if(catalog.installed(v)?.battery!=b)return null
        val asset=catalog.batteries.firstOrNull{it.id==b}?:return null
        if(asset.nominalMv==null||asset.ratedMah==null)return null
        return AssetModelKeys.range(v,b)
    }
    // A range model is vehicle+battery specific. Never use the selected
    // pair to answer a request with a different or unverified source key.
    fun rangeKeyFor(pack:String?):String?{
        val source=scope(pack)?.scope?:return null
        if(source.source!=CaptureSource.BMS||source.battery!=monitoredBattery||source.vehicle!=selectedVehicle)return null
        return rangeKey()
    }
    fun engineKey(pack:String?)=scope(pack)?.scope?.takeIf{it.source==CaptureSource.BMS}?.battery?.let(AssetModelKeys::engine)
    fun rideRows(rows:List<SessionRecord>,active:SessionRecord?=null):List<SessionRecord>{
        val v=selectedVehicle?:return emptyList();val b=monitoredBattery?:return emptyList()
        if(catalog.installed(v)?.battery!=b)return emptyList()
        return index.rows(rows,active).filter{it.owner.confirmed&&it.owner.vehicle==v&&it.owner.battery==b&&it.record.kind==SessionKind.RIDE}.map{it.record}
    }
    fun historical(rows:List<SessionRecord>,active:SessionRecord?)=if(rangeKey()==null)null else SessionStats.recentConsumptionRows(rideRows(rows,active))
    fun lastRide(rows:List<SessionRecord>)=rideRows(rows).filter{it.qualified}.maxByOrNull{it.start}
    fun withOwner(owner:RecordOwnership)=copy(index=index.withOwnership(owner))
}
internal object AssetProjectionCache{
    @Volatile private var cached:AssetDashboardProjection?=null
    fun current()=if(AssetCaptureRuntime.ENABLED)cached else null
    fun install(db:SQLiteDatabase,verifiedStarting:Boolean=false){
        if(!AssetCaptureRuntime.ENABLED)return
        cached=AssetDashboardProjection(AssetCatalog.read(AssetRepository(db)),AssetHistoryIndex.read(db))
        NiuVehicleScope.install(db,CaptureTopology.resolve(AssetRepository(db),System.currentTimeMillis()),verifiedStarting)
    }
    fun remember(owner:RecordOwnership){
        if(AssetCaptureRuntime.ENABLED)cached=cached?.withOwner(owner)
    }
    fun engineKey(pack:String?)=if(AssetCaptureRuntime.ENABLED)current()?.engineKey(pack)else pack
    fun rangeKey(pack:String?)=if(AssetCaptureRuntime.ENABLED)current()?.rangeKeyFor(pack)else pack
    fun currentPack(d:Dashboard)=if(AssetCaptureRuntime.ENABLED)current()?.currentPack(d)else d.pack?:d.chosen?.let(SessionStore::pack)
    fun carPack(d:Dashboard)=if(AssetCaptureRuntime.ENABLED)current()?.carPack(d)else currentPack(d)
}

/** Read only explicit per-battery settings or that battery's metadata. Do not
 * silently inherit another battery's calibrated capacity or alert threshold. */
internal object AssetBatteryPreferences{
    fun read(c:android.content.Context,pack:String?):RidePreferences{
        if(!AssetCaptureRuntime.ENABLED)return RidePreferences.read(c,pack)
        val projection=AssetProjectionCache.current()
        val id=if(pack==null)projection?.monitoredBattery else projection?.scope(pack)?.scope?.battery
        return forBattery(c,id,projection?.catalog)
    }
    fun forBattery(c:android.content.Context,id:AssetId?,catalog:AssetCatalog?):RidePreferences{
        val asset=catalog?.batteries?.firstOrNull{it.id==id}
        val key=id?.let{AssetModelKeys.engine(it)}
        val p=c.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE)
        fun fl(k:String,default:Float)=key?.let{p.getFloat(RidePreferences.profileKey(it,k),default)}?:default
        fun integer(k:String,default:Int)=key?.let{p.getInt(RidePreferences.profileKey(it,k),default)}?:default
        fun flag(k:String,default:Boolean)=key?.let{p.getBoolean(RidePreferences.profileKey(it,k),default)}?:default
        return RidePreferences(fl("nominal_v",asset?.nominalMv?.div(1000f)?:72f).toDouble(),fl("rated_ah",asset?.ratedMah?.div(1000f)?:135f).toDouble(),integer("reserve",10),p.getBoolean("day_theme",false),
            flag("alerts",false),integer("alert_delta",100),integer("alert_temp",60),integer("alert_soc",20)).normalized()
    }
}
