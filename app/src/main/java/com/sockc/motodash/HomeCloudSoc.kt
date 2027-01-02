package com.sockc.motodash

import androidx.compose.runtime.*
import kotlinx.coroutines.delay

/** Presentation-only cloud SOC. RC6 read bridge does not expose control commands.
 * Cloud values cannot enter collection, battery engine, statistics, or Android Auto. */
internal data class HomeCloudSoc(
    val vehicle:AssetId?,val battery:AssetId?,val percent:Int,
    val reportedAt:Long?,val queriedAt:Long,val legacyWitness:String?=null,val cached:Boolean=false
)
internal enum class HomeHudSocSource { BMS, CLOUD, HISTORY, NONE }
internal data class HomeHudSoc(val percent:Int?,val source:HomeHudSocSource,val at:Long?=null,val cached:Boolean=false,val queriedAt:Long?=null){
    /** Freshness is about the measurement/report, never the cloud query. */
    fun stale(now:Long):Boolean=when(source){
        HomeHudSocSource.BMS->false // caller supplies only fresh BMS frames
        HomeHudSocSource.CLOUD->cloudTimestampStale(at,HomeHudSocPolicy.FRESH_MS,cached,now,queriedAt)
        HomeHudSocSource.HISTORY->true
        HomeHudSocSource.NONE->true
    }
}

internal object HomeHudSocPolicy {
    const val FRESH_MS=2L*60*60*1000L
    /** Cloud client may ask only while the home is visible and BLE is genuinely offline.
     * Connected/connecting paths never schedule a cloud SOC request. */
    fun mayQuery(homeVisible:Boolean,bmsConnectedOrConnecting:Boolean,offlineMs:Long,firstOfflineOpen:Boolean)=
        homeVisible&&!bmsConnectedOrConnecting&&(firstOfflineOpen||offlineMs>=15_000L)

    fun select(live:Int?,connectedOrConnecting:Boolean,vehicle:AssetId?,battery:AssetId?,cloud:HomeCloudSoc?,
        history:Int?,historyAt:Long?,now:Long,legacyWitness:String?=null):HomeHudSoc{
        if(live!=null&&live in 0..100)return HomeHudSoc(live,HomeHudSocSource.BMS)
        // Only an exact local asset mapping can admit a cloud SOC. Query time is not report time.
        val scopeMatches=cloud!=null&&((vehicle!=null&&battery!=null&&cloud.vehicle==vehicle&&cloud.battery==battery&&cloud.legacyWitness==null)||
            (vehicle==null&&battery==null&&legacyWitness!=null&&cloud.vehicle==null&&cloud.battery==null&&cloud.legacyWitness==legacyWitness))
        if(!connectedOrConnecting&&scopeMatches&&cloud!=null&&
            cloud.percent in 0..100&&cloud.queriedAt in 1L..now&&(cloud.reportedAt==null||cloud.reportedAt in 1L..cloud.queriedAt))
            return HomeHudSoc(cloud.percent,HomeHudSocSource.CLOUD,cloud.reportedAt,cloud.cached,cloud.queriedAt)
        if(history!=null&&history in 0..100)return HomeHudSoc(history,HomeHudSocSource.HISTORY,historyAt)
        return HomeHudSoc(null,HomeHudSocSource.NONE)
    }
}
/** Layout slot reserved for a future, independently authorized vehicle-control provider.
 * In RC1 no controls are published, no space is reserved on screen, and no network calls are made. */
internal enum class HomeCloudControlCapability { POWER, SEAT }
internal data class HomeCloudControlSlot(val vehicle:AssetId,val capabilities:Set<HomeCloudControlCapability>)

/** Phone-only presentation evidence. This never enters SmartHomeScenePolicy, a collector,
 * charging sessions, the battery engine, statistics, or Android Auto. */
internal data class HomeCloudCharge(val scope:NiuCloudScope,val charging:Boolean?,val online:Boolean?,
    val vehicleReportedAt:Long?,val queriedAt:Long,val cached:Boolean)
internal data class HomeCloudPresentation(val soc:HomeCloudSoc?,val charge:HomeCloudCharge)
internal object HomeCloudChargePolicy{
    // Short display window: unlike SOC, charging state can change suddenly.
    const val FRESH_MS=10*60*1000L
    fun afterRetreat(r:HomeCloudCharge,retreatWall:Long)=retreatWall<=0L||r.vehicleReportedAt?.let{it>=retreatWall}==true
    fun eligible(r:HomeCloudCharge?,scope:NiuCloudScope?,now:Long,bmsBlocked:Boolean,conflict:Boolean):Boolean{
        if(r==null||scope==null||r.scope!=scope||r.cached||r.charging!=true||r.online!=true||bmsBlocked||conflict)return false
        val report=r.vehicleReportedAt?:return false
        return r.queriedAt in 1L..now&&report in 1L..r.queriedAt&&now-report in 0L until FRESH_MS
    }
}

/** Query time is an admission fence, not measurement freshness. */
internal fun cloudTimestampStale(at:Long?,ttl:Long,cached:Boolean,now:Long,queriedAt:Long?=null):Boolean=
    cached||at==null||at<=0L||at>now||now-at>=ttl||
        (queriedAt!=null&&(queriedAt !in 1L..now||at>queriedAt))

/** One bounded local expiry, not a polling loop/network refresh. Stable Compose
 * subtrees must still turn gray at the actual report-age boundary. */
@Composable internal fun rememberCloudTimestampStale(at:Long?,ttl:Long,cached:Boolean=false,queriedAt:Long?=null):Boolean{
    fun stale(now:Long)=cloudTimestampStale(at,ttl,cached,now,queriedAt)
    val wallRevision=rememberWallClockRevision()
    var expired by remember(at,ttl,cached,queriedAt,wallRevision){mutableStateOf(stale(System.currentTimeMillis()))}
    LaunchedEffect(at,ttl,cached,queriedAt,wallRevision){
        val stamp=at?:return@LaunchedEffect
        val now=System.currentTimeMillis()
        if(!stale(now)){delay((ttl-(now-stamp)).coerceAtLeast(0L));expired=true}else expired=true
    }
    return expired||stale(System.currentTimeMillis())
}
@Composable internal fun rememberHudSocStale(soc:HomeHudSoc):Boolean=
    if(soc.source==HomeHudSocSource.CLOUD)rememberCloudTimestampStale(soc.at,HomeHudSocPolicy.FRESH_MS,soc.cached,soc.queriedAt)
    else soc.stale(System.currentTimeMillis())
