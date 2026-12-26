package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class LiveDetailTest{
    private fun p(at:Long,wall:Long)=LiveDetailPoint(at,wall,10.0,1.0,80.0,10.0,80.0,100.0,10.0,20.0,22.0)
    @Test fun clockChangeResetsAndWindowBounded(){
        val old=LiveDetail.append(emptyList(),p(1000,100000))
        assertEquals(2,LiveDetail.append(old,p(2000,101000)).size)
        assertEquals(1,LiveDetail.append(old,p(2000,90000)).size)
        assertEquals(1,LiveDetail.append(old,p(1000000,1099000)).size)
    }
}
