package com.sockc.motodash

import kotlin.math.exp
import kotlin.math.PI
import kotlin.math.sin

/** Visual only. Nothing from this clock is written to vehicle/energy/session state. */
internal enum class FullscreenArtMode { OFFLINE, STANDBY, RIDE, CHARGING, PAUSED, FULL, UNKNOWN }

internal object FullscreenKinematics {
    // Artwork-only pacing, not tyre specifications or a calibration of physical speed.
    const val FRONT_VISUAL_CIRCUMFERENCE_M = 1.50
    const val REAR_VISUAL_CIRCUMFERENCE_M = 1.54
    fun liveSpeed(kmh:Double?,estimated:Boolean,fresh:Boolean,confirmed:Boolean,mode:FullscreenArtMode):Double =
        if(!estimated&&fresh&&confirmed)admissibleSpeed(kmh?:0.0,mode) else 0.0
    fun admissibleSpeed(speed:Double, mode:FullscreenArtMode):Double =
        speed.takeIf { mode == FullscreenArtMode.RIDE && it.isFinite() && it in 0.0..216.0 } ?: 0.0
    fun smooth(current:Double, target:Double, seconds:Double):Double {
        if (!target.isFinite() || target <= 0.0) return 0.0
        val from=current.takeIf { it.isFinite() && it>=0.0 }?:0.0
        if(!seconds.isFinite()||seconds<=0.0)return from
        return target+(from-target)*exp(-seconds.coerceIn(0.0,0.1)/0.18)
    }
    fun turn(angle:Double, speed:Double, circumference:Double, elapsedSeconds:Double):Double {
        if(!angle.isFinite() || !speed.isFinite() || speed<0.0 || speed>216.0 || !circumference.isFinite() || circumference<=0.0 || !elapsedSeconds.isFinite() || elapsedSeconds<=0.0) return if(angle.isFinite())angle else 0.0
        return (angle + speed/3.6/circumference*360.0*elapsedSeconds.coerceAtMost(0.1)) % 360.0
    }
    fun advanceRoad(phase:Double, speed:Double, elapsedSeconds:Double,distanceM:Double=5.0):Double {
        if (!phase.isFinite() || !speed.isFinite() || !elapsedSeconds.isFinite() || !distanceM.isFinite() || distanceM<=0.0) return 0.0
        val rawRate=speed.coerceIn(0.0,216.0)/3.6/distanceM
        // Limit the purely visual pattern to <2.2 traversals/second with a
        // continuous curve. Even 15 FPS can resolve direction and fade envelope.
        val rate=rawRate/(1.0+rawRate/2.2)
        return (phase+rate*elapsedSeconds.coerceIn(0.0,0.1))%1.0
    }
    /** Continuous speed-dependent strength, no low/mid/high discontinuity. */
    fun intensity(speed:Double):Float = if(speed.isFinite()) {
        val x=(speed/100.0).coerceIn(0.0,1.0)
        (x*(2.0-x)).toFloat()
    } else 0f
    fun blur(speed:Double):Float = if(speed.isFinite()) {
        val x=((speed-25.0)/70.0).coerceIn(0.0,1.0)
        (x*x*(3.0-2.0*x)).toFloat()
    } else 0f
    /** Optical shutter / display sampling only; high speed broadens blur instead of
     * pretending a 15 FPS display can resolve every spoke at actual wheel RPM. */
    fun wheelExposure(speed:Double,circumference:Double,frameSeconds:Double):Float {
        if(!speed.isFinite()||speed<=0.0||!circumference.isFinite()||circumference<=0.0||!frameSeconds.isFinite()||frameSeconds<=0.0)return 0f
        val travel=speed.coerceAtMost(216.0)/3.6/circumference*360.0*frameSeconds.coerceIn(1.0/120.0,.125)
        // More blur when a repeated spoke pattern would be temporally aliased.
        // The physical visual angle still advances by measured speed and dt.
        val optical=travel*.72*blur(speed)
        val antiAlias=(travel-32.0).coerceAtLeast(0.0)*.88
        return maxOf(optical,antiAlias).coerceIn(0.0,180.0).toFloat()
    }
    fun loopFade(phase:Float):Float {
        if(!phase.isFinite())return 0f
        val t=(phase%1f+1f)%1f
        val v=sin(t*PI).toFloat()
        return v*v
    }
    fun active(mode:FullscreenArtMode,speed:Double,enabled:Boolean,qualityFps:Int,visible:Boolean,foreground:Boolean,interactive:Boolean,failed:Boolean):Boolean =
        !failed && enabled && qualityFps>0 && visible && foreground && interactive &&
            (mode==FullscreenArtMode.CHARGING || mode==FullscreenArtMode.STANDBY || admissibleSpeed(speed,mode)>0.0)
}

