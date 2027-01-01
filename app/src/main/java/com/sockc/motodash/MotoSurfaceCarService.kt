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
    private var creation=0L
    private var validatorAt:Long?=null
    override fun onCreate(){
        super.onCreate()
        creation=SystemClock.elapsedRealtime()
        SurfaceProbeDiagnostics.state.value=SurfaceProbeDiagnostic(stage="CarAppService 已创建",trace=SurfaceLifecycleTrace(serviceAt=creation))
    }
    override fun createHostValidator():HostValidator{
        val trace=SurfaceLifecycleTrace(serviceAt=creation.takeIf{it>0})
        return try{
            val validator=HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
            validatorAt=SystemClock.elapsedRealtime()
            SurfaceProbeDiagnostics.state.value=SurfaceProbeDiagnostic(stage="宿主验证器已建立",trace=trace.copy(validatorAt=validatorAt,hostState="WAITING_FOR_SESSION"))
            validator
        }catch(e:Exception){
            val failed=SurfaceProbeDiagnostic(stage="宿主验证器建立失败",trace=trace.copy(hostState="VALIDATOR_ERROR",lastFailure="validator: "+e.javaClass.simpleName))
            SurfaceProbeDiagnostics.state.value=failed
            runCatching{SurfaceProbeDiagnostics.captureFailure(this,failed)}
            throw e
        }
    }
    override fun onCreateSession():Session {
        val trace=SurfaceLifecycleTrace(serviceAt=creation.takeIf{it>0},validatorAt=validatorAt,hostState=if(validatorAt!=null)"SESSION_REQUESTED_AFTER_VALIDATOR" else "SESSION_REQUESTED",sessionAt=SystemClock.elapsedRealtime())
        SurfaceProbeDiagnostics.state.value=SurfaceProbeDiagnostic(stage="Session 已创建",trace=trace)
        return object:Session(){
            // The animation controller is lazy and session-scoped, never constructed
            // by CarAppService/Session creation or by a new/recreated Surface.
            private val artSession=SurfaceAnimationSession()
            private var screen:SurfaceProbeScreen?=null
            override fun onCreateScreen(intent:Intent):Screen {
                return try{
                    SurfaceProbeScreen(carContext,trace.copy(screenAt=SystemClock.elapsedRealtime()),artSession).also{
                        screen=it
                        SurfaceProbeDiagnostics.state.value=SurfaceProbeDiagnostic(stage="Screen 已建立",trace=trace.copy(screenAt=SystemClock.elapsedRealtime()))
                    }
                }catch(e:Exception){
                    val failed=SurfaceProbeDiagnostic(stage="Screen 初始化失败",trace=trace.copy(lastFailure="screen: "+e.javaClass.simpleName))
                    SurfaceProbeDiagnostics.state.value=failed
                    runCatching{SurfaceProbeDiagnostics.captureFailure(carContext,failed)}
                    throw e
                }
            }
            override fun onCarConfigurationChanged(newConfiguration:Configuration){screen?.refreshHostTheme()}
        }
    }
}
/** Host acceptance is only observable as a subsequent session request. A rejected/no-call
 * host cannot be inferred from surface=0x0, and is not mislabeled as an animation fault. */
