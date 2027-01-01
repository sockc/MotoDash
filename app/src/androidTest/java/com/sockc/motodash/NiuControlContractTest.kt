package com.sockc.motodash

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class NiuControlContractTest{
    private fun binding():NiuCloudBinding{
        val v=AssetId.new();val battery=AssetId.new()
        return NiuCloudBinding(UUID.randomUUID().toString(),NiuCloudScope(v.value,AssetId.new().value+"|"+battery.value,v,battery),
            "https://example.com/motodash/v1/status","r".repeat(40),"a".repeat(64),"A",true,60)
    }
    @Test fun privateIndependentGrantAndCloudIdentity(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val b=binding()
        val token="c".repeat(40)
        val g=NiuControlGrant(token,true,setOf(NiuControlAction.SEAT))
        try{
            assertFalse(NiuControlStore.save(c,b,NiuControlGrant(b.token,true,g.actions)))
            assertTrue(NiuControlStore.save(c,b,g))
            val read=NiuControlStore.read(c,b)!!
            assertEquals(g.actions,read.actions)
            assertEquals(token,read.token)
            assertFalse(g.toString().contains(token))
            val raw=c.getSharedPreferences("niu_cloud_control_local_v1",Context.MODE_PRIVATE).getString(b.scope.controlKey,"")!!
            assertFalse(raw.contains(token))
            val alteredPack=AssetId.new()
            val sameVehicle=NiuCloudBinding(b.generation,b.scope.copy(witness=AssetId.new().value+"|"+alteredPack.value,battery=alteredPack),b.endpoint,b.token,b.cloudVehicle,"B",true,60)
            assertEquals(token,NiuControlStore.read(c,sameVehicle)?.token)
            val wrongRemote=NiuCloudBinding(b.generation,b.scope,b.endpoint,b.token,"b".repeat(64),"A",true,60)
            assertNull(NiuControlStore.read(c,wrongRemote))
            val otherVehicle=binding()
            assertNull(NiuControlStore.read(c,otherVehicle))
        }finally{NiuControlStore.remove(c,b)}
    }
    @Test fun staleSettingsOrUnlinkCannotRemoveNewBindingOrGrant(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val old=binding()
        val next=NiuCloudBinding(UUID.randomUUID().toString(),old.scope,old.endpoint,old.token,"b".repeat(64),old.slot,true,60)
        try{
            assertTrue(NiuCloudStore.save(c,old))
            assertTrue(NiuControlStore.save(c,old,NiuControlGrant("c".repeat(40),true,setOf(NiuControlAction.ON))))
            assertTrue(NiuCloudStore.replace(c,next,old.generation){true})
            assertTrue(NiuControlStore.save(c,next,NiuControlGrant("d".repeat(40),true,setOf(NiuControlAction.SEAT))))
            assertFalse(NiuCloudStore.update(c,old))
            assertFalse(NiuCloudStore.removeBinding(c,old))
            assertFalse(NiuControlStore.remove(c,old))
            assertFalse(NiuCloudStore.replace(c,old,old.generation){true})
            assertEquals(next.generation,NiuCloudStore.read(c,next.scope)?.generation)
            assertEquals("d".repeat(40),NiuControlStore.read(c,next)?.token)
            assertTrue(NiuCloudStore.removeBinding(c,next))
            assertNull(NiuCloudStore.read(c,next.scope))
            assertNull(NiuControlStore.read(c,next))
        }finally{NiuCloudStore.remove(c,old.scope);NiuControlStore.remove(c,next)}
    }
    @Test fun explicitVerifiedRebindRecoversCorruptCredentialWithoutDeletingHistory(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val old=binding()
        val next=NiuCloudBinding(UUID.randomUUID().toString(),old.scope,old.endpoint,old.token,old.cloudVehicle,old.slot,true,60)
        val prefs=c.getSharedPreferences("niu_cloud_local_v1",Context.MODE_PRIVATE)
        try{
            assertTrue(NiuCloudStore.save(c,old))
            val broken=JSONObject(prefs.getString(old.scope.key,"")!!).put("credential","not encrypted")
            prefs.edit().putString(old.scope.key,broken.toString()).commit()
            assertNull(NiuCloudStore.read(c,old.scope))
            assertFalse(NiuCloudStore.replace(c,next,null){false})
            assertTrue(NiuCloudStore.replace(c,next,null){true})
            assertEquals(next.generation,NiuCloudStore.read(c,next.scope)?.generation)
            assertFalse(NiuCloudStore.replace(c,old,null){true})
        }finally{NiuCloudStore.remove(c,old.scope)}
    }
    @Test fun durableUnknownAndDuplicateAdmission(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val b=binding()
        val first=NiuControlReceipt(UUID.randomUUID().toString(),NiuControlAction.ON,NiuControlState.UNKNOWN)
        val second=NiuControlReceipt(UUID.randomUUID().toString(),NiuControlAction.SEAT,NiuControlState.UNKNOWN)
        assertTrue(NiuControlStore.begin(c,b,first))
        assertEquals(first,NiuControlStore.receipt(c,b))
        assertFalse(NiuControlStore.begin(c,b,second))
        NiuControlStore.remove(c,b)
        assertEquals(first,NiuControlStore.receipt(c,b))
        assertTrue(NiuControlStore.record(c,b,first.copy(resolved=true)))
        assertFalse(NiuControlStore.receipt(c,b)!!.unresolved)
        assertEquals(NiuControlState.UNKNOWN,NiuControlStore.receipt(c,b)!!.state)
        assertTrue(NiuControlStore.begin(c,b,second))
    }
    @Test fun resultOnlyExactRequestAndExplicitState(){
        val id=UUID.randomUUID().toString()
        fun body(state:String,request:String=id)=JSONObject().put("ok",true).put("request_id",request).put("state",state)
        assertEquals(NiuControlState.SUCCESS,NiuControlClient.decodeResult(body("success"),id))
        assertEquals(NiuControlState.UNKNOWN,NiuControlClient.decodeResult(body("unknown"),id))
        assertEquals(NiuControlState.ACCEPTED,NiuControlClient.decodeResult(body("accepted"),id))
        assertEquals(NiuControlOutcome(NiuControlState.UNKNOWN,true),NiuControlClient.decodeOutcome(body("unknown").put("resolved",true),id))
        assertEquals(NiuControlOutcome(NiuControlState.SUCCESS,false),NiuControlClient.decodeOutcome(body("success").put("resolved",true),id))
        assertTrue(runCatching{NiuControlClient.decodeResult(body("success",UUID.randomUUID().toString()),id)}.isFailure)
        assertTrue(runCatching{NiuControlClient.decodeResult(body("sent"),id)}.isFailure)
    }
    @Test fun persistedCacheBoundToInstallationAndRestoredAsHistory(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val b=binding()
        val r=NiuCloudRead(b.cloudVehicle,"FX",1000,2000,true,false,true,false,NiuCloudCompartment(true,77),null,null,null,null,null)
        try{
            assertTrue(NiuCloudStore.save(c,b))
            NiuCloudCache.save(c,b,NiuCloudRuntimeState(read=r,requests=3,bindingRequests=2,automaticRequests=1))
            val cached=NiuCloudCache.restore(c,b,3000)!!
            assertTrue(cached.cached)
            assertEquals(3,cached.requests)
            assertEquals(2,cached.bindingRequests)
            assertEquals(77,cached.read?.a?.soc)
            assertNull(cached.read?.a?.reportedAt)
            assertEquals(1000L,cached.read?.snapshotSocAt("A"))
            assertTrue(NiuCloudRuntime.soc(b,cached)!!.cached)
            assertNull(NiuCloudCache.restore(c,NiuCloudBinding(UUID.randomUUID().toString(),b.scope,b.endpoint,b.token,b.cloudVehicle,b.slot,true,60),3000))
            assertNull(NiuCloudCache.restore(c,NiuCloudBinding(b.generation,b.scope.copy(witness="other"),b.endpoint,b.token,b.cloudVehicle,b.slot,true,60),3000))
            assertNull(NiuCloudCache.restore(c,NiuCloudBinding(b.generation,b.scope,b.endpoint,b.token,b.cloudVehicle,"B",true,60),3000))
        }finally{NiuCloudStore.remove(c,b.scope)}
    }
    @Test fun rc71ReasonAndNoSendProofAreStrictlySanitized(){
        val id=UUID.randomUUID().toString()
        val raw=JSONObject().put("stage","prepare").put("error","SECRET-TOKEN-DO-NOT-DISPLAY")
            .put("reasons",org.json.JSONArray(listOf("telemetry_stale","SECRET-DEVICE-ID","rate_limited","charging_unknown")))
            .put("ageSeconds",433.6).put("retryAfter",30).put("sent",false)
        val rejected=NiuControlClient.decodeFailure(raw,NiuControlStage.PREPARE,409,id)
        assertEquals(listOf("telemetry_stale","rate_limited","charging_unknown"),rejected.diagnostic.reasons)
        assertEquals(433.6,rejected.diagnostic.ageSeconds!!,0.001)
        assertEquals(30,rejected.diagnostic.retryAfter)
        assertFalse(rejected.diagnostic.detail().contains("SECRET"))
        assertFalse(rejected.neverSent) // prepare never submits; this flag releases only an exact execute receipt
        val mismatched=NiuControlClient.decodeFailure(raw.put("stage","execute").put("request_id",UUID.randomUUID().toString()),NiuControlStage.EXECUTE,409,id)
        assertFalse(mismatched.neverSent);assertNull(mismatched.diagnostic.sent)
        val matching=NiuControlClient.decodeFailure(raw.put("request_id",id),NiuControlStage.EXECUTE,409,id)
        assertTrue(matching.neverSent);assertEquals(false,matching.diagnostic.sent)
        val old=NiuControlClient.decodeFailure(JSONObject().put("error","private"),NiuControlStage.EXECUTE,409,id)
        assertFalse(old.neverSent);assertNull(old.diagnostic.ageSeconds)
        val success=JSONObject().put("ok",true).put("request_id",id).put("state","failed").put("stage","execute").put("sent",false)
        assertEquals(false,NiuControlClient.decodeOutcome(success,id,NiuControlStage.EXECUTE).diagnostic?.sent)
    }
    @Test fun rc71DiagnosticPersistsInExactVehicleScopeWithoutChangingOldReceipt(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val b=binding()
        val old=NiuControlReceipt(UUID.randomUUID().toString(),NiuControlAction.ON,NiuControlState.UNKNOWN)
        assertTrue(NiuControlStore.begin(c,b,old))
        val d=NiuControlDiagnostic(NiuControlStage.EXECUTE,listOf("telemetry_stale"),433.0,30,false,409)
        assertTrue(NiuControlStore.recordDiagnostic(c,b,d))
        assertEquals(d,NiuControlStore.diagnostic(c,b))
        assertEquals(old,NiuControlStore.receipt(c,b))
        assertNull(NiuControlStore.diagnostic(c,binding()))
    }

    @Test fun rc72CapabilitiesAreLocalOnlyAndKeepIndependentActionPolicy(){
        val j=JSONObject().put("ok",true).put("enabled",true).put("localAuthorization",true)
            .put("ownerVerified",false).put("blocked",true).put("actions",org.json.JSONArray(listOf("acc_on","seat","unverified_action")))
        val r=NiuControlClient.decodeCapabilities(j,24)
        assertEquals(setOf(NiuControlAction.ON,NiuControlAction.SEAT),r.actions)
        assertEquals(true,r.localAuthorization);assertEquals(false,r.ownerVerified);assertEquals(true,r.blocked);assertEquals(24L,r.responseMs)
        val disabled=NiuControlClient.decodeCapabilities(j.put("enabled",false),3)
        assertTrue(disabled.actions.isEmpty())
    }

}
