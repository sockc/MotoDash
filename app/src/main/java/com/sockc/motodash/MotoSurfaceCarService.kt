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
    val stage:String="未打开 V0.14.0",val width:Int=0,val height:Int=0,val dpi:Int=0,
    val visible:String="—",val stable:String="—",val area:String="—",val layout:String="—",
    val frames:Long=0,val errors:Int=0,val page:String="仪表",val switches:Int=0,val scrolls:Int=0,val flings:Int=0,val taps:Int=0,val enabled:Boolean=false
){
    fun report()="MotoDash Android Auto Surface V0.14.0\nstage=$stage surface=${width}x$height dpi=$dpi\nvisible=$visible stable=$stable\narea=$area layout=$layout frames=$frames errors=$errors\npage=$page switches=$switches scrolls=$scrolls flings=$flings taps=$taps enabled=$enabled"
}
object SurfaceProbeDiagnostics{
    val state=MutableStateFlow(SurfaceProbeDiagnostic())
}

private class SurfaceProbeScreen(context:CarContext):Screen(context){
    private val wakeToken=Any()
    private val worker=HandlerThread("MotoDash-Surface").apply{start()}
    private val handler=Handler(worker.looper)
    private var running=false
    private var surface:Surface?=null
    private var width=0;private var height=0;private var dpi=0
    private var visible:ProbeRect?=null;private var stable:ProbeRect?=null
    private var frames=0L;private var errors=0
    private val telemetry=SurfaceTelemetry()
    private val renderer=SurfaceDashboardRenderer()
    private val pages=SurfacePageController()
    private var scrolls=0;private var flings=0;private var taps=0
    private var pageEnabled=false
    private var touchArea:ProbeRect?=null
    private fun canSwitch():Boolean{
        val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)
        return running&&surface?.isValid==true&&layout!=null&&touchArea==layout.bounds&&pages.available(layout.wide)
    }
    private fun changed(changed:Boolean){if(changed){publish("页面切换");render()}}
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
            layout?.let{if(it.wide)"wide" else "compact"}?:"—",frames,errors,pages.page.label,pages.switches,scrolls,flings,taps,pageEnabled)
    }
    private fun clearSurface(){
        runCatching{surface?.release()}
        surface=null;pages.reset();pageEnabled=false;touchArea=null;telemetry.reset();animating=false;wallpaper?.recycle();wallpaper=null;wallpaperRevision=Long.MIN_VALUE;wallpaperDay=null
    }
    private fun rect(r:Rect)=ProbeRect(r.left,r.top,r.right,r.bottom)
    private val callback=object:SurfaceCallback{
        override fun onClick(x:Float,y:Float){handler.post{
            taps++
            changed(pages.click(touchArea?.let{SurfacePageLayout.tab(it,dpi,x,y)},SystemClock.elapsedRealtime(),canSwitch()))
        }}
        override fun onScroll(distanceX:Float,distanceY:Float){handler.post{
            scrolls++
            changed(pages.scroll(distanceX,distanceY,SystemClock.elapsedRealtime(),(56f*dpi.coerceAtLeast(120)/160f),canSwitch()))
        }}
        override fun onFling(velocityX:Float,velocityY:Float){handler.post{
            flings++
            changed(pages.fling(velocityX,velocityY,SystemClock.elapsedRealtime(),(320f*dpi.coerceAtLeast(120)/160f),canSwitch()))
        }}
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
                AutoWake.carOpened(carContext,wakeToken)
                refreshHostTheme()
                handler.post{running=true;publish("等待 Surface");handler.removeCallbacks(draw);handler.post(draw)}
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(callback)}
                    .onFailure{handler.post{errors++;publish("Surface 注册失败")}}
            }
            override fun onStop(owner:LifecycleOwner){
                AutoWake.carClosed(wakeToken)
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)}
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();publish("已离开 V0.14.0")}
            }
            override fun onDestroy(owner:LifecycleOwner){
                AutoWake.carClosed(wakeToken)
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();publish("V0.14.0 已关闭");worker.quitSafely()}
            }
        })
    }
    override fun onGetTemplate():Template{
        val icon=CarIcon.Builder(IconCompat.createWithResource(carContext,R.drawable.aa_status)).build()
        val exit=Action.Builder().setTitle("退出").setIcon(icon).setOnClickListener{carContext.finishCarApp()}.build()
        val nextIcon=CarIcon.Builder(IconCompat.createWithResource(carContext,R.drawable.aa_next_page)).build()
        val next=Action.Builder().setIcon(nextIcon).setOnClickListener{handler.post{
            changed(pages.step(1,SystemClock.elapsedRealtime(),canSwitch()))
        }}.build()
        val nav=NavigationTemplate.Builder().setActionStrip(ActionStrip.Builder().addAction(exit).addAction(next).build())
        if(carContext.carAppApiLevel>=2){
            val panIcon=CarIcon.Builder(IconCompat.createWithResource(carContext,R.drawable.aa_swipe)).build()
            nav.setMapActionStrip(ActionStrip.Builder().addAction(Action.Builder(Action.PAN).setIcon(panIcon).build()).build())
        }
        return nav.build()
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
                telemetry.frame(now)?.let{
                    animating=it.animating
                    touchArea=safe
                    pageEnabled=pages.available(layout.wide)
                    pages.enforce(pageEnabled)
                    renderer.draw(canvas,safe,layout.wide,it,day,options,wallpaper,pages.page,dpi,pageEnabled)
                    painted=true
                }
            }
        }catch(e:Exception){errors++;publish("绘制失败")}
        finally{
            c?.let{
                try{s.unlockCanvasAndPost(it);if(painted){frames++;val now=SystemClock.elapsedRealtime();if(now-lastPublish>=500||frames==1L){lastPublish=now;publish("绘制中")}}}catch(e:Exception){errors++;publish("提交画面失败")}
            }
        }
    }
}
