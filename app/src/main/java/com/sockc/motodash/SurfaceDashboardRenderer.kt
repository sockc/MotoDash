package com.sockc.motodash

import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.cos
import kotlin.math.sin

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
    fun draw(c:Canvas,r:ProbeRect,wide:Boolean,frame:SurfaceFrame,day:Boolean,options:SurfaceOptions=SurfaceOptions(),wallpaper:Bitmap?=null){
        val v=frame.snapshot;val p=if(day)light else dark
        c.drawColor(p.bg);c.save();c.clipRect(r.left,r.top,r.right,r.bottom)
        try{
            val w=r.width.toFloat();val h=r.height.toFloat();val x=r.left.toFloat();val y=r.top.toFloat()
            val margin=min(w*.021f,h*.025f)
            if(wallpaper!=null&&!wallpaper.isRecycled){
                val scale=maxOf(w/wallpaper.width,h/wallpaper.height)
                val iw=wallpaper.width*scale;val ih=wallpaper.height*scale
                paint.style=Paint.Style.FILL;paint.alpha=options.brightness*255/100;paint.isFilterBitmap=true
                c.drawBitmap(wallpaper,null,RectF(x+(w-iw)/2,y+(h-ih)/2,x+(w+iw)/2,y+(h+ih)/2),paint)
                paint.alpha=255
            }
            fun text(t:String,cx:Float,baseline:Float,size:Float,maxW:Float,color:Int,bold:Boolean=false){
                paint.style=Paint.Style.FILL;paint.typeface=if(bold)medium else regular
                paint.textAlign=Paint.Align.CENTER;paint.color=color;paint.textSize=size.coerceAtLeast(1f)
                val tw=paint.measureText(t)
                if(tw>maxW&&tw>0)paint.textSize=paint.textSize*maxW/tw
                c.drawText(t,cx,baseline,paint)
            }
            fun panel(left:Float,top:Float,right:Float,bottom:Float,color:Int=p.panel){
                paint.style=Paint.Style.FILL;paint.color=color
                if(wallpaper!=null&&color==p.panel)paint.alpha=options.opacity*255/100
                val radius=min(right-left,bottom-top)*.12f
                c.drawRoundRect(left,top,right,bottom,radius,radius,paint);paint.alpha=255
            }
            val leftWidth=if(wide)w*.57f else w
            val statLabel=min(h*.044f,leftWidth*.041f)
            val state=when(v.state){"online"->"BMS 已连接";"protection"->"BMS 保护 · 停车核对";"warning"->"电池提醒 · 停车核对";else->"等待有效数据"}
            val statusColor=if(v.state=="online")p.green else if(v.state=="protection") { if(day)rgb(174,24,32) else rgb(255,118,124) } else if(v.state=="warning")p.amber else p.muted
            // No decorative header: use the host safe area's top edge.
            val gaugeTop=y+margin
            val gaugeBottom=y+h*(if(wide).62f else .55f)
            val cellW=(leftWidth-3*margin)/2
            val speedColor=SurfaceGaugeColors.speed(frame.speedArc,day)
            val powerColor=SurfaceGaugeColors.power(frame.powerArc,day)
            fun dial(index:Int,number:String,unit:String,label:String,arc:Double?,limit:Double,color:Int){
                val l=x+margin+index*(cellW+margin);val rr=l+cellW
                panel(l,gaugeTop,rr,gaugeBottom)
                val cx=(l+rr)/2
                val rad=min(cellW*.43f,(gaugeBottom-gaugeTop)*.43f)
                val cy=gaugeTop+rad*1.22f
                val oval=RectF(cx-rad,cy-rad,cx+rad,cy+rad)
                paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.ROUND;paint.strokeWidth=(rad*.13f).coerceAtLeast(2f);paint.color=p.line
                c.drawArc(oval,135f,270f,false,paint)
                if(arc!=null&&arc.isFinite()){
                    paint.color=color
                    val sweep=(abs(arc)/limit).coerceIn(0.0,1.0)*270.0
                    if(sweep>0)c.drawArc(oval,135f,sweep.toFloat(),false,paint)
                }
                // Fixed scale tick marks and endpoint; no extra animated ornament.
                paint.strokeCap=Paint.Cap.BUTT;paint.strokeWidth=(rad*.021f).coerceAtLeast(1f)
                paint.color=p.muted
                for(i in 0..12){
                    val a=Math.toRadians(135.0+270.0*i/12)
                    val outer=rad*.83f;val inner=rad*(if(i%3==0).73f else .78f)
                    c.drawLine(cx+cos(a).toFloat()*inner,cy+sin(a).toFloat()*inner,
                        cx+cos(a).toFloat()*outer,cy+sin(a).toFloat()*outer,paint)
                }
                // Readable digital values are independent from arc interpolation.
                text(number,cx,cy+rad*.14f,rad*(if(index==0).78f else .62f),cellW*.82f,color,true)
                text(unit,cx,cy+rad*.46f,rad*.24f,cellW*.8f,p.muted)
                text(label,cx,gaugeBottom-rad*.15f,min(rad*.27f,h*.052f),cellW*.90f,color,true)
            }
            dial(0,fmt(v.speed),"km/h",(v.speedSource?.label?:"定位")+" 时速",frame.speedArc,options.speedLimit.toDouble(),speedColor)
            dial(1,fmt(v.power,2),"kW",if(v.power==null)"电池功率" else if(v.power<0)"充入功率" else "放电功率",frame.powerArc,options.powerLimit.toDouble(),powerColor)
            val statTop=gaugeBottom+margin;val statBottom=y+h*(if(wide).87f else .76f)
            val statW=(leftWidth-4*margin)/3
            val stats=options.compact.map{it.label to it.value(v)}
            stats.forEachIndexed{i,pair->
                val l=x+margin+i*(statW+margin);panel(l,statTop,l+statW,statBottom)
                val cx=l+statW/2
                text(pair.first,cx,statTop+(statBottom-statTop)*.33f,statLabel,statW*.9f,p.muted)
                text(pair.second,cx,statTop+(statBottom-statTop)*.78f,min(h*.070f,statW*.26f),statW*.92f,if(options.compact[i]==SurfaceMetric.SOC)p.green else p.ink,true)
            }
            // Capacity and battery bar use only fresh BMS SOC and Ah; no inferred capacity.
            if(!wide){
                val top=statBottom+margin;val bottom=y+h*.92f
                panel(x+margin,top,x+leftWidth-margin,bottom)
                val capacity=if(v.remaining!=null&&v.capacity!=null)fmt(v.remaining,1)+" / "+fmt(v.capacity,1)+" Ah" else "—"
                text("剩余容量  "+capacity,x+leftWidth/2,top+(bottom-top)*.48f,min(h*.048f,leftWidth*.052f),leftWidth-4*margin,p.ink,true)
                val barL=x+2*margin;val barR=x+leftWidth-2*margin
                val barTop=top+(bottom-top)*.65f;val barBottom=top+(bottom-top)*.82f
                panel(barL,barTop,barR,barBottom,p.line)
                v.soc?.coerceIn(0,100)?.takeIf{it>0}?.let{panel(barL,barTop,barL+(barR-barL)*it/100f,barBottom,p.green)}
            }
            text(state+if(v.speedSource!=null)" · "+v.speedSource.label else " · 等待定位",x+leftWidth/2,y+h*.975f,min(h*.043f,leftWidth*.043f),leftWidth*.93f,statusColor)
            if(wide){
                val rw=w-leftWidth
                val detailW=(rw-3*margin)/2
                val detailTop=y+margin
                val rowH=(h*.92f-margin-3*margin)/4
                val data=options.wide.map{it.label to it.value(v)}
                data.forEachIndexed{i,pair->
                    val l=x+leftWidth+margin+(i%2)*(detailW+margin)
                    val top=detailTop+(i/2)*(rowH+margin)
                    panel(l,top,l+detailW,top+rowH)
                    val cx=l+detailW/2
                    text(pair.first,cx,top+rowH*.33f,min(h*.045f,detailW*.15f),detailW*.92f,p.muted)
                    text(pair.second,cx,top+rowH*.78f,min(h*.075f,detailW*.24f),detailW*.92f,p.ink,true)
                }
                text("详细数据请停车核对",x+leftWidth+rw/2,y+h*.975f,min(h*.043f,rw*.052f),rw*.9f,p.muted)
            }
        }finally{c.restore()}
    }
}
