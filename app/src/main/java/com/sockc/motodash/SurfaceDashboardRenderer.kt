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
    private val animationRenderer by lazy { SurfaceAnimationRenderer() }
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
    private val gtDecor=GtDecorColors()
    private val gtSpeedScale=GtAutoScale(false)
    private val gtPowerScale=GtAutoScale(true)
    private var previousSoc:MetricTone?=null
    private var frameSoc:MetricTone=MetricTone.MUTED
    private fun metricColor(m:SurfaceMetric,v:WebDashboardSnapshot,o:SurfaceOptions,p:Palette):Int{
        val value=MetricColorEngine.surface(m,v,o)
        return tone(if(m in setOf(SurfaceMetric.SOC,SurfaceMetric.REMAIN,SurfaceMetric.RANGE,SurfaceMetric.DYNAMIC,SurfaceMetric.ENERGY,SurfaceMetric.R30,SurfaceMetric.R40,SurfaceMetric.R50,SurfaceMetric.R60,SurfaceMetric.R70,SurfaceMetric.R80)&&value!=MetricTone.MUTED)frameSoc else value,p)
    }
    private fun fmt(n:Double?,digits:Int=0)=n?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%.${digits}f",it)}?:"—"
    fun draw(c:Canvas,r:ProbeRect,wide:Boolean,frame:SurfaceFrame,day:Boolean,options:SurfaceOptions=SurfaceOptions(),wallpaper:Bitmap?=null,page:SurfacePage=SurfacePage.DASH,dpi:Int=160,pagesEnabled:Boolean=false,nativeTabs:Boolean=false,topBand:ProbeRect?=null,criticalBounds:ProbeRect=r,history:List<LiveDetailPoint> = emptyList(),now:Long=0L,fieldHit:((SurfaceFieldHit)->Unit)?=null,view:SurfaceView=SurfaceView.defaults(page).first(),animation:SurfaceAnimationFrame?=null){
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
                    drawDetail(c,base,page,v,p,::text,::panel,options,view)
                    return
                }
            }
            fun hit(group:SurfaceFieldGroup,i:Int,l:Float,t:Float,rr:Float,b:Float){
                fieldHit?.invoke(SurfaceFieldHit(SurfaceFieldSlot(group,i),ProbeRect(l.toInt(),t.toInt(),rr.toInt(),b.toInt())))
            }
            fun topFields(band:ProbeRect,metrics:List<SurfaceMetric>,group:SurfaceFieldGroup){
                c.save();c.clipRect(band.left,band.top,band.right,band.bottom)
                val ww=band.width.toFloat();val hh=band.height.toFloat()
                val vertical=ww<170f && hh>=32f
                val unit=if(vertical)hh/metrics.size.coerceAtLeast(1) else ww/metrics.size.coerceAtLeast(1)
                metrics.forEachIndexed{i,m->
                    if(vertical){
                        val t=band.top+i*unit;val l=band.left.toFloat()
                        SurfaceMetricIcons.draw(c,m,l+unit*.55f,t+unit*.51f,unit*.68f,p.muted)
                        text(m.displayLabel(v),l+ww*.32f,t+unit*.72f,unit*.68f,ww*.42f,p.muted)
                        text(m.value(v),l+ww*.76f,t+unit*.72f,unit*.76f,ww*.45f,metricColor(m,v,options,p),true)
                        hit(group,i,l,t,band.right.toFloat(),t+unit)
                    }else{
                        val l=band.left+i*unit;val mid=l+unit/2
                        SurfaceMetricIcons.draw(c,m,l+unit*.10f,band.top+hh*.25f,min(hh*.24f,unit*.12f),p.muted)
                        text(m.displayLabel(v),mid+unit*.07f,band.top+hh*.33f,min(hh*.25f,unit*.20f),unit*.76f,p.muted)
                        text(m.value(v),mid,band.top+hh*.76f,min(hh*.40f,unit*.26f),unit*.94f,metricColor(m,v,options,p),true)
                        hit(group,i,l,band.top.toFloat(),l+unit,band.bottom.toFloat())
                    }
                }
                c.restore()
            }
            // Animation is dashboard-only. Preserve host tabs and normal warning/protection instruments.
            if(animation!=null&&v.state!="warning"&&v.state!="protection"&&(!wide||page==SurfacePage.DASH)){
                val safe=base.intersect(criticalBounds)
                if(safe.usable){
                    val content=when{
                        wide->safe
                        validTop!=null->{topFields(validTop,options.topMetrics,SurfaceFieldGroup.TOP);safe}
                        else->{
                            val height=min(SurfaceProbeLayout.statusHeight(safe.height,dpi),(safe.height*.10f).toInt()).coerceAtLeast(1)
                            val band=ProbeRect(safe.left,safe.top,safe.right,safe.top+height)
                            topFields(band,options.topMetrics,SurfaceFieldGroup.TOP)
                            safe.copy(top=band.bottom)
                        }
                    }
                    if(content.usable){animationRenderer.draw(c,content,wide,v,animation,day,if(wide)base else content);return}
                }
            }
            if(options.theme!=SurfaceView.POINTER){
                val safe=base.intersect(criticalBounds)
                if(safe.usable){
                    val curve=options.isCurve(wide)
                    val topMetrics=if(curve)options.curveTopFields else options.topMetrics
                    val topGroup=if(curve)SurfaceFieldGroup.CURVE_TOP else SurfaceFieldGroup.TOP
                    if(!wide&&validTop!=null)topFields(validTop,topMetrics,topGroup)
                    val content=if(!wide&&validTop==null){
                        val height=SurfaceProbeLayout.statusHeight(safe.height,dpi)
                        val band=ProbeRect(safe.left,safe.top,safe.right,safe.top+height)
                        topFields(band,topMetrics,topGroup)
                        safe.copy(top=band.bottom)
                    }else if(wide)base else safe
                    c.clipRect(content.left,content.top,content.right,content.bottom)
                    drawNeon(c,content,safe.top,wide,frame,p,options,history,now,fieldHit,wallpaper!=null)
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
            val info=if(v.speed==null||v.speedEstimated)"" else v.speedSource?.label.orEmpty()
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
            val speedColor=options.gaugeColors.speedColor(v.speed,v.speedEstimated,options.dynamicColors,day,p.ink,p.muted)
            val powerColor=options.gaugeColors.powerColor(v.power,options.dynamicColors,day,p.ink,p.muted)
            fun dial(index:Int,number:String,unit:String,label:String,arc:Double?,limit:Double,color:Int){
                val l=x+margin+index*(cellW+margin);val rr=l+cellW
                if(wallpaper==null)panel(l,gaugeTop,rr,gaugeBottom)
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
            dial(0,GaugeColors.speedText(v.speed,v.speedEstimated),"km/h","时速",frame.speedArc.takeIf{v.speed?.isFinite()==true},options.speedLimit.toDouble(),speedColor)
            dial(1,fmt(v.power,2),"kW",if(v.power==null)"电池功率" else if(v.power<0)"充入功率" else "放电功率",frame.powerArc?.takeIf{v.power?.isFinite()==true && it*(v.power?:0.0)>=0}?:v.power?.takeIf{it.isFinite()},options.powerLimit.toDouble(),powerColor)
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
                    SurfaceMetricIcons.draw(c,m,l+statW*.10f,top+rh*.24f,min(rh*.25f,statW*.13f),p.muted)
                    text(m.displayLabel(v),cx+statW*.07f,top+rh*.33f,labelSize,statW*.75f,p.muted)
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
                SurfaceMetricIcons.draw(c,options.bottomMetric,x+leftWidth*.09f,top+(bottom-top)*.34f,min((bottom-top)*.32f,leftWidth*.07f),p.muted)
                text(if(options.bottomMetric==SurfaceMetric.REMAIN)"剩余容量  "+capacity else options.bottomMetric.displayLabel(v)+"  "+options.bottomMetric.value(v),x+leftWidth*.55f,top+(bottom-top)*.48f,min(h*.048f,leftWidth*.052f),leftWidth*.80f,metricColor(options.bottomMetric,v,options,p),true)
                val barL=x+2*margin;val barR=x+leftWidth-2*margin
                val barTop=top+(bottom-top)*.65f;val barBottom=top+(bottom-top)*.82f
                panel(barL,barTop,barR,barBottom,p.line)
                v.soc?.coerceIn(0,100)?.takeIf{it>0}?.let{panel(barL,barTop,barL+(barR-barL)*it/100f,barBottom,socColor)}
                text(listOf(state,info).filter{it.isNotBlank()}.joinToString(" · "),x+w/2,body.bottom-margin*.25f,min(footerH*.93f,w*.037f),w*.96f,statusColor,true)
            }
            if(wide){
                val rw=w-leftWidth
                val detailW=(rw-3*margin)/2
                val rows=SurfaceMetricGrid.rows(y+margin,body.bottom-margin,margin,4,criticalBounds.top)
                val rowH=rows.height
                val data=options.wide.map{it.displayLabel(v) to it.value(v)}
                data.forEachIndexed{i,pair->
                    val l=x+leftWidth+margin+(i%2)*(detailW+margin)
                    val top=rows.rowTop(i/2)
                    panel(l,top,l+detailW,top+rowH)
                    hit(SurfaceFieldGroup.SIDE,i,l,top,l+detailW,top+rowH)
                    val cx=l+detailW/2
                    SurfaceMetricIcons.draw(c,options.wide[i],l+detailW*.10f,top+rowH*.24f,min(rowH*.25f,detailW*.13f),p.muted)
                    text(pair.first,cx+detailW*.07f,top+rowH*.34f,min(rowH*.28f,detailW*.16f),detailW*.76f,p.muted)
                    text(pair.second,cx,top+rowH*.78f,min(rowH*.39f,detailW*.24f),detailW*.92f,metricColor(options.wide[i],v,options,p),true)
                }
            }
        }finally{c.restore()}
    }

    /** Original reference-inspired Canvas instruments. Critical values stay in the host-safe
     * core; calibrated extension is used for arcs, chart and noncritical lighting only. */
    private fun drawNeon(c:Canvas,r:ProbeRect,safeTop:Int,wide:Boolean,frame:SurfaceFrame,p:Palette,o:SurfaceOptions,
        history:List<LiveDetailPoint>,now:Long,fieldHit:((SurfaceFieldHit)->Unit)?,wallpaper:Boolean){
        val v=frame.snapshot
        val w=r.width.toFloat();val h=r.height.toFloat()
        if(w<30||h<30)return
        val x=r.left.toFloat();val y=r.top.toFloat();val bottom=r.bottom.toFloat()
        val g=min(w,h)*.019f
        val day=p==light
        val black=if(day)rgb(246,249,251)else rgb(3,7,13)
        val track=if(day)rgb(211,222,230)else rgb(37,44,55)
        val purple=if(day)rgb(133,29,177)else rgb(189,41,255)
        val cyan=if(day)rgb(0,115,155)else rgb(0,224,255)
        val pink=if(day)rgb(166,20,115)else rgb(250,28,205)
        val red=if(day)rgb(174,24,32)else rgb(255,45,43)
        val green=if(day)rgb(0,131,62)else rgb(0,236,99)
        val amber=if(day)rgb(156,91,0)else rgb(255,198,30)
        val rawSocColor=metricColor(SurfaceMetric.SOC,v,o,p)
        val socColor=if(rawSocColor==p.green)green else rawSocColor
        val speedColor=o.gaugeColors.speedColor(v.speed,v.speedEstimated,o.dynamicColors,day,p.ink,p.muted)
        val powerColor=o.gaugeColors.powerColor(v.power,o.dynamicColors,day,p.ink,p.muted)
        val rangeColor=if(v.range==null||v.state!="online"||v.soc?.let{it<=30}==true)metricColor(SurfaceMetric.RANGE,v,o,p)else p.ink
        fun text(t:String,cx:Float,b:Float,size:Float,maxW:Float,color:Int,bold:Boolean=false,italic:Boolean=false){
            paint.style=Paint.Style.FILL;paint.shader=null;paint.color=color;paint.alpha=255
            paint.typeface=if(italic)Typeface.create("sans-serif-black",Typeface.BOLD_ITALIC)else if(bold)Typeface.create("sans-serif",Typeface.BOLD) else regular
            paint.textSize=size.coerceAtLeast(1f);paint.textAlign=Paint.Align.CENTER
            val tw=paint.measureText(t);if(tw>maxW&&tw>0)paint.textSize*=maxW.coerceAtLeast(1f)/tw
            c.drawText(t,cx,b,paint)
        }
        fun line(l:Float,t:Float,rr:Float,b:Float,color:Int,thick:Float=1f){
            paint.style=Paint.Style.STROKE;paint.shader=null;paint.color=color;paint.strokeWidth=thick;paint.strokeCap=Paint.Cap.BUTT;c.drawLine(l,t,rr,b,paint)
        }
        fun rect(l:Float,t:Float,rr:Float,b:Float,color:Int,radius:Float=0f,alpha:Int=255){
            if(rr<=l||b<=t)return
            paint.style=Paint.Style.FILL;paint.shader=null;paint.color=color;paint.alpha=alpha
            c.drawRoundRect(l,t,rr,b,radius,radius,paint);paint.alpha=255
        }
        fun trace(path:android.graphics.Path,color:Int,thick:Float=1.5f,glow:Boolean=true){
            paint.shader=null;paint.style=Paint.Style.STROKE;paint.strokeJoin=Paint.Join.ROUND
            if(glow&&!day){for(k in 3 downTo 1){paint.color=color;paint.alpha=10+k*6;paint.strokeWidth=thick+k*3f;c.drawPath(path,paint)}}
            paint.color=color;paint.alpha=255;paint.strokeWidth=thick;c.drawPath(path,paint)
        }
        fun cut(l:Float,t:Float,rr:Float,b:Float,color:Int,hex:Boolean=false,bottomOnly:Boolean=false){
            val a=min((b-t)*.24f,(rr-l)*.12f)
            val path=android.graphics.Path().apply{
                moveTo(l,t+a);lineTo(l+a,t);lineTo(rr-a,t);lineTo(rr,t+a)
                lineTo(rr,b-a);lineTo(rr-a,b);lineTo(l+a,b);lineTo(l,b-a);close()
            }
            val shape=if(hex)android.graphics.Path().apply{moveTo(l+a,t);lineTo(rr-a,t);lineTo(rr,(t+b)/2);lineTo(rr-a,b);lineTo(l+a,b);lineTo(l,(t+b)/2);close()}else path
            paint.style=Paint.Style.FILL
            if(wallpaper){paint.color=black;paint.alpha=(o.opacity*65/100)}
            else {paint.shader=LinearGradient(l,t,rr,b,black,if(day)black else Color.rgb(Color.red(color)/12+3,Color.green(color)/12+5,Color.blue(color)/12+12),Shader.TileMode.CLAMP);paint.alpha=255}
            c.drawPath(shape,paint);paint.shader=null;paint.alpha=255
            if(bottomOnly){
                val lower=android.graphics.Path().apply{moveTo(l,t+a);lineTo(l,b-a);lineTo(l+a,b);lineTo(rr-a,b);lineTo(rr,b-a);lineTo(rr,t+a)}
                trace(lower,color,2.1f)
            }else trace(shape,color,if(o.theme==SurfaceView.RACE)2.7f else 1.8f)
        }
        fun battery(l:Float,t:Float,rr:Float,b:Float,segments:Boolean){
            val bh=b-t;val terminal=bh*.19f;val end=rr-terminal;val stroke=maxOf(1f,bh*.055f)
            val r0=bh*.10f
            rect(l,t,end,b,track,r0)
            paint.style=Paint.Style.STROKE;paint.color=socColor;paint.strokeWidth=stroke;paint.shader=null
            c.drawRoundRect(l,t,end,b,r0,r0,paint)
            rect(end,t+bh*.28f,rr,t+bh*.72f,socColor,bh*.08f)
            val left=l+stroke*1.6f;val right=end-stroke*1.6f
            val frac=v.soc?.coerceIn(0,100)?.div(100f)
            if(frac!=null){
                if(segments){
                    val n=7;val step=(right-left)/n
                    for(i in 0 until n){val part=(frac*n-i).coerceIn(0f,1f)
                        rect(left+i*step,t+stroke*1.6f,left+i*step+(step-stroke*.8f)*part,b-stroke*1.6f,socColor,1f)}
                }else rect(left,t+stroke*1.6f,left+(right-left)*frac,b-stroke*1.6f,socColor,r0)
            }
        }
        fun bar(l:Float,t:Float,rr:Float,b:Float){
            rect(l,t,rr,b,track,(b-t)/2)
            v.soc?.coerceIn(0,100)?.let{rect(l,t,l+(rr-l)*it/100,b,socColor,(b-t)/2)}
        }
        fun number(cx:Float,t:Float,b:Float,ww:Float,speed:Boolean,italic:Boolean=false){
            val hh=b-t
            val size=minOf(hh*(if(speed).60f else .49f),ww*(if(speed).66f else .41f),((b-maxOf(t,safeTop.toFloat()))*.87f).coerceAtLeast(3f))
            val baseline=maxOf(t+hh*.64f,safeTop+size*.79f)
            text(if(speed)GaugeColors.speedText(v.speed,v.speedEstimated)else fmt(v.power,2),cx,baseline,size,ww*.96f,if(speed)speedColor else powerColor,true,italic)
            text(if(speed)"km/h"else if(v.power?.let{it<0}==true)"kW · 充入" else "kW",cx,baseline+min(hh*.18f,ww*.12f),min(hh*.14f,ww*.105f),ww*.94f,p.muted)
        }
        fun soc(cx:Float,t:Float,b:Float,ww:Float,segments:Boolean,lift:Boolean=false){
            val hh=b-t;val size=min(hh*.32f,ww*.31f)
            val baseline=maxOf(t+hh*(if(lift).38f else .48f),safeTop+hh*(if(lift).03f else .10f)+size*.90f)
            text("SOC",cx,maxOf(t+hh*(if(lift).10f else .19f),safeTop+hh*(if(lift).04f else .10f)),min(hh*.13f,ww*.14f),ww*.94f,socColor,true)
            text(SurfaceMetric.SOC.value(v),cx,baseline,size,ww*.94f,socColor,true,true)
            battery(cx-ww*.32f,baseline+hh*.10f,cx+ww*.32f,baseline+hh*.30f,segments)
        }
        fun range(cx:Float,t:Float,b:Float,ww:Float){
            val hh=b-t
            text("续航",cx,t+hh*.30f,min(hh*.18f,ww*.14f),ww*.94f,p.muted)
            text(SurfaceMetric.RANGE.value(v),cx,t+hh*.74f,min(hh*.35f,ww*.24f),ww*.96f,rangeColor,true)
        }
        fun historyBars(l:Float,t:Float,rr:Float,b:Float,gt:Boolean){
            val points=SurfaceCurveModel.runs(history,LiveMetric.POWER,now,30).flatten()
            val step=(rr-l)/30;val zero=b-(b-t)*.16f
            line(l,zero,rr,zero,if(gt)purple else cyan,1.5f)
            points.groupBy{((it.first-(now-30000L))/1000L).toInt().coerceIn(0,29)}.forEach{(i,samples)->
                val power=samples.last().second;val ratio=(abs(power)/o.powerLimit).coerceIn(0.0,1.0).toFloat()
                val color=if(o.dynamicColors)o.gaugeColors.powerColor(power,true,day,p.ink,p.muted) else if(power<0)green else if(gt)purple else if(i<14)cyan else pink
                val top=if(power>=0)zero-(zero-t)*ratio else zero
                val bot=if(power>=0)zero else zero+(b-zero)*ratio
                rect(l+i*step,top, l+(i+1)*step-step*.18f,bot,color,1f,if(gt)130 else 235)
                if(!day)rect(l+i*step-1,top-1,l+(i+1)*step-step*.18f+1,bot+1,color,1f,35)
            }
        }
        fun arrows(l:Float,t:Float,rr:Float,b:Float){
            val power=frame.powerArc?.takeIf{it.isFinite()&&v.power?.isFinite()==true&&it*(v.power?:0.0)>=0}
            val frac=power?.let{(abs(it)/o.powerLimit).coerceIn(0.0,1.0)}?:0.0
            val stride=(rr-l)/12
            for(i in 0 until 12){
                val index=if((power?:0.0)<0)11-i else i
                val a=l+index*stride;val z=a+stride-2;val notch=stride*.28f
                val path=android.graphics.Path().apply{moveTo(a,t);lineTo(z-notch,t);lineTo(z,(t+b)/2);lineTo(z-notch,b);lineTo(a,b);lineTo(a+notch,(t+b)/2);close()}
                val color=if(o.dynamicColors)powerColor else if((power?:0.0)<0)green else when{ i<4->green;i<7->rgb(160,226,0);i<9->amber;i<11->rgb(255,127,0);else->red }
                paint.style=Paint.Style.FILL;paint.color=if(frac*12>i)color else track;c.drawPath(path,paint)
            }
        }
        val gtMode=gtInputMode(v.power,v.speed.takeUnless{v.speedEstimated},v.gtChargeSession,v.gtExternalCharge)
        val gtLamps=if(o.theme==SurfaceView.GT)GtIndicators.tones(v,o)else emptyMap()
        fun lamp(kind:GtLamp,cx:Float,cy:Float,size:Float){
            if(size<2f)return
            val level=gtLamps[kind]?:MetricTone.MUTED
            val color=if(level==MetricTone.MUTED)track else if(level==MetricTone.BLUE)cyan else tone(level,p)
            val u=size/2
            fun seg(a:Float,b:Float,dd:Float,e:Float)=line(cx+a*u,cy+b*u,cx+dd*u,cy+e*u,color,maxOf(.8f,size*.09f))
            fun circle(radius:Float){paint.style=Paint.Style.STROKE;paint.color=color;paint.strokeWidth=maxOf(.8f,size*.09f);paint.shader=null;c.drawCircle(cx,cy,u*radius,paint)}
            when(kind){
                GtLamp.VEHICLE->{seg(0f,-1f,0f,1f);seg(0f,-1f,.65f,-.5f);seg(.65f,-.5f,-.7f,.7f);seg(0f,1f,.65f,.5f);seg(.65f,.5f,-.7f,-.7f)}
                GtLamp.GPS->{circle(.65f);seg(-1f,0f,-.65f,0f);seg(.65f,0f,1f,0f);seg(0f,-1f,0f,-.65f);seg(0f,.65f,0f,1f)}
                GtLamp.BMS->{paint.style=Paint.Style.STROKE;paint.color=color;paint.strokeWidth=maxOf(.8f,size*.09f);c.drawRoundRect(cx-u,cy-u*.65f,cx+u*.72f,cy+u*.65f,u*.13f,u*.13f,paint);seg(.74f,-.27f,1f,-.27f);seg(.74f,.27f,1f,.27f);seg(-.7f,0f,-.25f,0f);seg(-.25f,0f,0f,-.35f);seg(0f,-.35f,.2f,.25f);seg(.2f,.25f,.5f,0f)}
                GtLamp.SPEED->{circle(.92f);seg(0f,-.5f,0f,.22f);paint.style=Paint.Style.FILL;c.drawCircle(cx,cy+u*.56f,maxOf(.7f,u*.10f),paint)}
                GtLamp.REGEN->{paint.style=Paint.Style.STROKE;paint.color=color;paint.strokeWidth=maxOf(.8f,size*.10f);c.drawArc(RectF(cx-u*.85f,cy-u*.85f,cx+u*.85f,cy+u*.85f),35f,285f,false,paint);seg(.86f,-.7f,.86f,-.15f);seg(.86f,-.15f,.30f,-.38f);seg(.15f,-.55f,-.3f,.03f);seg(-.3f,.03f,.25f,.03f);seg(.25f,.03f,-.12f,.58f)}
                GtLamp.CHARGE->{paint.style=Paint.Style.STROKE;paint.color=color;paint.strokeWidth=maxOf(.8f,size*.09f);c.drawRoundRect(cx-u*.65f,cy-u*.48f,cx+u*.65f,cy+u*.35f,u*.15f,u*.15f,paint);seg(-.32f,-.5f,-.32f,-.95f);seg(.32f,-.5f,.32f,-.95f);seg(0f,.35f,0f,.85f);seg(0f,.85f,.55f,.85f)}
                GtLamp.TEMP->SurfaceMetricIcons.draw(c,SurfaceMetric.TEMP,cx,cy,size,color)
                GtLamp.WARNING->{seg(0f,-.95f,-.94f,.78f);seg(-.94f,.78f,.94f,.78f);seg(.94f,.78f,0f,-.95f);seg(0f,-.38f,0f,.18f);paint.style=Paint.Style.FILL;c.drawCircle(cx,cy+u*.48f,maxOf(.7f,u*.10f),paint)}
            }
        }
        fun gtEnergy(cx:Float,baseline:Float,radius:Float,soc:Boolean,maxWidth:Float){
            val color=if(soc)socColor else if(v.range==null)p.muted else if(v.soc==null)p.muted else socColor
            val value=if(soc)SurfaceMetric.SOC.value(v)else SurfaceMetric.RANGE.value(v)
            val size=radius*(if(soc).20f else .16f)
            val iconW=radius*(if(soc).31f else .11f)
            val gap=radius*.038f
            paint.typeface=Typeface.create("sans-serif",Typeface.BOLD);paint.textSize=size
            val tw=paint.measureText(value).coerceAtMost((maxWidth-iconW-gap).coerceAtLeast(1f))
            val l=cx-(iconW+gap+tw)/2
            val iy=baseline-size*.36f
            if(soc){
                val bh=radius*.115f
                battery(l,iy-bh/2,l+iconW,iy+bh/2,true)
            }else{
                val right=l+iconW;val center=(l+right)/2;val hh=radius*.057f
                line(l,iy+hh,center-iconW*.16f,iy-hh,color,maxOf(.8f,radius*.012f))
                line(right,iy+hh,center+iconW*.16f,iy-hh,color,maxOf(.8f,radius*.012f))
                line(center,iy-hh,center,iy-hh*.30f,color,maxOf(.8f,radius*.009f))
                line(center,iy+hh*.15f,center,iy+hh,color,maxOf(.8f,radius*.009f))
            }
            text(value,l+iconW+gap+tw/2,baseline,size,tw.coerceAtLeast(1f),color,true)
        }
        // Shared non-symmetric GT power scale; the raw reading is never clamped.
        fun gtDial(cx:Float,cy:Float,rad:Float,speed:Boolean,full:Boolean){
            if(rad<5f)return
            val indicator=if(speed)GtCompactDial.speed(v.speed,frame.speedArc,o.speedLimit,o.dynamicColors,v.speedEstimated,day,o.gaugeColors)
                else GtCompactDial.power(v.power,frame.powerArc,o.powerLimit,o.dynamicColors,day,o.gaugeColors,o.gtRegenLimit)
            val oval=RectF(cx-rad,cy-rad,cx+rad,cy+rad)
            val outer=RectF(cx-rad*1.12f,cy-rad*1.12f,cx+rad*1.12f,cy+rad*1.12f)
            val accent=if(!speed&&v.power?.let{it<0}==true){
                if(gtMode==GtInputMode.REGEN)o.gaugeColors.powerColor(v.power,true,day,green,p.muted)else cyan
            }else if(o.dynamicColors||speed&&v.speedEstimated){if(speed)speedColor else powerColor}else indicator.color
            paint.shader=null;paint.style=Paint.Style.STROKE;paint.strokeCap=Paint.Cap.BUTT;paint.color=track;paint.strokeWidth=rad*.115f
            c.drawArc(oval,150f,240f,false,paint)
            if(!speed){
                paint.color=green;paint.alpha=if(indicator.available)75 else 28;paint.strokeWidth=rad*.035f
                c.drawArc(oval,150f,GtCompactDial.REGEN_SWEEP,false,paint);paint.alpha=255
            }
            paint.color=gtDecor.color(o.gtAccentMode,if(speed)0 else 1,if(v.speed==null&&v.power==null)0L else now,day);paint.strokeWidth=maxOf(1.8f,rad*.028f)
            c.drawArc(outer,150f,240f,false,paint)
            if(indicator.available&&abs(indicator.sweep)>.01f){
                if(!day){paint.color=accent;paint.alpha=26;paint.strokeWidth=rad*.23f;c.drawArc(oval,indicator.start,indicator.sweep,false,paint);paint.alpha=255}
                paint.strokeWidth=rad*.10f;paint.color=accent;c.drawArc(oval,indicator.start,indicator.sweep,false,paint)
                val a=Math.toRadians((indicator.start+indicator.sweep).toDouble())
                paint.style=Paint.Style.FILL;paint.color=if(day)accent else Color.WHITE
                c.drawCircle(cx+cos(a).toFloat()*rad,cy+sin(a).toFloat()*rad,rad*.024f,paint)
            }
            val ticks=if(speed)(0..12).map{150f+it*20f}else (0..2).map{150f+it*24f}+(1..8).map{198f+it*24f}
            ticks.forEachIndexed{i,angle->
                val active=indicator.available&&angle>=minOf(indicator.start,indicator.start+indicator.sweep)&&angle<=maxOf(indicator.start,indicator.start+indicator.sweep)
                val a=Math.toRadians(angle.toDouble());val major=if(speed)i%3==0 else i in listOf(0,2,5,8,10)
                val inner=rad*(if(major).81f else .86f)
                line(cx+cos(a).toFloat()*inner,cy+sin(a).toFloat()*inner,cx+cos(a).toFloat()*rad*.94f,cy+sin(a).toFloat()*rad*.94f,if(active)accent else p.muted,if(major)1.3f else .8f)
            }
            fun scaleLabel(angle:Float,label:String){
                val a=Math.toRadians(angle.toDouble());val rLabel=rad*(if(full).72f else .74f)
                val yy=cy+sin(a).toFloat()*rLabel
                val font=rad*(if(full).13f else .12f)
                if(yy>=safeTop+font*.75f)text(label,cx+cos(a).toFloat()*rLabel,yy+rad*.035f,font,rad*.40f,p.muted)
            }
            if(speed){
                scaleLabel(150f,"0");if(full)scaleLabel(210f,fmt(o.speedLimit/4.0))
                scaleLabel(270f,fmt(o.speedLimit/2.0));if(full)scaleLabel(330f,fmt(o.speedLimit*.75));scaleLabel(390f,o.speedLimit.toString())
            }else{
                scaleLabel(150f,"-"+o.gtRegenLimit);scaleLabel(198f,"0")
                val topValue=o.powerLimit*3/8.0
                scaleLabel(270f,fmt(topValue,if(topValue%1.0==0.0)0 else 1))
                if(full){val n=o.powerLimit*.75;scaleLabel(342f,fmt(n,if(n%1.0==0.0)0 else 1))}
                scaleLabel(390f,o.powerLimit.toString())
            }
            val value=if(speed)GaugeColors.speedText(v.speed,v.speedEstimated)else fmt(v.power,2)
            val numberColor=if(!indicator.available)p.muted else if(!speed&&v.power?.let{it<0}==true)accent else if(o.dynamicColors||speed&&v.speedEstimated){if(speed)speedColor else powerColor}else if(speed)p.ink else accent
            val size=rad*(if(full){if(speed).70f else .51f}else{if(speed).91f else .64f})
            val numberY=maxOf(cy+rad*(if(full).17f else .23f),safeTop+size*.79f)
            val over=if(speed)v.speed?.let{it>o.speedLimit}==true else v.power?.let{if(it<0)abs(it)>o.gtRegenLimit else it>o.powerLimit}==true
            val unit=(if(speed)"km/h"else when(gtMode){GtInputMode.CHARGING->"kW · 充电";GtInputMode.REGEN->"kW · 回收";else->if(v.power?.let{it<0}==true)"kW · 充入"else "kW"})+(if(over)" ↑" else "")
            val unitY=maxOf(cy+rad*(if(full).44f else .50f),numberY+rad*.21f)
            text(value,cx,numberY,size,rad*(if(full)1.24f else 1.50f),numberColor,true,true)
            text(unit,cx,unitY,rad*.17f,rad*1.34f,p.muted)
            if(rad>=25f){
                val lamps=if(speed)listOf(GtLamp.VEHICLE,GtLamp.GPS,GtLamp.BMS,GtLamp.SPEED)else listOf(GtLamp.REGEN,GtLamp.CHARGE,GtLamp.TEMP,GtLamp.WARNING)
                if(full){
                    lamps.forEachIndexed{i,k->lamp(k,cx+rad*(if(i<2)-.76f else .76f),maxOf(safeTop+rad*.10f,cy+rad*(if(i%2==0)-.12f else .13f)),rad*.13f)}
                }else{
                    val ly=cy-rad*.53f
                    if(ly-rad*.08f>=safeTop)lamps.forEachIndexed{i,k->lamp(k,cx+rad*(i-1.5f)*.225f,ly,rad*.13f)}
                }
            }
        }
        fun gtMiniChart(l:Float,t:Float,rr:Float,b:Float){
            val ww=rr-l;val hh=b-t
            if(ww<60||hh<14)return
            val fs=minOf(ww*.032f,hh*.155f,13f).coerceAtLeast(4f)
            val top=t+fs*1.65f;val bottom=b-fs*.4f
            if(bottom-top<3)return
            val ax=maxOf(fs*2.35f,ww*.07f);val left=l+ax;val right=rr-ax
            text("km/h",l+ax*.5f,t+fs,fs,ax*.96f,amber)
            text("30 s",(l+rr)/2,t+fs,fs,ww*.24f,p.muted)
            text("kW",rr-ax*.5f,t+fs,fs,ax*.96f,cyan)
            val metrics=listOf(LiveMetric.SPEED,LiveMetric.POWER);val colors=listOf(amber,cyan)
            metrics.forEachIndexed{i,m->
                val runs=SurfaceCurveModel.runs(history,m,now,30)
                val scale=(if(i==0)gtSpeedScale else gtPowerScale).update(runs.flatten().map{it.second},now)
                val color=colors[i];val ac=if(i==0)l+ax/2 else rr-ax/2
                if(scale==null){text("—",ac,(top+bottom)/2,fs,ax*.95f,color);return@forEachIndexed}
                val (lo,hi)=scale
                fun yy(n:Double)=bottom-((n-lo)/(hi-lo)).coerceIn(0.0,1.0).toFloat()*(bottom-top)
                fun tick(n:Double){text(fmt(n,if(n%1.0==0.0)0 else 1),ac,yy(n)+fs*.35f,fs*.90f,ax*.95f,color)}
                tick(hi)
                if(i==0){if(bottom-top>=fs*2.8f)tick((hi+lo)/2);tick(lo)}
                else{
                    tick(0.0)
                    if(abs(yy(lo)-yy(0.0))>=fs*1.1f)tick(lo)
                }
                c.save();c.clipRect(left,top,right,bottom)
                for(run in runs){
                    fun xx(at:Long)=left+((at-(now-30_000L))/30_000.0).toFloat()*(right-left)
                    if(run.size==1){paint.style=Paint.Style.FILL;paint.color=color;c.drawCircle(xx(run[0].first),yy(run[0].second),1.2f,paint)}
                    else if(run.isNotEmpty()){
                        val path=android.graphics.Path()
                        run.forEachIndexed{j,(at,n)->if(j==0)path.moveTo(xx(at),yy(n))else path.lineTo(xx(at),yy(n))}
                        trace(path,color,1.45f,false)
                    }
                }
                c.restore()
            }
        }
        fun chart(l:Float,t:Float,rr:Float,b:Float,axes:Boolean,reclaimTop:Boolean=false){
            val ww=rr-l;val hh=b-t
            if(ww<12||hh<12)return
            val metrics=listOfNotNull(o.curvePrimary,o.curveSecondary?.takeUnless{it==o.curvePrimary})
            val colors=if(o.curveSwapColors)listOf(amber,cyan)else listOf(cyan,amber)
            val runs=metrics.map{SurfaceCurveModel.runs(history,it,now,o.curveSeconds)}
            val scales=metrics.mapIndexed{i,m->SurfaceCurveModel.scale(m,runs[i].flatten().map{it.second},o.curveFixed,o.speedLimit,o.powerLimit)}
            val ax=if(axes)ww*.095f else ww*.025f
            val left=l+ax;val right=rr-ax
            val fs=min(ww*.047f,hh*.075f).coerceAtLeast(4f)
            val expanded=if(axes&&reclaimTop)wideChartTop(t,hh,fs)else null
            val top=expanded?.plotTop?:if(axes)maxOf(t+hh*.18f,safeTop+fs*2.1f)else t+hh*.14f
            val base=b-hh*(if(axes).16f else .05f)
            fun yy(n:Double,i:Int):Float{val (lo,hi)=scales[i];return base-((n-lo)/(hi-lo)).coerceIn(0.0,1.0).toFloat()*(base-top)}
            for(j in 0..4){
                val cy=top+(base-top)*j/4;line(left,cy,right,cy,track)
                if(axes&&cy>=(expanded?.plotTop?:safeTop+fs))scales.forEachIndexed{i,(lo,hi)->text(fmt(hi-(hi-lo)*j/4,if(metrics[i]==LiveMetric.POWER)1 else 0),if(i==0)l+ax/2 else rr-ax/2,cy+fs*.32f,fs*.86f,ax*.95f,colors[i])}
            }
            metrics.forEachIndexed{i,m->
                if(axes)text(m.label+" "+m.unit,l+ww*(i+.5f)/metrics.size,(expanded?.heading?:maxOf(t+hh*.11f,safeTop+fs)),fs,ww/metrics.size*.94f,colors[i],true)
                if(m==LiveMetric.POWER||m==LiveMetric.CURRENT)line(left,yy(0.0,i),right,yy(0.0,i),track)
                c.save();c.clipRect(left,top,right,base)
                for(run in runs[i]){
                    if(run.isEmpty())continue
                    fun xx(at:Long)=left+((at-(now-o.curveSeconds*1000L)).toDouble()/(o.curveSeconds*1000L)).toFloat()*(right-left)
                    val path=android.graphics.Path()
                    run.forEachIndexed{j,(at,n)->if(j==0)path.moveTo(xx(at),yy(n,i)) else path.lineTo(xx(at),yy(n,i))}
                    if(o.curveArea&&run.size>1){
                        val zero=if(m==LiveMetric.POWER||m==LiveMetric.CURRENT)yy(0.0,i)else base
                        val fill=android.graphics.Path(path);fill.lineTo(xx(run.last().first),zero);fill.lineTo(xx(run.first().first),zero);fill.close()
                        paint.style=Paint.Style.FILL;paint.color=colors[i];paint.alpha=25;c.drawPath(fill,paint);paint.alpha=255
                    }
                    if(run.size==1){paint.style=Paint.Style.FILL;paint.color=colors[i];c.drawCircle(xx(run[0].first),yy(run[0].second,i),2f,paint)}
                    else trace(path,colors[i],if(axes)2f else 1.65f,false)
                }
                c.restore()
            }
            if(axes){text("-${o.curveSeconds}s",left+ax*.8f,b-fs*.3f,fs,ax*2,p.muted);text("现在",right-ax*.4f,b-fs*.3f,fs,ax*2,p.muted)}
        }
        fun fieldIcon(m:SurfaceMetric,cx:Float,cy:Float,s:Float,color:Int)=SurfaceMetricIcons.draw(c,m,cx,cy,s,color)
        // Dark, uncluttered instrument substrate; wallpaper remains visible through user opacity.
        var state=when(v.state){"online"->""; "protection"->"BMS 保护 · 停车核对";"warning"->"BMS 提醒 · 停车核对";else->v.rangeSnapshotAt?.let{"离线快照 "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(it))}?:v.wakeStatus?:"等待 BMS"}
        if(o.theme==SurfaceView.GT){
            if(v.power!=null&&(v.state=="warning"||v.state=="protection")){
                val reasons=(if(v.bmsFamily!=BmsFamily.ANT)v.reportedLabels.map{it.substringAfter("·")}else BmsFlags.labels(if(v.state=="protection")v.protectionBits else v.warningBits and BmsFlags.alarmMask,v.state=="protection")).toMutableList()
                if(v.deltaReminder)reasons.add("压差");if(v.tempReminder)reasons.add("温度")
                if(v.rawSoc?.let{it<=10}==true)reasons.add("低电量")
                state=(if(v.state=="protection")"BMS 保护"else "BMS 提醒")+(if(reasons.isEmpty())" · 停车核对"else " · "+reasons.joinToString("、"))
            }
            if(gtLamps[GtLamp.SPEED]==MetricTone.ORANGE)state=listOf(state,"车速提醒").filter{it.isNotBlank()}.joinToString(" · ")
        }
        val alertH=if(o.theme==SurfaceView.GT)min(h*.047f,15f)else if(state.isEmpty())0f else min(h*.075f,21f)
        val footerH=if(wide)maxOf(39f,h*(if(o.theme==SurfaceView.GT).155f else .18f))else maxOf(44f,h*.19f)
        val footerB=bottom-alertH;val footerT=footerB-footerH
        val mainB=if(wide)footerT-g else footerT-maxOf(47f,h*.19f)
        val artT=y+g;val safeT=maxOf(safeTop.toFloat()+g,artT)
        val mh=mainB-artT
        val contentH=(mainB-safeT).coerceAtLeast(12f)
        val curve=o.theme==SurfaceView.CURVE
        if(wide){
            when(o.theme){
                SurfaceView.GT->{
                    val gt=GtRc2Dials.wide(x,w,artT,safeTop.toFloat(),mainB,g)
                    gtDial(gt.left,gt.cy,gt.r,true,true)
                    gtDial(gt.right,gt.cy,gt.pr,false,true)
                    val by=maxOf(safeTop+gt.r*.22f,gt.cy-gt.r*.41f)
                    gtEnergy(gt.left,by,gt.r,true,gt.r*1.25f)
                    gtEnergy(gt.right,by,gt.r,false,gt.pr*1.22f)
                }
                SurfaceView.CYBER->{
                    val l=x+w*.025f;val rr=x+w*.975f
                    cut(l,artT+mh*.09f,x+w*.225f,mainB-g,cyan,true)
                    cut(x+w*.245f,artT, x+w*.755f,mainB,purple,true)
                    cut(x+w*.775f,artT+mh*.09f,rr,mainB-g,cyan,true)
                    soc(x+w*.125f,safeT,mainB,w*.18f,true)
                    range(x+w*.875f,safeT,mainB,w*.18f)
                    number(x+w*.39f,artT,mainB-contentH*.24f,w*.25f,true,true)
                    number(x+w*.61f,artT,mainB-contentH*.24f,w*.22f,false,true)
                    historyBars(x+w*.28f,mainB-contentH*.27f,x+w*.72f,mainB-g,false)
                }
                SurfaceView.RACE->{
                    cut(x+w*.025f,artT+mh*.06f,x+w*.28f,mainB,red,true)
                    cut(x+w*.72f,artT+mh*.06f,x+w*.975f,mainB,red,true)
                    soc(x+w*.155f,safeT,mainB,w*.21f,true)
                    number(x+w*.50f,artT,mainB-contentH*.28f,w*.40f,true,true)
                    arrows(x+w*.325f,mainB-contentH*.25f,x+w*.675f,mainB-g*2)
                    number(x+w*.845f,artT,safeT+contentH*.56f,w*.23f,false,true)
                    range(x+w*.845f,safeT+contentH*.57f,mainB,w*.24f)
                }
                SurfaceView.MINIMAL->{
                    number(x+w*.235f,artT,mainB-contentH*.10f,w*.39f,true,true)
                    line(x+w*.41f,safeT+contentH*.10f,x+w*.41f,mainB-contentH*.25f,track)
                    number(x+w*.57f,artT,mainB-contentH*.10f,w*.30f,false)
                    val socY=safeT+contentH*.29f
                    battery(x+w*.77f,socY-contentH*.075f,x+w*.85f,socY+contentH*.075f,false)
                    text(SurfaceMetric.SOC.value(v),x+w*.91f,socY+contentH*.07f,min(contentH*.22f,w*.11f),w*.15f,socColor,true)
                    range(x+w*.86f,safeT+contentH*.43f,mainB,w*.23f)
                    bar(x+w*.055f,mainB-contentH*.12f,x+w*.715f,mainB-g)
                }
                else->{
                    val tl=WideTelemetryLayout.calculate(w,safeTop.toFloat(),mainB,g)
                    val sx=x+w*.115f;val px=x+w*.885f
                    chart(x+w*.225f,artT,x+w*.775f,mainB,true,reclaimTop=true)
                    text(GaugeColors.speedText(v.speed,v.speedEstimated),sx,tl.numberY,tl.speedSize,w*.205f,speedColor,true,true)
                    text(fmt(v.power,2),px,tl.numberY,tl.powerSize,w*.205f,powerColor,true)
                    text("km/h",sx,tl.unitY,tl.unitSize,w*.205f,p.muted)
                    text(if(v.power?.let{it<0}==true)"kW · 充入" else "kW",px,tl.unitY,tl.unitSize,w*.205f,p.muted)
                    text("SOC",sx,tl.lowerLabelY,tl.lowerLabelSize,w*.20f,socColor,true)
                    text("续航",px,tl.lowerLabelY,tl.lowerLabelSize,w*.20f,p.muted)
                    text(SurfaceMetric.SOC.value(v),sx,tl.lowerValueY,tl.lowerValueSize,w*.20f,socColor,true,true)
                    text(SurfaceMetric.RANGE.value(v),px,tl.lowerValueY,tl.lowerValueSize,w*.20f,rangeColor,true)
                    battery(sx-tl.batteryWidth/2,tl.batteryTop,sx+tl.batteryWidth/2,tl.batteryBottom,true)
                }
            }
        }else{
            val left=x+g;val right=x+w-g
            when(o.theme){
                SurfaceView.GT->{
                    val gt=GtRc2Dials.compact(x,w,artT,mainB)
                    gtDial(gt.left,gt.cy,gt.r,true,false)
                    gtDial(gt.right,gt.cy,gt.pr,false,false)
                    val socTop=footerT-maxOf(28f,h*.12f)
                    val chartTop=gt.cy+gt.r*.59f
                    if(socTop-chartTop>=14f)gtMiniChart(left,chartTop,right,socTop-g*.45f)
                }
                SurfaceView.CYBER->{
                    cut(left,artT,right,mainB,purple)
                    number(x+w*.25f,artT,mainB-contentH*.26f,w*.45f,true,true)
                    number(x+w*.75f,artT,mainB-contentH*.26f,w*.45f,false,true)
                    line(x+w*.5f,artT+mh*.15f,x+w*.5f,mainB-contentH*.34f,track)
                    historyBars(x+w*.07f,mainB-contentH*.31f,x+w*.93f,mainB-g*2,false)
                }
                SurfaceView.RACE->{
                    cut(left,artT,right,mainB,red)
                    number(x+w*.25f,artT,mainB-contentH*.23f,w*.45f,true,true)
                    number(x+w*.75f,artT,mainB-contentH*.23f,w*.45f,false,true)
                    arrows(x+w*.13f,mainB-contentH*.22f,x+w*.87f,mainB-g*2)
                    line(x+w*.5f,artT+mh*.14f,x+w*.5f,mainB-contentH*.34f,track)
                }
                SurfaceView.MINIMAL->{
                    number(x+w*.25f,artT,mainB-contentH*.12f,w*.46f,true,true)
                    number(x+w*.75f,artT,mainB-contentH*.12f,w*.43f,false)
                    line(x+w*.5f,artT+mh*.14f,x+w*.5f,mainB-contentH*.29f,track)
                    bar(x+w*.09f,mainB-contentH*.125f,x+w*.91f,mainB-g)
                }
                else->{
                    // Reference layout: digital side values and the actual live strip between them.
                    number(x+w*.17f,artT+contentH*.03f,mainB-contentH*.10f,w*.32f,true,true)
                    number(x+w*.83f,artT+contentH*.03f,mainB-contentH*.10f,w*.32f,false)
                    chart(x+w*.335f,artT+contentH*.15f,x+w*.665f,mainB-contentH*.10f,false)
                }
            }
            if(o.theme==SurfaceView.GT){
                val socTop=footerT-maxOf(28f,h*.12f)
                val baseline=(socTop+footerT)/2+min(h*.027f,w*.026f)
                val factor=min(w*.37f,h*.35f)
                gtEnergy(x+w*.25f,baseline,factor,true,w*.45f)
                gtEnergy(x+w*.75f,baseline,factor,false,w*.45f)
            }else{
            val bandH=footerT-mainB;val mid=mainB+bandH*.5f
            val iconW=w*.13f;val iconH=min(bandH*.40f,w*.075f)
            battery(x+w*.075f,mid-iconH/2,x+w*.075f+iconW,mid+iconH/2,o.theme==SurfaceView.CYBER)
            text(SurfaceMetric.SOC.value(v),x+w*.34f,mid+bandH*.13f,min(bandH*.42f,w*.12f),w*.25f,socColor,true)
            line(x+w*.52f,mainB+bandH*.20f,x+w*.52f,footerT-bandH*.20f,track)
            text(SurfaceMetric.RANGE.value(v),x+w*.76f,mid+bandH*.13f,min(bandH*.40f,w*.115f),w*.42f,rangeColor,true)
            if(curve)line(x+g,mainB,x+w-g,mainB,track)
            }
        }
        line(x+g,footerT,x+w-g,footerT,track)
        val fields=if(curve){if(wide)o.curveWideFields else o.curveCompactFields}else if(wide){if(o.theme==SurfaceView.GT)SurfaceOptions.gtWideFields(o.styledWideFields)else o.styledWideFields}else o.styledCompactFields
        val group=if(curve){if(wide)SurfaceFieldGroup.CURVE_WIDE else SurfaceFieldGroup.CURVE_COMPACT}else if(wide)SurfaceFieldGroup.STYLED_WIDE else SurfaceFieldGroup.STYLED_COMPACT
        val col=w/fields.size.coerceAtLeast(1)
        fields.forEachIndexed{i,m->
            val l=x+i*col;val rr=l+col;val cx=(l+rr)/2
            fieldHit?.invoke(SurfaceFieldHit(SurfaceFieldSlot(group,i),ProbeRect(l.toInt(),footerT.toInt(),rr.toInt(),footerB.toInt())))
            if(i>0)line(l,footerT+footerH*.18f,l,footerB-footerH*.16f,track)
            text(m.displayLabel(v),cx,footerT+footerH*.34f,min(footerH*.23f,col*.14f),col*.95f,p.muted)
            val labelSize=min(footerH*.34f,col*.205f)
            fieldIcon(m,l+col*.10f,footerT+footerH*.70f,min(col*.14f,footerH*.23f),if(m==SurfaceMetric.CURRENT||m==SurfaceMetric.VOLTAGE)cyan else p.muted)
            text(m.value(v),cx+col*.065f,footerT+footerH*.79f,labelSize,col*.77f,metricColor(m,v,o,p),true)
        }
        if(state.isNotEmpty())text(state,x+w/2,bottom-g*.35f,min(alertH*.73f,w*.038f),w*.96f,if(v.state=="protection")red else if(v.state=="warning"||gtLamps[GtLamp.SPEED]==MetricTone.ORANGE)amber else p.muted,true)
    }

    private fun drawDetail(c:Canvas,r:ProbeRect,page:SurfacePage,v:WebDashboardSnapshot,p:Palette,
        text:(String,Float,Float,Float,Float,Int,Boolean)->Unit,
        panel:(Float,Float,Float,Float,Int)->Unit,o:SurfaceOptions,requested:SurfaceView){
        val view=requested.takeIf{it.page==page}?:SurfaceView.defaults(page).first()
        val w=r.width.toFloat();val x=r.left.toFloat()
        // The viewport has already applied the host/explicit calibration policy.
        // Do not reapply the smaller stable inset here: that discarded the top band.
        val h=r.height.toFloat()
        if(h<=12)return
        fun unit(n:Double?,digits:Int,u:String)=if(n==null||!n.isFinite())"—" else fmt(n,digits)+u
        val tTrip=v.surfaceTrip?:v.lastSurfaceTrip
        val notes=mutableListOf<String>()
        if(v.state=="protection")notes.add("保护 · "+(if(v.bmsFamily!=BmsFamily.ANT)v.reportedLabels.map{it.substringAfter("·")}else BmsFlags.labels(v.protectionBits,true)).joinToString("、"))
        if(v.state=="warning"){
            val reasons=(if(v.bmsFamily!=BmsFamily.ANT)v.reportedLabels.map{it.substringAfter("·")}else BmsFlags.labels(v.warningBits and BmsFlags.alarmMask)).toMutableList()
            if(v.deltaReminder)reasons.add("压差过大")
            if(v.tempReminder)reasons.add("温度提醒")
            if(v.rawSoc?.let{it<=10}==true)reasons.add("低电量")
            notes.add(if(reasons.isEmpty())"电池告警" else reasons.joinToString("、"))
        }
        if(page!=SurfacePage.TRIP){
            val at=if(page==SurfacePage.RANGE)v.rangeSnapshotAt else v.capacitySnapshotAt
            if(v.state in listOf("waiting","stopped")&&at!=null)notes.add("快照 "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(at)))
            if(v.batterySource.contains("参考"))notes.add(v.batterySource)
        }else if(view==SurfaceView.TRIP_CURRENT)tTrip?.samplingLabel?.let{notes.add(it)}
        if(view==SurfaceView.TRIP_CYCLE&&v.historyViews?.cycle?.incomplete==true)notes.add("部分采样")
        if(view==SurfaceView.TRIP_TODAY&&v.historyViews?.today?.partial==true||view==SurfaceView.TRIP_WEEK&&v.historyViews?.week?.partial==true)notes.add("部分采样")
        val headline=when(view){
            SurfaceView.TRIP_CURRENT->if(tTrip?.live==true)"本次骑行" else "最近骑行"
            SurfaceView.RANGE_SUMMARY,SurfaceView.RANGE_SPEED,SurfaceView.BATTERY_LIVE->""
            else->view.label
        }
        val geometry=SurfaceDetailLayout.calculate(r,headline.isNotEmpty(),notes.isNotEmpty())
        val g=geometry.gap
        if(headline.isNotEmpty())text(headline,x+w/2,geometry.headerBaseline,geometry.headerText,w*.94f,p.muted,true)
        var start=geometry.top;var end=geometry.bottom
        data class Item(val label:String,val value:String,val color:Int,val metric:SurfaceMetric?=null)
        fun item(label:String,value:String,color:Int=p.ink,metric:SurfaceMetric?=null)=Item(label,value,if(value=="—"||value=="未知")p.muted else color,metric)
        fun m(metric:SurfaceMetric)=item(metric.displayLabel(v),metric.value(v),metricColor(metric,v,o,p),metric)
        fun grid(items:List<Item>,preferred:Int){
            val cols=if(view in listOf(SurfaceView.RANGE_SUMMARY,SurfaceView.RANGE_SPEED))preferred else geometry.columns(preferred)
            val rows=(items.size+cols-1)/cols
            if(rows==0)return
            val hh=geometry.rows(start,end,rows)
            items.chunked(cols).forEachIndexed{row,group->
                val ww=(w-2*g)/group.size
                group.forEachIndexed{i,d->
                    val l=x+g+i*ww;val t=start+row*hh
                    if(row>0)panel(l+g,t,l+ww-g,t+1f,p.line)
                    val icon=d.metric
                    if(icon!=null)SurfaceMetricIcons.draw(c,icon,l+ww*.10f,t+hh*.24f,min(hh*.24f,ww*.12f),p.muted)
                    text(d.label,l+ww*(if(icon==null).5f else .56f),t+hh*.33f,min(hh*.26f,ww*.14f),ww*(if(icon==null).95f else .79f),p.muted,false)
                    text(d.value,l+ww/2,t+hh*.81f,min(hh*.47f,ww*.25f),ww*.94f,d.color,true)
                }
            }
        }
        fun bars(data:List<Pair<String,Double?>>,suffix:String,colors:Int=p.green){
            val rh=geometry.rows(start,end,data.size);val lw=w*.24f;val vw=w*.20f
            val max=data.mapNotNull{it.second?.takeIf{n->n>0&&n.isFinite()}}.maxOrNull()?:1.0
            data.forEachIndexed{i,(label,n)->
                val t=start+i*rh;val l=x+lw;val rr=x+w-vw
                text(label,x+lw/2,t+rh*.73f,rh*.66f,lw*.95f,p.ink,true)
                panel(l,t+rh*.32f,rr,t+rh*.72f,p.line)
                if(n!=null&&n.isFinite()&&n>0)panel(l,t+rh*.32f,l+(rr-l)*(n/max).coerceIn(0.0,1.0).toFloat(),t+rh*.72f,colors)
                text(unit(n,if(suffix==" Wh/km")1 else 0,suffix),rr+vw/2,t+rh*.73f,rh*.68f,vw*.93f,if(n==null)p.muted else colors,true)
            }
        }
        fun period(t:SurfacePeriod?):String{
            grid(listOf(item("骑行次数",t?.count?.toString()?:"—"),item("已记录里程",unit(t?.km,2," km")),item("净耗容量",unit(t?.netAh,2," Ah")),
                item("净耗电量",unit(t?.netWh?.div(1000),3," kWh")),item("平均电耗",unit(t?.whKm,1," Wh/km")),item("实测时长",unit(t?.seconds?.div(60),0," min"))),3)
            return if(t==null)"等待本地历史" else if(t.partial)"含部分采样 · 仅统计已记录数据" else "本地已记录骑行 · 按起始日期归属"
        }
        when(view){
            SurfaceView.RANGE_SUMMARY,SurfaceView.RANGE_SPEED->{
                val allEnd=end
                end=start+(end-start)*.28f
                grid(listOf(m(SurfaceMetric.RANGE),item("近期动态续航",(if(v.recentRangeReference&&v.recentRange!=null)"≈" else "")+unit(v.recentRange,0," km"),p.green,SurfaceMetric.DYNAMIC),item("可用能量",unit(v.energyKwh,2," kWh"),p.ink,SurfaceMetric.ENERGY)),3)
                start=end+g;end=allEnd
                bars((20..80 step 10).map{n->(if(n in v.referenceRanges)"≈ " else "")+"${n-5}–${n+5} km/h" to v.speedRanges.firstOrNull{it.first==n}?.second}," km",metricColor(SurfaceMetric.RANGE,v,o,p))
                ""
            }
            SurfaceView.RANGE_LIVE->{
                val live=if(v.speed!=null&&v.speed>=5&&v.power!=null)v.power*1000/v.speed else null
                grid(listOf(item("瞬时净电耗",unit(live,1," Wh/km"),tone(MetricColorEngine.consumption(live,v.consumption,o.dynamicColors),p)),m(SurfaceMetric.CURRENT),m(SurfaceMetric.VOLTAGE),m(SurfaceMetric.AVERAGE),m(SurfaceMetric.RECENT),m(SurfaceMetric.HISTORY)),3)
                "瞬时值仅在时速≥5 km/h显示 · 非平均电耗"
            }
            SurfaceView.RANGE_HISTORY->{bars(v.historyViews?.daily?:List(7){ "—" to null }," Wh/km");"近7天有效配对历史 · 无足量样本留空"}
            SurfaceView.TRIP_CURRENT->{
                val t=tTrip
                grid(listOf(item("行程里程",unit(t?.km,2," km")),item("净耗容量",unit(t?.netAh,2," Ah")),item("平均电效",unit(t?.kmPerAh,2," km/Ah")),
                    item("放电容量",unit(t?.outAh,2," Ah")),item("骑行充入",unit(t?.returnedAh,2," Ah"),p.green),item("净耗电量",unit(t?.kwh,3," kWh")),
                    item("平均电耗",unit(t?.whPerKm,1," Wh/km"),tone(MetricColorEngine.consumption(t?.whPerKm,v.consumption,o.dynamicColors),p)),item("平均时速",unit(t?.averageKmh,1," km/h")),item("最高时速",unit(t?.maxSpeed,0," km/h")),item("行程时长",unit(t?.elapsedSeconds?.div(60),1," min")),item("移动时长",unit(t?.movingSeconds?.div(60),1," min")),item("移动充入",unit(t?.regenWh?.div(1000),3," kWh"),p.green),item("移动充入比",unit(t?.regenRate,1,"%"),p.green)),5)
                (if(t==null)"等待行程" else if(t.live)"记录中" else "最近一次已记录骑行")+(t?.samplingLabel?.let{" · "+it}?:"")
            }
            SurfaceView.TRIP_CYCLE->{val t=v.historyViews?.cycle
                grid(listOf(item("周期里程",unit(t?.km,2," km")),item("骑行净耗",unit(t?.ah,2," Ah")),item("净耗电量",unit(t?.wh?.div(1000),3," kWh")),
                    item("骑行次数",t?.rides?.toString()?:"—"),item("BMS计数充入",unit(t?.inAh,2," Ah")),item("BMS计数放出",unit(t?.outAh,2," Ah"))),3)
                if(t==null)"尚无确认并结束的外部充电" else "起点 "+java.text.SimpleDateFormat("MM-dd HH:mm",Locale.ROOT).format(java.util.Date(t.anchor))+(if(t.incomplete)" · 部分采样/计数待核对" else " · 已记录")
            }
            SurfaceView.TRIP_TODAY->period(v.historyViews?.today)
            SurfaceView.TRIP_WEEK->period(v.historyViews?.week)
            SurfaceView.BATTERY_LIVE->{
                val barH=min(h*.047f,12f)
                panel(x+g,start,x+w-g,start+barH,p.line)
                v.soc?.coerceIn(0,100)?.takeIf{it>0}?.let{panel(x+g,start,x+g+(w-2*g)*it/100f,start+barH,metricColor(SurfaceMetric.SOC,v,o,p))}
                start+=barH+g
                fun mos(n:Int?)=when(n){0->"关闭";1->"开启";else->"未知"}
                grid(listOf(m(SurfaceMetric.SOC),m(SurfaceMetric.REMAIN),item(if(v.bmsFamily==BmsFamily.JK)"配置额定" else "额定容量",unit(v.ratedCapacity,1," Ah"),p.ink,SurfaceMetric.CAPACITY),item("可用能量",unit(v.energyKwh,2," kWh"),p.ink,SurfaceMetric.ENERGY),
                    m(SurfaceMetric.VOLTAGE),m(SurfaceMetric.CURRENT),item("实时功率",unit(v.power,2," kW"),tone(MetricColorEngine.power(v.power,o.powerLimit.toDouble(),o.dynamicColors),p),SurfaceMetric.PEAK),m(SurfaceMetric.DELTA),
                    m(SurfaceMetric.MIN),m(SurfaceMetric.MAX),item("平均单体",unit(v.averageCellV,3," V")),m(SurfaceMetric.TEMP),
                    m(SurfaceMetric.MOS),item("充电 MOS",mos(v.chargeMos)),item("放电 MOS",mos(v.dischargeMos)),item("均衡状态",v.balanceLabel?:"未知")),4)
                ""
            }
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
        if(notes.isNotEmpty()){
            val color=when(v.state){"protection"->tone(MetricTone.RED,p);"warning"->p.amber;else->p.muted}
            text(notes.joinToString(" · "),x+w/2,geometry.footerBaseline,geometry.footerText,w*.96f,color,true)
        }
    }
}


