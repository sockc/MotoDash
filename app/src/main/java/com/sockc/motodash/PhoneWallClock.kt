package com.sockc.motodash

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** All visible consumers share one main-thread receiver. No permanent listener,
 * activity reference, network work, polling, alarms, or background service. */
private object PhoneWallClockSource{
    var revision by mutableLongStateOf(0L)
        private set
    private var users=0
    private val receiver=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){revision++}
    }
    fun attach(context:Context):()->Unit{
        val app=context.applicationContext
        if(users==0){
            val filter=IntentFilter().apply{
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }
            ContextCompat.registerReceiver(app,receiver,filter,ContextCompat.RECEIVER_NOT_EXPORTED)
            revision++
        }
        users++
        return {
            check(users>0)
            users--
            if(users==0)app.unregisterReceiver(receiver)
        }
    }
}
@Composable internal fun rememberWallClockRevision():Long{
    val context=LocalContext.current
    val visible by MonitorService.phoneVisible.collectAsState()
    DisposableEffect(context,visible){
        if(!visible)return@DisposableEffect onDispose{}
        val detach=PhoneWallClockSource.attach(context)
        onDispose{detach()}
    }
    return PhoneWallClockSource.revision
}

/** Read the clock in this composition scope and invalidate on system changes. */
@Composable internal fun currentPhoneWallTime():Long{
    rememberWallClockRevision()
    return System.currentTimeMillis()
}
