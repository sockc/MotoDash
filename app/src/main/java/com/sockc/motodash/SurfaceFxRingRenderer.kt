package com.sockc.motodash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.*

/** Only the FX decorative silhouette can occupy the calibrated upper band.
 * The SOC, power, history, warning and ETA remain in the confirmed safe area. */
internal data class SurfaceFxRingLayout(
    val safe:ProbeRect,val art:ProbeRect,val wide:Boolean,val hero:ProbeRect,
    val vehicle:ProbeRect,val label:ProbeRect,val data:ProbeRect,val secondary:ProbeRect?,val time:ProbeRect
){
    companion object{
        /** Same content calculation used by both the live renderer and background asset preparation. */
        fun fromViewport(v:SurfaceViewport):SurfaceFxRingLayout?{
            val base=v.content
            val safe=base.intersect(v.safe)
            if(!safe.usable)return null
            val validTop=v.statusBand?.takeIf{it.usable&&it.bottom<=v.body.top&&it.left>=v.body.left&&it.right<=v.body.right}
            val content=if(!v.wide&&validTop==null){
                val h=min(SurfaceProbeLayout.statusHeight(safe.height,v.dpi),(safe.height*.10f).toInt()).coerceAtLeast(1)
                safe.copy(top=safe.top+h)
            }else safe
            return calculate(content,if(v.wide)base else content,v.wide)
        }
        fun calculate(safe:ProbeRect,decorative:ProbeRect,wide:Boolean):SurfaceFxRingLayout?{
            val w=safe.width;val h=safe.height
            if(w<190||h<156||(!wide&&w.toFloat()/h<.82f))return null
            val actualWide=wide&&w.toFloat()/h>=1.45f
            val art=if(actualWide&&decorative.usable&&decorative.left==safe.left&&decorative.right==safe.right&&
                decorative.top<=safe.top&&decorative.bottom==safe.bottom)decorative else safe
            val gap=(min(w,h)*.012f).roundToInt().coerceAtLeast(2)
            val foot=(h*if(actualWide).185f else .15f).roundToInt().coerceAtLeast(31)
            val time=ProbeRect(safe.left+gap,safe.bottom-foot,safe.right-gap,safe.bottom-gap)
            val heroEnd=if(actualWide)time.top-gap else safe.top+(h*.60f).roundToInt()
            val leftWidth=(w*if(actualWide).435f else .50f).roundToInt()
            val hero=ProbeRect(art.left+gap,art.top+gap,art.left+leftWidth-gap,heroEnd)
            val labelH=(hero.height*.077f).roundToInt().coerceAtLeast(10)
            val label=ProbeRect(hero.left+(hero.width*.14f).roundToInt(),hero.bottom-labelH,
                hero.right-(hero.width*.14f).roundToInt(),hero.bottom)
            val artH=(label.top-hero.top).coerceAtLeast(1)
            val px=min((hero.width*.98f).toInt(),(artH*512f/490f).toInt()).coerceAtLeast(1)
            val py=(px*490f/512f).roundToInt().coerceAtLeast(1)
            val vx=hero.left+(hero.width-px)/2
            val vy=hero.top+(artH-py)/2
            val vehicle=ProbeRect(vx,vy,vx+px,vy+py)
            val panel=ProbeRect(safe.left+leftWidth+gap,safe.top+gap,safe.right-gap,heroEnd)
            val second=if(actualWide)null else ProbeRect(safe.left+gap,heroEnd+gap,safe.right-gap,time.top-gap)
            if(!vehicle.usable||!panel.usable||!time.usable||second?.usable==false)return null
            return SurfaceFxRingLayout(safe,art,actualWide,hero,vehicle,label,panel,second,time)
        }
    }
}

/** Immutable, bounded, separately owned caches. Decode and size only on an
 * optional background worker, never on Canvas lock or surface callback. */
