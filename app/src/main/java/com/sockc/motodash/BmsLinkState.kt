package com.sockc.motodash

/** Collector-owned BMS transport phase. A GATT connection, notification
 * subscription and a fresh protocol-verified sample are different facts.
 * UNSPECIFIED exists only for legacy/synthetic Dashboard producers. */
enum class BmsLinkState {
    UNSPECIFIED, IDLE, SCANNING, SELECTING, CONNECTING, BLE_CONNECTED,
    DISCOVERING, SUBSCRIBING, SUBSCRIBED, DATA_READY, RETRY_WAIT, BLOCKED, SLEEPING;

    val bleConnected:Boolean get()=when(this){BLE_CONNECTED,DISCOVERING,SUBSCRIBING,SUBSCRIBED,DATA_READY->true;else->false}
    val blocksCloud:Boolean get()=bleConnected||this==CONNECTING||this==RETRY_WAIT
    val canStopBms:Boolean get()=blocksCloud||this==SCANNING
    val preparing:Boolean get()=blocksCloud||this==SCANNING
    val acceptsConnectedCallback:Boolean get()=this==CONNECTING
    val canBeginDiscovery:Boolean get()=this==BLE_CONNECTED
    val acceptsServicesCallback:Boolean get()=this==DISCOVERING
    fun acceptsSubscriptionCallback(ready:Boolean)=this==SUBSCRIBING&&!ready
    fun acceptsNotifications(ready:Boolean)=ready&&(this==SUBSCRIBED||this==DATA_READY)
    fun acceptsWriteCallback(ready:Boolean,pending:Boolean)=pending&&acceptsNotifications(ready)
    /** Real runtime frames must be from the proved family and DATA_READY epoch.
     * Existing isolated renderer/demo fixtures use the legacy projection. */
    fun acceptsLive(familyMatches:Boolean,verified:Boolean)=this==UNSPECIFIED||this==DATA_READY&&familyMatches&&verified
}

/** These are owner counts, not estimates of queued Handler callbacks. The
 * MonitorService owns at most one link, one setup, one retry and one scan. */
data class BmsRuntimeCounts(val gattOwners:Int=0,val setupOwners:Int=0,val retryScheduled:Int=0,val scanOwners:Int=0){
    companion object{
        internal fun fromFlags(gatt:Boolean,ready:Boolean,retry:Boolean,scan:Boolean)=
            BmsRuntimeCounts(if(gatt)1 else 0,if(gatt&&!ready)1 else 0,if(retry)1 else 0,if(scan)1 else 0)
    }
}
