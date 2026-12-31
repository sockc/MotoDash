package com.sockc.motodash

/** Presentation contract only. RC1 has no API client, polling, credentials or control commands.
 * Cloud values cannot enter collection, battery engine, statistics, or Android Auto. */
internal data class HomeCloudSoc(
    val vehicle:AssetId,val battery:AssetId,val percent:Int,
    val reportedAt:Long?,val queriedAt:Long
)
internal enum class HomeHudSocSource { BMS, CLOUD, HISTORY, NONE }
internal data class HomeHudSoc(val percent:Int?,val source:HomeHudSocSource,val at:Long?=null){
    /** Freshness is about the measurement/report, never the cloud query. */
    fun stale(now:Long):Boolean=when(source){
        HomeHudSocSource.BMS->false // caller supplies only fresh BMS frames
        HomeHudSocSource.CLOUD,HomeHudSocSource.HISTORY->at==null||at<=0||at>now||now-at>=2L*60*60*1000
        HomeHudSocSource.NONE->true
    }
}

internal object HomeHudSocPolicy {
    /** Future client may ask only while the home is visible and BLE is genuinely offline.
     * Connected/connecting paths never schedule a cloud SOC request. */
    fun mayQuery(homeVisible:Boolean,bmsConnectedOrConnecting:Boolean,offlineMs:Long,firstOfflineOpen:Boolean)=
        homeVisible&&!bmsConnectedOrConnecting&&(firstOfflineOpen||offlineMs>=15_000L)

    fun select(live:Int?,connectedOrConnecting:Boolean,vehicle:AssetId?,battery:AssetId?,cloud:HomeCloudSoc?,
        history:Int?,historyAt:Long?,now:Long):HomeHudSoc{
        if(live!=null&&live in 0..100)return HomeHudSoc(live,HomeHudSocSource.BMS)
        // Only an exact local asset mapping can admit a cloud SOC. Query time is not report time.
        if(!connectedOrConnecting&&vehicle!=null&&battery!=null&&cloud!=null&&cloud.vehicle==vehicle&&cloud.battery==battery&&
            cloud.percent in 0..100&&cloud.queriedAt in 1L..now&&(cloud.reportedAt==null||cloud.reportedAt in 1L..cloud.queriedAt))
            return HomeHudSoc(cloud.percent,HomeHudSocSource.CLOUD,cloud.reportedAt)
        if(history!=null&&history in 0..100)return HomeHudSoc(history,HomeHudSocSource.HISTORY,historyAt)
        return HomeHudSoc(null,HomeHudSocSource.NONE)
    }
}
/** Layout slot reserved for a future, independently authorized vehicle-control provider.
 * In RC1 no controls are published, no space is reserved on screen, and no network calls are made. */
internal enum class HomeCloudControlCapability { POWER, SEAT }
internal data class HomeCloudControlSlot(val vehicle:AssetId,val capabilities:Set<HomeCloudControlCapability>)
