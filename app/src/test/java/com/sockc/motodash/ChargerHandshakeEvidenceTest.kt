package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class ChargerHandshakeEvidenceTest {
    private fun frame(type:Int,part:Int,data:ByteArray)=ByteArray(20).also{
        it[0]=0x55;it[1]=type.toByte();it[2]=part.toByte();it[3]=data.size.toByte();data.copyInto(it,4)
    }
    private fun envelope(rx:Boolean,type:Int,size:Int):List<Pair<Boolean,ByteArray>> = buildList{
        add(rx to frame(type,0,byteArrayOf(size.toByte(),(size shr 8).toByte())))
        add(!rx to byteArrayOf(6))
        var remaining=size;var part=1
        while(remaining>0){val n=minOf(remaining,16);add(rx to frame(type,part++,ByteArray(n){0x41}));remaining-=n}
        add(rx to frame(type,255,byteArrayOf(4)))
        add(!rx to byteArrayOf(6))
    }
    private fun exchange()=envelope(true,1,136)+envelope(false,2,100)+envelope(true,5,1)
    @Test fun exactObservedStructure(){
        val t=ChargerHandshakeEvidenceTracker()
        exchange().forEach{(rx,b)->t.accept(rx,b)}
        t.status()
        assertEquals(ChargerHandshakeEvidence(1,1,1,1,1),t.evidence)
        t.gap();t.status()
        assertEquals(1,t.evidence.statusAfterFollowup)
    }
    @Test fun fragmentedOrWrongDirectionDoesNotPromote(){
        val t=ChargerHandshakeEvidenceTracker()
        exchange().filterIndexed{i,_->i!=3}.forEach{(rx,b)->t.accept(rx,b)}
        t.status()
        assertEquals(ChargerHandshakeEvidence(1,0,0,0,0),t.evidence)
        val g=ChargerHandshakeEvidenceTracker()
        exchange().forEachIndexed{i,(rx,b)->if(i==2)g.gap();g.accept(rx,b)}
        assertEquals(0,g.evidence.followupCompleted)
        val w=ChargerHandshakeEvidenceTracker()
        exchange().forEachIndexed{i,(rx,b)->w.accept(if(i==1)!rx else rx,b)}
        assertEquals(0,w.evidence.firstCompleted)
    }
    @Test fun partialAndSeparateAttemptsAreNotCombined(){
        val t=ChargerHandshakeEvidenceTracker()
        envelope(true,1,136).forEach{(rx,b)->t.accept(rx,b)}
        t.gap()
        envelope(false,2,100).forEach{(rx,b)->t.accept(rx,b)}
        envelope(true,5,1).forEach{(rx,b)->t.accept(rx,b)}
        assertEquals(ChargerHandshakeEvidence(1,1,0,0,0),t.evidence)
        exchange().forEach{(rx,b)->t.accept(rx,b)}
        assertEquals(ChargerHandshakeEvidence(2,2,1,1,0),t.evidence)
    }
    @Test fun importKeepsProcessesSeparateAndDoesNotDuplicate(){
        fun record(seq:Int,pid:Int,rx:Boolean,b:ByteArray)=
            "MotoDashBleCapture ts=${10000+seq} session=10000 elapsed=$seq pid=$pid seq=$seq ${if(rx)"RX" else "TX"} len=${b.size} data="+b.joinToString(" "){"%02X".format(it.toInt() and 255)}
        val records=exchange().mapIndexed{i,(rx,b)->record(i+1,7,rx,b)}
        val good=ChargerCaptureImport.parse((records+records).joinToString("\n")).sessions.single()
        assertEquals(ChargerHandshakeEvidence(1,1,1,1,0),good.handshake)
        val first=envelope(true,1,136)
        val split=exchange().mapIndexed{i,(rx,b)->record(i+1,if(i<first.size)7 else 8,rx,b)}
        val bad=ChargerCaptureImport.parse(split.joinToString("\n")).sessions.single()
        assertEquals(0,bad.handshake.followupCompleted)
    }
}