/** One UI-only clock; no remembered speed can authorize subsequent animation. */
internal class FullscreenMotionClock {
    var speed=0.0; private set
    var front=0.0; private set
    var rear=0.0; private set
    var road=0.0; private set
    var far=0.0; private set
    var near=0.0; private set
    var glow=0.0; private set
    fun clearSpeed(){speed=0.0}
    fun step(target:Double,mode:FullscreenArtMode,seconds:Double) {
        speed=FullscreenKinematics.smooth(speed,FullscreenKinematics.admissibleSpeed(target,mode),seconds)
        front=FullscreenKinematics.turn(front,speed,FullscreenKinematics.FRONT_VISUAL_CIRCUMFERENCE_M,seconds)
        rear=FullscreenKinematics.turn(rear,speed,FullscreenKinematics.REAR_VISUAL_CIRCUMFERENCE_M,seconds)
        road=FullscreenKinematics.advanceRoad(road,speed,seconds,5.0)
        far=FullscreenKinematics.advanceRoad(far,speed,seconds,18.0)
        near=FullscreenKinematics.advanceRoad(near,speed,seconds,2.5)
        glow=(glow+seconds.coerceIn(0.0,0.1)/3.0)%1.0
    }
}

/** Conservative sustained render-cost degradation; no repeated allocations/refresh jobs. */
internal class FullscreenFrameBudget(private val requested:Int) {
    var fps=requested.coerceIn(0,60); private set
    var dropped=0; private set
    var consecutive=0; private set
    fun observe(drawNanos:Long, frameGapNanos:Long,effectiveCap:Int=fps) {
        if(fps<=0||effectiveCap<=0)return
        val interval=1_000_000_000L/minOf(fps,effectiveCap)
        if(drawNanos>interval*3/4 || frameGapNanos>interval*2) {
            dropped++
            consecutive++
            if(consecutive>=8) {
                fps=when { fps>30->30;fps>15->15;fps>8->8;else->0 }
                consecutive=0
            }
        } else consecutive=0
    }
}


/** Continuous parallax profile: intensity changes visibility/length, never the actual
 * displayed speed. All effects are confined to the center art area. */
internal class FullscreenRideProfile {
    var strength=0f;private set
    val terrain get()=strength
    val wake get()=strength*strength
    val streak get()=strength*(.55f+.45f*strength)
    val environment get()=strength
    fun update(speed:Double,intensity:Int,enabled:Boolean):FullscreenRideProfile {
        strength=if(enabled)FullscreenKinematics.intensity(speed)*intensity.coerceIn(0,100)/100f else 0f
        return this
    }
}
internal fun fullscreenRideProfile(speed:Double,intensity:Int,enabled:Boolean)=FullscreenRideProfile().update(speed,intensity,enabled)

/** Read-only observation of the existing AA Surface trace. No projection state is
 * inferred from a connected flag and no AA renderer, session, handler or service is touched. */
internal data class FullscreenAaSample(
    val frame:Long,val startupAt:Long?,val firstNormalAt:Long?,val drawing:Boolean,
    val costsMs:Long?,val epoch:Long?
)
internal enum class FullscreenAaPriorityReason { NONE, FIRST_NORMAL_PENDING, MEASURED_SURFACE_LOAD }
internal class FullscreenAaPriority {
    var reason=FullscreenAaPriorityReason.NONE;private set
    private var lastEpoch:Long?=null
    private var lastFrame=Long.MIN_VALUE
    private var lastReportAt:Long?=null
    private var lastMeasuredAt:Long?=null
    private var high=0
    private var low=0
    private var measured=false
    private fun resetLoad(){high=0;low=0;measured=false;lastFrame=Long.MIN_VALUE;lastReportAt=null;lastMeasuredAt=null}
    fun observe(now:Long,sample:FullscreenAaSample){
        if(sample.epoch!=lastEpoch){lastEpoch=sample.epoch;resetLoad()}
        // Actual recently observed service/session/surface startup with no first normal
        // draw. Bound the cooperative cap, not a permanent connection-based penalty.
        if(sample.startupAt!=null && sample.firstNormalAt==null && now-sample.startupAt in 0L..3_000L){
            reason=FullscreenAaPriorityReason.FIRST_NORMAL_PENDING;resetLoad();return
        }
        if(!sample.drawing||sample.firstNormalAt==null){reason=FullscreenAaPriorityReason.NONE;resetLoad();return}
        if(sample.frame!=lastFrame){
            val beforeAt=lastReportAt
            val delta=if(lastFrame>=0&&sample.frame>lastFrame)sample.frame-lastFrame else 0L
            val period=if(beforeAt!=null&&delta>0&&now>beforeAt)((now-beforeAt).toDouble()/delta).coerceIn(20.0,400.0) else null
            val spent=sample.costsMs
            if(spent!=null&&spent>=0&&period!=null){
                lastMeasuredAt=now
                // CPU draw or canvas lock/post actual time. Do not infer from connection,
                // historical fps or AA animation selected. Require distinct new reports.
                val busy=spent>=45L||spent>=maxOf(20.0,period*.52)
                if(busy){high++;low=0;if(high>=3)measured=true}
                else {low++;high=0;if(low>=3)measured=false}
            } else {high=0;low=0}
            lastFrame=sample.frame;lastReportAt=now
        }
        if(lastReportAt?.let{now-it>1_750L}!=false){resetLoad()}
        if(lastMeasuredAt?.let{now-it>1_750L}==true){measured=false;high=0;low=0}
        reason=if(measured)FullscreenAaPriorityReason.MEASURED_SURFACE_LOAD else FullscreenAaPriorityReason.NONE
    }
    fun cap(requested:Int)=if(reason==FullscreenAaPriorityReason.NONE)requested else minOf(requested,15)
}
