package com.sockc.motodash

import kotlin.math.min

/** Geometry shared by the real wide renderer and regression tests (host coordinates).
 * Critical numbers stay in the stable body; only the dial artwork/curve may use
 * the host-approved extension. Scale both dials as a pair, not independently. */
internal data class WideGtLayout(
    val speedX:Float,val powerX:Float,val centerY:Float,val speedRadius:Float,val powerRadius:Float,
    val centerX:Float,val centerWidth:Float,val socLabelY:Float,val socLabelSize:Float,
    val socY:Float,val socSize:Float,val batteryTop:Float,val batteryBottom:Float,val batteryWidth:Float,
    val rangeLabelY:Float,val rangeLabelSize:Float,val rangeY:Float,val rangeSize:Float
){
    companion object{
        const val RATIO=1.18f
        private const val OUTER=1.13f
        fun calculate(x:Float,w:Float,artTop:Float,safeTop:Float,bottom:Float,gap:Float):WideGtLayout{
            val sx=x+w*.235f
            val px=x+w*.785f
            val r=minOf(w*.205f,(sx-x-gap)/OUTER,(x+w-px-gap)*RATIO/OUTER,
                (bottom-artTop)/1.72f,(bottom-safeTop)/1.23f).coerceAtLeast(1f)
            val pr=r/RATIO
            val cy=min(bottom-r*.58f,maxOf(artTop+r*OUTER,safeTop+r*.65f))
            val centerLeft=sx+r*OUTER+gap*.5f
            val centerRight=px-pr*OUTER-gap*.5f
            val center=(centerLeft+centerRight)*.5f
            val cw=(centerRight-centerLeft).coerceAtLeast(1f)
            val rangeY=maxOf(cy+r*.15f,safeTop+r*.58f)
            val rangeSize=minOf(cw*.34f,r*.25f,(bottom-safeTop)*.15f)
            val rangeLabelSize=min(cw*.16f,rangeSize*.53f)
            val rangeLabelY=rangeY-rangeSize*.92f-gap*.45f
            val socTop=safeTop+gap*.40f
            val available=(rangeLabelY-rangeLabelSize*.9f-gap*.65f-socTop).coerceAtLeast(1f)
            val socLabelSize=min(cw*.16f,available*.19f)
            val socSize=minOf(cw*.46f,r*.26f,available*.43f)
            val socLabelY=socTop+socLabelSize
            val socY=socLabelY+available*.045f+socSize*.85f
            val batteryTop=socY+available*.06f
            val batteryBottom=batteryTop+min(available*.23f,socSize*.58f)
            val batteryWidth=min(cw*.95f,socSize*2.5f)
            return WideGtLayout(sx,px,cy,r,pr,center,cw,socLabelY,socLabelSize,socY,socSize,
                batteryTop,batteryBottom,batteryWidth,rangeLabelY,rangeLabelSize,rangeY,rangeSize)
        }
    }
}

/** Live values retain a common baseline; historical chart artwork can occupy
 * the reclaimed top band without moving live numbers outside stable bounds. */
internal data class WideTelemetryLayout(
    val speedSize:Float,val powerSize:Float,val numberY:Float,val unitY:Float,val unitSize:Float,
    val lowerLabelY:Float,val lowerLabelSize:Float,val lowerValueY:Float,val lowerValueSize:Float,
    val batteryTop:Float,val batteryBottom:Float,val batteryWidth:Float
){
    companion object{
        fun calculate(w:Float,safeTop:Float,bottom:Float,gap:Float):WideTelemetryLayout{
            val h=(bottom-safeTop).coerceAtLeast(1f)
            val speedSize=min(w*.21f*.46f,h*.34f)
            val powerSize=min(w*.20f*.41f,h*.34f)
            val numberY=safeTop+maxOf(speedSize,powerSize)*.86f+gap*.25f
            val unitSize=min(w*.021f,h*.075f)
            val unitY=numberY+unitSize*1.30f
            val lowTop=maxOf(safeTop+h*.53f,unitY+gap)
            val lowH=(bottom-lowTop).coerceAtLeast(1f)
            val labelSize=min(w*.021f,lowH*.18f)
            val valSize=min(w*.048f,lowH*.31f)
            val labelY=lowTop+labelSize
            val valueY=lowTop+lowH*.55f
            return WideTelemetryLayout(speedSize,powerSize,numberY,unitY,unitSize,labelY,labelSize,
                valueY,valSize,valueY+lowH*.09f,valueY+lowH*.29f,min(w*.15f,valSize*2.65f))
        }
    }
}
internal data class WideChartTop(val heading:Float,val plotTop:Float)
internal fun wideChartTop(t:Float,h:Float,font:Float):WideChartTop{
    val heading=t+maxOf(h*.10f,font*1.15f)
    return WideChartTop(heading,maxOf(t+h*.18f,heading+font*1.25f))
}
