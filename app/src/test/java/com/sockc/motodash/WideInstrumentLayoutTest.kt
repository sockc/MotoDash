package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.min

class WideInstrumentLayoutTest{
    @Test fun gtUsesStableBodyAndAsymmetricDialGeometry(){
        // Real Elook calibrated viewport plus different aspect ratios/safe-only bodies.
        for((w,h,extension) in listOf(Triple(618f,293f,56f),Triple(960f,420f,0f),Triple(440f,300f,0f),Triple(1200f,260f,0f),Triple(900f,350f,64f))){
            val gap=min(w,h)*.019f
            val art=gap;val bottom=h-maxOf(39f,h*.18f)-gap
            val gt=WideGtLayout.calculate(0f,w,art,extension,bottom,gap)
            assertEquals(1.18f,gt.speedRadius/gt.powerRadius,.001f)
            assertTrue(gt.speedX-gt.speedRadius*1.12f>=0f)
            assertTrue(gt.powerX+gt.powerRadius*1.12f<=w)
            assertTrue(gt.centerY-gt.speedRadius*1.12f>=0f)
            assertTrue(gt.centerY+gt.speedRadius*.56f<=bottom)
            assertTrue(gt.centerX-gt.centerWidth/2>=gt.speedX+gt.speedRadius*1.12f)
            assertTrue(gt.centerX+gt.centerWidth/2<=gt.powerX-gt.powerRadius*1.12f)
            assertTrue(gt.socLabelY-gt.socLabelSize>=extension)
            assertTrue(gt.socY>gt.socLabelY)
            assertTrue(gt.batteryTop>gt.socY)
            assertTrue(gt.batteryBottom<gt.rangeLabelY-gt.rangeLabelSize*.7f)
            assertTrue(gt.batteryWidth<=gt.centerWidth)
            assertEquals(maxOf(gt.centerY+gt.speedRadius*.15f,extension+gt.speedRadius*.58f),gt.rangeY,.001f)
            assertTrue(gt.rangeY<bottom)
        }
    }
    @Test fun actualElookClearlyLiftsBatteryAndExpandsHistory(){
        val w=618f;val h=293f;val safe=56f;val gap=h*.019f
        val bottom=h-h*.18f-gap
        val gt=WideGtLayout.calculate(0f,w,gap,safe,bottom,gap)
        val oldH=(bottom-safe-gap)*.66f
        val oldSize=min(oldH*.32f,w*.18f*.31f)
        val oldBaseline=maxOf(safe+gap+oldH*.38f,safe+oldH*.03f+oldSize*.90f)
        val oldBatteryBottom=oldBaseline+oldH*.30f
        assertTrue("battery must visibly move up",oldBatteryBottom-gt.batteryBottom>=15f)
        val oldRangeY=safe+gap+oldH+(bottom-safe-gap-oldH)*.74f
        assertTrue("range must visibly move up",oldRangeY-gt.rangeY>=15f)
        val font=min(w*.55f*.047f,(bottom-gap)*.075f)
        val chart=wideChartTop(gap,bottom-gap,font)
        val oldPlot=maxOf(gap+(bottom-gap)*.18f,safe+font*2.1f)
        assertTrue(oldPlot-chart.plotTop>=20f)
        assertTrue(chart.heading>=gap+font)
        assertTrue(chart.plotTop>chart.heading+font)
        val telemetry=WideTelemetryLayout.calculate(w,safe,bottom,gap)
        assertTrue(telemetry.numberY-maxOf(telemetry.speedSize,telemetry.powerSize)*.80f>=safe)
        assertTrue(telemetry.unitY>telemetry.numberY)
        assertTrue(telemetry.lowerLabelY-telemetry.lowerLabelSize>telemetry.unitY)
        assertTrue(telemetry.lowerValueY>telemetry.lowerLabelY)
        assertTrue(telemetry.batteryBottom<=bottom)
    }
}
