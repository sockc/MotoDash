package com.sockc.motodash

import kotlin.math.exp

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
    fun advanceRoad(phase:Double, speed:Double, elapsedSeconds:Double):Double {
        if (!phase.isFinite() || !speed.isFinite() || !elapsedSeconds.isFinite()) return 0.0
        return (phase+speed.coerceIn(0.0,216.0)/3.6*elapsedSeconds.coerceIn(0.0,0.1)/5.0)%1.0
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
    var glow=0.0; private set
    fun clearSpeed(){speed=0.0}
    fun step(target:Double,mode:FullscreenArtMode,seconds:Double) {
        speed=FullscreenKinematics.smooth(speed,FullscreenKinematics.admissibleSpeed(target,mode),seconds)
        front=FullscreenKinematics.turn(front,speed,FullscreenKinematics.FRONT_VISUAL_CIRCUMFERENCE_M,seconds)
        rear=FullscreenKinematics.turn(rear,speed,FullscreenKinematics.REAR_VISUAL_CIRCUMFERENCE_M,seconds)
        road=FullscreenKinematics.advanceRoad(road,speed,seconds)
        glow=(glow+seconds.coerceIn(0.0,0.1)/3.0)%1.0
    }
}

/** Conservative sustained render-cost degradation; no repeated allocations/refresh jobs. */
internal class FullscreenFrameBudget(private val requested:Int) {
    var fps=requested.coerceIn(0,60); private set
    var dropped=0; private set
    var consecutive=0; private set
    fun observe(drawNanos:Long, frameGapNanos:Long) {
        if(fps<=0)return
        val interval=1_000_000_000L/fps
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
