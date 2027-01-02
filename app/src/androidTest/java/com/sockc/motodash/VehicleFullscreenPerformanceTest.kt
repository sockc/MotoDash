package com.sockc.motodash

import android.content.pm.ActivityInfo
import android.content.res.Configuration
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

    @Test fun actualFullscreenRendererBenchmark(){
        val recording=InstrumentationRegistry.getArguments().getString("fullscreenRecording")=="true"
        val reportFile=File(context.filesDir,if(recording)"fullscreen-recording-run.json" else "fullscreen-performance.json")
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
            .put("recording",recording).put("deviceModel",Build.MODEL).put("sdk",Build.VERSION.SDK_INT)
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
                    case.value=FullscreenRenderFixture.make(name,System.currentTimeMillis())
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
            select("AA_RIDE",aa=true);phase("aa-connected-not-mobile-static",expectMotion=true)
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
}
