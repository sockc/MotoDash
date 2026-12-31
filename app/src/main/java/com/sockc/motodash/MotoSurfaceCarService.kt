package com.sockc.motodash

import android.content.Intent
import android.content.Context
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
    val stage:String="未打开 V${BuildConfig.VERSION_NAME}",val width:Int=0,val height:Int=0,val dpi:Int=0,
    val visible:String="—",val stable:String="—",val area:String="—",val layout:String="—",
    val frames:Long=0,val errors:Int=0,val page:String="仪表",val switches:Int=0,val scrolls:Int=0,val flings:Int=0,val taps:Int=0,val enabled:Boolean=false,val hostApi:Int=0,val navigation:String="—",val topBand:String="—",val rendered:String="—",val extension:String="safe",val displayStatusBand:String="—",val contentBounds:String="—"
){
    fun report()="MotoDash Android Auto Surface V${BuildConfig.VERSION_NAME}\nstage=$stage surface=${width}x$height dpi=$dpi\nvisible=$visible stable=$stable\narea=$area layout=$layout frames=$frames errors=$errors\npage=$page switches=$switches scrolls=$scrolls flings=$flings taps=$taps enabled=$enabled\nhostApi=$hostApi navigation=$navigation\ntopBand=$topBand\nrendered=$rendered extension=$extension statusBand=$displayStatusBand\ncontent=$contentBounds"
}
data class SurfaceSavedReports(val wide:String?=null,val compact:String?=null){
    fun withReport(layout:String,report:String)=when(layout){"wide"->copy(wide=report);"compact"->copy(compact=report);else->this}
    fun report()="全屏最近记录\n"+(wide?:"尚未记录")+"\n\n分屏最近记录\n"+(compact?:"尚未记录")
}
object SurfaceProbeDiagnostics{
    val state=MutableStateFlow(SurfaceProbeDiagnostic())
    val saved=MutableStateFlow(SurfaceSavedReports())
    private var loaded=false
    private val lastKeys=mutableMapOf<String,String>()
    private val lastTimes=mutableMapOf<String,Long>()
    @Synchronized fun load(context:Context){
        if(loaded)return
        val p=context.getSharedPreferences("motodash_aa_diagnostics",Context.MODE_PRIVATE)
        saved.value=SurfaceSavedReports(p.getString("wide",null),p.getString("compact",null))
        loaded=true
    }
    @Synchronized fun capture(context:Context,d:SurfaceProbeDiagnostic,now:Long){
        if(d.layout !in listOf("wide","compact")||d.stage!="绘制中"||d.frames<=0||d.visible=="—"||d.stable=="—")return
        load(context)
        saved.value=saved.value.withReport(d.layout,d.report())
        val key=listOf(d.width,d.height,d.dpi,d.visible,d.stable,d.page,d.navigation,d.rendered,d.extension,d.topBand,d.displayStatusBand,d.contentBounds).joinToString("|")
        if(lastKeys[d.layout]!=key||now-(lastTimes[d.layout]?:0)>=10000){
            lastKeys[d.layout]=key;lastTimes[d.layout]=now
            context.getSharedPreferences("motodash_aa_diagnostics",Context.MODE_PRIVATE).edit().putString(d.layout,d.report()).apply()
        }
    }
    @Synchronized fun flush(context:Context){
        load(context)
        val editor=context.getSharedPreferences("motodash_aa_diagnostics",Context.MODE_PRIVATE).edit()
        saved.value.wide?.let{editor.putString("wide",it)}
        saved.value.compact?.let{editor.putString("compact",it)}
        editor.apply()
    }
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
    private val animationController=SurfaceAnimationController()
    private var animationFrame:SurfaceAnimationFrame?=null
    private var animationInterval:Long?=null
    private var animationSampleAt=0L
    private val pages=SurfacePageController()
    private var scrolls=0;private var flings=0;private var taps=0
    private var pageEnabled=false
    private var touchArea:ProbeRect?=null
    private var lastThemeTap=Long.MIN_VALUE
    private fun advanceView(){
        if(!canSwitch())return
        val now=SystemClock.elapsedRealtime()
        if(lastThemeTap!=Long.MIN_VALUE&&now-lastThemeTap in 0..350)return
        lastThemeTap=now
        if(SurfaceViewOptions.advance(carContext,pages.page)){
            options=SurfaceOptions.read(carContext);publish("视图切换 · "+SurfaceViewOptions.current(carContext,pages.page).label);render()
        }
    }
    private fun canSwitch():Boolean{
        val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)
        return running&&surface?.isValid==true&&layout!=null&&touchArea==layout.bounds&&pages.available(layout.wide)
    }
    private fun changed(changed:Boolean){if(changed){syncNativeTab();publish("页面切换");render()}}
    private var hostDark=true
    private var themeMode="auto"
    private var options=SurfaceOptions()
    private var snapshotPack:String?=null
    private var snapshotChecked=0L
    private var snapshotWasLive=false
    private var offlineSnapshot:OfflineBattery?=null
    private var historyPack:String?=null
    private var historyChecked=Long.MIN_VALUE
    private var historyViews:SurfaceHistoryViews?=null
    private var latestAnimationRecord:SessionRecord?=null
    private var expandTop=true
    private fun surfaceGeometry()=SurfaceGeometry(width,height,dpi,visible,stable,hostApi,nativeTabs,expandTop)
    private var wallpaper:android.graphics.Bitmap?=null
    private var wallpaperRevision=Long.MIN_VALUE
    private var wallpaperDay:Boolean?=null
    private var lastPublish=0L
    private var animating=false
    private var idleSurface=false
    private var offlineSurface=false
    fun refreshHostTheme(){
        val dark=runCatching{carContext.isDarkMode}.getOrDefault(true)
        handler.post{hostDark=dark}
    }
    private val draw=object:Runnable{
        override fun run(){
            if(!running)return
            render()
            handler.postDelayed(this,animationInterval?:if(animating)33L else if(offlineSurface)400L else if(idleSurface)220L else 100L)
        }
    }
    private fun publish(stage:String){
        val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)
        val plan=surfaceGeometry().viewport()
        val d=SurfaceProbeDiagnostic(stage,width,height,dpi,
            visible?.toString()?:"—",stable?.toString()?:"—",layout?.bounds?.toString()?:"—",
            layout?.let{if(it.wide)"wide" else "compact"}?:"—",frames,errors,pages.page.label,pages.switches,scrolls,flings,taps,pageEnabled,hostApi,if(nativeTabs)"native-tabs" else "surface-tabs",layout?.topBand?.toString()?:"—",plan?.body?.toString()?:"—",plan?.mode?:"safe",plan?.statusBand?.toString()?:"—",plan?.content?.toString()?:"—")
        SurfaceProbeDiagnostics.state.value=d
        if(visible?.usable==true&&stable?.usable==true)SurfaceProbeDiagnostics.capture(carContext,d,SystemClock.elapsedRealtime())
    }
    private fun clearSurface(resetPage:Boolean=true){
        runCatching{surface?.release()}
        surface=null;if(resetPage){pages.reset();syncNativeTab()};pageEnabled=false;touchArea=null;telemetry.reset();animating=false;wallpaper?.recycle();wallpaper=null;wallpaperRevision=Long.MIN_VALUE;wallpaperDay=null
    }
    private fun rect(r:Rect)=ProbeRect(r.left,r.top,r.right,r.bottom)
    private val callback=object:SurfaceCallback{
        override fun onClick(x:Float,y:Float){handler.post{
            taps++
            val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)?:return@post
            val safe=touchArea?.takeIf{it==layout.bounds&&running&&surface?.isValid==true}?:return@post
            if(!nativeTabs&&layout.wide){
                val tab=SurfacePageLayout.tab(safe,dpi,x,y)
                if(tab!=null){if(pages.page==tab&&canSwitch())advanceView()
                    else changed(pages.click(tab,SystemClock.elapsedRealtime(),canSwitch()));return@post}
            }
            if(layout.wide&&pages.page==SurfacePage.DASH&&SurfaceThemeTap.contains(SurfaceThemeTap.core(safe,true,options.isCurve(true),dpi,nativeTabs),x,y))
                advanceView()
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
                SessionStore.load(carContext);ChargeBills.load(carContext);ChargeGrouping.load(carContext)
                AutoWake.carOpened(carContext,wakeToken)
                SurfaceProbeDiagnostics.load(carContext)
                refreshHostTheme()
                handler.post{running=true;publish("等待 Surface");handler.removeCallbacks(draw);handler.post(draw)}
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(callback)}
                    .onFailure{handler.post{errors++;publish("Surface 注册失败")}}
            }
            override fun onStop(owner:LifecycleOwner){
                AutoWake.carClosed(wakeToken)
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)}
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();SurfaceProbeDiagnostics.flush(carContext);publish("已离开 V${BuildConfig.VERSION_NAME}")}
            }
            override fun onDestroy(owner:LifecycleOwner){
                AutoWake.carClosed(wakeToken)
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();SurfaceProbeDiagnostics.flush(carContext);publish("V${BuildConfig.VERSION_NAME} 已关闭");worker.quitSafely()}
            }
        })
    }
    private fun icon(res:Int)=CarIcon.Builder(IconCompat.createWithResource(carContext,res)).build()
    private fun navigationTemplate():NavigationTemplate{
        // Required non-empty action strip: keep a compact icon only. Host owns placement.
        val status=Action.Builder().setIcon(icon(R.drawable.aa_status))
            .setOnClickListener{handler.post{
                val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)
                if(running&&surface?.isValid==true&&layout!=null&&touchArea==layout.bounds&&layout.wide)advanceView()
                else main.post{CarToast.makeText(carContext,MonitorService.data.value.status,CarToast.LENGTH_SHORT).show()}
            }}.build()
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
                val allowed=canSwitch()
                if(allowed&&pages.page==next){advanceView();return@post}
                val didChange=pages.click(next,SystemClock.elapsedRealtime(),allowed)
                if(didChange){lastThemeTap=SystemClock.elapsedRealtime();changed(true)} else if(allowed&&next!=pages.page)syncNativeTab(force=true)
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
                    val pack=AssetProjectionCache.carPack(d)
                    val live=UnifiedEnergy.live(d,pack,now)!=null
                    if(snapshotPack!=pack||snapshotWasLive!=live||!live&&now-snapshotChecked>=3000){
                        snapshotPack=pack;snapshotChecked=now;snapshotWasLive=live
                        offlineSnapshot=if(live)null else BatterySnapshotStore.read(carContext,pack)
                    }
                    val model=RangeLearningStore.prediction(carContext,AssetProjectionCache.rangeKey(pack),System.currentTimeMillis())
                    val raw=d.battery.takeIf{live}?:offlineSnapshot?.battery.takeIf{!live}
                    val rawAt=if(live)System.currentTimeMillis()-(now-d.batteryAt).coerceAtLeast(0L)else offlineSnapshot?.capturedAt
                    val selected=BatteryEngineStore.display(carContext,AssetProjectionCache.engineKey(pack),raw,rawAt,live)
                    val rows=SessionStore.state.value.rows
                    if(historyPack!=pack||historyChecked==Long.MIN_VALUE||now-historyChecked>=3000){
                        historyPack=pack;historyChecked=now
                        latestAnimationRecord=rows.asSequence().filter{it.pack==pack&&it.qualified}.maxWithOrNull(compareBy<SessionRecord>{it.end}.thenBy{it.start})
                        historyViews=pack?.takeIf{SessionStore.state.value.loaded}?.let{k->
                            SurfaceHistorySummary.summarize((listOfNotNull(d.tripLive,d.session)+rows).distinctBy{it.id},k,System.currentTimeMillis(),d.session?.id,ChargeBills.state.value,ChargeGrouping.state.value,raw.takeIf{live},rideOverride=AssetProjectionCache.current()?.rideRows(rows,d.tripLive))
                        }
                    }
                    val dash=BatteryEngineStore.load(carContext,AssetProjectionCache.engineKey(pack))
                    val renderDashboard=if(AssetCaptureRuntime.ENABLED&&pack==null)Dashboard(status="当前车辆未监控")else d
                    telemetry.update(WebDashboardSnapshot.sample(renderDashboard,now,rows,AssetBatteryPreferences.read(carContext,pack),allowEstimate=true,profile=model,offline=offlineSnapshot.takeIf{!live},pack=pack,selected=selected).copy(
                        dashRemaining=dash?.remaining.takeIf{live},dashSoc=dash?.soc.takeIf{live},dashConfidence=dash?.confidence?.label.takeIf{live},historyViews=historyViews,gtVehicleConnected=VehicleProbeService.state.value.connected),now)
                    animationFrame=animationController.project(renderDashboard,pack,raw.takeIf{live},selected,latestAnimationRecord,
                        SessionStore.state.value.loaded&&SessionStore.state.value.error==null,ChargeBills.state.value.keys,
                        SmartHomeMotion.valueOf(VehicleMotion.assess(now).state.name),now,System.currentTimeMillis(),SurfaceAnimationOptions.read(carContext))
                    animationSampleAt=now
                    options=SurfaceOptions.read(carContext)
                    val prefs=carContext.getSharedPreferences("motodash",Context.MODE_PRIVATE)
                    themeMode=prefs.getString("aa_surface_theme","auto")?:"auto"
                    expandTop=prefs.getBoolean("aa_expand_top_calibrated",true)
                }
                val day=when(themeMode){"day"->true;"night"->false;else->!hostDark}
                val revision=SurfaceWallpaper.revision(carContext,day)
                if(wallpaperRevision!=revision||wallpaperDay!=day){
                    wallpaper?.recycle();wallpaper=SurfaceWallpaper.load(carContext,day)
                    wallpaperRevision=revision;wallpaperDay=day
                }
                telemetry.frame(now)?.let{frame->
                    offlineSurface=frame.snapshot.speed==null&&frame.snapshot.power==null
                    idleSurface=!offlineSurface&&(frame.snapshot.speed?:0.0)<1.0&&kotlin.math.abs(frame.snapshot.power?:0.0)<.10
                    animating=frame.animating||(!offlineSurface&&options.theme==SurfaceView.GT&&options.gtAccentMode==1&&now%5000L<1000L)
                    touchArea=safe
                    pageEnabled=pages.available(layout.wide)
                    // Native tabs retain the selected full-screen page while compact
                    // draws DASH. Avoid a template update on every split/expand transition.
                    if(!nativeTabs)pages.enforce(pageEnabled)
                    if(pageEnabled)syncNativeTab()
                    val viewport=surfaceGeometry().viewport(canvas.width,canvas.height)
                    if(viewport!=null){
                        val art=animationFrame?.takeIf{(!viewport.wide||pages.page==SurfacePage.DASH)&&frame.snapshot.state!="warning"&&frame.snapshot.state!="protection"&&frame.snapshot.speed?.let{v->v<2}!=false&&!MonitorService.data.value.recording&&MonitorService.data.value.tripLive==null&&(!it.isCharge||it.scene!=SurfaceAnimationScene.CHARGING||frame.snapshot.power!=null)}?.let{it.copy(phaseMs=it.phaseMs+(now-animationSampleAt).coerceIn(0,200))}
                        animationInterval=art?.let{if(it.movingArt)it.options.rate.interval else 400L}
                        renderer.draw(canvas,viewport.body,viewport.wide,frame,day,options,wallpaper.takeIf{art==null||art.options.wallpaper},pages.page,viewport.dpi,pageEnabled,viewport.nativeTabs,viewport.statusBand,viewport.safe,(if(AssetCaptureRuntime.ENABLED&&AssetProjectionCache.carPack(MonitorService.data.value)==null)emptyList()else MonitorService.data.value.extendedHistory),now,view=SurfaceViewOptions.current(carContext,pages.page),animation=art)
                        painted=true
                    }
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


