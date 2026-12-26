package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class ChargeStopObservationTest{
    @Test fun lowSocOnlineStopOnlyOnce(){
        val o=ChargeStopObservation()
        for(i in 0L..35L)assertFalse(o.step(i*1000,-30.0,-2500,60,false))
        val fired=(36L..70L).count{o.step(it*1000,0.0,0,60,false)}
        assertEquals(1,fired)
    }
    @Test fun noOfflineOrHighSocOrRidingFalseStop(){
        for(mode in 0..2){
            val o=ChargeStopObservation()
            for(i in 0L..35L)o.step(i*1000,-30.0,-2500,60,mode==2)
            val base=if(mode==0)60L else 36L
            assertEquals(0,(base..base+30).count{o.step(it*1000,0.0,0,if(mode==1)96 else 60,mode==2)})
        }
    }
}
