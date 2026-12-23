package com.sockc.motodash

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** Experimental Android Auto projection of a connected ANT battery device.
 * No Bluetooth operations, permissions, vehicle control, or background service startup from the car host.
 */
class MotoCarAppService:CarAppService(){
    override fun createHostValidator():HostValidator =
        HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession():Session=object:Session(){
        override fun onCreateScreen(intent:Intent):Screen=BatteryScreen(carContext)
    }
}

private class BatteryScreen(context:CarContext):Screen(context){
    private val handler=Handler(Looper.getMainLooper())
    private var last:CarBatteryView?=null
    private fun sample():CarBatteryView{
        val d=MonitorService.data.value
        return CarBatteryView.sample(d,SystemClock.elapsedRealtime(),SessionStore.state.value.rows,RidePreferences.read(carContext,d.pack))
    }
    private val refresh=object:Runnable{
        override fun run(){
            if(sample()!=last)invalidate()
            handler.postDelayed(this,2000L)
        }
    }
    init{
        lifecycle.addObserver(object:DefaultLifecycleObserver{
            override fun onStart(owner:LifecycleOwner){handler.removeCallbacks(refresh);last=null;handler.post(refresh)}
            override fun onStop(owner:LifecycleOwner){handler.removeCallbacks(refresh)}
            override fun onDestroy(owner:LifecycleOwner){handler.removeCallbacks(refresh)}
        })
    }
    override fun onGetTemplate():Template{
        val v=sample();last=v
        // Stable title/row labels permit template refresh instead of navigating through new pages.
        val pane=Pane.Builder()
            .addRow(Row.Builder().setTitle("连接状态").addText(v.connection).build())
            .addRow(Row.Builder().setTitle("电量 / 剩余容量").addText(v.capacity).build())
            .addRow(Row.Builder().setTitle("功率 / 总电压").addText(v.power).build())
            .addRow(Row.Builder().setTitle("电芯压差 / 估算续航").addText(v.details).build())
            .build()
        return PaneTemplate.Builder(pane).setTitle("MotoDash 电池").setHeaderAction(Action.APP_ICON).build()
    }
}
