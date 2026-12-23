package com.sockc.motodash

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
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
    val stage:String="未打开 V0.14.2",val width:Int=0,val height:Int=0,val dpi:Int=0,
    val visible:String="—",val stable:String="—",val area:String="—",val layout:String="—",
    val frames:Long=0,val errors:Int=0,val page:String="仪表",val switches:Int=0,val scrolls:Int=0,val flings:Int=0,val taps:Int=0,val enabled:Boolean=false,val hostApi:Int=0,val navigation:String="—",val topBand:String="—"
){
    fun report()="MotoDash Android Auto Surface V0.14.2\nstage=$stage surface=${width}x$height dpi=$dpi\nvisible=$visible stable=$stable\narea=$area layout=$layout frames=$frames errors=$errors\npage=$page switches=$switches scrolls=$scrolls flings=$flings taps=$taps enabled=$enabled\nhostApi=$hostApi navigation=$navigation\ntopBand=$topBand"
}
object SurfaceProbeDiagnostics{
    val state=MutableStateFlow(SurfaceProbeDiagnostic())
}

private class SurfaceProbeScreen(context:CarContext):Screen(context){
    private val wakeToken=Any()
    private val hostApi=carContext.carAppApiLevel
    private val preferNativeTabs=carContext.getSharedPreferences("motodash",android.content.Context.MODE_PRIVATE)
        .getBoolean("aa_native_tabs",true)
    @Volatile private var nativeTabs=SurfacePageLayout.nativeTabsSupported(hostApi,preferNativeTabs)
    @Volatile private var activeTab=SurfacePage.DASH
    private val main=Handler(Looper.getMainLooper())
    private fun syncNativeTab(force:Boolean=false){
        val next=pages.page
        val changed=activeTab!=next
        activeTab=next
        if(nativeTabs&&(changed||force))main.post{
            if(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))invalidate()
        }
    }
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
    private fun changed(changed:Boolean){if(changed){syncNativeTab();publish("页面切换");render()}}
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
            layout?.let{if(it.wide)"wide" else "compact"}?:"—",frames,errors,pages.page.label,pages.switches,scrolls,flings,taps,pageEnabled,hostApi,if(nativeTabs)"native-tabs" else "surface-tabs",layout?.topBand?.toString()?:"—")
    }
    private fun clearSurface(resetPage:Boolean=true){
        runCatching{surface?.release()}
        surface=null;if(resetPage){pages.reset();syncNativeTab()};pageEnabled=false;touchArea=null;telemetry.reset();animating=false;wallpaper?.recycle();wallpaper=null;wallpaperRevision=Long.MIN_VALUE;wallpaperDay=null
    }
    private fun rect(r:Rect)=ProbeRect(r.left,r.top,r.right,r.bottom)
    private val callback=object:SurfaceCallback{
        override fun onClick(x:Float,y:Float){handler.post{
            taps++
            if(!nativeTabs)changed(pages.click(touchArea?.let{SurfacePageLayout.tab(it,dpi,x,y)},SystemClock.elapsedRealtime(),canSwitch()))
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
                if(surface!==next)clearSurface(resetPage=!nativeTabs)
                if(width!=w||height!=h||dpi!=density){visible=null;stable=null}
                surface=next;width=w;height=h;dpi=density
                publish("已获得 Surface")
                render()
            })runCatching{next?.release()}
        }
        override fun onSurfaceDestroyed(surfaceContainer:SurfaceContainer){
            handler.post{clearSurface(resetPage=!nativeTabs);publish("Surface 已销毁")}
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
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();publish("已离开 V0.14.2")}
            }
            override fun onDestroy(owner:LifecycleOwner){
                AutoWake.carClosed(wakeToken)
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();publish("V0.14.2 已关闭");worker.quitSafely()}
            }
        })
    }
    private fun icon(res:Int)=CarIcon.Builder(IconCompat.createWithResource(carContext,res)).build()
    private fun navigationTemplate():NavigationTemplate{
        // Required non-empty action strip: keep a compact icon only. Host owns placement.
        val status=Action.Builder().setIcon(icon(R.drawable.aa_status))
            .setOnClickListener{CarToast.makeText(carContext,MonitorService.data.value.status,CarToast.LENGTH_SHORT).show()}.build()
        val nav=NavigationTemplate.Builder().setActionStrip(ActionStrip.Builder().addAction(status).build())
        if(hostApi>=2){
            nav.setMapActionStrip(ActionStrip.Builder().addAction(Action.Builder(Action.PAN).setIcon(icon(R.drawable.aa_swipe)).build()).build())
        }
        return nav.build()
    }
    private val tabCallback=object:TabTemplate.TabCallback{
        override fun onTabSelected(tabContentId:String){
            handler.post{
                val next=SurfacePage.entries.firstOrNull{it.name==tabContentId}?:return@post
                val didChange=pages.click(next,SystemClock.elapsedRealtime(),canSwitch())
                if(didChange)changed(true) else if(next!=pages.page)syncNativeTab(force=true)
            }
        }
    }
    override fun onGetTemplate():Template{
        val nav=navigationTemplate()
        if(nativeTabs){
            try{
                val tabs=TabTemplate.Builder(tabCallback).setHeaderAction(Action.APP_ICON)
                SurfacePage.entries.forEach{page->
                    val res=when(page){
                        SurfacePage.DASH->R.drawable.aa_speed
                        SurfacePage.RANGE->R.drawable.aa_range
                        SurfacePage.TRIP->R.drawable.aa_trip
                        SurfacePage.BATTERY->R.drawable.aa_battery
                    }
                    tabs.addTab(Tab.Builder().setContentId(page.name).setTitle(page.label).setIcon(icon(res)).build())
                }
                return tabs.setActiveTabContentId(activeTab.name).setTabContents(TabContents.Builder(nav).build()).build()
            }catch(e:RuntimeException){
                nativeTabs=false
                handler.post{publish("原生标签不兼容 · 回退")}
            }
        }
        return nav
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
                    syncNativeTab()
                    renderer.draw(canvas,safe,layout.wide,it,day,options,wallpaper,pages.page,dpi,pageEnabled,nativeTabs,layout.topBand?.intersect(ProbeRect(0,0,canvas.width,canvas.height))?.takeIf{it.usable})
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
