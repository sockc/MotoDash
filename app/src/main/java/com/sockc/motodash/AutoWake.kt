package com.sockc.motodash

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class WakeSource { PHONE, CAR, PRESENCE }
enum class WakeDecision { START, DISABLED, NO_DEVICE, NO_PERMISSION, BACKUP, ALREADY_ACTIVE, BLUETOOTH_OFF }
object AutoWakePolicy {
    fun decide(enabled:Boolean,validAddress:Boolean,permission:Boolean,bluetoothOn:Boolean,busy:Boolean,active:Boolean):WakeDecision=when{
        !enabled->WakeDecision.DISABLED
        busy->WakeDecision.BACKUP
        active->WakeDecision.ALREADY_ACTIVE
        !validAddress->WakeDecision.NO_DEVICE
        !permission->WakeDecision.NO_PERMISSION
        !bluetoothOn->WakeDecision.BLUETOOTH_OFF
        else->WakeDecision.START
    }
    fun shouldConnect(target:String?,current:String?,scanning:Boolean)=target!=null&&current==null&&!scanning
    // Phone UI is an observer when Presence owns automatic wake. Explicit user and AA actions remain independent.
    fun phoneDefersToPresence(source:WakeSource,explicit:Boolean,presenceEnabled:Boolean)=
        source==WakeSource.PHONE&&!explicit&&presenceEnabled
    fun reuseBms(target:String,current:String?,channel:AntChannel,currentChannel:AntChannel,hasGatt:Boolean,retryPending:Boolean)=
        current!=null&&target.equals(current,true)&&channel==currentChannel&&(hasGatt||retryPending)
    fun locationEligible(api:Int,foregroundGrant:Boolean,phoneVisible:Boolean,backgroundGrant:Boolean,promoted:Boolean)=
        foregroundGrant&&(api<29||phoneVisible||backgroundGrant||promoted)
}
data class WakeDiagnostic(val source:String="—",val stage:String="等待打开车机/手机",val attempts:Int=0,val failures:Int=0,val failure:String="—",val gpsType:Boolean=false,val phonePresenceDeferrals:Int=0,val activeReuses:Int=0){
    fun report()="MotoDash Auto Wake V0.14.1\nsource=$source stage=$stage attempts=$attempts failures=$failures\nlastFailure=$failure gpsForeground=$gpsType\nphonePresenceDeferrals=$phonePresenceDeferrals activeReuses=$activeReuses"
}
object AutoWake {
    val diagnostics=MutableStateFlow(WakeDiagnostic())
    val carVisible=MutableStateFlow(false)
    private val carTokens=mutableSetOf<Any>()
    private var lastRequestAt=-10000L
    private var lastSource:WakeSource?=null
    private var phoneSleepAt:Long?=null
    fun markPhoneSleep(){phoneSleepAt=SystemClock.elapsedRealtime()}
    fun carOpened(context:Context,token:Any){
        if(!carTokens.add(token))return
        carVisible.value=true
        request(context,WakeSource.CAR)
    }
    fun carClosed(token:Any){carTokens.remove(token);carVisible.value=carTokens.isNotEmpty()}
    fun stage(message:String)=diagnostics.update{it.copy(stage=message)}
    fun failure(message:String){diagnostics.update{it.copy(stage=message,failures=it.failures+1,failure=message)}}
    fun gpsPromoted(value:Boolean)=diagnostics.update{it.copy(gpsType=value)}
    fun saved(context:Context)=context.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString("address",null)?.takeIf{BluetoothAdapter.checkBluetoothAddress(it)}
    fun bluetoothPermission(context:Context)=if(Build.VERSION.SDK_INT>=31)
        listOf(Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_SCAN).all{context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED}
        else context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
    fun request(context:Context,source:WakeSource,explicit:Boolean=false){
        requestInternal(context,source,explicit,null)
    }
    internal fun requestPresence(c:Context,generation:String,id:String,address:String,bms:String):PresenceWakeResult =
        requestInternal(c,WakeSource.PRESENCE,false,arrayOf(generation,id,address,bms))
    private fun requestInternal(context:Context,source:WakeSource,explicit:Boolean,presence:Array<String>?):PresenceWakeResult{
        val c=context.applicationContext
        if(source==WakeSource.PHONE)SmartPresence.recoverScan(c)
        if(AutoWakePolicy.phoneDefersToPresence(source,explicit,SmartPresence.supported()&&SmartPresence.settings(c).enabled)){
            val active=MonitorService.data.value.active
            diagnostics.update{it.copy(source=source.name,stage=if(active)"打开界面 · 保留当前采集" else "智能唤醒已开启 · 等待靠近或手动连接",phonePresenceDeferrals=it.phonePresenceDeferrals+1)}
            return if(active)PresenceWakeResult.ALREADY_ACTIVE else PresenceWakeResult.DENIED
        }
        if(source==WakeSource.PHONE&&!explicit&&ReconnectPolicy.phoneCooling(SystemClock.elapsedRealtime(),phoneSleepAt)){stage("离车休眠 · 可手动连接");return PresenceWakeResult.DENIED}
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val enabled=if(source==WakeSource.PRESENCE)presence!=null&&SmartPresence.settings(c).enabled else explicit||p.getBoolean(if(source==WakeSource.CAR)"aa_auto_wake" else "auto_connect",true)
        val allowed=bluetoothPermission(c)
        val d=MonitorService.data.value
        // An active same-target collector can accept a presence window without restarting;
        // an active manual scan or different target is never overridden.
        val active=d.active&&(if(source==WakeSource.PRESENCE)
            !MonitorService.hasConnectionTarget.value||!PresenceVisitGate.sameBms(presence?.getOrNull(3),d.chosen)
            else MonitorService.hasConnectionTarget.value)
        val decision=AutoWakePolicy.decide(enabled,saved(c)!=null,allowed,
            if(allowed)runCatching{c.getSystemService(BluetoothManager::class.java).adapter?.isEnabled==true}.getOrDefault(false) else false,
            LocalBackup.state.value.busy||(source==WakeSource.PRESENCE&&(ConfigBackup.state.value.busy||!AssetSwitchCoordinator.connectionAllowed(c))),active)
        diagnostics.update{it.copy(source=source.name)}
        when(decision){
            WakeDecision.DISABLED->stage("自动连接已关闭")
            WakeDecision.BACKUP->stage("备份恢复中 · 暂不连接")
            WakeDecision.ALREADY_ACTIVE->{diagnostics.update{it.copy(stage="采集服务已运行 · 保留当前连接",activeReuses=it.activeReuses+1)};return PresenceWakeResult.ALREADY_ACTIVE}
            WakeDecision.NO_DEVICE->stage("请先在手机保存 BMS")
            WakeDecision.NO_PERMISSION->stage("需要手机蓝牙权限")
            WakeDecision.BLUETOOTH_OFF->stage("请开启手机蓝牙")
            WakeDecision.START->{
                val now=SystemClock.elapsedRealtime()
                if(!explicit&&lastSource==source&&now-lastRequestAt in 0..1800)return PresenceWakeResult.DENIED
                lastRequestAt=now;lastSource=source
                diagnostics.update{it.copy(stage="正在唤醒采集服务",attempts=it.attempts+1)}
                try{
                    val intent=Intent(c,MonitorService::class.java).setAction(MonitorService.AUTO_CONNECT).putExtra("wake_source",source.name).putExtra("wake_explicit",explicit)
                    if(presence!=null)intent.putExtra(SmartPresence.GENERATION,presence[0]).putExtra(SmartPresence.REQUEST,presence[1]).putExtra(SmartPresence.TARGET,presence[2]).putExtra("presence_bms",presence[3])
                    ContextCompat.startForegroundService(c,intent)
                    return PresenceWakeResult.REQUESTED
                }catch(ex:Exception){
                    lastRequestAt=-10000L;failure("后台启动被系统拒绝 · "+ex.javaClass.simpleName)
                    if(source==WakeSource.CAR)notifyFallback(c)
                    if(source==WakeSource.PRESENCE&&ex !is SecurityException&&ex !is IllegalStateException)return PresenceWakeResult.UNCERTAIN
                }
            }
        }
        return PresenceWakeResult.DENIED
    }
    fun notifyFallback(c:Context){
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return
        runCatching{
            val nm=c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("auto_wake","车机自动唤醒",NotificationManager.IMPORTANCE_DEFAULT))
            val open=PendingIntent.getActivity(c,40,Intent(c,MainActivity::class.java).putExtra("wake_retry",true),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(40,Notification.Builder(c,"auto_wake").setSmallIcon(R.drawable.ic_dash).setContentTitle("MotoDash 需要启动监控").setContentText("系统限制后台启动，请停车后点击恢复").setContentIntent(open).setAutoCancel(true).build())
        }
    }
}

