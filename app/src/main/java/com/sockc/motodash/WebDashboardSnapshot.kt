package com.sockc.motodash

/** No device IDs, location, histories, raw packets or settings secrets are exported. */
data class WebDashboardSnapshot(
    val speed:Double?,val gpsTtl:Long,val power:Double?,val batteryTtl:Long,
    val soc:Int?,val range:Double?,val delta:Int?,val voltage:Double?,val current:Double?,
    val remaining:Double?,val capacity:Double?,val temp:Int?,val mos:Int?,val distance:Double?,
    val consumption:Double?,val cells:List<Int>,val state:String,val day:Boolean,val speedSource:SpeedSource?=null,val recentConsumption:Double?=null,val dynamicRange:Double?=null,val energyKwh:Double?=null,val peakPower:Double?=null,val averageConsumption:Double?=null,val minCell:String?=null,val maxCell:String?=null,val speedRanges:List<Pair<Int,Double?>> = emptyList(),val tripDistance:Double?=null,val tripNetAh:Double?=null,val tripKmPerAh:Double?=null,val tripNetKwh:Double?=null,val tripReturnedAh:Double?=null,val surfaceTrip:SurfaceTripSummary?=null,val wakeStatus:String?=null,val speedEstimated:Boolean=false,val rangeReference:Boolean=false,val rangeSnapshotAt:Long?=null,val referenceRanges:Set<Int> = emptySet(),val batterySource:String="BMS 原始",val capacityEstimated:Boolean=false,val capacitySnapshotAt:Long?=null,val rawSoc:Int?=null,val deltaAlert:Int=100,val tempAlert:Int=60,val deltaReminder:Boolean=false,val tempReminder:Boolean=false,val rawRemaining:Double?=null,val dashRemaining:Double?=null,val dashSoc:Double?=null,val dashConfidence:String?=null,val historyViews:SurfaceHistoryViews?=null,val warningBits:Long=0,val protectionBits:Long=0,
    val recentRange:Double?=null,val recentRangeReference:Boolean=false,val ratedCapacity:Double?=null,val averageCellV:Double?=null,val chargeMos:Int?=null,val dischargeMos:Int?=null,val lastSurfaceTrip:SurfaceTripSummary?=null
){
    fun json():String {
        fun n(v:Number?)=v?.takeIf{it.toDouble().isFinite()}?.toString()?:"null"
        return listOf(
            "\"speed\":"+n(speed),"\"gpsTtl\":"+gpsTtl,"\"power\":"+n(power),"\"batteryTtl\":"+batteryTtl,
            "\"soc\":"+n(soc),"\"range\":"+n(range),"\"delta\":"+n(delta),"\"voltage\":"+n(voltage),
            "\"current\":"+n(current),"\"remaining\":"+n(remaining),"\"capacity\":"+n(capacity),
            "\"temp\":"+n(temp),"\"mos\":"+n(mos),"\"distance\":"+n(distance),"\"consumption\":"+n(consumption),
            "\"cells\":["+cells.joinToString(",")+"]","\"state\":\""+state+"\"","\"day\":"+day, "\"capacityEstimated\":"+capacityEstimated, "\"batterySource\":\""+batterySource+"\"", "\"capacitySnapshotAt\":"+n(capacitySnapshotAt), "\"rawSoc\":"+n(rawSoc)
        ).joinToString(",","{","}")
    }
    companion object{
        fun sample(d:Dashboard,now:Long,history:List<SessionRecord>,prefs:RidePreferences,allowEstimate:Boolean=false,profile:RangeProfile?=null,offline:OfflineBattery?=null,pack:String?=d.pack,selected:BatteryDisplay?=null):WebDashboardSnapshot{
            fun ttl(at:Long)=if(d.active&&LiveHistory.fresh(now,at)) (3000L-(now-at)).coerceAtLeast(0L) else 0L
            val estimated=if(allowEstimate)DisplaySpeed.estimated(d,now) else null
            val speed=estimated?.kmh?:d.speed?.takeIf{ttl(d.gpsAt)>0&&it.isFinite()&&it>=0}
            val b=d.battery?.takeIf{ttl(d.batteryAt)>0}
            val model=profile?:RangeLearningStore.state.value.takeIf{it.pack==pack}?.profile
            val historical=SessionStats.recentConsumption(SessionStats.combined(history,d.session),pack)
            val chosen=DynamicRange.overall(model,historical)
            val consumption=chosen.consumption
            val remaining=if(selected!=null)selected.remaining else b?.remaining?:offline?.battery?.remaining
            val capacityBasis=RangeReserve.capacity(prefs.ratedAh,selected?.learnedCapacity)
            fun predicted(wh:Double?)=RangeReserve.range(remaining,wh,prefs.nominalV,prefs.reserve,capacityBasis)
            val range=predicted(consumption)
            val recent=model?.recentReference
            val dynamic=range
            val energy=RangeReserve.usableWh(remaining,capacityBasis,prefs.nominalV,prefs.reserve)?.div(1000)
            val ranges=(20..80 step 10).map{n->n to predicted(model?.bin(n,System.currentTimeMillis())?.referenceConsumption)}
            val references=(20..80 step 10).filter{n->model?.bin(n,System.currentTimeMillis())?.let{it.referenceConsumption!=null&&it.consumption==null}==true}.toSet()
            fun cell(minimum:Boolean):String?{
                val cells=b?.cells?:return null
                if(cells.isEmpty())return null
                val i=if(minimum)cells.indices.minByOrNull{cells[it]} else cells.indices.maxByOrNull{cells[it]}
                return i?.let{String.format(java.util.Locale.ROOT,"#%d %.3fV",it+1,cells[it]/1000.0)}
            }
            val trip=d.tripLive?.takeIf{b!=null&&it.pack==d.pack&&it.kind==SessionKind.RIDE}
            val displayTrip=if(b!=null)SessionStats.displayRide(d.pack,trip,history) else null
            val surfaceTrip=displayTrip?.let{SurfaceTripSummary.from(it,trip?.id==it.id)}
            val state=when{!d.active->"stopped";b==null->"waiting";b.protection!=0L->"protection";CarBatteryView.hasWarning(b.warning)||d.reminders.isNotEmpty()||b.soc<=10->"warning";else->"online"}
            return WebDashboardSnapshot(speed,if(estimated!=null)(5001-(now-estimated.at)).coerceAtLeast(0) else if(speed!=null)ttl(d.gpsAt) else 0,b?.power?.div(1000.0),if(b!=null)ttl(d.batteryAt) else 0,
                if(selected!=null)selected.roundedSoc else b?.soc,range,b?.delta,b?.voltage,b?.current,if(selected!=null)selected.remaining else b?.remaining,if(selected!=null)selected.capacity else b?.capacity,b?.temperatures?.maxOrNull(),b?.mos,
                d.km.takeIf{d.active},consumption,if(speed!=null&&speed<=1.0)b?.cells.orEmpty() else emptyList(),state,prefs.day,d.speedSource,recent,dynamic,energy,d.peakKw,d.session?.consumption,cell(true),cell(false),ranges,trip?.km,trip?.netAh,trip?.kmPerAh,trip?.netWh?.div(1000),trip?.chargeAh,surfaceTrip,if(!d.active)AutoWake.diagnostics.value.stage else null,estimated!=null,chosen.reference||selected?.estimated==true&&selected.confidence!=BatteryConfidence.HIGH,(selected?.at?:offline?.capturedAt).takeIf{b==null},references,selected?.source?:"BMS 原始",selected?.estimated==true,selected?.at.takeIf{b==null},b?.soc,prefs.deltaMv,prefs.temperatureC,Reminder.DELTA in d.reminders,Reminder.TEMP in d.reminders,b?.remaining,warningBits=b?.warning?:0L,protectionBits=b?.protection?:0L, recentRange=predicted(recent),recentRangeReference=model?.recentConsumption==null||selected?.estimated==true&&selected.confidence!=BatteryConfidence.HIGH,ratedCapacity=prefs.ratedAh,averageCellV=b?.cells?.takeIf{it.isNotEmpty()}?.average()?.div(1000),chargeMos=b?.chargeMos,dischargeMos=b?.dischargeMos,lastSurfaceTrip=SessionStats.displayRide(pack,null,history)?.let{SurfaceTripSummary.from(it,false)})
        }
    }
}


