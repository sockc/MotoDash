package com.sockc.motodash

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicReference

/** One process-wide maintenance lease; held through confirmation and commit.
 * The on-disk restoration and switch journals remain independent crash fences. */
internal object AssetOperationFence{
    enum class Owner{PREFLIGHT,HISTORY_BACKUP,CONFIG_BACKUP,SWITCH,CUTOVER,VIEW,HISTORY_EXPORT,CONFIG_EXPORT}
    private val owner=AtomicReference<Owner?>(null)
    fun held()=owner.get()!=null
    fun blocksConnections()=owner.get()?.let{it!=Owner.VIEW&&it!=Owner.HISTORY_EXPORT&&it!=Owner.CONFIG_EXPORT}==true
    fun tryEnter(next:Owner):Boolean=owner.compareAndSet(null,next)
    fun leave(expected:Owner){check(owner.compareAndSet(expected,null))}
    fun quiescent()=!MonitorService.data.value.active&&!VehicleProbeService.state.value.active&&
        !MonitorService.manualRide.value&&!MonitorService.data.value.recording&&
        !NiuAutoSession.rootBusy.get()&&!NiuAutoSession.hold(SystemClock.elapsedRealtime())&&
        !AssetCaptureRuntime.hasOpenSessions()
}
