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
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.core.graphics.drawable.IconCompat
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** Experimental Android Auto projection of a connected ANT battery device.
 * Read-only; delegates saved-device connection to the phone monitor.
 */
class MotoCarAppService:CarAppService(){
    override fun createHostValidator():HostValidator =
        HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession():Session=object:Session(){
        override fun onCreateScreen(intent:Intent):Screen=BatteryScreen(carContext)
    }
}

private class BatteryScreen(context:CarContext):Screen(context){
    private val wakeToken=Any()
    private val handler=Handler(Looper.getMainLooper())
    private var last:CarBatteryView?=null
    // Keep the same template type for a screen's lifetime; reopen projection to apply settings.
    private val grid=context.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE).getBoolean("aa_grid",true)
    private fun sample():CarBatteryView{
        val d=MonitorService.data.value
        val now=SystemClock.elapsedRealtime();val pack=AssetProjectionCache.carPack(d)
        val b=UnifiedEnergy.live(d,pack,now)
        val rawAt=b?.let{System.currentTimeMillis()-(now-d.batteryAt).coerceAtLeast(0)}
        val selected=BatteryEngineStore.display(carContext,AssetProjectionCache.engineKey(pack),b,rawAt,b!=null)
        return CarBatteryView.sample(d,now,SessionStore.state.value.rows,AssetBatteryPreferences.read(carContext,pack),selected,RangeLearningStore.prediction(carContext,AssetProjectionCache.rangeKey(pack),System.currentTimeMillis()))
    }
    private val refresh=object:Runnable{
        override fun run(){
            if(sample()!=last)invalidate()
            handler.postDelayed(this,2000L)
        }
    }
    init{
        lifecycle.addObserver(object:DefaultLifecycleObserver{
            override fun onStart(owner:LifecycleOwner){AutoWake.carOpened(carContext,wakeToken);handler.removeCallbacks(refresh);last=null;handler.post(refresh)}
            override fun onStop(owner:LifecycleOwner){AutoWake.carClosed(wakeToken);handler.removeCallbacks(refresh)}
            override fun onDestroy(owner:LifecycleOwner){AutoWake.carClosed(wakeToken);handler.removeCallbacks(refresh)}
        })
    }
    override fun onGetTemplate():Template{
        val v=sample();last=v
        // The host chooses column count and text size; no map surface or fake media category.
        if(grid){
            val items=ItemList.Builder()
            fun tile(title:String,value:String,icon:Int){
                val image=CarIcon.Builder(IconCompat.createWithResource(carContext,icon)).build()
                items.addItem(GridItem.Builder().setTitle(title).setText(value).setImage(image,GridItem.IMAGE_TYPE_ICON).build())
            }
            tile("实时速度",v.speed,R.drawable.aa_speed)
            tile("电池功率",v.powerOnly,R.drawable.aa_power)
            tile("电量 / 剩余",v.socCapacity,R.drawable.aa_battery)
            tile("估算续航",v.range,R.drawable.aa_range)
            tile("电芯压差",v.delta,R.drawable.aa_delta)
            tile("电压 / 状态",v.voltageStatus,R.drawable.aa_status)
            return GridTemplate.Builder().setTitle("MotoDash 仪表").setHeaderAction(Action.APP_ICON).setSingleList(items.build()).build()
        }
        // Stable title/row labels permit template refresh instead of navigating through new pages.
        val pane=Pane.Builder()
            .addRow(Row.Builder().setTitle("实时速度 / 连接状态").addText(v.speed+" · "+v.connection).build())
            .addRow(Row.Builder().setTitle("电量 / 剩余容量").addText(v.capacity).build())
            .addRow(Row.Builder().setTitle("功率 / 总电压").addText(v.power).build())
            .addRow(Row.Builder().setTitle("电芯压差 / 估算续航").addText(v.details).build())
            .build()
        return PaneTemplate.Builder(pane).setTitle("MotoDash 仪表").setHeaderAction(Action.APP_ICON).build()
    }
}

