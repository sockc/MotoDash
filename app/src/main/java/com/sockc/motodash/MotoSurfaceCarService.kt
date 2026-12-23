package com.sockc.motodash

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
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
import java.util.Locale

/** Parked/bench compatibility probe. Not an active navigator; no navigation, media or BLE commands. */
class MotoSurfaceCarService:CarAppService(){
    override fun createHostValidator():HostValidator=HostValidator.Builder(this)
        .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()
    override fun onCreateSession():Session=object:Session(){
        override fun onCreateScreen(intent:Intent):Screen=SurfaceProbeScreen(carContext)
    }
}
data class SurfaceProbeDiagnostic(
    val stage:String="未打开 RC1",val width:Int=0,val height:Int=0,val dpi:Int=0,
    val visible:String="—",val stable:String="—",val area:String="—",val layout:String="—",
    val frames:Long=0,val errors:Int=0
){
    fun report()="MotoDash Android Auto Surface RC1\nstage=$stage surface=${width}x$height dpi=$dpi\nvisible=$visible stable=$stable\narea=$area layout=$layout frames=$frames errors=$errors"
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
    private val draw=object:Runnable{
        override fun run(){
            if(!running)return
            render()
            handler.postDelayed(this,500)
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
        surface=null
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
            val old=surfaceContainer.surface
            handler.post{
                if(old===surface||surface?.isValid!=true){clearSurface();publish("Surface 已销毁")}
            }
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
                handler.post{running=true;publish("等待 Surface");handler.removeCallbacks(draw);handler.post(draw)}
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(callback)}
                    .onFailure{handler.post{errors++;publish("Surface 注册失败")}}
            }
            override fun onStop(owner:LifecycleOwner){
                runCatching{carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)}
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();publish("已离开 RC1")}
            }
            override fun onDestroy(owner:LifecycleOwner){
                handler.post{running=false;handler.removeCallbacks(draw);clearSurface();publish("RC1 已关闭");worker.quitSafely()}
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
            if(safe.usable){drawProbe(canvas,safe,layout.wide);painted=true}
        }catch(e:Exception){errors++;publish("绘制失败")}
        finally{
            c?.let{
                try{s.unlockCanvasAndPost(it);if(painted){frames++;publish("绘制中")}}catch(e:Exception){errors++;publish("提交画面失败")}
            }
        }
    }
    private fun drawProbe(c:Canvas,r:ProbeRect,wide:Boolean){
        val d=MonitorService.data.value
        val v=WebDashboardSnapshot.sample(d,SystemClock.elapsedRealtime(),SessionStore.state.value.rows,RidePreferences.read(carContext,d.pack))
        val day=v.day
        val bg=if(day)Color.rgb(232,239,244) else Color.rgb(9,17,26)
        val ink=if(day)Color.rgb(19,37,52) else Color.WHITE
        val muted=if(day)Color.rgb(67,88,106) else Color.rgb(172,190,204)
        val green=if(day)Color.rgb(0,120,88) else Color.rgb(66,227,176)
        val blue=if(day)Color.rgb(7,93,168) else Color.rgb(105,181,255)
        val amber=if(day)Color.rgb(153,85,0) else Color.rgb(255,208,113)
        c.drawColor(bg)
        c.save();c.clipRect(r.left,r.top,r.right,r.bottom)
        try{
            val w=r.width.toFloat();val h=r.height.toFloat();val x=r.left.toFloat();val y=r.top.toFloat()
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textAlign=Paint.Align.CENTER}
            fun text(t:String,center:Float,baseline:Float,size:Float,maxWidth:Float,color:Int,bold:Boolean=false){
                paint.typeface=if(bold)Typeface.create("sans-serif-medium",Typeface.NORMAL) else Typeface.DEFAULT
                paint.color=color;paint.textSize=size.coerceAtLeast(1f)
                val tw=paint.measureText(t)
                if(tw>maxWidth&&tw>0)paint.textSize=paint.textSize*maxWidth/tw
                c.drawText(t,center,baseline,paint)
            }
            fun fmt(n:Double?,digits:Int)=n?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%.${digits}f",it)}?:"—"
            val labelSize=minOf(h*.065f,w*.045f)
            text("MotoDash · RC1",x+w*.5f,y+h*.13f,labelSize,w*.88f,muted,true)
            text(fmt(v.speed,0),x+w*.26f,y+h*.50f,minOf(h*.27f,w*.25f),w*.45f,green,true)
            text(fmt(v.power,2),x+w*.74f,y+h*.50f,minOf(h*.24f,w*.22f),w*.45f,blue,true)
            text("GPS km/h",x+w*.26f,y+h*.61f,labelSize,w*.43f,muted)
            text("电池 kW",x+w*.74f,y+h*.61f,labelSize,w*.43f,muted)
            val soc=v.soc?.let{"$it%"}?:"—"
            val range=fmt(v.range,0)
            val delta=v.delta?.let{"$it mV"}?:"—"
            text("电量 $soc",x+w/6,y+h*.77f,labelSize*1.1f,w*.31f,ink,true)
            text("续航 $range km",x+w/2,y+h*.77f,labelSize*1.1f,w*.31f,ink,true)
            text("压差 $delta",x+w*5/6,y+h*.77f,labelSize*1.1f,w*.31f,ink,true)
            val status=when(v.state){"online"->"BMS 已连接";"protection"->"BMS 保护 · 停车核对";"warning"->"电池提醒 · 停车核对";else->"等待有效数据"}
            text(status+" · "+(if(wide)"宽屏区域" else "精简区域"),x+w/2,y+h*.90f,labelSize*.85f,w*.94f,if(v.state=="warning"||v.state=="protection")amber else muted)
        }finally{c.restore()}
    }
}
