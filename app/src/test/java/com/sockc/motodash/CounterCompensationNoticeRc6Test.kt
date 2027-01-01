package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class CounterCompensationNoticeRc6Test {
    private val pack="a".repeat(64)
    private val ref="b".repeat(24)
    private fun entry(category:String,input:Double?=null,output:Double?=null,session:String?=null)=
        requireNotNull(NoticeRules.counterCompensation(pack,1000L,20000L,ref,category,input,output,session))
    @Test fun referencesOneLedgerRowNotRawTelemetryOrCurrentAsset() {
        val a=entry("UNCLASSIFIED",1.0,.2)
        val b=entry("UNCLASSIFIED",1.0,.2)
        val other=NoticeRules.counterCompensation("c".repeat(64),1000,20000,ref,"UNCLASSIFIED",1.0,.2)!!
        assertEquals(a,b)
        assertNotEquals(a.id,other.id)
        assertEquals(ref,a.counterEvidence?.reference)
        assertEquals(1000L,a.counterEvidence?.firstAt)
        assertEquals(20000L,a.at)
        assertNull(a.focus)
        assertNull(a.sessionId)
        assertEquals(NoticeLevel.DATA,a.level)
        assertTrue(a.read)
        assertFalse(a.unread)
        assertTrue(a.title.contains("未分类"))
        assertTrue(a.detail.contains("归属未确认"))
    }
    @Test fun normalChargeParkingAndUnknownNeverWarnOrInventElectricity() {
        val charge=entry("CHARGE",1.0,0.0,"existing-charge")
        val parked=entry("PARKING",0.0,.25)
        val reference=entry("REFERENCE",null,null)
        val reset=entry("RESET")
        for(n in listOf(charge,parked,reference,reset)){
            assertEquals(NoticeLevel.DATA,n.level);assertTrue(n.read);assertFalse(n.unread)
            assertFalse(n.detail.contains("kWh"));assertNull(n.event)
        }
        assertEquals("existing-charge",charge.sessionId)
        assertTrue(parked.title.contains("停车"))
        assertTrue(reference.detail.contains("不计入"))
        assertNull(reference.counterEvidence?.recoveredOutAh)
        assertTrue(reset.detail.contains("不跨周期"))
    }
    @Test fun onlyVerifiedMismatchWarnsAndNoReplayCoalescingAcrossRows() {
        val warning=entry("MISMATCH")
        assertEquals(NoticeLevel.WARNING,warning.level)
        assertTrue(warning.unread)
        val a=entry("CHARGE",.5,0.0,"session")
        val b=NoticeRules.counterCompensation(pack,20000,30000,"c".repeat(24),"CHARGE",.3,0.0,"session")!!
        assertNotEquals(a.id,b.id)
        assertNull(NoticeRules.grouping(listOf(a),b))
        assertEquals(2,NoticeProjection.normalize(listOf(a,b.copy(mergedInto=a.id))).count{it.mergedInto==null})
    }
    @Test fun rejectUnknownCategoryInvalidQuantitiesAndInvalidReference() {
        fun n(category:String,inAh:Double?,outAh:Double?,start:Long=1000,end:Long=20000,id:String=ref)=
            NoticeRules.counterCompensation(pack,start,end,id,category,inAh,outAh)
        assertNull(n("UNCLASSIFIED",0.0,null))
        assertNull(n("CHARGE",Double.NaN,0.0))
        assertNull(n("PARKING",0.0,-1.0))
        assertNull(n("guessed",1.0,0.0))
        assertNull(n("UNCLASSIFIED",1.0,0.0,start=20000))
        assertNull(n("UNCLASSIFIED",1.0,0.0,id="arbitrary-credential"))
    }
}
