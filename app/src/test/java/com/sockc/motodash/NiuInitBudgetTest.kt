package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class NiuInitBudgetTest {
    @Test fun rollingLimitSurvivesProcessRestart(){
        val t=1_000_000L
        val first=NiuInitBudget.reserve(emptyList(),t)!!
        val restored=NiuInitBudget.parse(first.joinToString(","))!!
        assertEquals(150000L,NiuInitBudget.remaining(restored,t))
        assertNull(NiuInitBudget.reserve(restored,t+149999))
        val second=NiuInitBudget.reserve(restored,t+150000)!!
        val third=NiuInitBudget.reserve(second,t+300000)!!
        assertNull(NiuInitBudget.reserve(NiuInitBudget.parse(third.joinToString(",")),t+450000))
        assertNotNull(NiuInitBudget.reserve(third,t+NiuInitBudget.WINDOW_MS))
    }
    @Test fun clockRollbackAndCorruptionFailClosed(){
        assertNull(NiuInitBudget.reserve(listOf(1000000L),999999))
        assertNull(NiuInitBudget.reserve(NiuInitBudget.parse("bad"),2000000L))
        assertNull(NiuInitBudget.parse("1,2,3,4"))
        assertNull(NiuInitBudget.parse("3,2"))
    }
    @Test fun wakeBudgetNoCooldownButBounded(){
        val a=NiuInitBudget.reserve(emptyList(),1000000,0)!!
        val b=NiuInitBudget.reserve(a,1000000,0)!!
        val c=NiuInitBudget.reserve(b,1000000,0)!!
        assertNull(NiuInitBudget.reserve(c,1000001,0))
    }
}
