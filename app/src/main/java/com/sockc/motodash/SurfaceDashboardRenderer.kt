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
    private fun fmt(n:Double?,digits:Int=0)=n?.takeIf{it.isFinite()}?.let{String.format(Locale.ROOT,"%.${digits}f",it)}?:"—"
    fun draw(c:Canvas,r:ProbeRect,wide:Boolean,frame:SurfaceFrame,day:Boolean,options:SurfaceOptions=SurfaceOptions(),wallpaper:Bitmap?=null,page:SurfacePage=SurfacePage.DASH,dpi:Int=160,pagesEnabled:Boolean=false,nativeTabs:Boolean=false,topBand:ProbeRect?=null,criticalBounds:ProbeRect=r){
        val v=frame.snapshot;val p=if(day)light else dark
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
                    drawDetail(c,base,page,v,p,::text,::panel,criticalBounds.top)
                    return
                }
            }
            val state=when(v.state){"online"->"BMS 已连接";"protection"->"BMS 保护 · 停车核对";"warning"->"电池提醒 · 停车核对";else->v.wakeStatus?:"等待 BMS"}
            val statusColor=if(v.state=="online")p.green else if(v.state=="protection") { if(day)rgb(174,24,32) else rgb(255,118,124) } else if(v.state=="warning")p.amber else p.muted
            // The top-right hint is redundant; important alerts remain in the reliable body.
            val statusInBand=!wide&&validTop!=null
            val showSafeStatus=!wide&&!statusInBand
            val sh=if(showSafeStatus)min(SurfaceProbeLayout.statusHeight(base.height,dpi),(base.height*.07f).toInt()).coerceAtLeast(1) else 0
            val headerB=base.top+sh
            val info=if(v.speedEstimated)"预估时速" else v.speedSource?.label?:"等待定位"
            if(statusInBand){
                val band=validTop!!
                val cx=(band.left+band.right)/2f
                val ww=band.width.toFloat();val hh=band.height.toFloat()
                c.save()
                c.clipRect(band.left,band.top,band.right,band.bottom)
                options.topMetrics.forEachIndexed{i,m->
                    val l=band.left+i*ww/2
                    val mid=l+ww/4
                    panel(l,band.top.toFloat(),l+ww/2-margin*.4f,band.bottom.toFloat())
                    text(m.label,mid,band.top+hh*.33f,min(hh*.25f,ww*.09f),ww*.45f,p.muted)
                    text(m.value(v),mid,band.top+hh*.76f,min(hh*.40f,ww*.13f),ww*.45f,p.ink,true)
                }
                c.restore()
            }
            if(!wide)c.clipRect(r.left,r.top,r.right,r.bottom)
            if(sh>0){
                panel(x+margin,base.top.toFloat(),x+w-margin,headerB.toFloat())
                val baseline=base.top+sh*.72f
                options.topMetrics.forEachIndexed{i,m->text(m.label+" "+m.value(v),x+w*(.25f+i*.5f),baseline,min(sh*.60f,w*.043f),w*.46f,p.ink,true)}
            }
            // Wide warning text only when needed, inside the reliable lower region.
            val alertH=if(wide&&v.state!="online")SurfaceProbeLayout.statusHeight(base.height,dpi) else 0
            val body=ProbeRect(base.left,headerB,base.right,base.bottom-alertH)
            if(alertH>0){
                panel(x+margin,body.bottom.toFloat(),x+w-margin,base.bottom.toFloat())
                text(state,x+w/2,body.bottom+alertH*.73f,min(alertH*.62f,w*.04f),w*.94f,statusColor,true)
            }
            val h=body.height.toFloat();val y=body.top.toFloat()
            val socColor=when{v.soc==null->p.muted;v.soc<10->if(day)rgb(174,24,32)else rgb(255,118,124);v.soc<20->p.amber;else->p.green}
            val footerH=if(wide)0f else min(h*.045f,14f)
            val leftWidth=if(wide)w*.57f else w
            val statLabel=min(h*.048f,leftWidth*.041f)
            val gaugeTop=y+margin
            val compact=if(wide)null else CompactDashboardLayout.rows(y,body.bottom-margin-footerH,margin,
                SurfaceProbeLayout.showCompactTrip(body.width,body.height,dpi))
            val gaugeBottom=compact?.gaugeBottom?: (y+h*.72f)
            val cellW=(leftWidth-3*margin)/2
            val speedColor=if(v.speedEstimated)p.amber else SurfaceGaugeColors.speed(frame.speedArc,day)
            val powerColor=SurfaceGaugeColors.power(frame.powerArc,day)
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
            fun metricRow(metrics:List<SurfaceMetric>,top:Float,bottom:Float){
                val rh=bottom-top
                metrics.forEachIndexed{i,m->
                    val l=x+margin+i*(statW+margin);panel(l,top,l+statW,bottom)
                    val cx=l+statW/2
                    val labelSize=if(wide)statLabel else min(rh*.32f,statW*.17f)
                    val valueSize=if(wide)min(h*.070f,statW*.26f) else min(rh*.43f,statW*.26f)
                    text(m.label,cx,top+rh*.33f,labelSize,statW*.9f,p.muted)
                    val partial=m==SurfaceMetric.TRIP_EFF&&v.tripKmPerAh!=null&&v.surfaceTrip?.estimated==true
                    text((if(partial)"≈" else "")+m.value(v),cx,top+rh*.78f,valueSize,statW*.92f,if(partial)p.amber else if(m==SurfaceMetric.SOC)socColor else p.ink,true)
                }
            }
            metricRow(options.compact,statTop,statBottom)
            compact?.let{rows->rows.tripTop?.let{metricRow(tripMetrics,it,it+rows.rowHeight)}}
            // Capacity and battery bar use only fresh BMS SOC and Ah; no inferred capacity.
            if(!wide){
                val slots=checkNotNull(compact);val top=slots.capacityTop;val bottom=slots.bottom
                panel(x+margin,top,x+leftWidth-margin,bottom)
                val capacity=if(v.remaining!=null&&v.capacity!=null)fmt(v.remaining,1)+" / "+fmt(v.capacity,1)+" Ah" else "—"
                text(if(options.bottomMetric==SurfaceMetric.REMAIN)"剩余容量  "+capacity else options.bottomMetric.label+"  "+options.bottomMetric.value(v),x+leftWidth/2,top+(bottom-top)*.48f,min(h*.048f,leftWidth*.052f),leftWidth-4*margin,p.ink,true)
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
                    val cx=l+detailW/2
                    text(pair.first,cx,top+rowH*.34f,min(rowH*.28f,detailW*.16f),detailW*.92f,p.muted)
                    text(pair.second,cx,top+rowH*.78f,min(rowH*.39f,detailW*.24f),detailW*.92f,p.ink,true)
                }
            }
        }finally{c.restore()}
    }

    private fun drawDetail(c:Canvas,r:ProbeRect,page:SurfacePage,v:WebDashboardSnapshot,p:Palette,
        text:(String,Float,Float,Float,Float,Int,Boolean)->Unit,
        panel:(Float,Float,Float,Float,Int)->Unit,safeTop:Int){
        val w=r.width.toFloat();val h=r.height.toFloat();val x=r.left.toFloat();val y=r.top.toFloat()
        val g=min(w*.012f,h*.018f)
        fun metric(label:String,value:String,l:Float,t:Float,ww:Float,hh:Float,accent:Boolean=false,estimated:Boolean=false){
            panel(l,t,l+ww,t+hh,p.panel)
            text(label,l+ww/2,t+hh*.34f,min(hh*.29f,ww*.15f),ww*.94f,p.muted,false)
            text(value,l+ww/2,t+hh*.78f,min(hh*.39f,ww*.25f),ww*.94f,if(estimated)p.amber else if(accent)p.green else p.ink,true)
        }
        fun unit(n:Double?,digits:Int,u:String)=if(n==null||!n.isFinite())"—" else fmt(n,digits)+u
        fun grid(items:List<Pair<String,String>>,cols:Int,top:Float,bottom:Float,accent:Int=-1,estimated:Boolean=false){
            val rows=(items.size+cols-1)/cols
            val slots=SurfaceMetricGrid.rows(top,bottom,g,rows,safeTop)
            val ww=(w-(cols+1)*g)/cols
            items.forEachIndexed{i,(label,value)->
                metric(label,value,x+g+(i%cols)*(ww+g),slots.rowTop(i/cols),ww,slots.height,i==accent,estimated&&i in listOf(2,6,7))
            }
        }
        val footer=when(page){
            SurfacePage.RANGE->{
                val summaryBottom=maxOf(y+h*.23f,safeTop+(r.bottom-safeTop)*.12f)
                val summaryTop=maxOf(y+g,summaryBottom-h*.21f)
                grid(listOf("综合续航" to SurfaceMetric.RANGE.value(v),"动态续航" to SurfaceMetric.DYNAMIC.value(v),"近10km电耗" to SurfaceMetric.RECENT.value(v)),3,summaryTop,summaryBottom,1)
                val top=summaryBottom+g;val bottom=y+h*.91f
                val labelW=w*.18f;val valueW=w*.23f
                val rowH=(bottom-top)/7
                val max=v.speedRanges.mapNotNull{it.second?.takeIf{n->n.isFinite()&&n>0}}.maxOrNull()?:1.0
                (20..80 step 10).forEachIndexed{i,speed->
                    val value=v.speedRanges.firstOrNull{it.first==speed}?.second?.takeIf{it.isFinite()&&it>=0}
                    val t=top+i*rowH;val l=x+labelW;val right=x+w-valueW
                    panel(x+g,t+g*.22f,x+w-g,t+rowH-g*.22f,p.panel)
                    text("$speed km/h",x+labelW/2,t+rowH*.70f,rowH*.65f,labelW*.90f,p.ink,true)
                    panel(l,t+rowH*.32f,right,t+rowH*.68f,p.line)
                    if(value!=null&&value>0)panel(l,t+rowH*.32f,l+(right-l)*(value/max).coerceIn(0.0,1.0).toFloat(),t+rowH*.68f,p.green)
                    text(unit(value,0," km"),right+valueW/2,t+rowH*.70f,rowH*.68f,valueW*.9f,p.ink,true)
                }
                "历史车速样本预测 · — 表示样本不足"
            }
            SurfacePage.TRIP->{
                val t=v.surfaceTrip
                val title=if(t==null)"等待行程记录" else if(t.live)"本次骑行 · 记录中" else "最近一次骑行 · 已记录"
                val titleBase=y+h*.085f
                text(title,x+w/2,titleBase,h*.057f,w*.9f,if(t?.estimated==true)p.amber else p.green,true)
                grid(listOf("行程里程" to unit(t?.km,2," km"),"净耗容量" to unit(t?.netAh,2," Ah"),"平均电效" to unit(t?.kmPerAh,2," km/Ah"),
                    "放电容量" to unit(t?.outAh,2," Ah"),"回充容量" to unit(t?.returnedAh,2," Ah"),"净耗电量" to unit(t?.kwh,3," kWh"),
                    "平均电耗" to unit(t?.whPerKm,1," Wh/km"),"平均时速" to unit(t?.averageKmh,1," km/h"),"最高时速" to unit(t?.maxSpeed,0," km/h")),3,titleBase+g,y+h*.90f,2,t?.estimated==true)
                if(t?.estimated==true)(t.samplingLabel?:"含估算/缺失") else if(t!=null&&t.outAh==null)"旧行程未采集 Ah · 不估算" else "净耗 = 放电 − 回充 · 有效样本才显示电效"
            }
            SurfacePage.BATTERY->{
                grid(listOf(SurfaceMetric.SOC,SurfaceMetric.REMAIN,SurfaceMetric.CAPACITY,SurfaceMetric.VOLTAGE,SurfaceMetric.CURRENT,SurfaceMetric.DELTA,
                    SurfaceMetric.TEMP,SurfaceMetric.MOS,SurfaceMetric.ENERGY,SurfaceMetric.MIN,SurfaceMetric.MAX).map{it.label to it.value(v)}+
                    ("电池状态" to when(v.state){"online"->"已连接";"warning"->"提醒";"protection"->"保护";else->"等待数据"}),4,y+g,y+h*.91f,0)
                "蚂蚁 BMS 实时数据 · 只读"
            }
            else->""
        }
        val (message,color)=when(v.state){
            "protection"->"BMS 保护 · 请停车核对" to p.amber
            "warning"->"电池提醒 · 请停车核对" to p.amber
            "waiting","stopped"->"等待有效 BMS 数据 · 过期读数留空" to p.muted
            else->footer to p.muted
        }
        text(message,x+w/2,y+h*.965f,min(h*.052f,w*.032f),w*.96f,color,v.state=="protection"||v.state=="warning")
    }
}