internal class SurfaceFxSpriteCache{
    private val sizes=LinkedHashMap<Pair<Int,Int>,Bitmap>(3,.75f,true)
    fun prepare(c:Context,layout:SurfaceFxRingLayout):Bitmap=prepare(c,layout.vehicle)
    @Synchronized fun prepare(c:Context,vehicle:ProbeRect):Bitmap{
        val w=vehicle.width;val h=vehicle.height
        // A huge/invalid host cannot force an unbounded allocation.
        require(w in 1..1024&&h in 1..1024){"FX sprite size outside budget"}
        val key=w to h
        sizes[key]?.let{if(!it.isRecycled)return it}
        val opts=BitmapFactory.Options().apply{
            inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888
            var sample=1
            while(512/(sample*2)>=w&&490/(sample*2)>=h)sample*=2
            inSampleSize=sample
        }
        val source=checkNotNull(BitmapFactory.decodeResource(c.resources,R.drawable.aa_fx_ring_vehicle,opts)){"FX sprite decode failed"}
        val result=try{
            val b=if(source.width==w&&source.height==h)source else Bitmap.createScaledBitmap(source,w,h,true)
            if(b!==source)source.recycle()
            b
        }catch(t:Throwable){if(!source.isRecycled)source.recycle();throw t}
        check(result.width==w&&result.height==h&&!result.isRecycled)
        sizes[key]=result
        // Frames may still reference an old bitmap. Drop references, never recycle
        // a published bitmap during rasterization or a hardware display list.
        while(sizes.size>2){val first=sizes.entries.iterator();first.next();first.remove()}
        return result
    }
}

/** Pure timing policy: the existing standard cadence remains conservative;
 * independent absolute limits protect future cadence changes. Three consecutive
 * late frames step down; continued lateness at the slowest tier quarantines art. */
internal class SurfaceFxFrameBudget{
    enum class Decision{KEEP,THROTTLE,FALLBACK}
    private var slow=0
    private var tier=0
    fun reset(){slow=0;tier=0}
    fun interval(rate:SurfaceAnimationRate,wide:Boolean):Long{
        val cap=if(wide)50L else 67L
        if(rate==SurfaceAnimationRate.STATIC)return 400L
        val base=if(rate==SurfaceAnimationRate.STANDARD)cap else max(cap,rate.interval)
        return (base*(1L shl tier)).coerceAtMost(1000L)
    }
    fun observe(cost:Long,gap:Long?,interval:Long):Decision{
        val late=cost>interval||gap?.let{it>interval*2+24}==true
        if(!late){slow=0;return Decision.KEEP}
        if(++slow<3)return Decision.KEEP
        slow=0
        if(tier>=2)return Decision.FALLBACK
        tier++;return Decision.THROTTLE
    }
}

/** Same renderer for phone preview and car. One pre-sized static bitmap, no
 * animated image/video, no RenderScript, no per-frame bitmap allocation. */
