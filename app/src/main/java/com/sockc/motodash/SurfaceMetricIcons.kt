package com.sockc.motodash

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** One semantic glyph mapping for all Canvas themes and their phone previews. */
internal object SurfaceMetricIcons {
    enum class Glyph { BATTERY, CAPACITY, RANGE, SPEED, DELTA, VOLTAGE, CURRENT, TEMP, MOS, DISTANCE, ENERGY, EFFICIENCY, HISTORY, REGEN, CELL_LOW, CELL_HIGH }
    fun glyph(m:SurfaceMetric)=when(m){
        SurfaceMetric.SOC,SurfaceMetric.REMAIN->Glyph.BATTERY
        SurfaceMetric.CAPACITY->Glyph.CAPACITY
        SurfaceMetric.RANGE,SurfaceMetric.DYNAMIC->Glyph.RANGE
        SurfaceMetric.R30,SurfaceMetric.R40,SurfaceMetric.R50,SurfaceMetric.R60,SurfaceMetric.R70,SurfaceMetric.R80->Glyph.SPEED
        SurfaceMetric.DELTA->Glyph.DELTA
        SurfaceMetric.VOLTAGE,SurfaceMetric.PEAK->Glyph.VOLTAGE
        SurfaceMetric.CURRENT->Glyph.CURRENT
        SurfaceMetric.TEMP->Glyph.TEMP
        SurfaceMetric.MOS->Glyph.MOS
        SurfaceMetric.DISTANCE,SurfaceMetric.TRIP_DISTANCE->Glyph.DISTANCE
        SurfaceMetric.HISTORY,SurfaceMetric.RECENT->Glyph.HISTORY
        SurfaceMetric.AVERAGE,SurfaceMetric.TRIP_EFF->Glyph.EFFICIENCY
        SurfaceMetric.ENERGY,SurfaceMetric.TRIP_KWH,SurfaceMetric.TRIP_AH->Glyph.ENERGY
        SurfaceMetric.TRIP_REGEN->Glyph.REGEN
        SurfaceMetric.MIN->Glyph.CELL_LOW
        SurfaceMetric.MAX->Glyph.CELL_HIGH
    }
    fun draw(c:Canvas,m:SurfaceMetric,cx:Float,cy:Float,size:Float,color:Int){
        if(size<2)return
        val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{this.color=color;style=Paint.Style.STROKE;strokeWidth=1.6f;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
        c.save();c.translate(cx-size/2,cy-size/2);c.scale(size/24,size/24)
        fun path(vararg xy:Float){val z=Path();z.moveTo(xy[0],xy[1]);for(i in 2 until xy.size step 2)z.lineTo(xy[i],xy[i+1]);c.drawPath(z,p)}
        fun battery(){c.drawRoundRect(2f,6f,20f,18f,2f,2f,p);path(22f,10f,22f,14f)}
        fun bolt(){path(13f,2f,5f,13f,11f,13f,9f,22f,19f,10f,13f,10f,13f,2f)}
        when(glyph(m)){
            Glyph.BATTERY->{battery();path(6f,10f,13f,10f);path(6f,14f,13f,14f)}
            Glyph.CAPACITY->{battery();path(6f,12f,15f,12f);path(10.5f,8f,10.5f,16f)}
            Glyph.RANGE,Glyph.DISTANCE->{c.drawCircle(5f,18f,2f,p);c.drawCircle(19f,5f,2f,p);path(7f,18f,17f,18f,19f,15f,17f,12f,7f,12f,5f,9f,7f,5f,17f,5f)}
            Glyph.SPEED->{c.drawArc(3f,3f,21f,21f,180f,180f,false,p);path(4f,17f,20f,17f);path(12f,14f,17f,7f)}
            Glyph.DELTA->{path(2f,18f,12f,4f,22f,18f,2f,18f);path(8f,14f,16f,14f)}
            Glyph.VOLTAGE->bolt()
            Glyph.CURRENT->path(1f,12f,6f,12f,9f,4f,14f,20f,18f,12f,23f,12f)
            Glyph.TEMP,Glyph.MOS->{c.drawRoundRect(9f,2f,15f,16f,3f,3f,p);c.drawCircle(12f,18f,5f,p);path(12f,7f,12f,18f);if(glyph(m)==Glyph.MOS)path(19f,4f,22f,4f,22f,12f)}
            Glyph.ENERGY->{battery();path(12f,8f,8f,12f,12f,12f,10f,16f,15f,11f,12f,11f)}
            Glyph.EFFICIENCY->{path(3f,20f,3f,4f);path(3f,20f,21f,20f);path(5f,16f,10f,12f,14f,14f,21f,5f)}
            Glyph.HISTORY->{c.drawCircle(12f,12f,9f,p);path(12f,6f,12f,12f,17f,15f)}
            Glyph.REGEN->{c.drawArc(3f,3f,21f,21f,-90f,285f,false,p);path(12f,1f,12f,7f,6f,4f);path(13f,8f,9f,13f,14f,13f,11f,17f)}
            Glyph.CELL_LOW,Glyph.CELL_HIGH->{battery();if(glyph(m)==Glyph.CELL_LOW)path(8f,9f,11f,15f,14f,9f)else path(8f,15f,11f,9f,14f,15f)}
        }
        c.restore()
    }
}
