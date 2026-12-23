package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class AntChannelPlanTest{
    private val observed=listOf(AntGattFeature(0xffe1,0x1e,true),AntGattFeature(0xfff1,0x0c,false),AntGattFeature(0xfff2,0x1e,true),AntGattFeature(0xfff3,0x0c,false),AntGattFeature(0xfff4,0x1e,true),AntGattFeature(0xfff5,0x0c,false),AntGattFeature(0xfff6,0x1e,true))
    @Test fun explicitAUsesOnlyConfirmedPair(){
        val r=AntChannelPlan.routes(observed,AntChannel.A)
        assertEquals(4,r.size);assertTrue(r.all{it.tx==0xfff3&&it.rx==0xfff4})
        assertTrue(r.first().profile.full&&r.first().profile.noResponse)
    }
    @Test fun defaultNeverUsesAOrB(){
        val r=AntChannelPlan.routes(observed,AntChannel.STANDARD)
        assertEquals(4,r.size);assertTrue(r.all{it.tx==0xffe1&&it.rx==0xffe1})
        assertEquals(AntChannel.STANDARD,AntChannel.parse("B"))
        assertEquals(AntChannel.STANDARD,AntChannel.parse(null))
    }
    @Test fun missingCccOrWriteDoesNotFallback(){
        val noCcc=observed.map{if(it.id==0xfff4)it.copy(hasCcc=false) else it}
        assertTrue(AntChannelPlan.routes(noCcc,AntChannel.A).isEmpty())
        val noWrite=observed.filter{it.id!=0xfff3}
        assertTrue(AntChannelPlan.routes(noWrite,AntChannel.A).isEmpty())
        assertTrue(AntChannelPlan.routes(observed.filter{it.id!=0xffe1},AntChannel.STANDARD).isEmpty())
    }
    @Test fun rememberedRouteCannotCrossChannels(){
        val std=AntChannelPlan.routes(observed,AntChannel.STANDARD)
        val a=AntChannelPlan.routes(observed,AntChannel.A)
        assertEquals(a,AntChannelPlan.routes(observed,AntChannel.A,std.first().key))
        assertEquals(std,AntChannelPlan.routes(observed,AntChannel.STANDARD,a.first().key))
        assertEquals(a.last(),AntChannelPlan.routes(observed,AntChannel.A,a.last().key).first())
    }
}
