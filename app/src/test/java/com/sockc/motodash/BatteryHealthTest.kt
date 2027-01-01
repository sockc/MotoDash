package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class BatteryHealthTest{
    @Test fun ranksOnlyMatchingSamples(){
        val same=CellSnapshot(1,85,1.0,listOf(4000,4010,4010))
        val otherSoc=same.copy(soc=45)
        val highCurrent=same.copy(current=3.0)
        val otherCount=same.copy(cells=listOf(4000,4010))
        val near=same.copy(cells=listOf(4000,4001,4002))
        val result=BatteryHealth.analyze(listOf(same,same,otherSoc,highCurrent,otherCount,near),3,4)
        assertEquals(3,result.samples);assertEquals(10,result.maxDelta)
        assertEquals(22.0/3,result.meanDelta!!,0.0001);assertEquals(10,result.p95Delta!!)
        assertNull(BatteryHealth.analyze(listOf(same),3,0).meanDelta)
        assertEquals(1,result.ranks.first().index);assertEquals(2,result.ranks.first().lowCount)
        assertEquals(2,result.ranks.first{it.index==2}.highCount)
        assertTrue(result.ranks.first().meanOffset<0)
        assertEquals(0,BatteryHealth.analyze(listOf(same),3,0).samples)
    }
    @Test fun archiveKeyPreservesReusedIndexAndUnknownValues(){
        val a=AntLog(1,83,123,listOf(AntLogValue(2,-123),AntLogValue(200,65535)))
        assertEquals(a.values,AntArchiveCodec.decode(AntArchiveCodec.encode(a.values)))
        assertEquals(emptyList<AntLogValue>(),AntArchiveCodec.decode(""))
        assertEquals(AntArchiveCodec.key(a),AntArchiveCodec.key(a.copy()))
        assertNotEquals(AntArchiveCodec.key(a),AntArchiveCodec.key(a.copy(runtimeSeconds=124)))
        assertNotEquals(AntArchiveCodec.key(a),AntArchiveCodec.key(a.copy(values=emptyList())))
    }
    @Test fun boundedBatchStopsAtPageOrIndexLimit(){
        var p=AntLogPage().begin(50,999)
        assertEquals(149,p.limit)
        for(i in 50..149)p=p.accept(AntLog(i,83,123,emptyList()))
        assertEquals(100,p.rows.size);assertFalse(p.running)
        val edge=AntLogPage().begin(65534,100)
        assertEquals(65535,edge.limit)
        assertFalse(edge.accept(AntLog(65534,1,1,emptyList())).accept(AntLog(65535,1,1,emptyList())).running)
    }
}
