package com.sockc.motodash

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow

/** Parked/bench compatibility probe. Not an active navigator; no navigation, media or BLE commands. */
class MotoSurfaceCarService:CarAppService(){
    override fun createHostValidator():HostValidator=HostValidator.Builder(this)
        .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
    override fun onCreateSession():Session=object:Session(){
        private var screen:SurfaceProbeScreen?=null
        override fun onCreateScreen(intent:Intent):Screen=SurfaceProbeScreen(carContext).also{screen=it}
        override fun onCarConfigurationChanged(newConfiguration:Configuration){screen?.refreshHostTheme()}
    }
}
data class SurfaceProbeDiagnostic(
    val stage:String="未打开 RC4",val width:Int=0,val height:Int=0,val dpi:Int=0,
    val visible:String="—",val stable:String="—",val area:String="—",val layout:String="—",
    val frames:Long=0,val errors:Int=0
){
    fun report()="MotoDash Android Auto Surface RC4\nstage=$stage surface=${width}x$height dpi=$dpi\nvisible=$visible stable=$stable\narea=$area layout=$layout frames=$frames errors=$errors"
}
object SurfaceProbeDiagnostics{
    val state=MutableStateFlow(SurfaceProbeDiagnostic())
}

private class SurfaceProbeScreen(context:CarContext):Screen(context){
    private val worker=HandlerThread("MotoDash-Surface").apply{start()}
    private val handler=Handler(worker.looper)
    private var running=false
    private var surface:Surface?=null
    private var width=0;private var height=0;private var dpi=0
    private var visible:ProbeRect?=null;private var stable:ProbeRect?=null
    private var frames=0L;private var errors=0
    private val telemetry=SurfaceTelemetry()
    private val renderer=SurfaceDashboardRenderer()
    private var hostDark=true
    private var themeMode="auto"
    private var options=SurfaceOptions()
    private var wallpaper:android.graphics.Bitmap?=null
    private var wallpaperRevision=Long.MIN_VALUE
    private var wallpaperDay:Boolean?=null
    private var lastPublish=0L
    private var animating=false
    fun refreshHostTheme(){
        val dark=runCatching{carContext.isDarkMode}.getOrDefault(true)
        handler.post{hostDark=dark}
    }
    private val draw=object:Runnable{
        override fun run(){
            if(!running)return
            render()
            handler.postDelayed(this,if(animating)33L else 100L)
        }
    }
    private fun publish(stage:String){
        val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)
        SurfaceProbeDiagnostics.state.value=SurfaceProbeDiagnostic(stage,width,height,dpi,
            visible?.toString()?:"—",stable?.toString()?:"—",layout?.bounds?.toString()?:"—",
            layout?.let{if(it.wide)"wide" else "compact"}?:"—",frames,errors)
    }
    private fun clearSurface(){
        runCatching{surface?.release()}
        surface=null;telemetry.reset();animating=false;wallpaper?.recycle();wallpaper=null;wallpaperRevision=Long.MIN_VALUE;wallpaperDay=null
    }
    private fun rect(r:Rect)=ProbeRect(r.left,r.top,r.right,r.bottom)
    private val callback=object:SurfaceCallback{
        override fun onSurfaceAvailable(surfaceContainer:SurfaceContainer){
            val next=surfaceContainer.surface
            val w=surfaceContainer.width;val h=surfaceContainer.height;val density=surfaceContainer.dpi
            if(!handler.post{
                if(!running){if(next!==surface)runCatching{next?.release()};return@post}
                if(surface!==next)clearSurface()
                if(width!=w||height!=h||dpi!=density){visible=null;stable=null}
                surface=next;width=w;height=h;dpi=density
                publish("已获得 Surface")
                render()
            })runCatching{next?.release()}
        }
        override fun onSurfaceDestroyed(surfaceContainer:SurfaceContainer){
            handler.post{clearSurface();publish("Surface 已销毁")}
        }
        override fun onVisibleAreaChanged(visibleArea:Rect){
            val r=rect(visibleArea);handler.post{if(running){visible=r;publish("区域更新");render()}}
        }
        override fun onStableAreaChanged(stableArea:Rect){
            val r=rect(stableArea);handler.post{if(running){stable=r;publish("区域更新");render()}}
        }
    }
    init{
        lifecycle.addObserver(object:DefaultLifecycleObserver{
            override fun onStart(owner:LifecycleOwner){
                refreshHostTheme()
                handler.post{running=true;publish("等待 Surface");handler.removeCallbacks(draw);handler.post(draw)}
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(callback)}
                    .onFailure{handler.post{errors++;publish("Surface 注册失败")}}
            }
            override fun onStop(owner:LifecycleOwner){
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)}
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();publish("已离开 RC4")}
            }
            override fun onDestroy(owner:LifecycleOwner){
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();publish("RC4 已关闭");worker.quitSafely()}
            }
        })
    }
    override fun onGetTemplate():Template{
        val icon=CarIcon.Builder(IconCompat.createWithResource(carContext,R.drawable.aa_status)).build()
        val exit=Action.Builder().setTitle("退出").setIcon(icon).setOnClickListener{carContext.finishCarApp()}.build()
        return NavigationTemplate.Builder().setActionStrip(ActionStrip.Builder().addAction(exit).build()).build()
    }
    private fun render(){
        val s=surface?:return
        if(!s.isValid)return
        val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)?:return
        var c:Canvas?=null;var painted=false
        try{
            val canvas=s.lockCanvas(null);c=canvas
            val safe=layout.bounds.intersect(ProbeRect(0,0,canvas.width,canvas.height))
            if(safe.usable){
                val now=SystemClock.elapsedRealtime()
                if(telemetry.needsSample(now)){
                    val d=MonitorService.data.value
                    telemetry.update(WebDashboardSnapshot.sample(d,now,SessionStore.state.value.rows,RidePreferences.read(carContext,d.pack)),now)
                    options=SurfaceOptions.read(carContext)
                    themeMode=carContext.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE).getString("aa_surface_theme","auto")?:"auto"
                }
                val day=when(themeMode){"day"->true;"night"->false;else->!hostDark}
                val revision=SurfaceWallpaper.revision(carContext,day)
                if(wallpaperRevision!=revision||wallpaperDay!=day){
                    wallpaper?.recycle();wallpaper=SurfaceWallpaper.load(carContext,day)
                    wallpaperRevision=revision;wallpaperDay=day
                }
                telemetry.frame(now)?.let{animating=it.animating;renderer.draw(canvas,safe,layout.wide,it,day,options,wallpaper);painted=true}
            }
        }catch(e:Exception){errors++;publish("绘制失败")}
        finally{
            c?.let{
                try{s.unlockCanvasAndPost(it);if(painted){frames++;val now=SystemClock.elapsedRealtime();if(now-lastPublish>=500||frames==1L){lastPublish=now;publish("绘制中")}}}catch(e:Exception){errors++;publish("提交画面失败")}
            }
        }
    }
}
