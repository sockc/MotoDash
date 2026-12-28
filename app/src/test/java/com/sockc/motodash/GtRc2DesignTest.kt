package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class GtRc2DesignTest {
    @Test fun rgbaChoicesNeverRepeatAndFixedDoesNotAnimate(){
        val d=GtDecorColors()
        val left=mutableListOf<Int>();val right=mutableListOf<Int>()
        for(i in 0L..30L){
            val end=i*5000+1000
            left+=d.color(1,0,end,false);right+=d.color(1,1,end,false)
            assertEquals(d.color(4,0,end,false),d.color(4,1,end+900,false))
        }
        assertTrue(left.zipWithNext().all{it.first!=it.second})
        assertTrue(right.zipWithNext().all{it.first!=it.second})
        assertNotEquals(left,right)
    }
    @Test fun adaptiveScalesExpandImmediatelyAndContractAfterDelay(){
        val p=GtAutoScale(true)
        assertEquals(-2.0 to 5.0,p.update(listOf(-1.3,4.8),0))
        assertEquals(-3.0 to 8.0,p.update(listOf(-2.5,7.5),1000))
        assertEquals(-3.0 to 8.0,p.update(listOf(-.1,1.3),2000))
        assertEquals(-3.0 to 8.0,p.update(listOf(-.1,1.3),6999))
        assertEquals(-1.0 to 2.0,p.update(listOf(-.1,1.3),7000))
        assertNull(p.update(emptyList(),8000))
        val s=GtAutoScale(false)
        assertEquals(0.0 to 70.0,s.update(listOf(6.0,65.0),0))
        assertEquals(0.0 to 10.0,s.update(listOf(2.0,Double.NaN,-8.0),-1))
    }
    @Test fun powerSourceNeverAssumesNegativeIsCharger(){
        assertEquals(GtInputMode.REGEN,gtInputMode(-1.3,22.0,false))
        assertEquals(GtInputMode.UNKNOWN,gtInputMode(-2.5,0.0,true))
        assertEquals(GtInputMode.UNKNOWN,gtInputMode(-2.5,null,true))
        assertEquals(GtInputMode.CHARGING,gtInputMode(-2.5,0.0,true,true))
        assertEquals(GtInputMode.UNKNOWN,gtInputMode(-2.5,30.0,true,true))
        assertEquals(GtInputMode.UNKNOWN,gtInputMode(-1.3,null,false))
        assertEquals(GtInputMode.UNKNOWN,gtInputMode(-1.3,0.0,false))
        assertEquals(GtInputMode.UNKNOWN,gtInputMode(2.0,40.0,true))
    }
    @Test fun decoratedDialBoundsAndOriginalCompactRadius(){
        val wide=GtRc2Dials.wide(11f,618f,111f,162f,335f,5f)
        assertEquals(1.18f,wide.r/wide.pr,.001f)
        assertTrue(wide.left-wide.r*1.14f>=11f)
        assertTrue(wide.right+wide.pr*1.14f<=629f)
        assertTrue(wide.left+wide.r*1.14f<wide.right-wide.pr*1.14f)
        val compact=GtRc2Dials.compact(20f,329f,93f,260f)
        assertEquals(minOf(329f*.222f,167f*.51f),compact.r,.001f)
        assertEquals(minOf(329f*.187f,167f*.43f),compact.pr,.001f)
        assertTrue(compact.cy+compact.r*.59f<260f)
    }
}
