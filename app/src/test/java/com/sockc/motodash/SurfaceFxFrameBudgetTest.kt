package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class SurfaceFxFrameBudgetTest{
    @Test fun fpsCapsAndAdaptiveFallback(){
        val budget=SurfaceFxFrameBudget()
        assertTrue(budget.interval(SurfaceAnimationRate.STANDARD,true)>=50)
        assertTrue(budget.interval(SurfaceAnimationRate.STANDARD,false)>=67)
        val normal=budget.interval(SurfaceAnimationRate.STANDARD,true)
        repeat(2){assertEquals(SurfaceFxFrameBudget.Decision.KEEP,budget.observe(normal+1,null,normal))}
        assertEquals(SurfaceFxFrameBudget.Decision.KEEP,budget.observe(1,normal,normal))
        repeat(2){assertEquals(SurfaceFxFrameBudget.Decision.KEEP,budget.observe(normal+1,null,normal))}
        assertEquals(SurfaceFxFrameBudget.Decision.THROTTLE,budget.observe(normal+1,null,normal))
        val slow=budget.interval(SurfaceAnimationRate.STANDARD,false)
        assertTrue(slow>normal)
        repeat(2){assertEquals(SurfaceFxFrameBudget.Decision.KEEP,budget.observe(1,slow*4,slow))}
        assertEquals(SurfaceFxFrameBudget.Decision.THROTTLE,budget.observe(1,slow*4,slow))
        val slowest=budget.interval(SurfaceAnimationRate.STANDARD,false)
        repeat(2){assertEquals(SurfaceFxFrameBudget.Decision.KEEP,budget.observe(slowest+1,null,slowest))}
        assertEquals(SurfaceFxFrameBudget.Decision.FALLBACK,budget.observe(slowest+1,null,slowest))
        budget.reset();assertEquals(normal,budget.interval(SurfaceAnimationRate.STANDARD,true))
    }
    @Test fun calibratedDecorationNeverChangesCriticalSafeRect(){
        val wide=checkNotNull(SurfaceFxRingLayout.fromViewport(checkNotNull(SurfaceGeometry.sample(true).viewport())))
        assertEquals(ProbeRect(11,162,629,399),wide.safe)
        assertEquals(ProbeRect(11,106,629,399),wide.art)
        assertTrue(wide.vehicle.top<wide.safe.top)
        assertTrue(wide.data.top>=wide.safe.top)
        val split=checkNotNull(SurfaceFxRingLayout.fromViewport(checkNotNull(SurfaceGeometry.sample(false).viewport())))
        assertEquals(ProbeRect(20,87,349,388),split.safe)
        assertEquals(split.safe,split.art)
        assertTrue(split.vehicle.left>=split.safe.left&&split.vehicle.right<=split.safe.right)
    }
}
