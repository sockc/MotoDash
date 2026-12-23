package com.sockc.motodash
import org.junit.Assert.*
import org.junit.Test
class NiuSpeedCandidateTest {
    private fun hex(s:String)=s.chunked(2).map{it.toInt(16).toByte()}.toByteArray()
    private fun decode(s:String)=NiuSpeedCandidate.decode(NiuSpeedCandidate.SERVICE,NiuSpeedCandidate.CHARACTERISTIC,hex(s))
    @Test fun capturedFrames(){
        assertEquals(13,decode("5aa500070243333540f396").kmh)
        assertEquals(28,decode("5aa50007024333354f0296").kmh)
        assertEquals(0,decode("5aa500070243333533e696").kmh)
        assertEquals(9,decode("5aa50007024333353cef96").kmh)
        assertEquals(NiuSpeedCandidate.Kind.OTHER,decode("5aa5000702643351201096").kind)
        assertEquals(NiuSpeedCandidate.Kind.OTHER,decode("5aa500080243333383558a96").kind)
        assertEquals(NiuSpeedCandidate.Kind.INVALID,decode("5aa500070243333540f496").kind)
        assertEquals(NiuSpeedCandidate.Kind.INVALID,decode("5aa500070243333540f395").kind)
        assertEquals(NiuSpeedCandidate.Kind.INVALID,decode("5aa500070243333540f3").kind)
        assertEquals(NiuSpeedCandidate.Kind.OTHER,NiuSpeedCandidate.decode("other",NiuSpeedCandidate.CHARACTERISTIC,hex("5aa500070243333540f396")).kind)
    }
    @Test fun shadowStats(){
        val a=CandidateSpeedStats().step(decode("5aa500070243333540f396"),1000,12.0,100)
        val b=a.step(decode("5aa500070243333533e696"),1500,4.0,1600)
        assertEquals(2L,b.valid);assertEquals(1L,b.zero);assertEquals(1L,b.pairs)
        assertEquals(1.0,b.mae!!,0.0);assertEquals(500.0,b.meanInterval!!,0.0)
        assertEquals(0,b.fresh(2000));assertNull(b.fresh(4500));assertNull(b.clearLive().fresh(2000))
    }
}
