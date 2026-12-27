package com.sockc.motodash

import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Shader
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
    private fun tone(t:MetricTone,p:Palette)=when(t){
        MetricTone.NORMAL->p.ink;MetricTone.GREEN->p.green;MetricTone.BLUE->p.blue
        MetricTone.YELLOW->if(p==light)rgb(125,94,0) else rgb(237,218,87)
        MetricTone.ORANGE->p.amber;MetricTone.RED->if(p==light)rgb(174,24,32)else rgb(255,118,124)
        MetricTone.MUTED->p.muted
    }
    private var previousSoc:MetricTone?=null
    private var frameSoc:MetricTone=MetricTone.MUTED
    private fun metricColor(m:SurfaceMetric,v:WebDashboardSnapshot,o:SurfaceOptions,p:Palette):Int{
        val value=MetricColorEngine.surface(m,v,o)
        return tone(if(m in setOf(SurfaceMetric.SOC,SurfaceMetric.REMAIN,SurfaceMetric.RANGE,SurfaceMetric.DYNAMIC,SurfaceMetric.ENERGY,SurfaceMetric.R30,SurfaceMetric.R40,SurfaceMetric.R50,SurfaceMetric.R60,SurfaceMetric.R70,SurfaceMetric.R80)&&value!=MetricTone.MUTED)frameSoc else value,p)
    }
    private fun fmt(n:Double?,digits:Int=0)=n?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%.${digits}f",it)}?:"—"
    fun draw(c:Canvas,r:ProbeRect,wide:Boolean,frame:SurfaceFrame,day:Boolean,options:SurfaceOptions=SurfaceOptions(),wallpaper:Bitmap?=null,page:SurfacePage=SurfacePage.DASH,dpi:Int=160,pagesEnabled:Boolean=false,nativeTabs:Boolean=false,topBand:ProbeRect?=null,criticalBounds:ProbeRect=r,history:List<LiveDetailPoint> = emptyList(),now:Long=0L,fieldHit:((SurfaceFieldHit)->Unit)?=null,view:SurfaceView=SurfaceView.defaults(page).first()){
        val v=frame.snapshot;val p=if(day)light else dark
        val soc=MetricColorEngine.surface(SurfaceMetric.SOC,v,options)
        frameSoc=MetricColorEngine.stabilizeSoc(previousSoc,soc,v.soc?.toDouble()?.let{minOf(it,v.rawSoc?.toDouble()?:it)})
        previousSoc=frameSoc

        // Paint a continuous background across the host surface; all actual
        // critical telemetry stays inside the host rectangle; the calibrated extension may be occluded.
        c.drawColor(p.bg)
        if(wallpaper!=null&&!wallpaper.isRecycled){
            val cw=c.width.toFloat();val ch=c.height.toFloat()
            val scale=maxOf(cw/wallpaper.width,ch/wallpaper.height)
            val iw=wallpaper.width*scale;val ih=wallpaper.height*scale
            val l=((r.left+r.right-iw)/2).coerceIn(minOf(0f,cw-iw),0f)
            paint.style=Paint.Style.FILL;paint.alpha=options.brightness*255/100;paint.isFilterBitmap=true
            c.drawBitmap(wallpaper,null,RectF(l,(ch-ih)/2,l+iw,(ch+ih)/2),paint)
            paint.alpha=255
        }else{
            paint.style=Paint.Style.FILL;paint.color=Color.WHITE
            paint.shader=LinearGradient(0f,0f,0f,c.height.toFloat().coerceAtLeast(1f),p.bg,p.line,Shader.TileMode.CLAMP)
            c.drawRect(0f,0f,c.width.toFloat(),c.height.toFloat(),paint)
            paint.shader=null
        }
        c.save()
        try{
            val w=r.width.toFloat();val fullH=r.height.toFloat();val x=r.left.toFloat();val fullY=r.top.toFloat()
            val margin=min(w*.016f,fullH*.016f)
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
            val validTop=topBand?.takeIf{it.usable&&it.bottom<=r.top&&it.left>=r.left&&it.right<=r.right}
            val tripMetrics=listOf(SurfaceMetric.TRIP_DISTANCE,SurfaceMetric.TRIP_AH,SurfaceMetric.TRIP_EFF)
            val base=SurfacePageLayout.content(r,dpi,wide,nativeTabs)

            if(wide){
                c.clipRect(r.left,r.top,r.right,r.bottom)
                if(!nativeTabs){
                val hh=SurfacePageLayout.headerHeight(r,dpi).toFloat()
                val tabW=w/4
                SurfacePage.entries.forEachIndexed{i,tab->
                    val l=x+i*tabW+margin*.5f
                    val active=page==tab
                    panel(l,fullY+margin*.35f,l+tabW-margin,fullY+hh-margin*.55f,if(active)p.line else p.panel)
                    text(tab.label,x+(i+.5f)*tabW,fullY+hh*.61f,min(hh*.43f,tabW*.17f),tabW*.85f,if(active)p.green else if(pagesEnabled)p.ink else p.muted,true)
                }
                }
                if(page!=SurfacePage.DASH&&pagesEnabled){
                    drawDetail(c,base,page,v,p,::text,::panel,criticalBounds.top,options,view)
                    return
                }
            }
            fun hit(group:SurfaceFieldGroup,i:Int,l:Float,t:Float,rr:Float,b:Float){
                fieldHit?.invoke(SurfaceFieldHit(SurfaceFieldSlot(group,i),ProbeRect(l.toInt(),t.toInt(),rr.toInt(),b.toInt())))
            }
            fun topFields(band:ProbeRect,metrics:List<SurfaceMetric>,group:SurfaceFieldGroup){
                c.save();c.clipRect(band.left,band.top,band.right,band.bottom)
                val ww=band.width.toFloat();val hh=band.height.toFloat()
                val visible=if(ww<96)metrics.take(1)else metrics
                val unit=ww/visible.size.coerceAtLeast(1)
                visible.forEachIndexed{i,m->
                    val l=band.left+i*unit;val mid=l+unit/2
                    panel(l,band.top.toFloat(),l+unit-margin*.4f,band.bottom.toFloat())
                    text(m.label,mid,band.top+hh*.33f,min(hh*.25f,unit*.20f),unit*.94f,p.muted)
                    text(m.value(v),mid,band.top+hh*.76f,min(hh*.40f,unit*.26f),unit*.94f,metricColor(m,v,options,p),true)
                    hit(group,i,l,band.top.toFloat(),l+unit,band.bottom.toFloat())
                }
                c.restore()
            }
            if(options.isCurve(wide)){
                val safe=base.intersect(criticalBounds)
                if(safe.usable){
                    if(!wide&&validTop!=null)topFields(validTop,options.curveTopFields,SurfaceFieldGroup.CURVE_TOP)
                    // Extend only the noncritical graph into a calibrated upper band.
                    // Critical live numbers, warnings and footer stay in the guaranteed core.
                    val chartTop=if(wide)base.top else safe.top
                    c.clipRect(safe.left,chartTop,safe.right,safe.bottom)
                    val content=if(!wide&&validTop==null){
                        val h=SurfaceProbeLayout.statusHeight(safe.height,dpi)
                        val band=ProbeRect(safe.left,safe.top,safe.right,safe.top+h)
                        topFields(band,options.curveTopFields,SurfaceFieldGroup.CURVE_TOP)
                        ProbeRect(safe.left,safe.top+h,safe.right,safe.bottom)
                    }else safe
                    drawCurve(c,content,v,p,options,history,now,::text,::panel,wide,fieldHit,chartTop)
                }
                return
            }
            val state=when(v.state){"online"->v.batterySource;"protection"->"BMS 保护 · 停车核对";"warning"->"BMS "+(v.rawSoc?.let{"$it% · "}?:"")+"停车核对";else->v.rangeSnapshotAt?.let{"离线续航 · "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(it))}?:v.wakeStatus?:"等待 BMS"}
            val statusColor=if(v.state=="online")p.green else if(v.state=="protection") { if(day)rgb(174,24,32) else rgb(255,118,124) } else if(v.state=="warning")p.amber else p.muted
            // The top-right hint is redundant; important alerts remain in the reliable body.
            val statusInBand=!wide&&validTop!=null
            val showSafeStatus=!wide&&!statusInBand
            val sh=if(showSafeStatus)min(SurfaceProbeLayout.statusHeight(base.height,dpi),(base.height*.07f).toInt()).coerceAtLeast(1) else 0
            val headerB=base.top+sh
            val info=if(v.speedEstimated)"预估时速" else v.speedSource?.label?:"等待定位"
            if(statusInBand)topFields(validTop!!,options.topMetrics,SurfaceFieldGroup.TOP)
            if(!wide)c.clipRect(r.left,r.top,r.right,r.bottom)
            if(sh>0)topFields(ProbeRect(base.left,base.top,base.right,headerB),options.topMetrics,SurfaceFieldGroup.TOP)
            // Wide warning text only when needed, inside the reliable lower region.
            val alertH=if(wide&&(v.state!="online"||v.capacityEstimated))SurfaceProbeLayout.statusHeight(base.height,dpi) else 0
            val body=ProbeRect(base.left,headerB,base.right,base.bottom-alertH)
            if(alertH>0){
                panel(x+margin,body.bottom.toFloat(),x+w-margin,base.bottom.toFloat())
                text(state,x+w/2,body.bottom+alertH*.73f,min(alertH*.62f,w*.04f),w*.94f,statusColor,true)
            }
            val h=body.height.toFloat();val y=body.top.toFloat()
            val socColor=metricColor(SurfaceMetric.SOC,v,options,p)
            val footerH=if(wide)0f else min(h*.045f,14f)
            val leftWidth=if(wide)w*.57f else w
            val statLabel=min(h*.048f,leftWidth*.041f)
            val gaugeTop=y+margin
            val compact=if(wide)null else CompactDashboardLayout.rows(y,body.bottom-margin-footerH,margin,
                SurfaceProbeLayout.showCompactTrip(body.width,body.height,dpi))
            val gaugeBottom=compact?.gaugeBottom?: (y+h*.72f)
            val cellW=(leftWidth-3*margin)/2
            val speedColor=MetricColorEngine.speedArgb(v.speed,v.speedEstimated,options.dynamicColors,day)
            val powerColor=tone(MetricColorEngine.power(v.power,options.powerLimit.toDouble(),options.dynamicColors),p)
            fun dial(index:Int,number:String,unit:String,label:String,arc:Double?,limit:Double,color:Int){
                val l=x+margin+index*(cellW+margin);val rr=l+cellW
                panel(l,gaugeTop,rr,gaugeBottom)
                val cx=(l+rr)/2
                val rad=minOf(cellW*.43f,(gaugeBottom-gaugeTop)*(if(wide).40f else .43f),if(wide)(gaugeBottom-criticalBounds.top)*.60f else Float.MAX_VALUE).coerceAtLeast(1f)
                // Upper arc can extend, but the live speed/power digits remain in the host-safe region.
                val cy=maxOf(gaugeTop+rad*1.15f,if(wide)criticalBounds.top+rad*.73f else gaugeTop+rad*1.15f)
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
            dial(0,fmt(v.speed),"km/h",if(v.speedEstimated)"预估时速" else (v.speedSource?.label?:"定位")+" 时速",frame.speedArc,options.speedLimit.toDouble(),speedColor)
            dial(1,fmt(v.power,2),"kW",if(v.power==null)"电池功率" else if(v.power<0)"充入功率" else "放电功率",frame.powerArc,options.powerLimit.toDouble(),powerColor)
            val statTop=compact?.statTop?: (gaugeBottom+margin)
            val statBottom=compact?.let{it.statTop+it.rowHeight}?: (y+h*.985f)
            val statW=(leftWidth-4*margin)/3
            fun metricRow(metrics:List<SurfaceMetric>,top:Float,bottom:Float,editable:Boolean=false){
                val rh=bottom-top
                metrics.forEachIndexed{i,m->
                    val l=x+margin+i*(statW+margin);panel(l,top,l+statW,bottom)
                    if(editable)hit(SurfaceFieldGroup.PRIMARY,i,l,top,l+statW,bottom)
                    val cx=l+statW/2
                    val labelSize=if(wide)statLabel else min(rh*.32f,statW*.17f)
                    val valueSize=if(wide)min(h*.070f,statW*.26f) else min(rh*.43f,statW*.26f)
                    text(m.label,cx,top+rh*.33f,labelSize,statW*.9f,p.muted)
                    val partial=m==SurfaceMetric.TRIP_EFF&&v.tripKmPerAh!=null&&v.surfaceTrip?.estimated==true
                    text((if(partial)"≈" else "")+m.value(v),cx,top+rh*.78f,valueSize,statW*.92f,if(partial)p.amber else metricColor(m,v,options,p),true)
                }
            }
            metricRow(if(wide)options.widePrimary else options.compact,statTop,statBottom,true)
            compact?.let{rows->rows.tripTop?.let{metricRow(tripMetrics,it,it+rows.rowHeight)}}
            // Capacity and battery bar use only fresh BMS SOC and Ah; no inferred capacity.
            if(!wide){
                val slots=checkNotNull(compact);val top=slots.capacityTop;val bottom=slots.bottom
                panel(x+margin,top,x+leftWidth-margin,bottom)
                hit(SurfaceFieldGroup.BOTTOM,0,x+margin,top,x+leftWidth-margin,bottom)
                val capacity=if(v.remaining!=null&&v.capacity!=null)(if(v.capacityEstimated)"≈"else "")+fmt(v.remaining,1)+" / "+fmt(v.capacity,1)+" Ah" else "—"
                text(if(options.bottomMetric==SurfaceMetric.REMAIN)"剩余容量  "+capacity else options.bottomMetric.label+"  "+options.bottomMetric.value(v),x+leftWidth/2,top+(bottom-top)*.48f,min(h*.048f,leftWidth*.052f),leftWidth-4*margin,metricColor(options.bottomMetric,v,options,p),true)
                val barL=x+2*margin;val barR=x+leftWidth-2*margin
                val barTop=top+(bottom-top)*.65f;val barBottom=top+(bottom-top)*.82f
                panel(barL,barTop,barR,barBottom,p.line)
                v.soc?.coerceIn(0,100)?.takeIf{it>0}?.let{panel(barL,barTop,barL+(barR-barL)*it/100f,barBottom,socColor)}
                text(state+" · "+info,x+w/2,body.bottom-margin*.25f,min(footerH*.93f,w*.037f),w*.96f,statusColor,true)
            }
            if(wide){
                val rw=w-leftWidth
                val detailW=(rw-3*margin)/2
                val rows=SurfaceMetricGrid.rows(y+margin,body.bottom-margin,margin,4,criticalBounds.top)
                val rowH=rows.height
                val data=options.wide.map{it.label to it.value(v)}
                data.forEachIndexed{i,pair->
                    val l=x+leftWidth+margin+(i%2)*(detailW+margin)
                    val top=rows.rowTop(i/2)
                    panel(l,top,l+detailW,top+rowH)
                    hit(SurfaceFieldGroup.SIDE,i,l,top,l+detailW,top+rowH)
                    val cx=l+detailW/2
                    text(pair.first,cx,top+rowH*.34f,min(rowH*.28f,detailW*.16f),detailW*.92f,p.muted)
                    text(pair.second,cx,top+rowH*.78f,min(rowH*.39f,detailW*.24f),detailW*.92f,metricColor(options.wide[i],v,options,p),true)
                }
            }
        }finally{c.restore()}
    }

    private fun drawCurve(c:Canvas,r:ProbeRect,v:WebDashboardSnapshot,p:Palette,o:SurfaceOptions,history:List<LiveDetailPoint>,now:Long,
        text:(String,Float,Float,Float,Float,Int,Boolean)->Unit,panel:(Float,Float,Float,Float,Int)->Unit,wide:Boolean,fieldHit:((SurfaceFieldHit)->Unit)?,chartTop:Int){
        val slots=SurfaceCurveModel.layout(r)
        val a=slots.arrangement
        val g=min(r.width*.015f,r.height*.015f).coerceAtLeast(1f)
        val side=a==CurveArrangement.WIDE||a==CurveArrangement.COMPACT_SIDE
        val core=slots.core
        val cw=core.width.toFloat();val ch=core.height.toFloat();val cx=core.left+cw/2
        val speedColor=MetricColorEngine.speedArgb(v.speed,v.speedEstimated,o.dynamicColors,p==light)
        val powerColor=tone(MetricColorEngine.power(v.power,o.powerLimit.toDouble(),o.dynamicColors),p)
        val state=when(v.state){"protection"->"BMS 保护 · 停车核对";"warning"->"BMS "+(v.rawSoc?.let{"$it% · "}?:"")+"停车核对";"online"->v.batterySource;else->"离线 · "+v.batterySource}
        val stateColor=if(v.state=="online")p.green else if(v.state=="protection"||v.state=="warning")p.amber else p.muted
        panel(core.left+g,core.top+g,core.right-g,core.bottom-g,p.panel)
        text(state,cx,core.top+ch*.13f,min(ch*.11f,cw*.13f),cw*.94f,stateColor,true)
        if(side){
            text(fmt(v.speed),cx,core.top+ch*.37f,min(ch*.27f,cw*.48f),cw*.92f,speedColor,true)
            text(if(v.speedEstimated)"km/h · 预估" else "km/h",cx,core.top+ch*.48f,min(ch*.075f,cw*.13f),cw*.92f,p.muted,false)
            text(fmt(v.power,2),cx,core.top+ch*.70f,min(ch*.21f,cw*.34f),cw*.92f,powerColor,true)
            text("kW",cx,core.top+ch*.80f,min(ch*.075f,cw*.13f),cw*.92f,p.muted,false)
            text(if(wide)fmt(v.voltage,1)+" V · "+fmt(v.current,1)+" A" else SurfaceMetric.SOC.value(v)+" · "+SurfaceMetric.RANGE.value(v),cx,core.top+ch*.94f,min(ch*.065f,cw*.10f),cw*.92f,p.ink,false)
        }else{
            val m1=core.left+cw*.25f;val m2=core.left+cw*.75f
            text(fmt(v.speed),m1,core.top+ch*.60f,min(ch*.43f,cw*.24f),cw*.45f,speedColor,true)
            text(fmt(v.power,2),m2,core.top+ch*.60f,min(ch*.34f,cw*.17f),cw*.45f,powerColor,true)
            text(if(v.speedEstimated)"km/h · 预估" else "km/h",m1,core.top+ch*.74f,min(ch*.12f,cw*.06f),cw*.45f,p.muted,false)
            text("kW",m2,core.top+ch*.74f,min(ch*.12f,cw*.06f),cw*.45f,p.muted,false)
            text("SOC "+SurfaceMetric.SOC.value(v),m1,core.top+ch*.94f,min(ch*.13f,cw*.06f),cw*.45f,metricColor(SurfaceMetric.SOC,v,o,p),true)
            text("续航 "+SurfaceMetric.RANGE.value(v),m2,core.top+ch*.94f,min(ch*.13f,cw*.06f),cw*.45f,metricColor(SurfaceMetric.RANGE,v,o,p),true)
        }
        if(wide&&chartTop<r.top&&side){
            // Redundant connection/source summary above the guaranteed live numbers.
            panel(core.left+g,chartTop+g,core.right-g,core.top-g,p.panel)
            val bandH=(core.top-chartTop).toFloat()
            text(state,cx,chartTop+bandH*.40f,min(bandH*.30f,cw*.12f),cw*.93f,stateColor,true)
            text(if(v.speedEstimated)"预估时速" else v.speedSource?.label?:"等待定位",cx,chartTop+bandH*.77f,min(bandH*.25f,cw*.10f),cw*.93f,p.muted,false)
        }
        val q=if(wide&&side)slots.chart.copy(top=minOf(chartTop,slots.chart.top))else slots.chart
        val w=q.width.toFloat();val h=q.height.toFloat()
        if(w>12&&h>12){
            val metrics=listOfNotNull(o.curvePrimary,o.curveSecondary?.takeUnless{it==o.curvePrimary})
            val colors=if(o.curveSwapColors)listOf(p.amber,p.green)else listOf(p.green,p.amber)
            val runs=metrics.map{SurfaceCurveModel.runs(history,it,now,o.curveSeconds)}
            val scales=metrics.mapIndexed{i,m->SurfaceCurveModel.scale(m,runs[i].flatten().map{it.second},o.curveFixed,o.speedLimit,o.powerLimit)}
            val axis=min(w*.10f,h*.19f).coerceAtLeast(4f)
            val l=q.left+axis;val rr=q.right-axis;val t=q.top+h*.16f;val bb=q.bottom-h*.17f
            val labelSize=min(h*.075f,w*.045f).coerceAtLeast(3f)
            val legendW=w/(metrics.size+1)
            metrics.forEachIndexed{i,m->text(m.label+" "+m.unit,q.left+legendW*(i+.5f),q.top+h*.10f,labelSize,legendW*.96f,colors[i],true)}
            text("${o.curveSeconds}s",q.right-legendW/2,q.top+h*.10f,labelSize,legendW*.9f,p.muted,false)
            fun y(vv:Double,i:Int):Float{val (low,high)=scales[i];return bb-((vv-low)/(high-low)).coerceIn(0.0,1.0).toFloat()*(bb-t)}
            paint.style=Paint.Style.STROKE;paint.strokeWidth=1f;paint.color=p.line
            for(j in 0..4){
                val yy=t+(bb-t)*j/4
                c.drawLine(l,yy,rr,yy,paint)
                scales.forEachIndexed{i,(low,high)->
                    val n=high-(high-low)*j/4
                    text(fmt(n,if(metrics[i]==LiveMetric.VOLTAGE||metrics[i]==LiveMetric.POWER)1 else 0),if(i==0)q.left+axis*.5f else q.right-axis*.5f,yy+labelSize*.30f,labelSize*.82f,axis*.94f,colors[i],false)
                }
                paint.style=Paint.Style.STROKE;paint.strokeWidth=1f;paint.color=p.line
            }
            metrics.forEachIndexed{i,m->
                if(m==LiveMetric.POWER||m==LiveMetric.CURRENT){paint.color=colors[i];paint.alpha=110;c.drawLine(l,y(0.0,i),rr,y(0.0,i),paint);paint.alpha=255}
                c.save();c.clipRect(l,t,rr,bb)
                for(run in runs[i]){
                    if(run.isEmpty())continue
                    fun xx(at:Long)=l+((at-(now-o.curveSeconds*1000L)).toDouble()/(o.curveSeconds*1000L)).toFloat()*(rr-l)
                    val path=android.graphics.Path()
                    run.forEachIndexed{j,(at,value)->if(j==0)path.moveTo(xx(at),y(value,i))else path.lineTo(xx(at),y(value,i))}
                    if(o.curveArea&&run.size>1){
                        val area=android.graphics.Path(path);val zero=if(m==LiveMetric.POWER||m==LiveMetric.CURRENT)y(0.0,i)else bb
                        area.lineTo(xx(run.last().first),zero);area.lineTo(xx(run.first().first),zero);area.close()
                        paint.style=Paint.Style.FILL;paint.color=colors[i];paint.alpha=30;c.drawPath(area,paint);paint.alpha=255
                    }
                    paint.style=Paint.Style.STROKE;paint.strokeWidth=maxOf(1.2f,min(w,h)*.014f);paint.color=colors[i];paint.strokeJoin=Paint.Join.ROUND
                    if(run.size==1)c.drawCircle(xx(run[0].first),y(run[0].second,i),paint.strokeWidth,paint)else c.drawPath(path,paint)
                }
                c.restore()
            }
            text("-${o.curveSeconds}s",l+axis*.6f,q.bottom-h*.045f,labelSize,axis*2,p.muted,false)
            text("-${o.curveSeconds/2}s",(l+rr)/2,q.bottom-h*.045f,labelSize,w*.25f,p.muted,false)
            text("现在",rr-axis*.4f,q.bottom-h*.045f,labelSize,axis*2,p.muted,false)
        }
        val f=slots.footer;val fh=f.height.toFloat();val fw=f.width.toFloat()
        val fields=if(wide)o.curveWideFields else o.curveCompactFields
        val visible=if(a==CurveArrangement.TINY)fields.take(2)else fields
        val ww=fw/visible.size.coerceAtLeast(1)
        val hasOffline=v.rangeSnapshotAt!=null
        visible.forEachIndexed{i,m->
            val mid=f.left+ww*(i+.5f)
            fieldHit?.invoke(SurfaceFieldHit(SurfaceFieldSlot(if(wide)SurfaceFieldGroup.CURVE_WIDE else SurfaceFieldGroup.CURVE_COMPACT,i),ProbeRect((f.left+i*ww).toInt(),f.top,(f.left+(i+1)*ww).toInt(),f.bottom)))
            text(m.label,mid,f.top+fh*.31f,min(fh*.25f,ww*.14f),ww*.94f,p.muted,false)
            text(m.value(v),mid,f.top+fh*(if(hasOffline).63f else .82f),min(fh*.36f,ww*.20f),ww*.94f,metricColor(m,v,o,p),true)
        }
        if(hasOffline)text("续航快照 "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(v.rangeSnapshotAt!!)),f.left+fw/2,f.bottom-g,min(fh*.22f,fw*.04f),fw*.96f,p.amber,false)
    }

    private fun drawDetail(c:Canvas,r:ProbeRect,page:SurfacePage,v:WebDashboardSnapshot,p:Palette,
        text:(String,Float,Float,Float,Float,Int,Boolean)->Unit,
        panel:(Float,Float,Float,Float,Int)->Unit,safeTop:Int,o:SurfaceOptions,requested:SurfaceView){
        val view=requested.takeIf{it.page==page}?:SurfaceView.defaults(page).first()
        val w=r.width.toFloat();val x=r.left.toFloat()
        // The calibrated upper band can be occluded; retain critical numbers in the guaranteed region.
        val y=maxOf(r.top,safeTop).toFloat();val h=r.bottom-y
        if(h<=12)return
        val g=min(w*.012f,h*.016f)
        if(y-r.top>30){
            text(page.label+" · "+v.batterySource,x+w/2,r.top+(y-r.top)*.60f,min((y-r.top)*.28f,w*.032f),w*.94f,p.muted,false)
        }
        fun unit(n:Double?,digits:Int,u:String)=if(n==null||!n.isFinite())"—" else fmt(n,digits)+u
        val start=y+h*.12f;val end=y+h*.88f
        text(view.label,x+w/2,y+h*.085f,min(h*.067f,w*.045f),w*.94f,p.ink,true)
        data class Item(val label:String,val value:String,val color:Int)
        fun item(label:String,value:String,color:Int=p.ink)=Item(label,value,if(value=="—")p.muted else color)
        fun m(metric:SurfaceMetric)=item(metric.label,metric.value(v),metricColor(metric,v,o,p))
        fun grid(items:List<Item>,cols:Int){
            val rows=(items.size+cols-1)/cols
            if(rows==0)return
            val ww=(w-(cols+1)*g)/cols;val hh=(end-start-(rows-1)*g)/rows
            items.forEachIndexed{i,d->
                val l=x+g+i%cols*(ww+g);val t=start+i/cols*(hh+g)
                panel(l,t,l+ww,t+hh,p.panel)
                text(d.label,l+ww/2,t+hh*.33f,min(hh*.29f,ww*.14f),ww*.94f,p.muted,false)
                text(d.value,l+ww/2,t+hh*.78f,min(hh*.39f,ww*.25f),ww*.94f,d.color,true)
            }
        }
        fun bars(data:List<Pair<String,Double?>>,suffix:String,colors:Int=p.green){
            val rh=(end-start)/data.size.coerceAtLeast(1);val lw=w*.20f;val vw=w*.22f
            val max=data.mapNotNull{it.second?.takeIf{n->n>0&&n.isFinite()}}.maxOrNull()?:1.0
            data.forEachIndexed{i,(label,n)->
                val t=start+i*rh;val l=x+lw;val rr=x+w-vw
                panel(x+g,t+g*.2f,x+w-g,t+rh-g*.2f,p.panel)
                text(label,x+lw/2,t+rh*.68f,rh*.58f,lw*.95f,p.ink,true)
                panel(l,t+rh*.32f,rr,t+rh*.70f,p.line)
                if(n!=null&&n.isFinite()&&n>0)panel(l,t+rh*.32f,l+(rr-l)*(n/max).coerceIn(0.0,1.0).toFloat(),t+rh*.70f,colors)
                text(unit(n,if(suffix==" Wh/km")1 else 0,suffix),rr+vw/2,t+rh*.68f,rh*.59f,vw*.93f,if(n==null)p.muted else colors,true)
            }
        }
        fun period(t:SurfacePeriod?):String{
            grid(listOf(item("骑行次数",t?.count?.toString()?:"—"),item("已记录里程",unit(t?.km,2," km")),item("净耗容量",unit(t?.netAh,2," Ah")),
                item("净耗电量",unit(t?.netWh?.div(1000),3," kWh")),item("平均电耗",unit(t?.whKm,1," Wh/km")),item("实测时长",unit(t?.seconds?.div(60),0," min"))),3)
            return if(t==null)"等待本地历史" else if(t.partial)"含部分采样 · 仅统计已记录数据" else "本地已记录骑行 · 按起始日期归属"
        }
        val footer=when(view){
            SurfaceView.RANGE_SUMMARY->{grid(listOf(m(SurfaceMetric.RANGE),m(SurfaceMetric.ENERGY),m(SurfaceMetric.SOC),m(SurfaceMetric.REMAIN),m(SurfaceMetric.HISTORY),m(SurfaceMetric.RECENT)),3);"动态预测 · 依据历史净电耗 · 非保证续航"}
            SurfaceView.RANGE_SPEED->{bars((20..80 step 10).map{n->(if(n in v.referenceRanges)"≈ " else "")+"${n-5}–${n+5} km/h" to v.speedRanges.firstOrNull{it.first==n}?.second}," km",metricColor(SurfaceMetric.RANGE,v,o,p));"实际骑行分档 · ≈ 参考 · — 样本不足"}
            SurfaceView.RANGE_LIVE->{
                val live=if(v.speed!=null&&v.speed>=5&&v.power!=null)v.power*1000/v.speed else null
                grid(listOf(item("瞬时净电耗",unit(live,1," Wh/km"),tone(MetricColorEngine.consumption(live,v.consumption,o.dynamicColors),p)),m(SurfaceMetric.CURRENT),m(SurfaceMetric.VOLTAGE),m(SurfaceMetric.AVERAGE),m(SurfaceMetric.RECENT),m(SurfaceMetric.HISTORY)),3)
                "瞬时值仅在时速≥5 km/h显示 · 非平均电耗"
            }
            SurfaceView.RANGE_HISTORY->{bars(v.historyViews?.daily?:List(7){ "—" to null }," Wh/km");"近7天有效配对历史 · 无足量样本留空"}
            SurfaceView.TRIP_CURRENT->{
                val t=v.surfaceTrip
                grid(listOf(item("行程里程",unit(t?.km,2," km")),item("净耗容量",unit(t?.netAh,2," Ah")),item("平均电效",unit(t?.kmPerAh,2," km/Ah")),
                    item("放电容量",unit(t?.outAh,2," Ah")),item("回充容量",unit(t?.returnedAh,2," Ah"),p.green),item("净耗电量",unit(t?.kwh,3," kWh")),
                    item("平均电耗",unit(t?.whPerKm,1," Wh/km"),tone(MetricColorEngine.consumption(t?.whPerKm,v.consumption,o.dynamicColors),p)),item("平均时速",unit(t?.averageKmh,1," km/h")),item("最高时速",unit(t?.maxSpeed,0," km/h"))),3)
                (if(t==null)"等待行程" else if(t.live)"记录中" else "最近一次已记录骑行")+(t?.samplingLabel?.let{" · "+it}?:"")
            }
            SurfaceView.TRIP_CYCLE->{val t=v.historyViews?.cycle
                grid(listOf(item("周期里程",unit(t?.km,2," km")),item("骑行净耗",unit(t?.ah,2," Ah")),item("净耗电量",unit(t?.wh?.div(1000),3," kWh")),
                    item("骑行次数",t?.rides?.toString()?:"—"),item("BMS计数充入",unit(t?.inAh,2," Ah")),item("BMS计数放出",unit(t?.outAh,2," Ah"))),3)
                if(t==null)"尚无确认并结束的外部充电" else "起点 "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(t.anchor))+(if(t.incomplete)" · 部分采样/计数待核对" else " · 已记录")
            }
            SurfaceView.TRIP_TODAY->period(v.historyViews?.today)
            SurfaceView.TRIP_WEEK->period(v.historyViews?.week)
            SurfaceView.BATTERY_LIVE->{grid(listOf(SurfaceMetric.SOC,SurfaceMetric.REMAIN,SurfaceMetric.CAPACITY,SurfaceMetric.VOLTAGE,SurfaceMetric.CURRENT,SurfaceMetric.DELTA,SurfaceMetric.TEMP,SurfaceMetric.MOS,SurfaceMetric.ENERGY,SurfaceMetric.MIN,SurfaceMetric.MAX).map(::m)+item("电池状态",v.state.let{when(it){"online"->"已连接";"warning"->"提醒";"protection"->"保护";else->"等待数据"}}),4);v.batterySource+" · 原始电压温度只读"}
            SurfaceView.BATTERY_CELLS->{
                if(v.cells.isEmpty())text("停车且实时速度有效时显示单体电压",x+w/2,(start+end)/2,h*.075f,w*.94f,p.muted,true)
                else {val low=v.cells.minOrNull();val high=v.cells.maxOrNull()
                    grid(v.cells.mapIndexed{i,n->item("#${i+1}",unit(n/1000.0,3," V"),if(v.protectionBits!=0L&&MetricColorEngine.voltage(n/1000.0,v.warningBits,v.protectionBits,true)==MetricTone.RED)tone(MetricTone.RED,p) else if(o.dynamicColors&&low!=high&&n==low)p.amber else if(o.dynamicColors&&low!=high&&n==high)p.blue else p.ink)},if(v.cells.size>20)8 else 5)}
                "最低/最高为相对标记 · 不代表电芯损坏"
            }
            SurfaceView.BATTERY_COMPARE->{
                grid(listOf(item("BMS 电量",unit(v.rawSoc?.toDouble(),0,"%")),item("Dash 估算电量",unit(v.dashSoc,1,"%")),m(SurfaceMetric.SOC),
                    item("BMS 剩余",unit(v.rawRemaining,3," Ah")),item("Dash 估算剩余",unit(v.dashRemaining,3," Ah")),item("差值 Dash−BMS",unit(v.dashRemaining?.let{d->v.rawRemaining?.let{d-it}},3," Ah"))),3)
                "Dash 可信度 "+(v.dashConfidence?:"—")+" · 仪表 "+v.batterySource
            }
            SurfaceView.BATTERY_TEMP->{grid(listOf(m(SurfaceMetric.TEMP),m(SurfaceMetric.MOS),m(SurfaceMetric.DELTA),m(SurfaceMetric.MIN),m(SurfaceMetric.MAX),m(SurfaceMetric.VOLTAGE)),3);"实时 BMS · 颜色提示非保护阈值"}
            else->""
        }
        val message=when(v.state){
            "protection"->"BMS 保护 · 请停车核对"
            "warning"->"电池提醒 · 请停车核对"
            "waiting","stopped"->if(v.rangeSnapshotAt!=null&&page==SurfacePage.RANGE)"离线续航 · "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(v.rangeSnapshotAt)) else "离线 · "+footer
            else->footer
        }
        val color=when(v.state){"protection"->tone(MetricTone.RED,p);"warning"->p.amber;else->p.muted}
        text(message,x+w/2,y+h*.965f,min(h*.057f,w*.032f),w*.96f,color,v.state in listOf("warning","protection"))
    }
}