data class SurfaceLifecycleTrace(
    val serviceAt:Long?=null,val validatorAt:Long?=null,val hostState:String="UNOBSERVED",
    val sessionAt:Long?=null,val screenAt:Long?=null,val registrationAt:Long?=null,
    val surfaceAt:Long?=null,val layoutAt:Long?=null,val normalFirstAt:Long?=null,
    val animationInitAt:Long?=null,val animationFirstAt:Long?=null,
    val animationScene:String="—",val animationTheme:String="—",val animationFps:Double?=null,
    val lastFailure:String?=null,val fallbackReason:String?=null,
    val sampleMs:Long?=null,val lockMs:Long?=null,val paintMs:Long?=null,val postMs:Long?=null,val projectMs:Long?=null
){
    fun report():String{
        fun stamp(v:Long?)=v?.toString()?:"—"
        fun delta(a:Long?,b:Long?)=if(a!=null&&b!=null&&b>=a)(b-a).toString() else "—"
        return "serviceAt=${stamp(serviceAt)} validatorAt=${stamp(validatorAt)} host=$hostState sessionAt=${stamp(sessionAt)} screenAt=${stamp(screenAt)}"+
            "\nsurfaceRegistrationAt=${stamp(registrationAt)} surfaceAt=${stamp(surfaceAt)} layoutAt=${stamp(layoutAt)} firstNormalAt=${stamp(normalFirstAt)} normalFromSurfaceMs=${delta(surfaceAt,normalFirstAt)} normalFromLayoutMs=${delta(layoutAt,normalFirstAt)}"+
            "\nanimationInitAt=${stamp(animationInitAt)} animationFirstAt=${stamp(animationFirstAt)} animationInitToFrameMs=${delta(animationInitAt,animationFirstAt)} scene=$animationScene theme=$animationTheme fps=${animationFps?.let{String.format(java.util.Locale.ROOT,"%.1f",it)}?:"—"}"+
            "\nsampleMs=${stamp(sampleMs)} canvasLockMs=${stamp(lockMs)} drawMs=${stamp(paintMs)} canvasPostMs=${stamp(postMs)} animationProjectMs=${stamp(projectMs)}"+
            "\nlastFailure=${lastFailure?:"—"} fallback=${fallbackReason?:"—"}"
    }
}
private class SurfaceAnimationSession{
    private var firstNormalAt:Long?=null
    private var bootSuppressed=false
    val controller by lazy{SurfaceAnimationController()}
    @Synchronized fun normalPosted(now:Long){if(firstNormalAt==null)firstNormalAt=now}
    @Synchronized fun noAnimation(){bootSuppressed=true}
    @Synchronized fun allowBoot(now:Long)=!bootSuppressed&&firstNormalAt?.let{now-it in 0..10_000L}==true
}
data class SurfaceProbeDiagnostic(
    val stage:String="未打开 V${BuildConfig.VERSION_NAME}",val width:Int=0,val height:Int=0,val dpi:Int=0,
    val visible:String="—",val stable:String="—",val area:String="—",val layout:String="—",
    val frames:Long=0,val errors:Int=0,val page:String="仪表",val switches:Int=0,val scrolls:Int=0,val flings:Int=0,val taps:Int=0,val enabled:Boolean=false,val hostApi:Int=0,val navigation:String="—",val topBand:String="—",val rendered:String="—",val extension:String="safe",val displayStatusBand:String="—",val contentBounds:String="—",val trace:SurfaceLifecycleTrace=SurfaceLifecycleTrace()
){
    fun report()="MotoDash Android Auto Surface V${BuildConfig.VERSION_NAME}\nstage=$stage surface=${width}x$height dpi=$dpi\nvisible=$visible stable=$stable\narea=$area layout=$layout frames=$frames errors=$errors\npage=$page switches=$switches scrolls=$scrolls flings=$flings taps=$taps enabled=$enabled\nhostApi=$hostApi navigation=$navigation\ntopBand=$topBand\nrendered=$rendered extension=$extension statusBand=$displayStatusBand\ncontent=$contentBounds\n"+trace.report()
}
data class SurfaceSavedReports(val wide:String?=null,val compact:String?=null,val wideFailure:String?=null,val compactFailure:String?=null,val unknownFailure:String?=null){
    fun withReport(layout:String,report:String)=when(layout){"wide"->copy(wide=report);"compact"->copy(compact=report);else->this}
    fun withFailure(layout:String,report:String)=when(layout){"wide"->copy(wideFailure=report);"compact"->copy(compactFailure=report);else->copy(unknownFailure=report)}
    fun report()="全屏最近成功记录\n"+(wide?:"尚未记录")+"\n\n全屏最近失败\n"+(wideFailure?:"尚未记录")+"\n\n分屏最近成功记录\n"+(compact?:"尚未记录")+"\n\n分屏最近失败\n"+(compactFailure?:"尚未记录")+"\n\n未确定布局失败\n"+(unknownFailure?:"尚未记录")
}
object SurfaceProbeDiagnostics{
    val state=MutableStateFlow(SurfaceProbeDiagnostic())
    val saved=MutableStateFlow(SurfaceSavedReports())
    private var loaded=false
    private val lastKeys=mutableMapOf<String,String>()
    private val lastTimes=mutableMapOf<String,Long>()
    private val animationObservation=SurfaceAnimationObservedCounter()
    @Synchronized fun animationCounts():Pair<Long,Long> = animationObservation.counts()
    @Synchronized fun load(context:Context){
        if(loaded)return
        val p=context.getSharedPreferences("motodash_aa_diagnostics",Context.MODE_PRIVATE)
        saved.value=SurfaceSavedReports(p.getString("wide",null),p.getString("compact",null),p.getString("wide_failure",null),p.getString("compact_failure",null),p.getString("unknown_failure",null))
        loaded=true
    }
    @Synchronized fun capture(context:Context,d:SurfaceProbeDiagnostic,now:Long){
        animationObservation.observe(d.trace)
        if(d.layout !in listOf("wide","compact")||d.stage!="绘制中"||d.frames<=0||d.trace.normalFirstAt==null||d.visible=="—"||d.stable=="—")return
        load(context)
        saved.value=saved.value.withReport(d.layout,d.report())
        val key=listOf(d.width,d.height,d.dpi,d.visible,d.stable,d.page,d.navigation,d.rendered,d.extension,d.topBand,d.displayStatusBand,d.contentBounds,d.trace.animationScene,d.trace.animationTheme,d.trace.fallbackReason).joinToString("|")
        if(lastKeys[d.layout]!=key||now-(lastTimes[d.layout]?:0)>=10000){
            lastKeys[d.layout]=key;lastTimes[d.layout]=now
            context.getSharedPreferences("motodash_aa_diagnostics",Context.MODE_PRIVATE).edit().putString(d.layout,d.report()).apply()
        }
    }
    @Synchronized fun captureFailure(context:Context,d:SurfaceProbeDiagnostic){
        animationObservation.observe(d.trace)
        load(context)
        val key=when(d.layout){"wide"->"wide_failure";"compact"->"compact_failure";else->"unknown_failure"}
        saved.value=saved.value.withFailure(d.layout,d.report())
        val now=SystemClock.elapsedRealtime()
        val failureKey=listOf(d.stage,d.width,d.height,d.trace.lastFailure,d.trace.fallbackReason).joinToString("|")
        if(lastKeys[key]!=failureKey||now-(lastTimes[key]?:0)>=10000){
            lastKeys[key]=failureKey;lastTimes[key]=now
            context.getSharedPreferences("motodash_aa_diagnostics",Context.MODE_PRIVATE).edit().putString(key,d.report()).apply()
        }
    }
    @Synchronized fun flush(context:Context){
        load(context)
        val editor=context.getSharedPreferences("motodash_aa_diagnostics",Context.MODE_PRIVATE).edit()
        saved.value.wide?.let{editor.putString("wide",it)}
        saved.value.compact?.let{editor.putString("compact",it)}
        saved.value.wideFailure?.let{editor.putString("wide_failure",it)}
        saved.value.compactFailure?.let{editor.putString("compact_failure",it)}
        saved.value.unknownFailure?.let{editor.putString("unknown_failure",it)}
        editor.apply()
    }
}

