package com.sockc.motodash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.*

/** The calibrated top extension is decorative only; actual data stays in safe.
 * Cache sizing and painting use exactly the same rectangle. */
internal data class SurfaceFxStandbyLayout(
    val safe:ProbeRect,val art:ProbeRect,val wide:Boolean,val vehicle:ProbeRect
){
    companion object{
        fun fromViewport(v:SurfaceViewport):SurfaceFxStandbyLayout?{
            val r=SurfaceFxRingLayout.fromViewport(v)?:return null
            return calculate(r.safe,r.art,v.wide)
        }
        fun calculate(safe:ProbeRect,decorative:ProbeRect,wide:Boolean):SurfaceFxStandbyLayout?{
            val w=safe.width;val h=safe.height
            if(w<190||h<156||w.toFloat()/h<.82f)return null
            val full=wide&&w.toFloat()/h>=1.45f
            val art=if(full&&decorative.usable&&decorative.left==safe.left&&decorative.right==safe.right&&decorative.top<=safe.top&&decorative.bottom==safe.bottom)decorative else safe
            val cx=safe.left+w*(if(full).26f else .50f)
            val top=if(full)art.top+art.height*.035f else safe.top+h*.215f
            val bottom=safe.bottom-h*(if(full).095f else .15f)
            val px=min(w*(if(full).51f else .83f),(bottom-top)*512f/490f).roundToInt()
            val py=(px*490f/512f).roundToInt()
            if(px !in 1..1024||py !in 1..1024)return null
            val x=(cx-px*.5f).roundToInt()
            val y=(bottom-py).roundToInt()
            val vehicle=ProbeRect(x,y,x+px,y+py)
            if(vehicle.left<art.left||vehicle.right>art.right||vehicle.top<art.top||vehicle.bottom>art.bottom)return null
            return SurfaceFxStandbyLayout(safe,art,full,vehicle)
        }
    }
}

/** A static pre-sized FX PNG with lightweight Canvas-only surrounding effects.
 * The live service already owns all motion/telemetry admission and work limits. */
