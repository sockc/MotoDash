package com.sockc.motodash

import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.ceil

/**
 * Cross-version benchmark deliberately does not use ComposeTestRule/mainClock:
 * every touch, delay, Choreographer frame and Window FrameMetrics sample is real
 * emulator wall time. This same file compiles unchanged against exact RC4.
 * The selected preview uses the application's ordinary synthetic preview fixture.
 */
class AnimationSettingsPerformanceTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val automation get()=inst.uiAutomation
    private data class Node(val labels:List<String>,val state:String?,val rect:Rect,val selected:Boolean)
    private data class Frame(val vsync:Long,val receipt:Long,val total:Long,val draw:Long,val layout:Long,val droppedReports:Int,val first:Boolean)
    private data class Phase(val label:String,val start:Long,val end:Long,val swipes:Int,val proof:String?)
    private data class PreviewProof(val scan:String,val bounds:Rect){val ratio get()=bounds.width().toDouble()/bounds.height().coerceAtLeast(1)}
    private val frames=mutableListOf<Frame>()
    private val phases=mutableListOf<Phase>()
    private val previewEvidence=JSONArray()
    private val splitSelectionAttempts=JSONArray()
    private var swipes=0

    private fun nodes():Pair<Rect,List<Node>> {
        val root=automation.rootInActiveWindow?:return Rect() to emptyList()
        val out=mutableListOf<Node>()
        val screen=Rect().also{root.getBoundsInScreen(it)}
        fun visit(n:AccessibilityNodeInfo){
            val r=Rect().also{n.getBoundsInScreen(it)}
            if(n.isVisibleToUser&&r.width()>0&&r.height()>0){
                val labels=listOfNotNull(n.text?.toString(),n.contentDescription?.toString())
                    .flatMap{it.split("\n")}.map{it.trim()}.filter{it.isNotEmpty()}
                out+=Node(labels,n.stateDescription?.toString(),r,n.isSelected)
            }
            for(i in 0 until n.childCount)n.getChild(i)?.let{child->
                try{visit(child)}finally{child.recycle()}
            }
        }
        try{visit(root)}finally{root.recycle()}
        return screen to out
    }
    private fun node(label:String,list:List<Node> = nodes().second):Node?=
        list.filter{label in it.labels}.minByOrNull{it.rect.width().toLong()*it.rect.height()}
    private fun <T:Any> await(name:String,timeout:Long=12_000L,check:()->T?):T{
        val end=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end){
            runCatching{check()}.getOrNull()?.let{return it}
            SystemClock.sleep(40L)
        }
        throw AssertionError("Timeout: "+name+"; visible="+runCatching{nodes().second.flatMap{it.labels}.take(35)}.getOrNull())
    }
    private fun event(down:Long,action:Int,x:Float,y:Float){
        val e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
        try{e.source=InputDevice.SOURCE_TOUCHSCREEN;assertTrue("Touch injection",automation.injectInputEvent(e,true))}
        finally{e.recycle()}
    }
    private fun tap(r:Rect){
        val x=r.exactCenterX();val y=r.exactCenterY();val down=SystemClock.uptimeMillis()
        event(down,MotionEvent.ACTION_DOWN,x,y)
        SystemClock.sleep(45L)
        event(down,MotionEvent.ACTION_UP,x,y)
    }
    private fun swipe(forward:Boolean,distanceFraction:Float=.42f){
        val screen=await("activity root"){nodes().first.takeIf{it.width()>100&&it.height()>200}}
        val x=screen.exactCenterX()
        val half=distanceFraction*.5f
        val start=screen.top+screen.height()*(.55f+(if(forward)half else -half))
        val end=screen.top+screen.height()*(.55f+(if(forward)-half else half))
        val down=SystemClock.uptimeMillis()
        event(down,MotionEvent.ACTION_DOWN,x,start)
        for(i in 1..16){
            SystemClock.sleep(16)
            event(down,MotionEvent.ACTION_MOVE,x,start+(end-start)*i/16f)
        }
        event(down,MotionEvent.ACTION_UP,x,end)
        swipes++
        SystemClock.sleep(280L)
    }
    private fun seek(label:String,forward:Boolean=true):Node{
        repeat(9){
            node(label)?.let{return it}
            swipe(forward)
        }
        return await(label,3000){node(label)}
    }
    private fun click(label:String,forward:Boolean=true){tap(seek(label,forward).rect)}
    private fun stableControl(label:String,forward:Boolean=false,central:Boolean=false,peer:String?=null):Rect{
        seek(label,forward)
        val density=context.resources.displayMetrics.density
        repeat(10){
            val (screen,list)=nodes()
            val target=node(label,list)
            val mate=peer?.let{node(it,list)}
            if(target==null||peer!=null&&mate==null){
                swipe(forward,.23f)
            }else{
                val r=target.rect
                val margin=if(central)maxOf((32*density).toInt(),screen.height()/9) else (12*density).toInt()
                val top=screen.top+margin
                val bottom=screen.bottom-margin
                when{
                    r.top<top->swipe(false,.20f)
                    r.bottom>bottom->swipe(true,.20f)
                    r.height()<(11*density).toInt()->swipe(r.centerY()>=screen.centerY(),.14f)
                    else->{
                        // Do not tap a stale node rectangle while the old scroll is
                        // still settling. Requery actual visible bounds twice.
                        val initial=Rect(r)
                        SystemClock.sleep(180L)
                        val fresh=node(label)
                        if(fresh!=null&&fresh.rect==initial){
                            SystemClock.sleep(120L)
                            if(node(label)?.rect==initial)return initial
                        }
                    }
                }
            }
        }
        throw AssertionError("Could not stabilize control "+label)
    }
    private fun accessibilityClick(label:String,expected:Rect):Boolean{
        val root=automation.rootInActiveWindow?:return false
        val maxHeight=(88*context.resources.displayMetrics.density).toInt()
        fun clickAncestor(n:AccessibilityNodeInfo,depth:Int):Boolean{
            val r=Rect().also{n.getBoundsInScreen(it)}
            if(!n.isVisibleToUser||!n.isEnabled||!r.contains(expected.centerX(),expected.centerY())||r.height()>maxHeight)return false
            if(n.isClickable||n.actionList.any{it.id==AccessibilityNodeInfo.ACTION_CLICK}){
                if(n.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true
            }
            if(depth>=3)return false
            val parent=n.parent?:return false
            return try{clickAncestor(parent,depth+1)}finally{parent.recycle()}
        }
        fun visit(n:AccessibilityNodeInfo):Boolean{
            val labels=listOfNotNull(n.text?.toString(),n.contentDescription?.toString())
                .flatMap{it.split("\n")}.map{it.trim()}
            val r=Rect().also{n.getBoundsInScreen(it)}
            if(n.isVisibleToUser&&label in labels&&Rect.intersects(r,expected)&&clickAncestor(n,0))return true
            for(i in 0 until n.childCount){
                val child=n.getChild(i)?:continue
                val accepted=try{visit(child)}finally{child.recycle()}
                if(accepted)return true
            }
            return false
        }
        return try{visit(root)}finally{root.recycle()}
    }
    private fun clickStable(label:String,preferAccessibility:Boolean=true,central:Boolean=false,peer:String?=null):String{
        val r=stableControl(label,central=central,peer=peer)
        // ACTION_CLICK is the actual UI accessibility action; if the node lacks
        // it, the settled label center is guaranteed clear of the scroll edges.
        if(preferAccessibility&&runCatching{accessibilityClick(label,r)}.getOrDefault(false))return "accessibility_click"
        tap(r)
        return "settled_touch"
    }
    private fun visible(label:String)=await(label){node(label)}
    private fun chargeGroupVisible(){
        // UI exposes the group chip and its separate charge switch as two distinct
        // labels, but neither tested Android build exports chip selected state.
        // Verify the actual group contents rather than accepting the original chip.
        await<String>("charge group controls rendered"){
            val list=nodes().second
            val chargeRows=list.filter{"充电动画" in it.labels}.map{it.rect.flattenToString()}.distinct()
            val bootRows=list.any{"开机启动动画" in it.labels||"待骑行动画" in it.labels}
            if(chargeRows.size>=2&&!bootRows)"charge_switch_present_boot_controls_absent" else null
        }
    }
    private fun preview(scene:String,wide:Boolean,previousWide:PreviewProof?=null):PreviewProof{
        // Both exact RC4 and RC4.1 expose the real Canvas/preview container as
        // stateDescription. Do not infer selected layout from chip state, nor
        // count an estimated rectangle between controls as a geometry proof.
        val crop=checkNotNull(SurfaceGeometry.sample(wide).viewport()).crop
        val expected=crop.width.toDouble()/crop.height
        val tolerance=maxOf(.07,expected*.06)
        val minHeight=(context.resources.displayMetrics.density*70).toInt()
        val attempts=mutableListOf<String>()
        var unchangedWide=0
        repeat(16){
            val (screen,list)=nodes()
            val canvas=list.filter{it.state==scene&&it.rect.height()>=minHeight&&it.rect.width()>=screen.width()/4}
                .maxByOrNull{it.rect.width().toLong()*it.rect.height()}
            if(canvas!=null){
                val p=PreviewProof("canvas_state_description",canvas.rect)
                attempts+=p.bounds.flattenToString()+" ratio="+p.ratio
                if(kotlin.math.abs(p.ratio-expected)<=tolerance)return p
                if(!wide&&previousWide!=null&&kotlin.math.abs(p.ratio-previousWide.ratio)<.04&&kotlin.math.abs(p.bounds.width()-previousWide.bounds.width())<=3){
                    unchangedWide++
                    if(unchangedWide>=2)throw AssertionError("Actual preview still matches prior full-screen bounds: "+attempts)
                }else unchangedWide=0
                // Vertical scroll may clip a tall split preview. Reposition it
                // with short physical gestures until the whole canvas ratio is
                // visible; a true unchanged wide canvas never passes split.
                swipe(canvas.rect.centerY()>=screen.centerY(),.14f)
            }else{
                // If the next section is visible but the preview is above it,
                // scroll back gently instead of overshooting the canvas again.
                val below=node("动画效果等级",list)
                val title=node("实时预览 · 演示数据",list)
                swipe(!(below!=null&&title==null),if(below!=null||title!=null).20f else .42f)
            }
        }
        throw AssertionError("Actual preview geometry not visible for $scene wide=$wide expected=$expected attempts=$attempts; visible="+nodes().second.flatMap{it.labels}.take(35))
    }
    private fun phase(label:String,proof:String?=null,action:()->Unit){
        val start=System.nanoTime();val before=swipes
        action()
        phases+=Phase(label,start,System.nanoTime(),swipes-before,proof)
    }
    private fun captureSoftware():android.graphics.Bitmap{
        val shot=checkNotNull(automation.takeScreenshot()){"Preview screenshot unavailable"}
        if(shot.config==android.graphics.Bitmap.Config.ARGB_8888)return shot
        return try{checkNotNull(shot.copy(android.graphics.Bitmap.Config.ARGB_8888,false))}finally{shot.recycle()}
    }
    private fun visiblePhase(label:String,scene:String,wide:Boolean,proofProvider:()->PreviewProof={preview(scene,wide)}):PreviewProof{
        val start=System.nanoTime();val before=swipes
        val proof=proofProvider()
        phases+=Phase(label+"_scroll",start,System.nanoTime(),swipes-before,proof.scan+":"+proof.bounds.flattenToString()+" aspect="+proof.ratio)
        // No test-clock stepping, polling or screenshots during the measured window.
        phase(label+"_steady",proof.scan){SystemClock.sleep(2400L)}
        val image=captureSoftware()
        try{
            File(context.filesDir,"rc41-perf-"+label+".png").outputStream().use{assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
            SystemClock.sleep(430L)
            val next=captureSoftware()
            try{
                val r=Rect(proof.bounds);var tested=0;var changed=0
                if(r.intersect(0,0,minOf(image.width,next.width),minOf(image.height,next.height))){
                    for(y in r.top until r.bottom step 5)for(x in r.left until r.right step 5){tested++;if(image.getPixel(x,y)!=next.getPixel(x,y))changed++}
                }
                previewEvidence.put(JSONObject().put("preview",label).put("visibilityProof",proof.scan).put("bounds",r.flattenToString())
                    .put("aspectRatio",proof.ratio).put("requestedWide",wide).put("sampledPixels",tested).put("changedPixels",changed).put("comparisonIntervalMsNominal",430))
            }finally{next.recycle()}
        }finally{image.recycle()}
        return proof
    }
    private fun json(status:String,error:String?,refresh:Float?):JSONObject{
        val raw=synchronized(frames){frames.toList()}
        fun ms(ns:Long)=if(ns>=0)ns/1_000_000.0 else JSONObject.NULL
        fun percentile(values:List<Long>,p:Double):Any{
            val sorted=values.filter{it>=0}.sorted()
            return if(sorted.isEmpty())JSONObject.NULL else ms(sorted[(ceil(sorted.size*p).toInt()-1).coerceIn(0,sorted.lastIndex)])
        }
        val measurements=JSONArray()
        for(p in phases){
            // FrameMetrics.INTENDED_VSYNC_TIMESTAMP is monotonic nanoseconds. Use
            // it (not callback delivery time) to group frames by attempted UI phase.
            val xs=raw.filter{it.vsync in p.start until p.end}
            val durations=xs.map{it.total}
            val duration=(p.end-p.start)/1_000_000.0
            val samples=JSONArray()
            xs.forEach{
                samples.put(JSONObject().put("vsyncOffsetMs",ms(it.vsync-p.start)).put("callbackDelayMs",ms(it.receipt-it.vsync))
                    .put("totalMs",ms(it.total)).put("drawMs",ms(it.draw)).put("layoutMeasureMs",ms(it.layout))
                    .put("droppedMetricReports",it.droppedReports).put("firstDrawFrame",it.first))
            }
            measurements.put(JSONObject().put("phase",p.label).put("elapsedMs",duration).put("swipes",p.swipes)
                .put("visibleProof",p.proof?:JSONObject.NULL).put("frameCount",xs.size)
                .put("framesPerWindowSecond",xs.size*1000.0/duration.coerceAtLeast(1.0))
                .put("totalMedianMs",percentile(durations,.5)).put("totalP95Ms",percentile(durations,.95))
                .put("drawMedianMs",percentile(xs.map{it.draw},.5)).put("drawP95Ms",percentile(xs.map{it.draw},.95))
                .put("layoutMeasureP95Ms",percentile(xs.map{it.layout},.95))
                .put("totalOver16_67ms",durations.count{it>16_670_000L}).put("totalOver33_33ms",durations.count{it>33_330_000L})
                .put("droppedMetricReports",xs.sumOf{it.droppedReports}).put("samples",samples))
        }
        val metrics=context.resources.displayMetrics
        return JSONObject().put("schema","MotoDashAnimationPreviewPerfV1").put("status",status).put("error",error?:JSONObject.NULL)
            .put("versionName",BuildConfig.VERSION_NAME).put("versionCode",BuildConfig.VERSION_CODE)
            .put("sdk",android.os.Build.VERSION.SDK_INT).put("device",android.os.Build.MODEL)
            .put("screenWidth",metrics.widthPixels).put("screenHeight",metrics.heightPixels).put("densityDpi",metrics.densityDpi)
            .put("refreshHz",refresh?:JSONObject.NULL).put("fixture","actual phone settings UI; selected FX standby + RING charge; STANDARD; no wallpaper; no AA host")
            .put("allWindowFrameMetrics",raw.size).put("phaseMeasurements",measurements).put("realScreenshotMotionEvidence",previewEvidence).put("splitSelectionAttempts",splitSelectionAttempts)
    }
    @Test fun actualSettingsInteractivePreviewBenchmark(){
        assertTrue("FrameMetrics and stateDescription need API30+",android.os.Build.VERSION.SDK_INT>=30)
        val before=SurfaceAnimationOptions.read(context)
        val thread=HandlerThread("MotoDashPerfMetrics").apply{start()}
        val listener=Window.OnFrameMetricsAvailableListener{_,m,drops->
            val f=Frame(m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),System.nanoTime(),
                m.getMetric(FrameMetrics.TOTAL_DURATION),m.getMetric(FrameMetrics.DRAW_DURATION),
                m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),drops,m.getMetric(FrameMetrics.FIRST_DRAW_FRAME)==1L)
            synchronized(frames){frames+=f}
        }
        var activity:ActivityScenario<MainActivity>?=null
        var refresh:Float?=null;var status="FAIL";var failure:String?=null
        try{
            before.copy(boot=true,standby=true,charge=true,rate=SurfaceAnimationRate.STANDARD,
                standbyTheme=StandbyAnimationTheme.FX,chargeTheme=ChargeAnimationTheme.RING,random=false,wallpaper=false).save(context)
            val scenario=ActivityScenario.launch(MainActivity::class.java)
            activity=scenario
            scenario.onActivity{
                refresh=it.window.decorView.display?.refreshRate
                it.window.addOnFrameMetricsAvailableListener(listener,Handler(thread.looper))
            }
            visible("设置")
            assertFalse("Synthetic benchmark requires no actual AA projection",MonitorService.data.value.aaConnected)
            assertEquals(StandbyAnimationTheme.FX,SurfaceAnimationOptions.read(context).standbyTheme)
            assertEquals(SurfaceAnimationRate.STANDARD,SurfaceAnimationOptions.read(context).rate)
            phase("navigate_settings"){click("设置");visible("常规");seek("Android Auto")}
            phase("navigate_android_auto"){click("Android Auto");visible("动画配置")}
            phase("cold_animation_entry"){click("动画配置");visible("车机动画主题");visible("开机与待骑行")}
            visiblePhase("fx_wide","待骑行",true)
            phase("return_to_charge_control"){seek("充电动画",false)}
            phase("switch_charge","charge_switch_present_boot_controls_absent"){click("充电动画",false);chargeGroupVisible()}
            val chargeWide=visiblePhase("charge_wide","充电",true)
            phase("return_to_layout_control"){seek("分屏",false)}
            var splitAction="—"
            var splitActionAt=0L
            phase("switch_split","stable activation; proof/retries measured in charge_split_scroll"){
                splitActionAt=System.nanoTime()
                splitAction=clickStable("分屏",central=true,peer="全屏")
            }
            val chargeSplit=visiblePhase("charge_split","充电",false){
                var verified:PreviewProof?=null
                var lastFailure:Throwable?=null
                // A missed hit is not a proof of app failure. Retry at most twice
                // through the same user control, with real elapsed time included.
                for(attempt in 1..3){
                    try{
                        val proof=preview("充电",false,chargeWide)
                        verified=proof
                        splitSelectionAttempts.put(JSONObject().put("attempt",attempt).put("action",splitAction)
                            .put("elapsedMs",(System.nanoTime()-splitActionAt)/1_000_000.0).put("verified",true)
                            .put("actualAspect",proof.ratio))
                        break
                    }catch(e:AssertionError){
                        lastFailure=e
                        splitSelectionAttempts.put(JSONObject().put("attempt",attempt).put("action",splitAction)
                            .put("elapsedMs",(System.nanoTime()-splitActionAt)/1_000_000.0).put("verified",false)
                            .put("reason",e.message))
                        if(attempt<3){
                            splitActionAt=System.nanoTime()
                            // If an accepted accessibility action did not change the
                            // renderer, use the stabilized physical tap on retry.
                            splitAction=clickStable("分屏",preferAccessibility=attempt==2,central=true,peer="全屏")
                        }
                    }
                }
                verified?:throw AssertionError("Split not verified after three actual selections",lastFailure)
            }
            assertTrue("Split requires actual preview aspect change: "+chargeWide.ratio+" -> "+chargeSplit.ratio,chargeSplit.ratio<chargeWide.ratio*.8)
            phase("return_to_instrument_control"){seek("仪表配置",false)}
            phase("leave_animation"){
                clickStable("仪表配置")
                // The parent scroll position is deliberately preserved on real tab changes.
                // Accept a unique instrument-only control at the current viewport.
                await<String>("instrument configuration rendered"){
                    val labels=nodes().second.flatMap{it.labels}
                    listOf("车机连接与显示","恢复当前布局默认字段","仪表量程与动态配色","全屏导航切换","车机仪表").firstOrNull{label->labels.any{it==label||it.startsWith(label+" ")}}
                }
                Unit
            }
            phase("warm_animation_entry"){
                clickStable("动画配置")
                await<Node>("animation content restored"){listOf("车机动画主题","实时预览 · 演示数据","动画效果等级","深色预览","充满","FX 待出发","环形充能","开机与待骑行","能量液面").firstNotNullOfOrNull{node(it)}}
                Unit
            }
            SystemClock.sleep(500L)
            // No timing threshold. A metrics-less emulator cannot support a
            // measured comparison; report the test as unverified instead.
            assertTrue("No real Window FrameMetrics observed",synchronized(frames){frames.any{it.total>0&&it.vsync>0}})
            assertTrue("No visible steady-preview Window frames",synchronized(frames){phases.filter{it.label.endsWith("_steady")}.any{p->frames.any{it.vsync in p.start until p.end&&it.total>0}}})
            status="PASS"
        }catch(t:Throwable){failure=t.javaClass.simpleName+": "+t.message;throw t}
        finally{
            runCatching{activity?.onActivity{it.window.removeOnFrameMetricsAvailableListener(listener)}}
            thread.quitSafely()
            thread.join(3000)
            File(context.filesDir,"rc41-preview-performance.json").writeText(json(status,failure,refresh).toString(2))
            activity?.close()
            before.save(context)
        }
    }
}
