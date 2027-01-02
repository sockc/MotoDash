package com.sockc.motodash

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.ParcelFileDescriptor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.ceil

/**
 * Actual on-device Window FrameMetrics and renderer metrics, using only synthetic
 * display inputs. The Compose clock is never mocked/advanced. No collector,
 * cloud query, persisted user settings, vehicle/pack selection or control is used.
 * Simulator timings are measurements of this simulator, not physical vehicle evidence.
 */
class VehicleFullscreenPerformanceTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext

    private data class Frame(val vsync:Long,val durationNs:Long,val drawNs:Long,val layoutNs:Long,val lostCallbacks:Int)
    private data class Memory(val javaUsedBytes:Long,val nativeAllocatedBytes:Long,val totalPssKiB:Int)
    private fun memory():Memory {
        val r=Runtime.getRuntime()
        val info=Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        return Memory(r.totalMemory()-r.freeMemory(),Debug.getNativeHeapAllocatedSize(),info.totalPss)
    }
    private fun Memory.json()=JSONObject().put("javaUsedBytes",javaUsedBytes)
        .put("nativeAllocatedBytes",nativeAllocatedBytes).put("totalPssKiB",totalPssKiB)
    private fun percentile(samples:List<Long>,p:Double):Any {
        val sorted=samples.filter{it>=0L}.sorted()
        return if(sorted.isEmpty()) JSONObject.NULL else sorted[(ceil(p*sorted.size).toInt()-1).coerceIn(sorted.indices)]/1_000_000.0
    }
    private fun average(samples:List<Long>):Any {
        val valid=samples.filter{it>=0}
        return if(valid.isEmpty()) JSONObject.NULL else valid.average()/1_000_000.0
    }
    private fun await(label:String,timeout:Long=10_000L,predicate:()->Boolean){
        val end=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end){
            if(predicate())return
            SystemClock.sleep(40L)
        }
        throw AssertionError("Timed out: $label")
    }
    private fun metricJson(m:FullscreenArtMetrics)=JSONObject()
        .put("rendererFrames",m.frameCount).put("rendererAverageDrawMs",m.averageDrawMs)
        .put("rendererP95DrawMs",m.p95DrawMs).put("rendererMaxDrawMs",m.maxDrawMs)
        .put("activeTasks",m.activeTasks).put("bitmapCacheBytes",m.cacheBytes)
        .put("bitmapDecodes",m.bitmapDecodes).put("rendererDroppedFrames",m.droppedFrames)
        .put("fpsCap",m.currentFpsCap).put("failedDraws",m.failedDraws)
        .put("backgroundFrames",m.backgroundFrames).put("wheelFrames",m.wheelFrames)
        .put("aaThrottledFrames",m.aaThrottledFrames).put("aaPriorityReason",m.aaPriorityReason)

    private fun fixture(name:String):FullscreenRenderCase {
        val c=FullscreenRenderFixture.make(if(name=="REGEN")"RIDE_30" else name,System.currentTimeMillis())
        if(name!="REGEN")return c
        val b=checkNotNull(c.data.battery).copy(current=-15.0,power=-1174)
        return c.copy(data=c.data.copy(battery=b,d=c.data.d.copy(battery=b)))
    }

    /**
     * Concurrent, real AA dashboard drawing work on a private bitmap and worker.
     * This is software Canvas rendering via the production AA renderer, not AA
     * service/Surface registration, connection, physical projection or a vehicle.
     * No fake AA diagnostic state is published and no services are started.
     */
    private class SurfaceLoad : AutoCloseable {
        private val stop=AtomicBoolean(false)
        private val failure=AtomicReference<Throwable?>(null)
        val samples=mutableListOf<Long>()
        private val worker=Thread({
            val host=SurfaceGeometry.sample(true)
            val vp=checkNotNull(host.viewport())
            val full=Bitmap.createBitmap(host.width,host.height,Bitmap.Config.ARGB_8888)
            try {
                val renderer=SurfaceDashboardRenderer()
                val canvas=Canvas(full)
                val sample=WebDashboardSnapshot(50.0,3000,1.02,3000,84,101.0,8,79.9,12.8,113.4,135.0,
                    25,29,0.0,null,emptyList(),"online",false)
                var i=0
                while(!stop.get()){
                    val begin=System.nanoTime()
                    val v=sample.copy(speed=50.0+(i++%3))
                    renderer.draw(canvas,vp.body,true,SurfaceFrame(v,v.speed,v.power),false,
                        SurfaceOptions(),dpi=vp.dpi,pagesEnabled=true,nativeTabs=vp.nativeTabs,
                        topBand=vp.statusBand,criticalBounds=vp.safe)
                    val duration=System.nanoTime()-begin
                    synchronized(samples){if(samples.size<1000)samples+=duration}
                    SystemClock.sleep((50L-duration/1_000_000L).coerceAtLeast(1L))
                }
            }catch(t:Throwable){failure.set(t)}finally{full.recycle()}
        },"RC3SyntheticSurfaceRenderLoad").apply{start()}
        override fun close(){
            stop.set(true);worker.join(3000L)
            assertTrue("AA fixture worker failed to stop",!worker.isAlive)
            failure.get()?.let{throw AssertionError("AA fixture renderer failed",it)}
        }
    }

    @Test fun actualFullscreenRendererBenchmark(){
        val reportFile=File(context.filesDir,"fullscreen-performance.json")
        val frames=mutableListOf<Frame>()
        val phases=JSONArray()
        val thread=HandlerThread("FullscreenRc2FrameMetrics").apply{start()}
        val listener=Window.OnFrameMetricsAvailableListener{_,m,lost->
            val sample=Frame(m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                m.getMetric(FrameMetrics.TOTAL_DURATION),m.getMetric(FrameMetrics.DRAW_DURATION),
                m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),lost)
            synchronized(frames){if(frames.size<20_000)frames+=sample}
        }
        var activity:ActivityScenario<ComponentActivity>?=null
        var status="FAIL"
        var failure:String?=null
        val initialMemory=memory()
        val meta=JSONObject().put("appVersion",BuildConfig.VERSION_NAME)
            .put("testInput","synthetic display fixture; no physical vehicle/BMS/AA connection")
            .put("recording",false).put("deviceModel",Build.MODEL).put("sdk",Build.VERSION.SDK_INT)
            .put("windowTiming","FrameMetrics.TOTAL_DURATION vs intended vsync; DRAW_DURATION separate from renderer CPU draw")
            .put("rendererTiming","Renderer's own actual draw/tick instrumentation; frame samples are not invented or Compose clock time")
        try {
            FullscreenArtDiagnostics.clearCache()
            FullscreenArtDiagnostics.resetFrameMetrics()
            val scenario=ActivityScenario.launch(ComponentActivity::class.java)
            activity=scenario
            scenario.onActivity { it.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            await("landscape fixture"){
                var landscape=false
                scenario.onActivity{landscape=it.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE}
                landscape
            }
            val case=mutableStateOf(FullscreenRenderFixture.make("OFFLINE",System.currentTimeMillis()))
            val appearance=mutableStateOf(HomeAppearanceState(HomeVehicleAppearance(),0L,false))
            val foreground=mutableStateOf(true)
            val resumed=mutableStateOf(true)
            val mounted=mutableStateOf(true)
            val activeAa=mutableStateOf(false)
            scenario.onActivity{
                meta.put("displayRefreshHz",it.window.decorView.display?.refreshRate?:JSONObject.NULL)
                meta.put("screenPx",JSONObject().put("width",it.resources.displayMetrics.widthPixels)
                    .put("height",it.resources.displayMetrics.heightPixels))
                it.lifecycle.addObserver(LifecycleEventObserver { src,_->
                    resumed.value=src.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                })
                it.window.addOnFrameMetricsAvailableListener(listener,Handler(thread.looper))
                it.setContent{
                    MaterialTheme {
                        if(mounted.value){
                            val c=case.value
                            Box(Modifier.fillMaxSize()){
                                VehicleFullscreenDashboard(c.data,c.evidence,c.presentation,appearance.value,c.soc,foreground.value&&resumed.value,activeAa.value,
                                    System.currentTimeMillis(),{})
                                // Data update studies use the same fixture with changed speed/telemetry below.
                            }
                        }else Box(Modifier.fillMaxSize().background(Color.Black))
                    }
                }
            }
            fun select(name:String,aa:Boolean=false,fg:Boolean=true,quality:FullscreenMotionQuality=FullscreenMotionQuality.STANDARD){
                scenario.onActivity{
                    case.value=fixture(name)
                    activeAa.value=aa
                    foreground.value=fg
                    appearance.value=appearance.value.copy(config=appearance.value.config.copy(
                        fullscreen=FullscreenMotionOptions(quality=quality)))
                }
            }
            fun phase(label:String,ms:Long=1_400L,expectMotion:Boolean,cap:Int=30,step:((Int)->Unit)?=null){
                // Wait for the last update to draw, then measure a bounded settled phase.
                SystemClock.sleep(450L)
                val baseline=FullscreenArtDiagnostics.snapshot()
                if(expectMotion)await("$label animation task",5000L){FullscreenArtDiagnostics.snapshot().activeTasks==1}
                else await("$label static",5000L){FullscreenArtDiagnostics.snapshot().activeTasks==0}
                FullscreenArtDiagnostics.resetFrameMetrics()
                val before=FullscreenArtDiagnostics.snapshot()
                val memBefore=memory()
                val start=System.nanoTime()
                var i=0
                var peak=memBefore
                var nextMemoryAt=start
                while((System.nanoTime()-start)/1_000_000L<ms){
                    step?.invoke(i++)
                    SystemClock.sleep(if(step==null)200L else 100L)
                    if(System.nanoTime()>=nextMemoryAt){
                        val measured=memory()
                        if(measured.totalPssKiB>peak.totalPssKiB)peak=measured
                        nextMemoryAt=System.nanoTime()+500_000_000L
                    }
                    val current=FullscreenArtDiagnostics.snapshot()
                    assertTrue("$label multiple renderer tasks",current.activeTasks<=1)
                }
                val end=System.nanoTime()
                val after=FullscreenArtDiagnostics.snapshot()
                val memAfter=memory()
                // Let the metrics callback thread deliver queued records; sample by vsync timestamp.
                SystemClock.sleep(120L)
                val selected=synchronized(frames){frames.filter{it.vsync in start until end}}
                val elapsed=(end-start)/1_000_000_000.0
                val count=after.frameCount-before.frameCount
                val total=selected.map{it.durationNs}
                val draw=selected.map{it.drawNs}
                val result=JSONObject().put("phase",label).put("expectedMotion",expectMotion)
                    .put("durationSeconds",elapsed).put("displayUpdateCount",i).put("displayUpdatesPerSecond",i/elapsed)
                    .put("rendererFrameDelta",count)
                    .put("rendererFramesPerWallSecond",count/elapsed).put("windowFrames",selected.size)
                    .put("windowFramesPerWallSecond",selected.size/elapsed)
                    .put("windowAverageTotalMs",average(total)).put("windowP95TotalMs",percentile(total,.95))
                    .put("windowMaxTotalMs",percentile(total,1.0)).put("windowAverageDrawMs",average(draw))
                    .put("windowP95DrawMs",percentile(draw,.95))
                    .put("windowLayoutP95Ms",percentile(selected.map{it.layoutNs},.95))
                    .put("lostMetricCallbacks",selected.sumOf{it.lostCallbacks})
                    .put("windowFramesOverBudget",total.count{it>1_000_000_000L/cap.coerceAtLeast(1)})
                    .put("memoryBefore",memBefore.json()).put("sampledPeakPssMemory",peak.json()).put("memoryAfter",memAfter.json())
                    .put("rendererBefore",metricJson(before)).put("rendererAfter",metricJson(after))
                    .put("decodesSinceSettlingStarted",after.bitmapDecodes-baseline.bitmapDecodes)
                phases.put(result)
                // Deliberately broad observed-FPS gate: lower rates can legitimately
                // occur under an emulator's variable load. Report timing, not pretend
                // that a simulator can certify physical-frame performance.
                if(expectMotion){
                    assertTrue("$label: no actual renderer frames",count>=3L)
                    assertTrue("$label: no Window frames measured",selected.size>=3)
                    assertTrue("$label: exceeds quality cap",count/elapsed<=cap+8)
                    assertTrue("$label animation must stay enabled",after.activeTasks==1)
                } else {
                    assertEquals("$label animation task not released",0,after.activeTasks)
                    assertTrue("$label static scene keeps redrawing",count<=3L)
                }
                assertTrue("$label renderer exception",after.failedDraws==before.failedDraws)
                assertTrue("$label unreasonable cache size",after.cacheBytes in 0..(32*1024*1024))
            }

            // Width- and device-specific stock layers are loaded once and reused.
            select("OFFLINE");phase("offline",expectMotion=false)
            select("READY");phase("standby-light",expectMotion=true)
            select("RIDE_0");phase("0-kmh",expectMotion=false)
            select("RIDE_10")
            // Successful layer-set decode is necessary: background frames alone
            // cannot prove that the stock FX wheel assets were actually loaded.
            await("stock FX wheel bitmap cache populated",12_000L){FullscreenArtDiagnostics.snapshot().cacheBytes>0}
            phase("10-kmh",expectMotion=true)
            val wheelDecodes=FullscreenArtDiagnostics.snapshot().bitmapDecodes
            select("RIDE_30");phase("30-kmh",expectMotion=true)
            select("RIDE_50");phase("50-kmh",expectMotion=true)
            select("RIDE_80");phase("80-kmh",expectMotion=true)
            select("RIDE_10")
            val speedSteps=listOf("RIDE_10","RIDE_30","RIDE_50","RIDE_80","RIDE_50","RIDE_30")
            phase("acceleration-deceleration",3_000L,true){i->select(speedSteps[(i/4)%speedSteps.size])}
            select("RIDE_50")
            // 10 synthetic updates/sec of voltage/current/power/range and speed selection.
            // This exercises the same data/layout boundary as live updates, without feeding
            // synthetic samples into BLE, GPS, BMS or historical session logic.
            phase("high-frequency-display-data",3_000L,true){i->
                scenario.onActivity{
                    val c=FullscreenRenderFixture.make(if(i%2==0)"RIDE_50" else "RIDE_30",System.currentTimeMillis())
                    val b=c.data.battery
                    case.value=c.copy(data=c.data.copy(battery=b?.copy(voltage=b.voltage+(i%5)*.01,
                        current=b.current+(i%7)*.1,power=b.power+i),range=c.data.range?.minus((i%8)*.1)))
                }
            }
            assertEquals("unnecessary FX bitmap decode during same-size speed/data updates",wheelDecodes,FullscreenArtDiagnostics.snapshot().bitmapDecodes)
            select("REGEN");phase("ride-regen",expectMotion=true)
            assertTrue("Regen must use riding layout and measured negative power",case.value.presentation.regen&&!case.value.presentation.chargeLayout)
            select("RIDE_0");phase("temporary-stop",expectMotion=false)
            select("AA_RIDE",aa=true);phase("aa-connected-not-mobile-static",expectMotion=true)
            val carLoad=SurfaceLoad()
            val loadStart=System.nanoTime()
            try{
                phase("aa-fixture-concurrent-native-bitmap-render",3_500L,expectMotion=true)
            }finally{carLoad.close()}
            val loadElapsed=(System.nanoTime()-loadStart)/1_000_000_000.0
            val carSamples=synchronized(carLoad.samples){carLoad.samples.toList()}
            assertTrue("Native car renderer concurrent fixture did not draw",carSamples.size>=5)
            meta.put("concurrentCarFixture",JSONObject()
                .put("scope","actual production AA software Canvas renderer; synthetic fixture; NO AA connection, service or registered Surface")
                .put("draws",carSamples.size).put("elapsedSeconds",loadElapsed)
                .put("fixtureDrawsPerWallSecond",carSamples.size/loadElapsed)
                .put("meanCpuDrawMs",average(carSamples)).put("p95CpuDrawMs",percentile(carSamples,.95))
                .put("physicalHeadUnitAcceptance","NOT_TESTED"))
            select("RIDE_50",quality=FullscreenMotionQuality.ECONOMY);phase("economy-15",expectMotion=true,cap=15)
            select("RIDE_50",quality=FullscreenMotionQuality.SMOOTH);phase("smooth-60",expectMotion=true,cap=60)
            select("RIDE_50",quality=FullscreenMotionQuality.STATIC);phase("static-quality",expectMotion=false)
            select("STALE");phase("stale-speed",expectMotion=false)
            select("CHARGING");phase("charging",expectMotion=true)
            select("PAUSED");phase("charge-paused",expectMotion=false)
            select("FULL");phase("charge-full",expectMotion=false)
            select("RIDE_0");phase("stopped",expectMotion=false)
            select("RIDE_50",fg=false);phase("foreground-off",expectMotion=false)
            select("RIDE_50");phase("foreground-resumed",expectMotion=true)
            // Actual screen-off broadcast reaches the production renderer. Restore
            // screen before leaving this test, so subsequent CI tests are unaffected.
            // This is restricted to emulator builds, never real connected handsets.
            val emulator=Build.FINGERPRINT.contains("generic",true)||Build.HARDWARE.contains("ranchu",true)||Build.HARDWARE.contains("goldfish",true)
            val power=context.getSystemService(PowerManager::class.java)
            fun shell(command:String){
                ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(command)).use{it.readBytes()}
            }
            if(emulator&&power!=null){
                try{
                    shell("input keyevent KEYCODE_SLEEP")
                    await("actual display off"){!power.isInteractive}
                    phase("actual-screen-off",expectMotion=false)
                }finally{
                    shell("input keyevent KEYCODE_WAKEUP")
                    shell("wm dismiss-keyguard")
                }
                await("actual display on"){power.isInteractive}
                phase("actual-wake-restored",expectMotion=true)
            }else meta.put("screenOff","not exercised on physical handset")
            scenario.moveToState(Lifecycle.State.CREATED)
            phase("activity-background",expectMotion=false)
            scenario.moveToState(Lifecycle.State.RESUMED)
            phase("activity-resumed",expectMotion=true)
            scenario.onActivity{mounted.value=false}
            phase("page-exited-resources-released",expectMotion=false)
            FullscreenArtDiagnostics.clearCache()
            meta.put("rendererAfterExplicitTestCacheClear",metricJson(FullscreenArtDiagnostics.snapshot()))
            assertEquals("test cache clear",0,FullscreenArtDiagnostics.snapshot().cacheBytes)
            assertTrue("No actual FrameMetrics received",synchronized(frames){frames.any{it.vsync>0&&it.durationNs>0}})
            status="PASS"
        }catch(t:Throwable){
            failure=t.toString()
            throw t
        }finally{
            runCatching{activity?.onActivity{it.window.removeOnFrameMetricsAvailableListener(listener)}}
            runCatching{activity?.close()}
            thread.quitSafely()
            thread.join(3000)
            reportFile.writeText(meta.put("status",status).put("failure",failure?:JSONObject.NULL)
                .put("memoryBeforeActivity",initialMemory.json()).put("memoryAfterActivity",memory().json())
                .put("rendererAfterActivity",metricJson(FullscreenArtDiagnostics.snapshot()))
                .put("phases",phases).toString(2))
        }
    }

    private fun capture(name:String,persist:Boolean=true):Bitmap {
        val raw=checkNotNull(inst.uiAutomation.takeScreenshot()){"Actual screenshot unavailable"}
        val b=if(raw.config==Bitmap.Config.HARDWARE){
            checkNotNull(raw.copy(Bitmap.Config.ARGB_8888,false)).also{raw.recycle()}
        }else raw
        assertTrue("Screenshot is not landscape: ${b.width}x${b.height}",b.width>b.height)
        // The first fixture is a dark offline dashboard. The Android 15
        // first-immersive education dialog was mistakenly included in a
        // previously passing recording; its opaque pale panel took over
        // nearly the entire central viewport. Prove the first actual capture
        // is unobstructed before signaling the recorder (no screenshot edits).
        if(name=="ready"){
            var pixels=0
            var pale=0
            for(y in (b.height*.15).toInt() until (b.height*.60).toInt() step 3){
                for(x in (b.width*.25).toInt() until (b.width*.75).toInt() step 3){
                    val c=b.getPixel(x,y)
                    pixels++
                    if((c shr 16 and 255)>180&&(c shr 8 and 255)>180&&(c and 255)>180)pale++
                }
            }
            assertTrue("Initial dark instrument is obscured by a pale system dialog: $pale/$pixels",pale.toDouble()/pixels<.40)
        }
        if(persist)saveCapture(name,b)
        return b
    }

    private fun saveCapture(name:String,b:Bitmap){
        require(name.matches(Regex("[a-zA-Z0-9_-]+")))
        File(context.filesDir,"rc3-demo-$name.png").outputStream().use{
            assertTrue("PNG write failed",b.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }

    private fun pixelDifference(a:Bitmap,b:Bitmap):JSONObject{
        assertEquals(a.width,b.width);assertEquals(a.height,b.height)
        var sampled=0;var changed=0;var deltaSum=0L
        // Ignore status/system edges; data inputs stay constant for each pair.
        // Differences here are real screen pixels, not renderer counters.
        for(y in (a.height*.08).toInt() until (a.height*.94).toInt() step 2){
            for(x in (a.width*.03).toInt() until (a.width*.97).toInt() step 2){
                val u=a.getPixel(x,y);val v=b.getPixel(x,y)
                val dr=kotlin.math.abs((u shr 16 and 255)-(v shr 16 and 255))
                val dg=kotlin.math.abs((u shr 8 and 255)-(v shr 8 and 255))
                val db=kotlin.math.abs((u and 255)-(v and 255))
                val d=maxOf(dr,dg,db)
                sampled++;deltaSum+=d
                if(d>5)changed++
            }
        }
        return JSONObject().put("sampledPixels",sampled).put("changedPixelsOver5ChannelDelta",changed)
            .put("changedFraction",changed.toDouble()/sampled)
            .put("meanMaxChannelDelta",deltaSum.toDouble()/sampled)
    }

    /**
     * Dedicated uninterrupted actual-render demonstration. Start screenrecord
     * only after the Activity is landscape and mounted; the RC2 recorder began
     * in portrait and encoded the landscape UI as a tiny letterbox.
     * An optional host handshake marks the exact start of the changing scenes.
     * This is NOT a performance benchmark, vehicle speed test or AA projection.
     */
    @Test fun actualFullscreenDemonstration(){
        val recording=InstrumentationRegistry.getArguments().getString("fullscreenRecording")=="true"
        val ready=File(context.filesDir,"fullscreen-demo-ready")
        val startSignal=File(context.filesDir,"fullscreen-demo-start")
        val report=File(context.filesDir,"fullscreen-recording-run.json")
        val rows=JSONArray()
        val case=mutableStateOf(fixture("OFFLINE"))
        val appearance=mutableStateOf(HomeAppearanceState(HomeVehicleAppearance(fullscreen=FullscreenMotionOptions(
            theme=FullscreenDisplayTheme.DARK)),0L,false))
        val resumed=mutableStateOf(true)
        var activity:ActivityScenario<ComponentActivity>?=null
        var failure:String?=null
        var status="FAIL"
        var t0=0L
        try{
            ready.delete()
            // CI removes stale start before launching the method. The ready marker
            // is written only after the first confirmed landscape screenshot.
            val scenario=ActivityScenario.launch(ComponentActivity::class.java)
            activity=scenario
            scenario.onActivity{it.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
            await("landscape demo activity"){
                var landscape=false
                scenario.onActivity{landscape=it.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE}
                landscape
            }
            scenario.onActivity{
                val window=it.window
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.setDecorFitsSystemWindows(window,false)
                WindowCompat.getInsetsController(window,window.decorView).apply{
                    systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    hide(WindowInsetsCompat.Type.systemBars())
                }
                it.lifecycle.addObserver(LifecycleEventObserver{src,_->resumed.value=src.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)})
                it.setContent{
                    MaterialTheme(colorScheme=darkColorScheme()){
                        val c=case.value
                        VehicleFullscreenDashboard(c.data,c.evidence,c.presentation,appearance.value,c.soc,resumed.value,
                            c.evidence.aaConnected,c.wall,{})
                    }
                }
            }
            SystemClock.sleep(850L)
            // On this disposable test emulator, acknowledge the precise
            // SystemUI first-fullscreen tutorial if its window was already
            // queued before the secure setting took effect. Do not dismiss
            // any app prompt or change anything on a physical handset.
            if(Build.FINGERPRINT.contains("generic",true)||Build.HARDWARE.contains("ranchu",true)||Build.HARDWARE.contains("goldfish",true)){
                val ui=inst.uiAutomation
                val root=ui.rootInActiveWindow
                if(root!=null&&root.packageName?.toString()=="com.android.systemui"&&
                    root.findAccessibilityNodeInfosByText("Viewing full screen").isNotEmpty()){
                    val ok=root.findAccessibilityNodeInfosByText("Got it").firstOrNull{it.text?.toString()=="Got it"}
                    if(ok!=null){
                        val button=if(ok.isClickable)ok else ok.parent
                        button?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                        SystemClock.sleep(400L)
                    }
                }
            }
            capture("ready").let{
                ready.writeText("${it.width}x${it.height}\n")
                it.recycle()
            }
            if(recording)await("host recorder started",20_000L){startSignal.isFile}
            t0=SystemClock.elapsedRealtime()
            fun demo(name:String,fixtureName:String=name,animate:Boolean,wheels:Boolean=true,background:Boolean=true,
                     light:Boolean=false,holdMs:Long=1100L){
                val transition=SystemClock.elapsedRealtime()-t0
                scenario.onActivity{
                    case.value=fixture(fixtureName)
                    appearance.value=appearance.value.copy(config=appearance.value.config.copy(fullscreen=FullscreenMotionOptions(
                        wheels=wheels,background=background,
                        theme=if(light)FullscreenDisplayTheme.LIGHT else FullscreenDisplayTheme.DARK)))
                }
                if(animate){
                    await("$name actual animation task",8000L){FullscreenArtDiagnostics.snapshot().activeTasks==1}
                    if(fixtureName.startsWith("RIDE_")&&wheels&&fixtureName!="RIDE_0"){
                        await("$name stock bitmap cache",12_000L){FullscreenArtDiagnostics.snapshot().cacheBytes>0}
                    }
                }else await("$name static task"){FullscreenArtDiagnostics.snapshot().activeTasks==0}
                SystemClock.sleep(400L)
                FullscreenArtDiagnostics.resetFrameMetrics()
                val before=FullscreenArtDiagnostics.snapshot()
                val a=capture("$name-a")
                try{
                    // Sample actual display, not renderer counters. A 3 s
                    // breathing cycle can be near its extremum at the original
                    // 173 ms pair, so cover the cycle for READY. Other dynamic
                    // phases get extra nonuniform samples only if needed.
                    // The original channel-delta threshold remains unchanged;
                    // static phases are still checked without picking a pair.
                    val sampleOrigin=SystemClock.elapsedRealtime()
                    val offsets=if(name=="READY") listOf(173L,730L,1490L,2230L,3000L) else listOf(173L,511L,997L,1570L)
                    val comparisons=JSONArray()
                    var bestOffset=0L
                    var bestDiff:JSONObject?=null
                    var best:Bitmap?=null
                    try{
                        for(offset in offsets){
                            SystemClock.sleep((offset-(SystemClock.elapsedRealtime()-sampleOrigin)).coerceAtLeast(0L))
                            val candidate=capture("$name-b",persist=false)
                            val candidateOffset=SystemClock.elapsedRealtime()-sampleOrigin
                            val candidateDiff=pixelDifference(a,candidate)
                            val changed=candidateDiff.getInt("changedPixelsOver5ChannelDelta")
                            comparisons.put(JSONObject().put("offsetMs",candidateOffset).put("pixelDifference",candidateDiff))
                            if(bestDiff==null||changed>bestDiff.getInt("changedPixelsOver5ChannelDelta")){
                                best?.recycle()
                                best=candidate
                                bestDiff=candidateDiff
                                bestOffset=candidateOffset
                            }else candidate.recycle()
                            if(!animate||name!="READY"&&changed>0)break
                        }
                        val b=checkNotNull(best)
                        val diff=checkNotNull(bestDiff)
                        saveCapture("$name-b",b)
                        // Keep the successful phase duration near the old hold;
                        // READY deliberately spans the whole breathing cycle.
                        SystemClock.sleep((173L+holdMs-(SystemClock.elapsedRealtime()-sampleOrigin)).coerceAtLeast(0L))
                        val after=FullscreenArtDiagnostics.snapshot()
                        val changed=diff.getInt("changedPixelsOver5ChannelDelta")
                        val row=JSONObject().put("phase",name).put("fixture",fixtureName)
                            .put("transitionOffsetMs",transition).put("endOffsetMs",SystemClock.elapsedRealtime()-t0)
                            .put("screenshots",JSONArray(listOf("rc3-demo-$name-a.png","rc3-demo-$name-b.png")))
                            .put("width",a.width).put("height",a.height)
                            .put("wheelEnabled",wheels).put("backgroundEnabled",background)
                            .put("pixelDifference",diff).put("selectedSampleOffsetMs",bestOffset)
                            .put("sampleComparisons",comparisons).put("before",metricJson(before)).put("after",metricJson(after))
                        rows.put(row)
                        if(animate){
                            assertTrue("$name actual dynamic frames missing",after.frameCount-before.frameCount>=3)
                            assertTrue("$name drawing did not change visible pixels",changed>0)
                        }else{
                            assertEquals("$name dormant animation task",0,after.activeTasks)
                            assertTrue("$name display pair unexpectedly changed",diff.getDouble("changedFraction")<.002)
                        }
                        if(name in setOf("RIDE_10","RIDE_30","RIDE_50","RIDE_80")){
                            assertTrue("$name no actual layered wheel frames",after.wheelFrames>before.wheelFrames)
                            assertTrue("$name no actual moving background frames",after.backgroundFrames>before.backgroundFrames)
                        }
                        if(name=="CHARGING"){
                            // A ground-only pulse can pass a whole-screen delta.
                            // Require real motion above the wheels, behind the vehicle.
                            var changedUpper=0
                            var sampledUpper=0
                            for(y in (a.height*.16f).toInt() until (a.height*.72f).toInt() step 2){
                                for(x in (a.width*.25f).toInt() until (a.width*.75f).toInt() step 2){
                                    val aa=a.getPixel(x,y);val bb=b.getPixel(x,y)
                                    sampledUpper++
                                    if(kotlin.math.abs((aa shr 16 and 255)-(bb shr 16 and 255))>5||
                                        kotlin.math.abs((aa shr 8 and 255)-(bb shr 8 and 255))>5||
                                        kotlin.math.abs((aa and 255)-(bb and 255))>5)changedUpper++
                                }
                            }
                            row.put("chargingUpperChangedPixels",changedUpper).put("chargingUpperSampledPixels",sampledUpper)
                            assertTrue("Charging motion confined to the ground: $changedUpper/$sampledUpper",changedUpper>sampledUpper*.002)
                        }
                        if(name=="BACKGROUND_ONLY"){
                            // Wheels explicitly disabled: a visible pixel difference
                            // cannot be passed by a rotating wheel alone.
                            assertTrue("Background-only actual draws missing",after.backgroundFrames>before.backgroundFrames)
                            assertEquals("Wheel disabled but drawn",before.wheelFrames,after.wheelFrames)
                        }
                    }finally{best?.recycle()}
                }finally{a.recycle()}
            }
            demo("OFFLINE",animate=false)
            demo("READY",animate=true)
            demo("RIDE_0",animate=false)
            demo("RIDE_10",animate=true)
            demo("RIDE_30",animate=true)
            demo("RIDE_50",animate=true)
            demo("RIDE_80",animate=true)
            demo("BACKGROUND_ONLY","RIDE_50",true,wheels=false,holdMs=500L)
            demo("REGEN",animate=true)
            demo("TEMP_STOP","RIDE_0",false)
            demo("CHARGING",animate=true)
            demo("PAUSED",animate=false)
            demo("FULL",animate=false)
            demo("AA_RIDE",animate=true)
            demo("LIGHT","RIDE_50",true,light=true)
            status="PASS"
        }catch(t:Throwable){
            failure=t.toString()
            throw t
        }finally{
            runCatching{activity?.close()}
            // Publish every successfully captured pair, even if a later phase fails.
            report.writeText(JSONObject().put("appVersion",BuildConfig.VERSION_NAME)
                .put("status",status).put("failure",failure?:JSONObject.NULL)
                .put("scope","Actual phone Canvas/Compose UI on emulator; all displayed readings are synthetic fixtures; NO physical BLE/AA/vehicle acceptance")
                .put("recordingRequested",recording).put("elapsedMs",if(t0>0)SystemClock.elapsedRealtime()-t0 else 0)
                .put("actualScreenshotPairs",rows).toString(2))
            ready.delete();startSignal.delete()
        }
    }

}
