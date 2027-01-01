package com.sockc.motodash

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.roundToInt

/** Service-owned standard Android overlay. No accessibility, touch injection or vehicle commands. */
class OverlayDashboard(private val context:Context,private val changed:(Boolean,String)->Unit){
    private val windowContext=if(Build.VERSION.SDK_INT>=30)runCatching{context.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,null)}.getOrDefault(context) else context
    private val wm=windowContext.getSystemService(WindowManager::class.java)
    private var root:LinearLayout?=null
    private var lp:WindowManager.LayoutParams?=null
    private var speed:TextView?=null;private var power:TextView?=null;private var soc:TextView?=null
    private var status:TextView?=null
    private var snapshotPack:String?=null
    private var snapshot:OfflineBattery?=null
    private var snapshotChecked=Long.MIN_VALUE
    private var wasLive=false
    private fun dp(n:Int)=(n*context.resources.displayMetrics.density).roundToInt()
    private fun label(s:String,size:Float,color:Int=Color.WHITE)=TextView(windowContext).apply{
        text=s;textSize=size;setTextColor(color);gravity=Gravity.CENTER;includeFontPadding=false
    }
    fun show(){
        if(root!=null)return
        if(!Settings.canDrawOverlays(context)){changed(false,"需要悬浮窗权限");return}
        val layout=WindowManager.LayoutParams(dp(228),WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT).apply{gravity=Gravity.TOP or Gravity.LEFT;x=dp(12);y=dp(100)}
        val box=LinearLayout(windowContext).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(10),dp(3),dp(10),dp(8))
            background=GradientDrawable().apply{setColor(0xf5212931.toInt());cornerRadius=dp(14).toFloat();setStroke(dp(1),0xff4a5a63.toInt())}
        }
        val top=LinearLayout(windowContext).apply{gravity=Gravity.CENTER_VERTICAL}
        val handle=label("⠿ MotoDash",12f,0xffc4ced8.toInt()).apply{gravity=Gravity.CENTER_VERTICAL or Gravity.LEFT;contentDescription="停车时拖动悬浮仪表"}
        top.addView(handle,LinearLayout.LayoutParams(0,dp(44),1f))
        val close=label("×",26f).apply{contentDescription="关闭悬浮仪表";setOnClickListener{hide("悬浮窗已关闭")}}
        top.addView(close,LinearLayout.LayoutParams(dp(44),dp(44)))
        box.addView(top)
        val fields=LinearLayout(windowContext).apply{orientation=LinearLayout.HORIZONTAL}
        fun metric(unit:String):TextView{
            val column=LinearLayout(windowContext).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER}
            val value=label("—",20f).apply{typeface=Typeface.DEFAULT_BOLD;setSingleLine(true)}
            column.addView(value,LinearLayout.LayoutParams(-1,dp(29)))
            column.addView(label(unit,11f,0xffc4ced8.toInt()),LinearLayout.LayoutParams(-1,dp(20)))
            fields.addView(column,LinearLayout.LayoutParams(0,-2,1f))
            return value
        }
        speed=metric("km/h · GPS");power=metric("kW");soc=metric("SOC")
        box.addView(fields)
        status=label("等待实时数据",11f,0xffc4ced8.toInt())
        box.addView(status,LinearLayout.LayoutParams(-1,dp(22)))
        var downX=0f;var downY=0f;var originalX=0;var originalY=0
        handle.setOnTouchListener{view,event->
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN->{downX=event.rawX;downY=event.rawY;originalX=layout.x;originalY=layout.y;true}
                MotionEvent.ACTION_MOVE->{layout.x=originalX+(event.rawX-downX).roundToInt();layout.y=originalY+(event.rawY-downY).roundToInt();clamp();true}
                MotionEvent.ACTION_UP->{view.performClick();true}
                MotionEvent.ACTION_CANCEL->true
                else->false
            }
        }
        try{wm.addView(box,layout);root=box;lp=layout;clamp();if(root!=null)changed(true,"悬浮窗已开启")}
        catch(e:Exception){runCatching{wm.removeViewImmediate(box)};root=null;lp=null;speed=null;power=null;soc=null;status=null;changed(false,"无法添加悬浮窗，请核对系统权限")}
    }
    @Suppress("DEPRECATION")
    fun clamp(){
        val v=root?:return;val p=lp?:return
        val (width,height)=if(Build.VERSION.SDK_INT>=30){
            val m=wm.currentWindowMetrics
            val insets=m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            (m.bounds.width()-insets.left-insets.right) to (m.bounds.height()-insets.top-insets.bottom)
        }else{val m=android.util.DisplayMetrics();wm.defaultDisplay.getMetrics(m);m.widthPixels to m.heightPixels}
        val maxX=(width-p.width).coerceAtLeast(0);val maxY=(height-maxOf(v.height,dp(126))).coerceAtLeast(0)
        p.x=p.x.coerceIn(0,maxX);p.y=p.y.coerceIn(0,maxY)
        runCatching{wm.updateViewLayout(v,p)}.onFailure{hide("悬浮窗已被系统关闭")}
    }
    fun render(d:Dashboard,now:Long){
        val v=root?:return
        if(!Settings.canDrawOverlays(context)||!d.active){hide("悬浮窗已停止");return}
        val locked=context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val screen=context.getSystemService(PowerManager::class.java).isInteractive
        v.visibility=if(locked||!screen)View.GONE else View.VISIBLE
        val m=RideDisplay.sample(d,now)
        speed?.text=m.speed?.let{String.format(Locale.US,"%.0f",it)}?:"—"
        power?.text=m.powerKw?.let{String.format(Locale.US,"%.1f",it)}?:"—"
        val pack=UnifiedEnergy.pack(d)
        val b=UnifiedEnergy.live(d,pack,now)
        val live=b!=null
        if(snapshotPack!=pack||wasLive!=live||snapshot?.battery?.family?.let{it!=d.bmsFamily}==true||snapshotChecked==Long.MIN_VALUE||!live&&now-snapshotChecked>=3000){
            snapshotPack=pack;wasLive=live;snapshotChecked=now
            snapshot=if(live)null else BatterySnapshotStore.read(context,pack,d.bmsFamily)
        }
        val selected=BatteryEngineStore.display(context,pack,b?:snapshot?.battery,b?.let{System.currentTimeMillis()-(now-d.batteryAt).coerceAtLeast(0)}?:snapshot?.capturedAt,live)
        soc?.text=selected.roundedSoc?.takeIf{live||selected.at!=null}?.let{(if(selected.estimated)"≈"else "")+"$it%"}?:"—"
        val enabled=context.getSharedPreferences("motodash",Context.MODE_PRIVATE).getBoolean("aa_dynamic_colors",true)
        speed?.setTextColor(MetricColorEngine.speedArgb(m.speed,false,enabled,false))
        power?.setTextColor(MetricColorEngine.argb(MetricColorEngine.power(m.powerKw,10.0,enabled)))
        soc?.setTextColor(MetricColorEngine.argb(MetricColorEngine.soc(selected.soc,b?.soc?.toDouble(),b==null,b?.protection?.let{it!=0L}==true,enabled)))
        status?.text=if(b==null)selected.at?.let{"离线 · "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(it))}?:"BMS 无实时数据" else if(b.protection!=0L||b.soc<=10)"BMS "+b.soc+"% · 停车核对"else selected.source
    }
    fun hide(message:String="悬浮窗已关闭"){
        val v=root;root=null;lp=null;speed=null;power=null;soc=null;status=null
        if(v!=null)runCatching{wm.removeViewImmediate(v)}
        changed(false,message)
    }
}

