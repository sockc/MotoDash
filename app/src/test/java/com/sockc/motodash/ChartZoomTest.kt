package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class ChartZoomTest {
    private val bounds=ChartZoomWindow(1000,11000)
    @Test fun zoomAroundAnchorAndPan() {
        val view=bounds.transform(bounds,.25f,0f,2f)
        assertEquals(ChartZoomWindow(2250,7250),view)
        assertEquals(ChartZoomWindow(1000,6000),view.transform(bounds,.5f,1f,1f))
        assertEquals(ChartZoomWindow(6000,11000),view.transform(bounds,.5f,-1f,1f))
        assertEquals(bounds,view.transform(bounds,.5f,0f,.1f))
    }
    @Test fun limitsAndInvalidGestures() {
        assertEquals(100L,bounds.transform(bounds,.5f,0f,1000f).span)
        assertEquals(bounds,bounds.transform(bounds,Float.NaN,0f,2f))
        assertEquals(bounds,bounds.transform(bounds,.5f,0f,0f))
        val instant=ChartZoomWindow(10,11)
        assertEquals(instant,instant.transform(instant,.5f,0f,2f))
    }
    @Test fun panningDoesNotChangeScale() {
        val view=bounds.transform(bounds,.5f,0f,4f)
        assertEquals(view.span,view.transform(bounds,.5f,.1f,1f).span)
    }
}
