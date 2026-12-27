package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class MetricColorEngineTest{
    @Test fun socBoundaries(){
        for(n in listOf(31.0,50.0,100.0))assertEquals(MetricTone.GREEN,MetricColorEngine.soc(n))
        for(n in listOf(21.0,30.0))assertEquals(MetricTone.YELLOW,MetricColorEngine.soc(n))
        for(n in listOf(11.0,20.0))assertEquals(MetricTone.ORANGE,MetricColorEngine.soc(n))
        for(n in listOf(0.0,10.0))assertEquals(MetricTone.RED,MetricColorEngine.soc(n))
        assertEquals(MetricTone.RED,MetricColorEngine.soc(60.0,9.0,enabled=false))
        assertEquals(MetricTone.RED,MetricColorEngine.soc(99.0,protected=true,enabled=false))
        assertEquals(MetricTone.MUTED,MetricColorEngine.soc(9.0,offline=true))
        assertEquals(MetricTone.MUTED,MetricColorEngine.soc(null))
    }
    @Test fun loadAndAlerts(){
        assertEquals(MetricTone.GREEN,MetricColorEngine.power(-1.0,10.0))
        assertEquals(MetricTone.NORMAL,MetricColorEngine.power(2.0,10.0))
        assertEquals(MetricTone.ORANGE,MetricColorEngine.power(8.0,10.0))
        assertEquals(MetricTone.ORANGE,MetricColorEngine.threshold(9.0,100.0,true,false))
        assertEquals(MetricTone.MUTED,MetricColorEngine.threshold(null,100.0,true))
    }
    @Test fun viewFilteringAndCycle(){
        val p=SurfacePage.RANGE
        val items=SurfaceView.parse(p,"RANGE_HISTORY,TRIP_WEEK,RANGE_SPEED,RANGE_HISTORY")
        assertEquals(listOf(SurfaceView.RANGE_HISTORY,SurfaceView.RANGE_SPEED),items)
        assertEquals(SurfaceView.RANGE_SPEED,SurfaceView.next(items,items[0]))
        assertEquals(items[0],SurfaceView.next(items,items[1]))
        assertEquals(SurfaceView.defaults(p),SurfaceView.parse(p,"INVALID"))
    }
}
