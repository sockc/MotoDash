package com.sockc.motodash

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** UI-only time invalidation. No network, polling, alarms, or background service. */
@Composable internal fun rememberWallClockRevision():Long{
    val context=LocalContext.current
    val visible by MonitorService.phoneVisible.collectAsState()
    var revision by remember{mutableLongStateOf(0L)}
    DisposableEffect(context,visible){
        if(!visible)return@DisposableEffect onDispose{}
        val receiver=object:BroadcastReceiver(){
            override fun onReceive(context:Context?,intent:Intent?){revision++}
        }
        val filter=IntentFilter().apply{
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(context,receiver,filter,ContextCompat.RECEIVER_NOT_EXPORTED)
        revision++
        onDispose{context.unregisterReceiver(receiver)}
    }
    return revision
}
