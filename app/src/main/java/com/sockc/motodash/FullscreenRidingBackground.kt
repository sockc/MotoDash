package com.sockc.motodash

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Independent, draw-only center-art layer. The scooter faces left, so the road
 * and far environment move to the right. Three depth planes give different
 * velocities; wrap points fade completely out. Drawn behind all readings, with a bounded center field.
 * No bitmaps, full-screen saveLayers or new paths/gradients inside a frame.
 */
internal class FullscreenRidingBackground {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val ground=Path().apply {
        moveTo(0f,.87f);lineTo(.38f,.65f);lineTo(.68f,.65f);lineTo(1f,.87f);lineTo(1f,1f);lineTo(0f,1f);close()
    }
    private val shade=LinearGradient(0f,.67f,0f,1f,
        intArrayOf(0x00173951,0x30234f6c,0x00142f42),floatArrayOf(0f,.65f,1f),Shader.TileMode.CLAMP)
    private val dayShade=LinearGradient(0f,.67f,0f,1f,
        intArrayOf(0x00133e55,0x27247aa0,0x00247aa0),floatArrayOf(0f,.65f,1f),Shader.TileMode.CLAMP)
    private val duskGlow=RadialGradient(.63f,.64f,.64f,intArrayOf(0x6841add8,0x245e83c1,0x00234770),
        floatArrayOf(0f,.45f,1f),Shader.TileMode.CLAMP)
    private val dayGlow=RadialGradient(.63f,.64f,.64f,intArrayOf(0x493082ab,0x1a6298bf,0x0039769b),
        floatArrayOf(0f,.45f,1f),Shader.TileMode.CLAMP)
    private val regenGlow=RadialGradient(.67f,.64f,.65f,intArrayOf(0x6837c9a1,0x204dbd9b,0x00134845),
        floatArrayOf(0f,.50f,1f),Shader.TileMode.CLAMP)

    private fun color(rgb:Int,alpha:Float) {
        paint.shader=null
        paint.color=(rgb and 0x00ffffff) or ((alpha.coerceIn(0f,1f)*255).toInt() shl 24)
    }
    private fun phase(p:Float):Float=(p%1f+1f)%1f
    private fun pxWidth(pixels:Float,w:Float,h:Float)=pixels/max(1f,min(w,h))

    fun draw(c:Canvas,left:Float,top:Float,w:Float,h:Float,clock:FullscreenMotionClock,
             profile:FullscreenRideProfile,light:Boolean,regen:Boolean) {
        if(w<=0||h<=0||profile.strength<=0)return
        val p=profile.strength
        // Lift low-speed contrast without hard thresholds; at 0 there is no draw.
        val visibility=(1.55f*sqrt(p)+.12f*p).coerceAtMost(1f)
        val road=clock.road.toFloat()
        val slow=clock.far.toFloat()
        val near=clock.near.toFloat()
        val blue=if(light)0xff246b9a.toInt() else 0xff77c9f5.toInt()
        val mint=if(light)0xff147bb0.toInt() else 0xff73d8ff.toInt()
        val line=if(regen)mint else blue
        val checkpoint=c.save()
        try{
            c.translate(left,top);c.scale(w,h);c.clipRect(0f,0f,1f,1f)
            paint.style=Paint.Style.FILL
            paint.shader=if(regen)regenGlow else if(light)dayGlow else duskGlow
            paint.alpha=(210f*visibility).toInt()
            c.drawRect(0f,.08f,1f,.96f,paint)
            paint.shader=if(light)dayShade else shade;paint.alpha=(180f*profile.terrain).toInt()
            c.drawPath(ground,paint)
            paint.shader=null
            paint.strokeCap=Paint.Cap.ROUND

            // Far environment: long, quiet lines above the ground, with low speed
            // parallax. Their line ends and opacity are faded at each wrap.
            for(i in 0..13) {
                val u=phase(slow+i*.618034f)
                val fade=FullscreenKinematics.loopFade(u)
                val row=i%7
                val sy=.20f+row*.082f
                val len=(.11f+.29f*profile.streak)*(if(i%3==0)1.25f else .75f)
                val sx=-len+u*(1f+len)
                color(blue,(.25f+.38f*profile.streak)*visibility*fade)
                paint.strokeWidth=max(.0032f,pxWidth(if(i%4==0)3f else 2f,w,h))
                c.drawLine(sx,sy,sx+len,sy+.006f,paint)
            }

            // Long side-light trails, depth-faded into the horizon. No new objects per frame.
            for(i in 0..5){
                val u=phase(near+i*.271f)
                val len=.12f+.40f*profile.streak
                val sx=-len+u*(1f+len)
                val sy=.13f+i*.12f
                color(line,(.12f+.32f*profile.streak)*visibility*FullscreenKinematics.loopFade(u))
                paint.strokeWidth=pxWidth(1.5f+2f*profile.streak,w,h)
                c.drawLine(sx,sy,sx+len,sy+.015f,paint)
            }

            // Ground perspective running sideways. Cross-road joints recede
            // to a fixed horizon while dash marks translate with road speed.
            for(i in 0..8){
                val u=phase(road+i/9f)
                val d=u*u
                val sy=.66f+.31f*d
                val dx=.10f+.40f*d
                color(line,(.08f+.20f*d)*visibility*FullscreenKinematics.loopFade(u))
                paint.strokeWidth=pxWidth(1f+2f*d,w,h)
                c.drawLine(.50f-dx,sy,.50f+dx,sy,paint)
            }
            for(i in 0..13){
                val depth=(i%4+1)/4f
                val u=phase((if(i%4==3)near else road)+i*.391f)
                val fade=FullscreenKinematics.loopFade(u)
                val len=(.04f+.28f*profile.streak)*depth
                val sx=-len+u*(1f+len)
                val sy=.70f+.26f*depth
                color(line,(.28f+.42f*depth)*visibility*fade)
                paint.strokeWidth=max(.0035f,pxWidth(2.0f+4f*depth*profile.terrain,w,h))
                c.drawLine(sx,sy,sx+len,sy+.006f*depth,paint)
            }
            color(line,.17f*visibility)
            paint.strokeWidth=pxWidth(1.5f,w,h)
            c.drawLine(.23f,.978f,.79f,.978f,paint)
            // Rear wake: from the right side of the scooter, not through its
            // silhouette. Full visibility at high speed, no flashes at wrap.
            for(i in 0..7){
                val u=phase(near+i*.173f)
                val len=(.08f+.42f*profile.wake)*(1f-i*.06f)
                val sx=.64f+u*.36f
                val sy=.34f+i*.077f
                color(line,(.24f+.65f*profile.wake)*visibility*FullscreenKinematics.loopFade(u))
                paint.strokeWidth=pxWidth(1.2f+3.5f*profile.wake,w,h)
                c.drawLine(sx,sy,min(1f,sx+len),sy+.012f*i,paint)
            }
            if(regen){
                // A constant blue halo is a discreet cue; no extra high-speed
                // flashing or inferred energy value. Regen flag is admitted upstream.
                color(mint,.18f*p);paint.strokeWidth=pxWidth(2f,w,h)
                c.drawLine(.73f,.84f,.96f,.84f,paint)
            }
        }finally{paint.shader=null;paint.alpha=255;c.restoreToCount(checkpoint)}
    }
}
