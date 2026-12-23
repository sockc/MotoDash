package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class AntChannelPlanTest{
    private val observed=listOf(AntGattFeature(0xffe1,0x1e,true),AntGattFeature(0xfff1,0x0c,false),AntGattFeature(0xfff2,0x1e,true),AntGattFeature(0xfff3,0x0c,false),AntGattFeature(0xfff4,0x1e,true),AntGattFeature(0xfff5,0x0c,false),AntGattFeature(0xfff6,0x1e,true))
    @Test fun picksReportedPairsBeforeRepeatingMode(){
        val r=AntChannelPlan.routes(observed)
        assertEquals(28,r.size)
        assertEquals(listOf(0xfff1,0xfff3,0xfff5,0xffe1),r.take(4).map{it.tx})
        assertEquals(listOf(0xfff2,0xfff4,0xfff6,0xffe1),r.take(4).map{it.rx})
        assertTrue(r.take(7).all{it.profile.noResponse})
        assertEquals(r.size,r.map{it.key}.distinct().size)
    }
    @Test fun neverSelectUnadvertisedOrMissingCcc(){
        val r=AntChannelPlan.routes(listOf(AntGattFeature(0xfff1,4,false),AntGattFeature(0xfff2,16,false),AntGattFeature(0xfff9,30,true)))
        assertTrue(r.isEmpty())
        val valid=AntChannelPlan.routes(listOf(AntGattFeature(0xfff1,4,false),AntGattFeature(0xfff2,16,true)))
        assertEquals(2,valid.size);assertTrue(valid.all{it.tx==0xfff1&&it.rx==0xfff2&&it.profile.noResponse})
    }
    @Test fun legacyAndSavedRoute(){
        val legacy=AntChannelPlan.routes(observed.take(1))
        assertEquals(4,legacy.size);assertTrue(legacy.all{it.tx==0xffe1&&it.rx==0xffe1})
        val chosen=AntChannelPlan.routes(observed).last()
        assertEquals(chosen,AntChannelPlan.routes(observed,chosen.key).first())
        assertEquals(AntChannelPlan.routes(observed),AntChannelPlan.routes(observed,"unknown"))
    }
}