internal class SurfaceFxRingRenderer{
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint=Paint(Paint.FILTER_BITMAP_FLAG)
    private val regular=Typeface.create("sans-serif",Typeface.NORMAL)
    private val strong=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    private val rect=RectF()
    fun draw(c:Canvas,l:SurfaceFxRingLayout,f:SurfaceAnimationText.ChargeFields,a:SurfaceAnimationFrame,day:Boolean,animate:Boolean,sprite:Bitmap):Boolean{
        if(sprite.isRecycled||sprite.width!=l.vehicle.width||sprite.height!=l.vehicle.height)return false
        val s=l.safe;val h=s.height.toFloat();val w=s.width.toFloat()
        val ink=if(day)Color.rgb(18,42,55)else Color.WHITE
        val muted=if(day)Color.rgb(52,80,91)else Color.rgb(169,193,205)
        val bg=if(day)Color.argb(244,233,243,245)else Color.argb(244,9,20,31)
        val panel=if(day)Color.argb(246,247,251,253)else Color.argb(245,19,34,47)
        val track=if(day)Color.rgb(193,216,221)else Color.rgb(45,67,80)
        val mainStatus=f.status.substringBefore(" · ")
        val isFlow=mainStatus=="正在充电"
        val amber=mainStatus=="充电暂停"||mainStatus=="充电状态待确认"
        val accent=if(amber){if(day)Color.rgb(133,84,0)else Color.rgb(255,206,102)}
            else if(day)Color.rgb(0,112,70)else Color.rgb(60,240,181)
        val ratio=(f.soc?:0).coerceIn(0,100)/100f
        val motion=animate&&isFlow&&a.options.rate!=SurfaceAnimationRate.STATIC
        val phase=if(motion)(a.phaseMs%4000L)/4000f else 0f
        fun alpha(color:Int,n:Int)=Color.argb(n.coerceIn(0,255),Color.red(color),Color.green(color),Color.blue(color))
        fun fill(color:Int){p.shader=null;p.style=Paint.Style.FILL;p.color=color}
        fun stroke(color:Int,width:Float){fill(color);p.style=Paint.Style.STROKE;p.strokeWidth=width.coerceAtLeast(.6f);p.strokeCap=Paint.Cap.ROUND}
        fun rr(b:ProbeRect,r:Float,color:Int){
            if(!b.usable)return
            fill(color);c.drawRoundRect(b.left.toFloat(),b.top.toFloat(),b.right.toFloat(),b.bottom.toFloat(),r,r,p)
        }
        fun text(t:String,x:Float,baseline:Float,sz:Float,maxWidth:Float,color:Int=ink,bold:Boolean=false,align:Paint.Align=Paint.Align.LEFT){
            if(maxWidth<=0f)return
            fill(color);p.typeface=if(bold)strong else regular;p.textAlign=align;p.textSize=sz.coerceAtLeast(1f)
            val measured=p.measureText(t)
            if(measured>maxWidth&&measured>0)p.textSize*=maxWidth/measured
            c.drawText(t,x,baseline,p)
        }
        fun line(x:Float,y:Float,x2:Float,y2:Float){stroke(alpha(muted,if(day)72 else 62),.75f);c.drawLine(x,y,x2,y2,p)}
        fun progress(x:Float,y:Float,ww:Float,hh:Float){
            fill(track);c.drawRoundRect(x,y,x+ww,y+hh,hh/2,hh/2,p)
            if(f.soc!=null&&ratio>0){fill(accent);c.drawRoundRect(x,y,x+ww*ratio,y+hh,hh/2,hh/2,p)}
        }
        fun field(label:String,value:String,x:Float,y:Float,cw:Float,rh:Float,color:Int=ink){
            text(label,x+2,y+rh*.29f,min(rh*.27f,cw*.145f),cw-4,muted)
            text(value,x+2,y+rh*.75f,min(rh*.43f,cw*.24f),cw-4,color,true)
        }
        val fields=f.metrics.toMap();val times=f.times.toMap()
        fun compact(t:String)=t.replace(" ","")
        val duration=compact(times["有效充电"]?:"—")+" / "+compact(times["总历时"]?:"—")
        val etaSource=when{
            f.status.contains("恒流参考")->" · 恒流"
            f.status.contains("BMS 估算")->" · BMS"
            else->""
        }
        val socLabel=(if(f.historical)"历史电量 · 数据过期" else "当前电量")+
            if(f.status.contains("容量估算"))" · 估算" else ""
        c.save()
        try{
            // Draw decorative artwork only in the existing host-approved body.
            c.clipRect(l.art.left,l.art.top,l.art.right,l.art.bottom)
            rr(l.art,0f,bg)
            if(l.wide&&l.art.top<s.top){
                rr(ProbeRect(l.data.left,l.art.top+2,l.data.right,l.data.bottom),min(l.data.width,l.data.height)*.055f,panel)
                // Calibrated extension is decorative only: quiet light trails fill
                // it without duplicating labels or moving critical data above safe.top.
                val bandH=s.top-l.art.top
                val start=l.data.left+l.data.width*.035f
                val end=l.data.right-l.data.width*.035f
                for(i in 0..2){
                    val yy=l.art.top+bandH*(.30f+i*.19f)
                    val length=(end-start)*(1f-i*.14f)
                    stroke(alpha(accent,if(day)22+i*7 else 32+i*8),max(.8f,bandH*.065f))
                    c.drawLine(start+i*bandH*.17f,yy,start+length,yy,p)
                    stroke(alpha(accent,if(day)42 else 76),max(.6f,bandH*.024f))
                    c.drawLine(start+i*bandH*.17f,yy,start+length,yy,p)
                }
            }
            val hero=l.hero
            val cx=(hero.left+hero.right)/2f;val cy=(hero.top+l.label.top)/2f
            val rad=min(hero.width*.43f,(l.label.top-hero.top)*.47f).coerceAtLeast(1f)
            fun arc(radius:Float,start:Float,sweep:Float,color:Int,strokeWidth:Float,cap:Paint.Cap=Paint.Cap.ROUND){
                if(radius<=0||sweep<=0)return
                rect.set(cx-radius,cy-radius,cx+radius,cy+radius)
                stroke(color,strokeWidth);p.strokeCap=cap;c.drawArc(rect,start,sweep,false,p)
            }
            val wave=if(motion)(.5f+.5f*sin(phase*4*PI).toFloat()) else .35f
            // Stacked translucent strokes simulate a soft halo without blur passes.
            arc(rad*1.08f,-90f,360f,alpha(accent,(20+24*wave).toInt()),rad*.075f)
            arc(rad*1.035f,-90f,360f,alpha(accent,(26+36*wave).toInt()),rad*.045f)
            arc(rad,-90f,360f,track,rad*.10f)
            if(f.soc!=null&&ratio>0){
                arc(rad,-90f,ratio*360f,alpha(accent,if(day)60 else 78),rad*.22f)
                arc(rad,-90f,ratio*360f,alpha(accent,(145+45*wave).toInt()),rad*.12f)
                // Phase-dependent highlights follow the fixed measured SOC arc;
                // the decorative beam never implies extra charge.
                val segments=if(a.options.rate==SurfaceAnimationRate.LOW)12 else 20
                val step=ratio*360f/segments
                for(i in 0 until segments){
                    val u=i.toFloat()/segments
                    val shine=(.5f+.5f*cos((u-phase)*2*PI).toFloat()).pow(4)
                    val brightness=if(motion)(130+125*shine).roundToInt() else (160+75*u).roundToInt()
                    val color=if(day)alpha(accent,brightness) else alpha(accent,brightness)
                    arc(rad,-90f+i*step,step+min(.5f,step*.1f),color,rad*.085f,Paint.Cap.BUTT)
                }
            }
            for(i in 0 until 48){
                val angle=(-90.0+i*7.5)*PI/180
                val inner=rad*1.14f;val outer=rad*(if(i%6==0)1.18f else 1.16f)
                stroke(alpha(muted,if(i<ratio*48)105 else 43),max(.6f,rad*.008f))
                c.drawLine(cx+(cos(angle)*inner).toFloat(),cy+(sin(angle)*inner).toFloat(),
                    cx+(cos(angle)*outer).toFloat(),cy+(sin(angle)*outer).toFloat(),p)
            }
            // Energy particles are deterministic and only present during confirmed charge.
            if(motion){
                val count=if(a.options.rate==SurfaceAnimationRate.LOW)7 else if(l.wide)18 else 12
                for(i in 0 until count){
                    val k=(phase*2+i*.6180339f)%1f
                    val theta=i*2.399963+sin(k*PI)*.33
                    val radius=rad*(.96f-.70f*k)
                    val xx=cx+cos(theta).toFloat()*radius
                    val yy=cy+sin(theta).toFloat()*radius*.95f
                    val opacity=(sin(k*PI)*195).toInt().coerceAtLeast(0)
                    val pr=max(.8f,rad*.017f*(.75f+(i%3)*.20f))
                    fill(alpha(accent,opacity/5));c.drawCircle(xx,yy,pr*1.9f,p)
                    fill(alpha(accent,opacity));c.drawCircle(xx,yy,pr,p)
                }
            }
            // Exact pixel-sized cached raster: no recomputation, resize, decode,
            // animation or mutation of the vehicle image on the Surface worker.
            c.drawBitmap(sprite,l.vehicle.left.toFloat(),l.vehicle.top.toFloat(),bitmapPaint)
            rr(l.label,l.label.height*.45f,alpha(panel,244))
            text("FX · 幻影紫",(l.label.left+l.label.right)/2f,l.label.top+l.label.height*.72f,
                min(l.label.height*.61f,l.label.width*.11f),l.label.width-4f,accent,false,Paint.Align.CENTER)

            // Critical data, including SOC, status, snapshot indication and all
            // times, must never be placed in the calibrated visual extension.
            c.save()
            try{
                c.clipRect(s.left,s.top,s.right,s.bottom)
                val b=l.data
                rr(b,min(b.width,b.height)*.055f,panel)
                // A matching background extends upward on wide screens, with no
                // extra title or critical text outside the confirmed core.
                if(l.wide){
                    val rowTop=b.top.toFloat();val bw=b.width.toFloat();val bh=b.height.toFloat()
                    val left=b.left+bw*.035f;val right=b.right-bw*.035f
                    val half=bw*.48f
                    val hero=bh*.52f
                    text(socLabel,left,rowTop+hero*.18f,min(hero*.15f,bw*.039f),half-2,muted)
                    text(mainStatus,right,rowTop+hero*.18f,min(hero*.15f,bw*.039f),half*.95f,accent,true,Paint.Align.RIGHT)
                    val socText=f.soc?.let{"$it%"}?:"—"
                    text(socText,left,rowTop+hero*.71f,min(hero*.66f,bw*.224f),half-3,ink,true)
                    val px=b.left+bw*.55f
                    text("充电功率",px,rowTop+hero*.39f,min(hero*.14f,bw*.039f),bw*.42f,muted)
                    text(fields["充电功率"]?:"—",px,rowTop+hero*.71f,min(hero*.40f,bw*.13f),right-px,accent,true)
                    progress(left,rowTop+hero*.84f,right-left,max(2f,hero*.055f))
                    val rowY=rowTop+hero;val cw=(right-left)/3;val rh=(b.bottom-rowY)/2
                    val cells=listOf("充电电流" to (fields["充电电流"]?:"—"),"总电压" to (fields["总电压"]?:"—"),
                        "剩余容量" to (fields["剩余容量"]?:"—"),"本次充入" to (fields["本次充入"]?:"—"),
                        "充入电量" to (fields["充入电量"]?:"—"),"有效 / 总历时" to duration)
                    line(left,rowY+rh,right,rowY+rh)
                    for(i in 1..2)line(left+cw*i,rowY,left+cw*i,b.bottom-4f)
                    cells.forEachIndexed{i,(name,value)->field(name,value,left+cw*(i%3),rowY+rh*(i/3),cw,rh)}
                }else{
                    val bw=b.width.toFloat();val bh=b.height.toFloat();val left=b.left+bw*.045f;val right=b.right-bw*.045f
                    val top=b.top.toFloat()
                    text(mainStatus,left,top+bh*.105f,min(bh*.076f,bw*.088f),right-left,accent,true)
                    text(socLabel,left,top+bh*.20f,min(bh*.063f,bw*.073f),right-left,muted)
                    text(f.soc?.let{"$it%"}?:"—",left,top+bh*.48f,min(bh*.29f,bw*.32f),right-left,ink,true)
                    progress(left,top+bh*.535f,right-left,max(2f,bh*.038f))
                    text("充电功率",left,top+bh*.65f,min(bh*.071f,bw*.075f),right-left,muted)
                    text(fields["充电功率"]?:"—",left,top+bh*.83f,min(bh*.18f,bw*.18f),right-left,accent,true)
                    line(left,top+bh*.86f,right,top+bh*.86f)
                    text(fields["充电电流"]?:"—",left,top+bh*.95f,min(bh*.074f,bw*.077f),(right-left)*.48f,ink,true)
                    text(fields["总电压"]?:"—",right,top+bh*.95f,min(bh*.074f,bw*.077f),(right-left)*.48f,ink,true,Paint.Align.RIGHT)
                    l.secondary?.let{row->
                        rr(row,row.height*.12f,panel)
                        val cw=row.width/4f;val rh=row.height.toFloat()
                        val cells=listOf("剩余容量" to (fields["剩余容量"]?:"—"),"本次充入" to (fields["本次充入"]?:"—"),
                            "充入电量" to (fields["充入电量"]?:"—"),"有效 / 总历时" to duration)
                        for(i in 1..3)line(row.left+cw*i,row.top+3f,row.left+cw*i,row.bottom-4f)
                        cells.forEachIndexed{i,(name,value)->field(name,value,row.left+cw*i,row.top.toFloat(),cw,rh)}
                    }
                }
                val t=l.time;rr(t,t.height*.18f,panel)
                val cw=t.width/3f;val row=t.height.toFloat()
                val footer=listOf("开始充电" to (times["开始充电"]?:"—"),("预计剩余"+etaSource) to (times["预计剩余"]?:"—"),
                    "预计充满" to (times["预计充满"]?:"—"))
                for(i in 1..2)line(t.left+cw*i,t.top+4f,t.left+cw*i,t.bottom-4f)
                footer.forEachIndexed{i,(name,value)->field(name,value,t.left+cw*i,t.top.toFloat(),cw,row,if(i==1&&value!="—")accent else ink)}
            }finally{c.restore()}
        }finally{c.restore()}
        return true
    }
}