private class SurfaceProbeScreen(context:CarContext,initialTrace:SurfaceLifecycleTrace,private val animationSession:SurfaceAnimationSession):Screen(context){
    @Volatile private var trace=initialTrace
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
    private var renderer=SurfaceDashboardRenderer()
    private val worker=HandlerThread("MotoDash-Surface").apply{start()}
    private val handler=Handler(worker.looper)
    private var running=false
    private val callbackEpoch=SurfaceCallbackEpoch()
    private var workerEpoch=0L
    private fun current(epoch:Long)=callbackEpoch.accepts(epoch,workerEpoch,running)
    private var surface:Surface?=null
    private var width=0;private var height=0;private var dpi=0
    private var visible:ProbeRect?=null;private var stable:ProbeRect?=null
    private var frames=0L;private var errors=0
    private val telemetry=SurfaceTelemetry()
    private val animationGate=SurfaceAnimationRenderGate()
    private val artWork=SurfaceAnimationWorkGate()
    private var artExecutor:java.util.concurrent.ExecutorService?=null
    private var artRequestedOptions:SurfaceAnimationOptions?=null
    private var artRequestedPack:String?=null
    private var artRequestedViewport:SurfaceViewport?=null
    private val fxSpriteCache=SurfaceFxSpriteCache()
    private val fxBudget=SurfaceFxFrameBudget()
    private var artLastRequestAt:Long?=null
    private var pendingArtFailure=false
    private var animationPostAt:Long?=null
    private var animationPostKey:String?=null
    private var lastLayoutWide:Boolean?=null
    private fun clearArt(){artWork.invalidate();artRequestedViewport=null;fxBudget.reset();artLastRequestAt=null;animationFrame=null;animationInterval=null;animationPostAt=null;animationPostKey=null;trace=trace.copy(animationScene="—",animationTheme="—",animationFps=null)}
    private fun optionalFailure(phase:String,t:Throwable){
        // Resource/class linkage failures and animation OOM are recoverable here;
        // do not swallow fatal VM/thread termination.
        if(t !is Exception&&t !is LinkageError&&t !is OutOfMemoryError)throw t
        val reason="$phase: "+t.javaClass.simpleName
        animationGate.fail(reason);clearArt();errors++
        trace=trace.copy(lastFailure=reason,fallbackReason=reason,animationScene="—",animationTheme="—",animationFps=null)
        pendingArtFailure=true
    }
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
        return current(workerEpoch)&&surface?.isValid==true&&layout!=null&&touchArea==layout.bounds&&pages.available(layout.wide)
    }
    private fun changed(changed:Boolean){if(changed){if(pages.page!=SurfacePage.DASH)clearArt();syncNativeTab();publish("页面切换");render()}}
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
            if(!current(workerEpoch))return
            render()
            handler.postDelayed(this,animationInterval?:if(animating)33L else if(offlineSurface)400L else if(idleSurface)220L else 100L)
        }
    }
    private fun publish(stage:String,failure:Boolean=false){
        val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)
        val plan=surfaceGeometry().viewport()
        val d=SurfaceProbeDiagnostic(stage,width,height,dpi,
            visible?.toString()?:"—",stable?.toString()?:"—",layout?.bounds?.toString()?:"—",
            layout?.let{if(it.wide)"wide" else "compact"}?:"—",frames,errors,pages.page.label,pages.switches,scrolls,flings,taps,pageEnabled,hostApi,if(nativeTabs)"native-tabs" else "surface-tabs",layout?.topBand?.toString()?:"—",plan?.body?.toString()?:"—",plan?.mode?:"safe",plan?.statusBand?.toString()?:"—",plan?.content?.toString()?:"—",trace)
        SurfaceProbeDiagnostics.state.value=d
        runCatching{
            if(failure)SurfaceProbeDiagnostics.captureFailure(carContext,d)
            else if(visible?.usable==true&&stable?.usable==true)SurfaceProbeDiagnostics.capture(carContext,d,SystemClock.elapsedRealtime())
        }
    }
    private fun clearSurface(resetPage:Boolean=true){
        runCatching{surface?.release()}
        surface=null;lastLayoutWide=null;animationGate.reset();clearArt();artRequestedOptions=null;artRequestedPack=null;trace=trace.copy(surfaceAt=null,layoutAt=null,normalFirstAt=null,animationInitAt=null,animationFirstAt=null,animationScene="—",animationTheme="—",animationFps=null,fallbackReason=null);if(resetPage){pages.reset();syncNativeTab()};pageEnabled=false;touchArea=null;telemetry.reset();animating=false;runCatching{wallpaper?.recycle()};wallpaper=null;wallpaperRevision=Long.MIN_VALUE;wallpaperDay=null
    }
    private fun rect(r:Rect)=ProbeRect(r.left,r.top,r.right,r.bottom)
    private fun callback(epoch:Long)=object:SurfaceCallback{
        override fun onClick(x:Float,y:Float){handler.post{
            if(!current(epoch))return@post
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
            if(!current(epoch))return@post
            scrolls++
            changed(pages.scroll(distanceX,distanceY,SystemClock.elapsedRealtime(),(56f*dpi.coerceAtLeast(120)/160f),canSwitch()))
        }}
        override fun onFling(velocityX:Float,velocityY:Float){handler.post{
            if(!current(epoch))return@post
            flings++
            changed(pages.fling(velocityX,velocityY,SystemClock.elapsedRealtime(),(320f*dpi.coerceAtLeast(120)/160f),canSwitch()))
        }}
        override fun onSurfaceAvailable(surfaceContainer:SurfaceContainer){
            val next=surfaceContainer.surface
            val w=surfaceContainer.width;val h=surfaceContainer.height;val density=surfaceContainer.dpi
            if(!handler.post{
                if(!current(epoch)){if(next!==surface)runCatching{next?.release()};return@post}
                val changed=surface!==next||width!=w||height!=h||dpi!=density
                if(surface!==next)clearSurface(resetPage=!nativeTabs)
                if(changed){visible=null;stable=null;lastLayoutWide=null;animationGate.reset();clearArt();telemetry.reset();trace=trace.copy(surfaceAt=SystemClock.elapsedRealtime(),layoutAt=SystemClock.elapsedRealtime(),normalFirstAt=null,animationInitAt=null,animationFirstAt=null,animationScene="—",animationTheme="—",animationFps=null,fallbackReason=null)}
                surface=next;width=w;height=h;dpi=density
                publish("已获得 Surface")
                render()
            })runCatching{next?.release()}
        }
        override fun onSurfaceDestroyed(surfaceContainer:SurfaceContainer){
            val destroyed=surfaceContainer.surface
            if(!handler.post{
                if(!current(epoch)){if(destroyed!==surface)runCatching{destroyed?.release()};return@post}
                val previous=surface
                clearSurface(resetPage=!nativeTabs)
                if(destroyed!==previous)runCatching{destroyed?.release()}
                publish("Surface 已销毁")
            })runCatching{destroyed?.release()}
        }
        override fun onVisibleAreaChanged(visibleArea:Rect){
            val r=rect(visibleArea);handler.post{if(current(epoch)){visible=r;publish("区域更新");render()}}
        }
        override fun onStableAreaChanged(stableArea:Rect){
            val r=rect(stableArea);handler.post{if(current(epoch)){stable=r;publish("区域更新");render()}}
        }
    }
    init{
        lifecycle.addObserver(object:DefaultLifecycleObserver{
            override fun onStart(owner:LifecycleOwner){
                SessionStore.load(carContext);ChargeBills.load(carContext);ChargeGrouping.load(carContext)
                AutoWake.carOpened(carContext,wakeToken)
                SurfaceProbeDiagnostics.load(carContext)
                refreshHostTheme()
                val epoch=callbackEpoch.next()
                handler.post{workerEpoch=epoch;running=true;publish("等待 Surface");handler.removeCallbacks(draw);handler.post(draw)}
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(callback(epoch))}
                    .onSuccess{handler.post{if(current(epoch)){trace=trace.copy(registrationAt=SystemClock.elapsedRealtime());publish("Surface 注册成功")}}}
                    .onFailure{e->handler.post{if(current(epoch)){errors++;trace=trace.copy(lastFailure="registration: "+e.javaClass.simpleName);publish("Surface 注册失败",failure=true)}}}
            }
            override fun onStop(owner:LifecycleOwner){
                // Invalidate old callback before unregistering. A late Binder callback
                // from a stopped registration must not destroy a newly acquired Surface.
                callbackEpoch.next()
                AutoWake.carClosed(wakeToken)
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)}
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();runCatching{SurfaceProbeDiagnostics.flush(carContext)};publish("已离开 V${BuildConfig.VERSION_NAME}")}
            }
            override fun onDestroy(owner:LifecycleOwner){
                callbackEpoch.next()
                AutoWake.carClosed(wakeToken)
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)}
                main.removeCallbacksAndMessages(null)
                if(!handler.post{
                    try{
                        running=false;handler.removeCallbacks(draw);clearSurface(resetPage=false)
                        runCatching{SurfaceProbeDiagnostics.flush(carContext)}
                        publish("V${BuildConfig.VERSION_NAME} 已关闭")
                    }finally{
                        artExecutor?.shutdownNow();artExecutor=null
                        // Do not discard due callback messages containing retained
                        // Surface references: stale callbacks release them on this worker.
                        worker.quitSafely()
                    }
                })worker.quitSafely()
            }
        })
    }
    private fun icon(res:Int)=CarIcon.Builder(IconCompat.createWithResource(carContext,res)).build()
    private fun navigationTemplate():NavigationTemplate{
        // Required non-empty action strip: keep a compact icon only. Host owns placement.
        val status=Action.Builder().setIcon(icon(R.drawable.aa_status))
            .setOnClickListener{handler.post{
                if(!current(workerEpoch))return@post
                val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)
                if(current(workerEpoch)&&surface?.isValid==true&&layout!=null&&touchArea==layout.bounds&&layout.wide)advanceView()
                else main.post{if(lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))CarToast.makeText(carContext,MonitorService.data.value.status,CarToast.LENGTH_SHORT).show()}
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
    /** One optional background job, never a queue or a wait on the Surface worker.
     * The request carries immutable snapshots; results from old layouts are discarded. */
    private fun queueAnimation(d:Dashboard,pack:String?,raw:Battery?,selected:BatteryDisplay?,rows:List<SessionRecord>,now:Long){
        if(!animationGate.readyAt(now))return
        try{
            val opts=SurfaceAnimationOptions.read(carContext)
            if(!opts.boot&&!opts.standby&&!opts.charge){if(artRequestedViewport!=null)clearArt();animationSession.noAnimation();return}
            val viewport=surfaceGeometry().viewport()?:return
            if(viewport.wide&&pages.page!=SurfacePage.DASH){if(artRequestedViewport!=null)clearArt();return}
            val motion=SmartHomeMotion.valueOf(VehicleMotion.assess(now).state.name)
            if(d.recording||d.tripLive!=null||motion in setOf(SmartHomeMotion.MOVING,SmartHomeMotion.POSSIBLE_MOVING)){
                if(artRequestedViewport!=null)clearArt()
                animationSession.controller.noteRide()
                return
            }
            if(opts!=artRequestedOptions||pack!=artRequestedPack||viewport!=artRequestedViewport){
                clearArt();artRequestedOptions=opts;artRequestedPack=pack;artRequestedViewport=viewport
            }
            if(artWork.overdue(now)){
                optionalFailure("animation project timeout",IllegalStateException("optional worker deadline"))
                return
            }
            if(artLastRequestAt?.let{now-it<250L}==true)return
            val wall=System.currentTimeMillis()
            val loaded=SessionStore.state.value.let{it.loaded&&it.error==null}
            val billed=ChargeBills.state.value.keys.toSet()
            val boot=animationSession.allowBoot(now)
            val epoch=workerEpoch
            val executor=artExecutor?:java.util.concurrent.Executors.newSingleThreadExecutor{r->Thread(r,"MotoDash-AA-Art").also{it.priority=Thread.MIN_PRIORITY}}.also{artExecutor=it}
            val ticket=artWork.begin(now)?:return
            artLastRequestAt=now
            if(trace.animationInitAt==null)trace=trace.copy(animationInitAt=now)
            try{
                executor.execute{
                    val began=SystemClock.elapsedRealtime()
                    val result=runCatching{
                        val latest=if(opts.charge)rows.asSequence().filter{it.pack==pack&&it.qualified}.maxWithOrNull(compareBy<SessionRecord>{it.end}.thenBy{it.start})else null
                        val projected=animationSession.controller.project(d,pack,raw,selected,latest,loaded,billed,motion,now,wall,opts,boot)
                        if(projected?.fxArt==true){
                            val vehicle=if(projected.isCharge)SurfaceFxRingLayout.fromViewport(viewport)?.vehicle
                                else SurfaceFxStandbyLayout.fromViewport(viewport)?.vehicle
                            if(vehicle!=null)projected.copy(ringVehicle=fxSpriteCache.prepare(carContext,vehicle))else projected
                        }else projected
                    }
                    val cost=SystemClock.elapsedRealtime()-began
                    handler.post{
                        if(!artWork.complete(ticket)||!current(epoch)||!animationGate.readyAt(SystemClock.elapsedRealtime()))return@post
                        trace=trace.copy(projectMs=cost)
                        result.fold({frame->
                            if(cost>SurfaceAnimationWorkGate.DEADLINE_MS)optionalFailure("animation project timeout",IllegalStateException("optional worker deadline"))
                            else if(SystemClock.elapsedRealtime()-now<=SurfaceAnimationWorkGate.DEADLINE_MS){animationFrame=frame;animationSampleAt=now}
                        },{optionalFailure("animation init/project",it)})
                    }
                }
            }catch(t:Throwable){artWork.complete(ticket);throw t}
        }catch(t:Throwable){optionalFailure("animation dispatch",t)}
    }

    private fun render(){
        if(!current(workerEpoch))return
        val s=surface?:return
        if(!s.isValid)return
        val layout=SurfaceProbeLayout.calculate(width,height,dpi,visible,stable)?:return
        if(lastLayoutWide!=null&&lastLayoutWide!=layout.wide){
            // Host can collapse/expand without providing a new Surface. The first
            // frame in the new layout is plain, but the session boot is not replayed.
            animationGate.reset();clearArt();telemetry.reset()
            trace=trace.copy(layoutAt=SystemClock.elapsedRealtime(),normalFirstAt=null,animationInitAt=null,animationFirstAt=null,fallbackReason=null)
        }
        lastLayoutWide=layout.wide
        if(artRequestedViewport!=null){
            val state=MonitorService.data.value
            val moving=state.recording||state.tripLive!=null||VehicleMotion.assess(SystemClock.elapsedRealtime()).state.name in setOf("MOVING","POSSIBLE_MOVING")
            if(moving||layout.wide&&pages.page!=SurfacePage.DASH){
                if(moving)animationSession.controller.noteRide()
                clearArt()
            }
        }
        var c:Canvas?=null;var painted=false;var postedArt:SurfaceAnimationFrame?=null
        var drawStart:Long?=null
        var plainFailed=false
        try{
                val now=SystemClock.elapsedRealtime()
                if(telemetry.needsSample(now)){
                    val d=MonitorService.data.value
                    val pack=AssetProjectionCache.carPack(d)
                    val live=UnifiedEnergy.live(d,pack,now)!=null
                    if(snapshotPack!=pack||snapshotWasLive!=live||offlineSnapshot?.battery?.family?.let{it!=d.bmsFamily}==true||!live&&now-snapshotChecked>=3000){
                        snapshotPack=pack;snapshotChecked=now;snapshotWasLive=live
                        offlineSnapshot=if(live)null else BatterySnapshotStore.read(carContext,pack,d.bmsFamily)
                    }
                    val model=RangeLearningStore.prediction(carContext,AssetProjectionCache.rangeKey(pack),System.currentTimeMillis())
                    val raw=d.battery.takeIf{live}?:offlineSnapshot?.battery.takeIf{!live}
                    val rawAt=if(live)System.currentTimeMillis()-(now-d.batteryAt).coerceAtLeast(0L)else offlineSnapshot?.capturedAt
                    val selected=BatteryEngineStore.display(carContext,AssetProjectionCache.engineKey(pack),raw,rawAt,live)
                    val rows=SessionStore.state.value.rows
                    if(historyPack!=pack||historyChecked==Long.MIN_VALUE||now-historyChecked>=3000){
                        historyPack=pack;historyChecked=now
                        historyViews=pack?.takeIf{SessionStore.state.value.loaded}?.let{k->
                            SurfaceHistorySummary.summarize((listOfNotNull(d.tripLive,d.session)+rows).distinctBy{it.id},k,System.currentTimeMillis(),d.session?.id,ChargeBills.state.value,ChargeGrouping.state.value,raw.takeIf{live},rideOverride=AssetProjectionCache.current()?.rideRows(rows,d.tripLive))
                        }
                    }
                    val dash=BatteryEngineStore.load(carContext,AssetProjectionCache.engineKey(pack))
                    val renderDashboard=if(AssetCaptureRuntime.ENABLED&&pack==null)Dashboard(status="当前车辆未监控")else d
                    telemetry.update(WebDashboardSnapshot.sample(renderDashboard,now,rows,AssetBatteryPreferences.read(carContext,pack),allowEstimate=true,profile=model,offline=offlineSnapshot.takeIf{!live},pack=pack,selected=selected).copy(
                        dashRemaining=dash?.remaining.takeIf{live},dashSoc=dash?.soc.takeIf{live},dashConfidence=dash?.confidence?.label.takeIf{live},historyViews=historyViews,gtVehicleConnected=VehicleProbeService.state.value.connected),now)
                    options=SurfaceOptions.read(carContext)
                    val prefs=carContext.getSharedPreferences("motodash",Context.MODE_PRIVATE)
                    themeMode=prefs.getString("aa_surface_theme","auto")?:"auto"
                    expandTop=prefs.getBoolean("aa_expand_top_calibrated",true)
                    queueAnimation(renderDashboard,pack,raw.takeIf{live},selected,rows,now)
                }
                val day=when(themeMode){"day"->true;"night"->false;else->!hostDark}
                val revision=SurfaceWallpaper.revision(carContext,day)
                if(wallpaperRevision!=revision||wallpaperDay!=day){
                    runCatching{wallpaper?.recycle()};wallpaper=null;wallpaper=SurfaceWallpaper.load(carContext,day)
                    wallpaperRevision=revision;wallpaperDay=day
                }
                trace=trace.copy(sampleMs=SystemClock.elapsedRealtime()-now)
                if(!current(workerEpoch)||surface!==s||!s.isValid)return
                val lockStart=SystemClock.elapsedRealtime()
                val canvas=s.lockCanvas(null);c=canvas
                trace=trace.copy(lockMs=SystemClock.elapsedRealtime()-lockStart)
                drawStart=SystemClock.elapsedRealtime()
                val safe=layout.bounds.intersect(ProbeRect(0,0,canvas.width,canvas.height))
                if(safe.usable)telemetry.frame(now)?.let{frame->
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
                        // Always draw and successfully submit a plain dashboard before even
                        // considering animation on this physical surface/layout generation.
                        val art=try{
                            val artNow=SystemClock.elapsedRealtime()
                            val currentMotion=animationFrame?.let{VehicleMotion.assess(artNow).state.name}
                            animationFrame?.takeIf{artRequestedViewport==viewport&&animationGate.readyAt(artNow)&&artNow-animationSampleAt in 0..SurfaceAnimationWorkGate.DEADLINE_MS&&artRequestedPack==snapshotPack&&(!viewport.wide||pages.page==SurfacePage.DASH)&&
                            frame.snapshot.state!="warning"&&frame.snapshot.state!="protection"&&frame.snapshot.speed?.let{v->v<2}!=false&&
                            !MonitorService.data.value.recording&&MonitorService.data.value.tripLive==null&&
                            currentMotion !in setOf("MOVING","POSSIBLE_MOVING")&&
                            (it.isCharge||currentMotion=="STATIONARY"&&frame.snapshot.power!=null)
                        }?.let{
                            val a=it.copy(phaseMs=it.phaseMs+(artNow-animationSampleAt).coerceIn(0,400))
                            val missing=frame.snapshot.power==null
                            val fxConflict=a.isCharge&&a.options.chargeTheme==ChargeAnimationTheme.RING&&a.scene==SurfaceAnimationScene.CHARGING&&
                                (frame.snapshot.power?.let{it.isFinite()&&it<0}!=true||frame.snapshot.current?.let{it.isFinite()&&it<0}!=true)
                            if(a.isCharge&&((missing&&a.scene!=SurfaceAnimationScene.COMPLETE)||fxConflict))
                                a.copy(scene=SurfaceAnimationScene.AWAITING,liveData=a.liveData&&!missing,etaMinutes=null,finishWall=null,etaSource=null)
                            else a.takeUnless{a.scene==SurfaceAnimationScene.COMPLETE&&missing}
                            }
                        }catch(t:Throwable){optionalFailure("animation admission",t);null}
                        animationInterval=art?.let{if(!it.movingArt)400L else if(it.fxArt)
                            fxBudget.interval(it.options.rate,viewport.wide)else it.options.rate.interval}
                        fun paint(a:SurfaceAnimationFrame?){
                            renderer.draw(canvas,viewport.body,viewport.wide,frame,day,options,wallpaper.takeIf{a==null||a.options.wallpaper},pages.page,viewport.dpi,pageEnabled,viewport.nativeTabs,viewport.statusBand,viewport.safe,(if(AssetCaptureRuntime.ENABLED&&AssetProjectionCache.carPack(MonitorService.data.value)==null)emptyList()else MonitorService.data.value.extendedHistory),now,view=SurfaceViewOptions.current(carContext,pages.page),animation=a)
                        }
                        val save=canvas.saveCount
                        val enhanced=art?.let{a->{paint(a)}}
                        val didEnhance=animationGate.render(enhanced,{paint(null)}){t->
                            optionalFailure("animation draw",t)
                            canvas.restoreToCount(save)
                            // Fresh plain renderer state, full background overwrite:
                            // a partial enhanced frame must not be posted as success.
                            renderer=SurfaceDashboardRenderer()
                        }
                        if(didEnhance)postedArt=art
                        painted=true
                    }
                }
        }catch(e:Exception){errors++;trace=trace.copy(lastFailure="plain draw: "+e.javaClass.simpleName);plainFailed=true}
        finally{
            c?.let{
                try{
                    val postStart=SystemClock.elapsedRealtime()
                    val drawCost=drawStart?.let{start->postStart-start}
                    s.unlockCanvasAndPost(it)
                    trace=trace.copy(paintMs=drawCost,postMs=SystemClock.elapsedRealtime()-postStart)
                    if(postedArt!=null&&drawCost!=null&&drawCost>250L){frames++;optionalFailure("animation draw timeout",IllegalStateException("slow enhanced frame"));painted=false}
                    if(painted){
                        frames++;val now=SystemClock.elapsedRealtime()
                        var important=false
                        val a=postedArt
                        if(a==null){
                            if(!animationGate.normalPosted){
                                animationSession.normalPosted(now)
                                trace=trace.copy(normalFirstAt=now);important=true
                            }
                            animationGate.normalPostSucceeded(now)
                            if(animationPostKey!=null){animationPostKey=null;animationPostAt=null;trace=trace.copy(animationScene="—",animationTheme="—",animationFps=null);important=true}
                        }else{
                            val theme=if(a.isCharge)a.options.chargeTheme.name else a.options.standbyTheme.name
                            val key=a.scene.name+"|"+theme
                            val prior=animationPostAt
                            val fps=if(animationPostKey==key&&prior!=null&&now>prior)1000.0/(now-prior) else null
                            if(animationPostKey!=key||trace.animationFirstAt==null)important=true
                            val fx=a.fxArt&&a.movingArt
                            val decision=if(fx)fxBudget.observe((drawCost?:0L)+(trace.postMs?:0L),
                                prior?.let{if(animationPostKey==key)now-it else null},animationInterval?:100L)else SurfaceFxFrameBudget.Decision.KEEP
                            if(decision==SurfaceFxFrameBudget.Decision.FALLBACK){
                                optionalFailure("FX animation consecutive late frames",IllegalStateException("continuous frame budget overrun"))
                            }else{
                                if(decision==SurfaceFxFrameBudget.Decision.THROTTLE){
                                    animationInterval=fxBudget.interval(a.options.rate,layout.wide)
                                    trace=trace.copy(fallbackReason="FX 动画降帧 · ${animationInterval}ms");important=true
                                }
                                animationPostKey=key;animationPostAt=now
                                trace=trace.copy(animationFirstAt=trace.animationFirstAt?:now,animationScene=a.scene.name,animationTheme=theme,animationFps=fps)
                            }
                        }
                        if(now-lastPublish>=500||frames==1L||important){lastPublish=now;publish("绘制中")}
                    }
                }catch(e:Exception){
                    // A failed enhanced submission is quarantined; it is not evidence
                    // that an ordinary host connection failure was caused by animation.
                    if(postedArt?.let{it.isCharge&&it.options.chargeTheme==ChargeAnimationTheme.RING}==true)optionalFailure("FX animation surface post",e)
                    else{errors++;trace=trace.copy(lastFailure="surface post: "+e.javaClass.simpleName);publish("提交画面失败",failure=true)}
                }
            }
            if(plainFailed)publish("绘制失败",failure=true)
            if(pendingArtFailure){pendingArtFailure=false;publish("动画失败 · 回退普通仪表",failure=true)}
        }
    }
}


