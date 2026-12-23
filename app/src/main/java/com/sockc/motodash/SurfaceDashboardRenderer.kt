package com.sockc.motodash

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/** Original native dashboard. All text is contained inside the host-provided safe rectangle. */
class SurfaceDashboardRenderer{
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val regular=Typeface.create("sans-serif",Typeface.NORMAL)
    private val medium=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    private fun rgb(r:Int,g:Int,b:Int)=Color.rgb(r,g,b)
    private data class Palette(val bg:Int,val panel:Int,val ink:Int,val muted:Int,val line:Int,val green:Int,val blue:Int,val amber:Int)
    private val dark=Palette(rgb(9,17,26),rgb(18,30,42),Color.WHITE,rgb(173,190,204),rgb(43,60,74),rgb(66,227,176),rgb(105,181,255),rgb(255,208,113))
    private val light=Palette(rgb(232,239,244),Color.WHITE,rgb(19,37,52),rgb(67,88,106),rgb(195,210,220),rgb(0,120,88),rgb(7,93,168),rgb(153,85,0))
    private fun fmt(n:Double?,digits:Int=0)=n?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%.${digits}f",it)}?:"—"
    fun draw(c:Canvas,r:ProbeRect,wide:Boolean,frame:SurfaceFrame,day:Boolean){
        val v=frame.snapshot;val p=if(day)light else dark
        c.drawColor(p.bg);c.save();c.clipRect(r.left,r.top,r.right,r.bottom)
        try{
            val w=r.width.toFloat();val h=r.height.toFloat();val x=r.left.toFloat();val y=r.top.toFloat()
            val margin=min(w*.024f,h*.032f)
            fun text(t:String,cx:Float,baseline:Float,size:Float,maxW:Float,color:Int,bold:Boolean=false){
                paint.style=Paint.Style.FILL;paint.typeface=if(bold)medium else regular
                paint.textAlign=Paint.Align.CENTER;paint.color=color;paint.textSize=size.coerceAtLeast(1f)
                val tw=paint.measureText(t)
                if(tw>maxW&&tw>0)paint.textSize=paint.textSize*maxW/tw
                c.drawText(t,cx,baseline,paint)
            }
            fun panel(left:Float,top:Float,right:Float,bottom:Float,color:Int=p.panel){
                paint.style=Paint.Style.FILL;paint.color=color
                val radius=min(right-left,bottom-top)*.12f
                c.drawRoundRect(left,top,right,bottom,radius,radius,paint)
            }
            val leftWidth=if(wide)w*.56f else w
            val statLabel=min(h*.044f,leftWidth*.041f)
            val state=when(v.state){"online"->"BMS 已连接";"protection"->"BMS 保护 · 停车核对";"warning"->"电池提醒 · 停车核对";else->"等待有效数据"}
            val statusColor=if(v.state=="online")p.green else if(v.state=="warning"||v.state=="protection")p.amber else p.muted
            text("MotoDash",x+leftWidth*.5f,y+h*.072f,min(h*.059f,leftWidth*.052f),leftWidth*.9f,p.ink,true)
            if(wide)text("电池与行程",x+leftWidth+(w-leftWidth)*.5f,y+h*.072f,min(h*.059f,(w-leftWidth)*.075f),(w-leftWidth)*.9f,p.ink,true)
            val gaugeTop=y+h*.10f
            val gaugeBottom=y+h*.69f
            val cellW=(leftWidth-3*margin)/2
            val powerColor=if((v.power?:0.0)<0)p.green else p.blue
            fun dial(index:Int,number:String,unit:String,label:String,arc:Double?,limit:Double,color:Int){
                val l=x+margin+index*(cellW+margin);val rr=l+cellW
                panel(l,gaugeTop,rr,gaugeBottom)
                val cx=(l+rr)/2;val cy=gaugeTop+(gaugeBottom-gaugeTop)*.47f
                val rad=min(cellW*.405f,(gaugeBottom-gaugeTop)*.385f)
                val oval=RectF(cx-rad,cy-rad,cx+rad,cy+rad)
                paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.ROUND;paint.strokeWidth=(rad*.105f).coerceAtLeast(2f);paint.color=p.line
                c.drawArc(oval,135f,270f,false,paint)
                if(arc!=null&&arc.isFinite()){
                    paint.color=color
                    val sweep=(abs(arc)/limit).coerceIn(0.0,1.0)*270.0
                    if(sweep>0)c.drawArc(oval,135f,sweep.toFloat(),false,paint)
                }
                // Readable digital values are independent from arc interpolation.
                text(number,cx,cy+rad*.14f,rad*(if(index==0).78f else .62f),cellW*.82f,p.ink,true)
                text(unit,cx,cy+rad*.46f,rad*.24f,cellW*.8f,p.muted)
                text(label,cx,gaugeBottom-(gaugeBottom-gaugeTop)*.065f,min(rad*.23f,h*.047f),cellW*.90f,color,true)
            }
            dial(0,fmt(v.speed),"km/h","GPS 时速",frame.speedArc,120.0,p.green)
            dial(1,fmt(v.power,2),"kW",if(v.power==null)"电池功率" else if(v.power<0)"充入功率" else "放电功率",frame.powerArc,10.0,powerColor)
            val statTop=y+h*.72f;val statBottom=y+h*.90f
            val statW=(leftWidth-4*margin)/3
            val stats=listOf("电量" to (v.soc?.let{"$it%"}?:"—"),"估算续航" to (fmt(v.range)+" km"),"压差" to (v.delta?.let{"$it mV"}?:"—"))
            stats.forEachIndexed{i,pair->
                val l=x+margin+i*(statW+margin);panel(l,statTop,l+statW,statBottom)
                val cx=l+statW/2
                text(pair.first,cx,statTop+(statBottom-statTop)*.33f,statLabel,statW*.9f,p.muted)
                text(pair.second,cx,statTop+(statBottom-statTop)*.78f,min(h*.070f,statW*.26f),statW*.92f,if(i==0)p.green else p.ink,true)
            }
            text(state,x+leftWidth/2,y+h*.975f,min(h*.043f,leftWidth*.043f),leftWidth*.93f,statusColor)
            if(wide){
                val rw=w-leftWidth
                val detailW=(rw-3*margin)/2
                val detailTop=y+h*.10f
                val rowH=(h*.80f-3*margin)/4
                val data=listOf("总电压" to (fmt(v.voltage,2)+" V"),"电流" to (fmt(v.current,1)+" A"),
                    "剩余容量" to (fmt(v.remaining,1)+" Ah"),"额定容量" to (fmt(v.capacity,1)+" Ah"),
                    "电池温度" to (fmt(v.temp?.toDouble())+" °C"),"MOS 温度" to (fmt(v.mos?.toDouble())+" °C"),
                    "本次里程" to (fmt(v.distance,2)+" km"),"历史电耗" to (fmt(v.consumption)+" Wh/km"))
                data.forEachIndexed{i,pair->
                    val l=x+leftWidth+margin+(i%2)*(detailW+margin)
                    val top=detailTop+(i/2)*(rowH+margin)
                    panel(l,top,l+detailW,top+rowH)
                    val cx=l+detailW/2
                    text(pair.first,cx,top+rowH*.33f,min(h*.045f,detailW*.15f),detailW*.92f,p.muted)
                    text(pair.second,cx,top+rowH*.78f,min(h*.063f,detailW*.21f),detailW*.92f,p.ink,true)
                }
                text("详细数据请停车核对",x+leftWidth+rw/2,y+h*.975f,min(h*.043f,rw*.052f),rw*.9f,p.muted)
            }
        }finally{c.restore()}
    }
}
