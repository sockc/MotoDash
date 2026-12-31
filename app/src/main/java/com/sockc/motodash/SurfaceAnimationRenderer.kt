package com.sockc.motodash

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Locale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.*

/** Same-day times are concise; cross-day finish estimates remain unambiguous. */
internal object SurfaceAnimationText {
    fun time(at:Long?, referenceWall:Long, zone:ZoneId=ZoneId.systemDefault()):String {
        if(at==null||at<=0||referenceWall<=0)return "—"
        val date=Instant.ofEpochMilli(at).atZone(zone)
        val today=Instant.ofEpochMilli(referenceWall).atZone(zone).toLocalDate()
        val clock=date.format(DateTimeFormatter.ofPattern("HH:mm",Locale.ROOT))
        return when(date.toLocalDate()){
            today->clock
            today.plusDays(1)->"明天 $clock"
            else->date.format(DateTimeFormatter.ofPattern(if(date.year==today.year)"MM-dd HH:mm" else "yyyy-MM-dd HH:mm",Locale.ROOT))
        }
    }
    fun elapsed(seconds:Long?):String=seconds?.takeIf{it>=0}?.let{
        val minutes=it/60
        if(minutes==0L)"${it}s" else if(minutes<60)"${minutes}m" else "${minutes/60}h ${minutes%60}m"
    }?:"—"
    data class ChargeFields(val status:String,val soc:Int?,val historical:Boolean,val metrics:List<Pair<String,String>>,val times:List<Pair<String,String>>)
    fun chargeFields(v:WebDashboardSnapshot,a:SurfaceAnimationFrame,wall:Long,zone:ZoneId=ZoneId.systemDefault()):ChargeFields{
        val live=a.liveData&&v.power?.isFinite()==true
        val hasCapacity=live||v.capacitySnapshotAt?.let{it>0}==true
        val flow=live&&a.scene==SurfaceAnimationScene.CHARGING&&v.power?.let{it<0}==true&&v.current?.let{it.isFinite()&&it<0}==true
        val estimate=flow&&a.etaMinutes!=null&&a.etaMinutes>0&&a.finishWall!=null&&a.finishWall>=wall&&a.etaSource!=null
        fun n(value:Double?,digits:Int,u:String)=value?.takeIf{it.isFinite()&&it>=0}?.let{String.format(Locale.ROOT,"%."+digits+"f",it)+u}?:"—"
        val kw=v.power?.let{-it}.takeIf{flow}
        val power=if(kw!=null&&kw.isFinite()&&kw>=0&&kw<1)n(kw*1000,0," W")else n(kw,2," kW")
        val statusText=buildString{
            append(status(if(a.scene==SurfaceAnimationScene.CHARGING&&!flow)SurfaceAnimationScene.AWAITING else a.scene,a.full))
            if(!live)append(" · 数据过期")
            else if(estimate)append(" · "+a.etaSource)
            if(v.capacityEstimated&&hasCapacity)append(" · 容量估算")
        }
        return ChargeFields(statusText,v.soc?.takeIf{hasCapacity&&it in 0..100},!live,
            listOf("充电功率" to power,"充电电流" to n(v.current?.let{-it}.takeIf{flow},1," A"),
                "总电压" to n(v.voltage.takeIf{live},1," V"),"剩余容量" to n(v.remaining.takeIf{hasCapacity},1," Ah"),
                "本次充入" to n(a.chargeAh,2," Ah"),"充入电量" to n(a.chargeWh?.div(1000),2," kWh")),
            listOf("开始充电" to time(a.startWall,wall,zone),"有效充电" to elapsed(a.effectiveSeconds),
                "总历时" to elapsed(a.elapsedSeconds),"预计剩余" to (if(estimate)SurfaceAnimationFrame.duration(a.etaMinutes)else "—"),
                "预计充满" to (if(estimate)time(a.finishWall,wall,zone)else "—")))
    }
    fun status(scene:SurfaceAnimationScene,full:Boolean)=when(scene){
        SurfaceAnimationScene.BOOT->"仪表启动"
        SurfaceAnimationScene.STANDBY->"车辆已就绪"
        SurfaceAnimationScene.CHARGING->"正在充电"
        SurfaceAnimationScene.PAUSED->"充电暂停"
        SurfaceAnimationScene.AWAITING->"充电状态待确认"
        SurfaceAnimationScene.COMPLETE->if(full)"已充满"else "充电结束"
    }
}
/** Actual host-safe view, shared by the AA renderer and settings preview. */
class SurfaceAnimationRenderer {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val fxRing by lazy { SurfaceFxRingRenderer() }
    private val fxStandby by lazy { SurfaceFxStandbyRenderer() }
    private val bold=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    private val regular=Typeface.create("sans-serif",Typeface.NORMAL)
    fun draw(c:Canvas,r:ProbeRect,wide:Boolean,v:WebDashboardSnapshot,a:SurfaceAnimationFrame,day:Boolean,decorativeBounds:ProbeRect=r){
        if(!r.usable)return
        val w=r.width.toFloat();val h=r.height.toFloat();val x=r.left.toFloat();val y=r.top.toFloat()
        val ink=if(day)Color.rgb(18,42,55)else Color.WHITE
        val muted=if(day)Color.rgb(38,62,72)else Color.rgb(207,222,230)
        val accent=when(a.scene){
            SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.AWAITING->if(day)Color.rgb(133,84,0)else Color.rgb(255,206,102)
            SurfaceAnimationScene.CHARGING,SurfaceAnimationScene.COMPLETE->if(day)Color.rgb(0,112,70)else Color.rgb(64,235,158)
            else->if(day)Color.rgb(11,91,164)else Color.rgb(62,205,244)
        }
        val secondary=if(day)Color.rgb(94,67,173)else Color.rgb(158,115,255)
        val panel=if(day)Color.argb(241,242,248,250)else Color.argb(238,12,24,33)
        val track=if(day)Color.rgb(202,220,228)else Color.rgb(48,69,81)
        val animate=a.movingArt&&(!a.isCharge||a.liveData&&v.power?.let{it.isFinite()&&it<0}==true&&v.current?.let{it.isFinite()&&it<0}==true&&a.scene==SurfaceAnimationScene.CHARGING)
        val phase=if(animate)(a.phaseMs%4000L)/4000f else 0f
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
        val charge=if(a.isCharge)SurfaceAnimationText.chargeFields(v,a,a.observedWall?:System.currentTimeMillis())else null
        val soc=if(a.isCharge)charge?.soc else v.soc?.takeIf{it in 0..100}
        val ratio=(soc?:0)/100f
        val status=charge?.status?:SurfaceAnimationText.status(a.scene,a.full)
        if(charge!=null&&a.options.chargeTheme==ChargeAnimationTheme.RING){
            val layout=SurfaceFxRingLayout.calculate(r,decorativeBounds,wide)
            val sprite=a.ringVehicle
            if(layout!=null&&sprite!=null&&fxRing.draw(c,layout,charge,a,day,animate,sprite))return
        }
        if(!a.isCharge&&a.options.standbyTheme==StandbyAnimationTheme.FX){
            val layout=SurfaceFxStandbyLayout.calculate(r,decorativeBounds,wide)
            val sprite=a.ringVehicle
            if(layout!=null&&sprite!=null&&fxStandby.draw(c,layout,v,a,day,animate,sprite))return
        }
        // Host split is independently laid out. Side-by-side puts high-priority SOC and
        // power on the same eye line even in the calibrated Elook split viewport.
        val compact=!wide||w/h<1.45f
        val stacked=w/h<.82f
        c.save()
        try{
            c.clipRect(r.left,r.top,r.right,r.bottom)
            val gap=min(w,h)*.012f
            rounded(x+gap,y+gap,x+w-gap,y+h-gap,panel,gap*3)
            val headerH=h*.105f
            txt(status,x+w*.5f,y+h*.074f,min(h*.069f,w*.054f),w*.94f,accent,true)
            val timesH=if(a.isCharge){if(compact)h*.28f else h*.22f}else 0f
            val bottom=y+h-timesH-gap
            val bodyTop=y+headerH+gap
            val bodyH=(bottom-bodyTop-gap).coerceAtLeast(1f)
            val visual=if(stacked)RectF(x+gap,bodyTop,x+w-gap,bodyTop+bodyH*(if(a.isCharge).45f else .60f))
                else RectF(x+gap,bodyTop,x+w*(if(compact).40f else .41f),bottom-gap)
            val cx=visual.centerX();val cy=visual.centerY()
            val rad=min(visual.width(),visual.height())*(if(a.isCharge).46f else .43f)
            fun circle(radius:Float,color:Int,width:Float){stroke(color,width);c.drawCircle(cx,cy,radius,paint)}
            fun arc(radius:Float,start:Float,sweep:Float,color:Int,width:Float){
                stroke(color,width);c.drawArc(RectF(cx-radius,cy-radius,cx+radius,cy+radius),start,sweep,false,paint)
            }
            if(!a.isCharge){
                val speed=v.speed?.takeIf{!v.speedEstimated&&it.isFinite()&&it>=0}
                val digits=if(speed!=null&&speed<1&&speed>0)1 else 0
                val speedText=fmt(speed,digits,"")
                when(a.options.standbyTheme){
                    StandbyAnimationTheme.HALO,StandbyAnimationTheme.FX->{
                        circle(rad,track,rad*.12f)
                        val sweep=if(a.scene==SurfaceAnimationScene.BOOT&&animate)(a.phaseMs/1800f).coerceIn(.08f,1f)*360f else 235f
                        arc(rad,-90f+phase*360f,sweep,accent,rad*.12f)
                        arc(rad,-90f+phase*360f+242f,100f,secondary,rad*.08f)
                        circle(rad*.83f,track,rad*.025f)
                    }
                    StandbyAnimationTheme.MECHANICAL->{
                        arc(rad,-220f,260f,track,rad*.045f)
                        if(animate)arc(rad*.96f,-220f+phase*230f,25f,accent,rad*.025f)
                        for(i in 0..20){
                            val angle=(-220+i*13)*PI/180
                            val inner=rad*(if(i%5==0).81f else .91f)
                            line(cx+(cos(angle)*inner).toFloat(),cy+(sin(angle)*inner).toFloat(),cx+(cos(angle)*rad).toFloat(),cy+(sin(angle)*rad).toFloat(),if(i<=2)accent else muted,rad*.025f)
                        }
                        val angle=(-220+if(a.scene==SurfaceAnimationScene.BOOT&&animate)sin((a.phaseMs/1800.0).coerceIn(0.0,1.0)*PI)*260 else 0.0)*PI/180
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
                        if(animate&&soc!=null&&ratio>0.05f){val pos=cx-rad+2*rad*ratio*phase;line(pos,cy+rad*.49f,pos,cy+rad*.59f,ink,rad*.018f)}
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
                            val save=c.save();try{
                            val clip=Path();clip.addRoundRect(inner,rad*.07f,rad*.07f,Path.Direction.CW);c.clipPath(clip)
                            val top=inner.bottom-inner.height()*ratio
                            val liquid=Path();liquid.moveTo(inner.left,top)
                            for(i in 0..24){val xx=inner.left+inner.width()*i/24f
                                val amp=if(animate)rad*.055f*min(ratio,1-ratio)*2 else 0f
                                liquid.lineTo(xx,top+sin(i*.40+phase*2*PI).toFloat()*amp)}
                            liquid.lineTo(inner.right,inner.bottom);liquid.lineTo(inner.left,inner.bottom);liquid.close()
                            fill(accent);c.drawPath(liquid,paint)
                            }finally{c.restoreToCount(save)}
                        }
                    }
                    ChargeAnimationTheme.RING->{
                        circle(rad*.98f,track,rad*.12f);if(soc!=null&&ratio>0)arc(rad*.98f,-90f,ratio*360f,accent,rad*.12f)
                        if(animate&&soc!=null)arc(rad*.77f,-90f+phase*360f,45f,secondary,rad*.045f)
                    }
                    ChargeAnimationTheme.MATRIX->{
                        val cell=rad*.34f;val left=cx-2.5f*cell;val start=cy-rad*.65f
                        for(i in 0..9){val l=left+(i%5)*cell;val t=start+(i/5)*cell
                            rounded(l,t,l+cell*.82f,t+cell*.78f,if(soc!=null&&i<floor(ratio*10).toInt()){if(animate&&i==(phase*floor(ratio*10)).toInt())secondary else accent}else track,cell*.13f)}
                    }
                    ChargeAnimationTheme.BAR->{
                        rounded(cx-rad,cy+rad*.34f,cx+rad,cy+rad*.56f,track,rad*.09f)
                        if(soc!=null)rounded(cx-rad,cy+rad*.34f,cx-rad+rad*2*ratio,cy+rad*.56f,accent,rad*.09f)
                        if(animate&&ratio>.08f)line(cx-rad+rad*2*ratio*(.15f+.8f*phase),cy+rad*.38f,cx-rad+rad*2*ratio*(.15f+.8f*phase),cy+rad*.52f,ink,rad*.022f)
                    }
                }
                val numberY=when(a.options.chargeTheme){ChargeAnimationTheme.MATRIX->cy+rad*.66f;ChargeAnimationTheme.BAR->cy+rad*.06f;else->cy+rad*.16f}
                val liquid=a.options.chargeTheme==ChargeAnimationTheme.LIQUID
                // A contrasting plate keeps SOC legible at the moving liquid boundary.
                if(liquid)rounded(cx-rad*.57f,numberY-rad*.58f,cx+rad*.57f,numberY+rad*.16f,
                    if(day)Color.argb(242,242,248,250)else Color.argb(242,12,24,33),rad*.08f)
                txt(soc?.let{"$it%"}?:"—",cx,numberY,rad*.67f,if(liquid)rad*1.04f else visual.width()*.88f,ink,true)
            }
            val fields=charge?.metrics?:listOf("电量" to (v.soc?.let{"$it%"}?:"—"),"预计续航" to fmt(v.range,0," km"),"总电压" to fmt(v.voltage,1," V"),"电芯压差" to (v.delta?.let{"$it mV"}?:"—"))
            val grid=if(stacked)RectF(x+gap,visual.bottom+gap,x+w-gap,bottom-gap)
                else RectF(visual.right+gap,bodyTop,x+w-gap,bottom-gap)
            val cols=if(stacked&&w>=220f&&a.isCharge)3 else 2
            fun drawFields(items:List<Pair<String,String>>,box:RectF,nCols:Int,time:Boolean=false){
                val rows=(items.size+nCols-1)/nCols
                val cw=box.width()/nCols;val rh=box.height()/rows
                items.forEachIndexed{i,field->
                    val mid=box.left+(i%nCols+.5f)*cw;val top=box.top+i/nCols*rh
                    // Larger, bold values and a high-contrast muted label; all widths fit
                    // the actual safe viewport and remain bounded for small split hosts.
                    txt(field.first,mid,top+rh*.31f,min(rh*.28f,cw*.145f),cw*.93f,muted)
                    val color=if(time&&i>=3&&field.second!="—")accent else ink
                    txt(field.second,mid,top+rh*.79f,min(rh*.44f,cw*.25f),cw*.96f,color,true)
                }
            }
            drawFields(fields,grid,cols)
            if(charge!=null){
                line(x+2*gap,bottom,x+w-2*gap,bottom,track,max(1f,h*.003f))
                val timeGrid=RectF(x+gap,bottom+gap,x+w-gap,y+h-gap)
                // All five time values are visible without opening detail or
                // inventing a charging deadline from a paused/expired sample.
                drawFields(charge.times,timeGrid,if(!compact)5 else if(w>=220f)3 else 2,true)
            }
        }finally{c.restore()}
    }
}