internal class SurfaceFxStandbyRenderer{
    private val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val regular=Typeface.create("sans-serif",Typeface.NORMAL)
    private val medium=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    fun draw(c:Canvas,l:SurfaceFxStandbyLayout,v:WebDashboardSnapshot,a:SurfaceAnimationFrame,day:Boolean,animate:Boolean,sprite:Bitmap):Boolean{
        val b=l.vehicle
        if(sprite.isRecycled||sprite.width!=b.width||sprite.height!=b.height)return false
        val safe=l.safe;val art=l.art;val w=safe.width.toFloat();val h=safe.height.toFloat()
        val x=safe.left.toFloat();val y=safe.top.toFloat();val bottom=safe.bottom.toFloat()
        val ink=if(day)Color.rgb(21,39,49)else Color.rgb(235,245,250)
        val muted=if(day)Color.rgb(70,91,101)else Color.rgb(155,179,193)
        val green=if(day)Color.rgb(0,119,78)else Color.rgb(81,244,193)
        val violet=if(day)Color.rgb(97,65,177)else Color.rgb(170,130,252)
        val track=if(day)Color.rgb(187,205,211)else Color.rgb(42,66,77)
        val boot=a.scene==SurfaceAnimationScene.BOOT
        val phase=if(animate)(a.phaseMs%4000L)/4000f else 0f
        val pulse=if(animate)(.5f+.5f*sin(phase*2*PI).toFloat())else .5f
        fun fill(col:Int){p.shader=null;p.color=col;p.style=Paint.Style.FILL}
        fun stroke(col:Int,sw:Float){fill(col);p.style=Paint.Style.STROKE;p.strokeWidth=sw.coerceAtLeast(.7f);p.strokeCap=Paint.Cap.ROUND}
        fun text(t:String,cx:Float,base:Float,size:Float,maxWidth:Float,color:Int=ink,bold:Boolean=false,align:Paint.Align=Paint.Align.LEFT){
            fill(color);p.typeface=if(bold)medium else regular;p.textAlign=align;p.textSize=size.coerceAtLeast(1f)
            val width=p.measureText(t);if(width>maxWidth&&width>0)p.textSize*=maxWidth/width.coerceAtLeast(1f)
            c.drawText(t,cx,base,p)
        }
        fun line(x1:Float,y1:Float,x2:Float,y2:Float,col:Int){stroke(col,1f);c.drawLine(x1,y1,x2,y2,p)}
        fun rect(x1:Float,y1:Float,x2:Float,y2:Float,col:Int){if(x2>x1&&y2>y1){fill(col);c.drawRoundRect(x1,y1,x2,y2,3f,3f,p)}}
        val save=c.save()
        try{
            c.clipRect(art.left,art.top,art.right,art.bottom)
            fill(if(day)Color.argb(235,238,245,249)else Color.argb(235,9,17,25))
            c.drawRect(art.left.toFloat(),art.top.toFloat(),art.right.toFloat(),art.bottom.toFloat(),p)
            val cx=(b.left+b.right)*.5f;val cy=b.bottom-h*.018f
            val rx=b.width*.49f;val ry=h*.048f
            val halo=RectF(cx-rx,cy-ry,cx+rx,cy+ry)
            // Violet sweep around the vehicle during boot; the PNG itself is never transformed.
            if(boot){
                val sweep=if(animate)(a.phaseMs/1800f).coerceIn(0f,1f)else .5f
                val around=RectF(b.left-rx*.025f,b.top+b.height*.06f,b.right+rx*.025f,b.bottom.toFloat())
                for(i in 3 downTo 1){
                    stroke(Color.argb(35+i*12,Color.red(violet),Color.green(violet),Color.blue(violet)),h*(.008f+i*.007f))
                    c.drawArc(around,-100f+sweep*320f,78f,false,p)
                }
            }
            for(i in 3 downTo 1){
                stroke(Color.argb((18+pulse*26+i*5).toInt(),Color.red(green),Color.green(green),Color.blue(green)),h*(.005f+i*.008f))
                c.drawOval(halo,p)
            }
            stroke(green,h*.008f);c.drawArc(halo,phase*360f,75f,false,p)
            stroke(violet,h*.006f);c.drawArc(RectF(halo.left-4,halo.top-3,halo.right+4,halo.bottom+3),190f,80f,false,p)
            fill(Color.WHITE);c.drawBitmap(sprite,b.left.toFloat(),b.top.toFloat(),p)
            stroke(green,h*.008f);c.drawArc(halo,25f,130f,false,p)

            c.clipRect(safe.left,safe.top,safe.right,safe.bottom)
            val soc=v.soc?.takeIf{it in 0..100}
            val range=v.range?.takeIf{it.isFinite()&&it>=0}
            val status=if(boot)"正在启动" else "待出发"
            if(l.wide){
                val left=x+w*.565f;val right=x+w*.98f;val dw=right-left
                line(x+w*.54f,y+4,x+w*.54f,bottom-4,track)
                text(status,left,y+h*.12f,h*.083f,dw,if(boot)violet else green,true)
                text("MotoDash",right,y+h*.11f,h*.060f,dw*.35f,muted,true,Paint.Align.RIGHT)
                text("电池电量",left,y+h*.26f,h*.070f,dw,muted)
                text(soc?.let{"$it%"}?:"—",left,y+h*.46f,h*.206f,dw,ink,true)
                rect(left,y+h*.49f,right,y+h*.515f,track)
                if(soc!=null)rect(left,y+h*.49f,left+dw*soc/100f,y+h*.515f,green)
                text(if(v.rangeReference)"参考续航" else "预计续航",left,y+h*.64f,h*.07f,dw,muted)
                text(range?.let{"${it.roundToInt()} km"}?:"—",left,y+h*.81f,h*.16f,dw,ink,true)
                line(left,y+h*.855f,right,y+h*.855f,track)
                statuses(c,v,left,y+h*.94f,dw,h*.069f,green,muted,::fill,::text)
            }else{
                text("FX 风速",x+w*.04f,y+h*.065f,h*.055f,w*.47f,ink,true)
                text(status,x+w*.96f,y+h*.065f,h*.055f,w*.42f,if(boot)violet else green,true,Paint.Align.RIGHT)
                line(x+w*.04f,y+h*.086f,x+w*.96f,y+h*.086f,track)
                text("电池电量",x+w*.045f,y+h*.145f,h*.047f,w*.43f,muted)
                text(soc?.let{"$it%"}?:"—",x+w*.045f,y+h*.245f,h*.11f,w*.42f,ink,true)
                text(if(v.rangeReference)"参考续航" else "预计续航",x+w*.955f,y+h*.145f,h*.047f,w*.44f,muted,false,Paint.Align.RIGHT)
                text(range?.let{"${it.roundToInt()} km"}?:"—",x+w*.955f,y+h*.245f,h*.102f,w*.44f,ink,true,Paint.Align.RIGHT)
                line(x+w*.04f,y+h*.905f,x+w*.96f,y+h*.905f,track)
                statuses(c,v,x+w*.045f,y+h*.966f,w*.91f,h*.06f,green,muted,::fill,::text)
            }
            return true
        }finally{c.restoreToCount(save)}
    }
    private fun statuses(c:Canvas,v:WebDashboardSnapshot,x:Float,base:Float,w:Float,size:Float,green:Int,muted:Int,
        fill:(Int)->Unit,text:(String,Float,Float,Float,Float,Int,Boolean,Paint.Align)->Unit){
        val labels=listOf("原车" to v.gtVehicleConnected,"BMS" to (v.batteryTtl>0&&v.power!=null),"车机" to true)
        labels.forEachIndexed{i,(label,connected)->
            val left=x+w*i/3f
            fill(if(connected)green else muted)
            c.drawCircle(left+size*.25f,base-size*.30f,size*.20f,p)
            text(label,left+size*.65f,base,size,w/3f-size*.9f,muted,false,Paint.Align.LEFT)
        }
    }
}
