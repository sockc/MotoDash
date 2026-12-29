package com.sockc.motodash

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import java.util.UUID

class EnergyPersistence019Test {
    @Test fun sqliteRoundTripPreservesOpenIdAndAtomicSample(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val id=UUID.randomUUID().toString()
        val pack=SessionStore.pack(UUID.randomUUID().toString())
        val start=System.currentTimeMillis()-100000
        val r=SessionRecord(id,pack,SessionKind.CHARGE,start,start+40000,40.0,chargeWh=20.0,chargeAh=.25,
            startSoc=20,endSoc=21,maxDelta=7,maxTemp=20,dischargeAh=0.0,startIn=100.0,endIn=100.25,startOut=50.0,endOut=50.0,gapEnd=true,
            evidence=SessionEvidence(firstChargeSeconds=1000,lastChargeSeconds=1040,chargeProof=ChargeProof(pausedSeconds=2.0)))
        val point=SessionPoint(id,40,7,20,r.end,80.0,-30.0,-2400.0,0.0,21,28.0)
        try{
            SessionStore.save(c,SessionCheckpoint(r,point))
            val restored=SessionStore.all(c).single{it.id==id}
            assertEquals(r.evidence!!.chargeProof,restored.evidence!!.chargeProof)
            val t=PersistentChargeTracker{"wrong-new-id"}.apply{restore(restored)}
            val s=SessionSample(pack,1000,start+70000,0.0,-2400.0,-30.0,22,7,20,cumIn=100.5,cumOut=50.0,chargeCounterSeconds=1060)
            val u=t.step(s,false,true).single()
            SessionStore.save(c,u.record,u.point)
            val after=SessionStore.all(c).single{it.id==id}
            assertEquals(.25,after.chargeAh,1e-8)
            assertEquals(0.0,after.evidence!!.chargeProof!!.recoveredAh,1e-8)
            assertEquals(.25,after.evidence!!.chargeProof!!.referenceAh,1e-8)
            assertEquals(1,after.evidence!!.chargeProof!!.unknownGaps)
            assertEquals(2,SessionStore.points(c,id).size)
            assertEquals(1,SessionStore.all(c).count{it.pack==pack})
            // Summary-only state changes cannot overwrite the recorded curve point.
            SessionStore.save(c,after.copy(gapEnd=false),null)
            assertFalse(SessionStore.all(c).single{it.id==id}.gapEnd)
            assertEquals(point,SessionStore.points(c,id).first())
        }finally{
            SessionStore.backupAccess(c){db->db.delete("points","id=?",arrayOf(id));db.delete("sessions","id=?",arrayOf(id))}
            SessionStore.load(c)
        }
    }
}
