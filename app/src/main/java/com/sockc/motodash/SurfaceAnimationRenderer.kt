package com.sockc.motodash

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import kotlin.math.*

/** Actual host-safe view, shared by the AA renderer and settings preview. */
class SurfaceAnimationRenderer {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val bold=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    private val regular=Typeface.create("sans-serif",Typeface.NORMAL)
    fun draw(c:Canvas,r:ProbeRect,wide:Boolean,v:WebDashboardSnapshot,a:SurfaceAnimationFrame,day:Boolean){
        if(!r.usable)return
        val w=r.width.toFloat();val h=r.height.toFloat();val x=r.left.toFloat();val y=r.top.toFloat()
        val ink=if(day)Color.rgb(18,42,55)else Color.WHITE
        val muted=if(day)Color.rgb(60,85,96)else Color.rgb(169,191,202)
        val accent=if(a.isCharge){if(day)Color.rgb(0,119,78)else Color.rgb(64,225,158)}else{if(day)Color.rgb(11,91,164)else Color.rgb(62,205,244)}
        val secondary=if(day)Color.rgb(94,67,173)else Color.rgb(158,115,255)
        val panel=if(day)Color.argb(235,242,248,250)else Color.argb(220,17,30,39)
        val track=if(day)Color.rgb(202,220,228)else Color.rgb(48,69,81)
        val phase=if(a.movingArt)(a.phaseMs%4000L)/4000f else 0f
        val wave=sin(phase*2*PI).toFloat()
        fun fill(color:Int){paint.style=Paint.Style.FILL;paint.color=color;paint.shader=null}
        fun stroke(color:Int,size:Float){fill(color);paint.style=Paint.Style.STROKE;paint.strokeWidth=size.coerceAtLeast(.6f);paint.strokeCap=Paint.Cap.ROUND}
        fun txt(s:String,cx:Float,baseline:Float,size:Float,width:Float,color:Int=ink,strong:Boolean=false){
            fill(color);paint.typeface=if(strong)bold else regular;paint.textAlign=Paint.Align.CENTER;paint.textSize=size.coerceAtLeast(1f)
            val tw=paint.measureText(s);if(tw>width&&tw>0)paint.textSize*=width/tw
            c.drawText(s,cx,baseline,paint)
        }
        fun rounded(l:Float,t:Float,rr:Float,b:Float,col:Int,radius:Float=6f){
            if(rr<=l||b<=t)return
            fill(col);c.drawRoundRect(l,t,rr,b,radius,radius,paint)
        }
        fun line(l:Float,t:Float,rr:Float,b:Float,col:Int,size:Float){stroke(col,size);c.drawLine(l,t,rr,b,paint)}
        fun fmt(n:Double?,digits:Int,u:String)=n?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%."+digits+"f",it)+u}?:"—"
        val soc=v.soc?.takeIf{it in 0..100&&(!a.isCharge||v.power!=null)}
        val ratio=(soc?:0)/100f
        val status=when(a.scene){
            SurfaceAnimationScene.BOOT->"仪表启动"
            SurfaceAnimationScene.STANDBY->"车辆已就绪"
            SurfaceAnimationScene.CHARGING->"正在充电"
            SurfaceAnimationScene.PAUSED->"充电暂停 / 待确认"
            SurfaceAnimationScene.COMPLETE->if(a.full)"已充满"else "充电结束"
        }
        val compact=!wide||w/h<1.55f
        c.save()
        try{
            c.clipRect(r.left,r.top,r.right,r.bottom)
            val gap=min(w,h)*.014f
            rounded(x+gap,y+gap,x+w-gap,y+h-gap,panel,gap*3)
            val headerH=h*.12f
            txt(if(a.etaSource!=null)status+" · "+a.etaSource else status,x+w*.5f,y+h*.087f,min(h*.071f,w*.055f),w*.9f,accent,true)
            val timesH=if(a.isCharge){if(compact)h*.30f else h*.26f}else 0f
            val bottom=y+h-timesH-gap
            val visual=if(compact)RectF(x+w*.12f,y+headerH,x+w*.88f,y+headerH+(bottom-y-headerH)*.62f)
                else RectF(x+gap,y+headerH,x+w*.41f,bottom-gap)
            val cx=visual.centerX();val cy=visual.centerY()
            val rad=min(visual.width(),visual.height())*.40f
            fun circle(radius:Float,color:Int,width:Float){stroke(color,width);c.drawCircle(cx,cy,radius,paint)}
            fun arc(radius:Float,start:Float,sweep:Float,color:Int,width:Float){
                stroke(color,width);c.drawArc(RectF(cx-radius,cy-radius,cx+radius,cy+radius),start,sweep,false,paint)
            }
            if(!a.isCharge){
                val speed=v.speed?.takeIf{!v.speedEstimated&&it.isFinite()&&it>=0}
                val digits=if(speed!=null&&speed<1&&speed>0)1 else 0
                val speedText=fmt(speed,digits,"")
                when(a.options.standbyTheme){
                    StandbyAnimationTheme.HALO->{
                        circle(rad,track,rad*.12f)
                        val sweep=if(a.scene==SurfaceAnimationScene.BOOT&&a.movingArt)(a.phaseMs/1800f).coerceIn(.08f,1f)*360f else 235f
                        arc(rad,-90f+phase*360f,sweep,accent,rad*.12f)
                        arc(rad,-90f+phase*360f+242f,100f,secondary,rad*.08f)
                        circle(rad*.83f,track,rad*.025f)
                    }
                    StandbyAnimationTheme.MECHANICAL->{
                        arc(rad,-220f,260f,track,rad*.045f)
                        if(a.movingArt)arc(rad*.96f,-220f+phase*230f,25f,accent,rad*.025f)
                        for(i in 0..20){
                            val angle=(-220+i*13)*PI/180
                            val inner=rad*(if(i%5==0).81f else .91f)
                            line(cx+(cos(angle)*inner).toFloat(),cy+(sin(angle)*inner).toFloat(),cx+(cos(angle)*rad).toFloat(),cy+(sin(angle)*rad).toFloat(),if(i<=2)accent else muted,rad*.025f)
                        }
                        val angle=(-220+if(a.scene==SurfaceAnimationScene.BOOT&&a.movingArt)sin((a.phaseMs/1800.0).coerceIn(0.0,1.0)*PI)*260 else 0.0)*PI/180
                        line(cx,cy,cx+(cos(angle)*rad*.72).toFloat(),cy+(sin(angle)*rad*.72).toFloat(),accent,rad*.045f)
                    }
                    StandbyAnimationTheme.PULSE->{
                        val path=Path()
                        for(i in 0..48){val px=visual.left+i*visual.width()/48
                            val yy=cy+sin(i*.56+phase*2*PI).toFloat()*rad*.25f*(.4f+.6f*abs(sin(i*.18).toFloat()))
                            if(i==0)path.moveTo(px,yy)else path.lineTo(px,yy)}
                        stroke(accent,rad*.045f);c.drawPath(path,paint)
                    }
                    StandbyAnimationTheme.DIGITAL->{
                        rounded(cx-rad,cy+rad*.48f,cx+rad,cy+rad*.6f,track,rad*.05f)
                        if(soc!=null)rounded(cx-rad,cy+rad*.48f,cx-rad+2*rad*ratio,cy+rad*.6f,accent,rad*.05f)
                        if(a.movingArt&&soc!=null&&ratio>0.05f){val pos=cx-rad+2*rad*ratio*phase;line(pos,cy+rad*.49f,pos,cy+rad*.59f,ink,rad*.018f)}
                    }
                }
                // Numbers are actual data; the moving pointer is decorative only during the visible boot intro.
                val numberY=if(a.options.standbyTheme==StandbyAnimationTheme.MECHANICAL)cy+rad*.54f else if(a.options.standbyTheme==StandbyAnimationTheme.PULSE)cy-rad*.40f else cy+rad*.18f
                txt(speedText,cx,numberY,rad*.72f,visual.width()*.88f,ink,true)
                txt("km/h",cx,numberY+rad*.27f,rad*.20f,visual.width()*.80f,muted)
            }else{
                when(a.options.chargeTheme){
                    ChargeAnimationTheme.LIQUID->{
                        val bw=rad*.92f;val bh=rad*1.83f
                        val box=RectF(cx-bw*.60f,cy-bh*.5f,cx+bw*.60f,cy+bh*.5f)
                        rounded(cx-bw*.20f,box.top-rad*.10f,cx+bw*.20f,box.top,track,rad*.035f)
                        rounded(box.left,box.top,box.right,box.bottom,track,rad*.10f)
                        if(soc!=null&&ratio>0){
                            val inner=RectF(box.left+rad*.045f,box.top+rad*.045f,box.right-rad*.045f,box.bottom-rad*.045f)
                            c.save();val clip=Path();clip.addRoundRect(inner,rad*.07f,rad*.07f,Path.Direction.CW);c.clipPath(clip)
                            val top=inner.bottom-inner.height()*ratio
                            val liquid=Path();liquid.moveTo(inner.left,top)
                            for(i in 0..24){val xx=inner.left+inner.width()*i/24f
                                val amp=if(a.movingArt)rad*.055f*min(ratio,1-ratio)*2 else 0f
                                liquid.lineTo(xx,top+sin(i*.40+phase*2*PI).toFloat()*amp)}
                            liquid.lineTo(inner.right,inner.bottom);liquid.lineTo(inner.left,inner.bottom);liquid.close()
                            fill(accent);c.drawPath(liquid,paint);c.restore()
                        }
                    }
                    ChargeAnimationTheme.RING->{
                        circle(rad,track,rad*.15f);if(soc!=null)arc(rad,-90f,ratio*360f,accent,rad*.15f)
                        if(a.movingArt&&soc!=null)arc(rad*.77f,-90f+phase*360f,45f,secondary,rad*.045f)
                    }
                    ChargeAnimationTheme.MATRIX->{
                        val cell=rad*.34f;val left=cx-2.5f*cell;val start=cy-rad*.65f
                        for(i in 0..9){val l=left+(i%5)*cell;val t=start+(i/5)*cell
                            rounded(l,t,l+cell*.82f,t+cell*.78f,if(soc!=null&&i<floor(ratio*10).toInt()){if(a.movingArt&&i==(phase*floor(ratio*10)).toInt())secondary else accent}else track,cell*.13f)}
                    }
                    ChargeAnimationTheme.BAR->{
                        rounded(cx-rad,cy+rad*.34f,cx+rad,cy+rad*.56f,track,rad*.09f)
                        if(soc!=null)rounded(cx-rad,cy+rad*.34f,cx-rad+rad*2*ratio,cy+rad*.56f,accent,rad*.09f)
                        if(a.movingArt&&ratio>.08f)line(cx-rad+rad*2*ratio*(.15f+.8f*phase),cy+rad*.38f,cx-rad+rad*2*ratio*(.15f+.8f*phase),cy+rad*.52f,ink,rad*.022f)
                    }
                }
                val numberY=when(a.options.chargeTheme){ChargeAnimationTheme.MATRIX->cy+rad*.66f;ChargeAnimationTheme.BAR->cy+rad*.06f;else->cy+rad*.16f}
                val primary=if(a.options.chargeTheme==ChargeAnimationTheme.LIQUID&&soc!=null&&ratio>.54f)Color.rgb(10,43,31)else ink
                txt(soc?.let{"$it%"}?:"—",cx,numberY,rad*.62f,visual.width()*.82f,primary,true)
            }
            val fields=if(a.isCharge)listOf("充电功率" to fmt(v.power?.let{-it}?.takeIf{it>=0},2," kW"),
                "充电电流" to fmt(v.current?.let{-it}?.takeIf{it>=0},1," A"),"总电压" to fmt(v.voltage,1," V"),
                "本次充入" to fmt(a.chargeAh,2," Ah"),"充入电量" to fmt(a.chargeWh?.div(1000),2," kWh"),
                "总历时" to SurfaceAnimationFrame.duration(a.elapsedSeconds?.div(60)?.toInt()))
            else listOf("电量" to (v.soc?.let{"$it%"}?:"—"),"预计续航" to fmt(v.range,0," km"),"总电压" to fmt(v.voltage,1," V"),"电芯压差" to (v.delta?.let{"$it mV"}?:"—"))
            val grid=if(compact)RectF(x+gap,visual.bottom,x+w-gap,bottom)else RectF(x+w*.42f,y+headerH,x+w-gap,bottom)
            val cols=if(a.isCharge&&compact)3 else 2
            val rows=(fields.size+cols-1)/cols
            val cw=grid.width()/cols;val rh=grid.height()/rows
            fields.forEachIndexed{i,field->
                val mid=grid.left+(i%cols+.5f)*cw;val top=grid.top+i/cols*rh
                txt(field.first,mid,top+rh*.31f,min(rh*.25f,cw*.14f),cw*.92f,muted)
                txt(field.second,mid,top+rh*.76f,min(rh*.38f,cw*.22f),cw*.94f,ink,true)
            }
            if(a.isCharge){
                line(x+2*gap,bottom,x+w-2*gap,bottom,track,1f)
                val timeFields=listOf("开始充电" to SurfaceAnimationFrame.timestamp(a.startWall),
                    "预计剩余时间" to SurfaceAnimationFrame.duration(a.etaMinutes),
                    "预计充满时刻" to SurfaceAnimationFrame.timestamp(a.finishWall))
                if(compact){
                    val rh=(y+h-gap-bottom)/3
                    timeFields.forEachIndexed{i,t->
                        val by=bottom+(i+.63f)*rh
                        txt(t.first,x+w*.25f,by,min(rh*.46f,w*.045f),w*.42f,muted)
                        txt(t.second,x+w*.72f,by,min(rh*.58f,w*.054f),w*.50f,if(i==0)ink else accent,true)
                    }
                }else{
                    val th=y+h-gap-bottom;val cw=w/3
                    timeFields.forEachIndexed{i,t->
                        val mid=x+(i+.5f)*cw
                        txt(t.first,mid,bottom+th*.32f,min(th*.24f,cw*.11f),cw*.94f,muted)
                        txt(t.second,mid,bottom+th*.70f,min(th*.32f,cw*.15f),cw*.95f,if(i==0)ink else accent,true)
                    }
                }
            }
        }finally{c.restore()}
    }
}
