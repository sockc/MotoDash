package com.sockc.motodash

import android.content.Context
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test

/** Deterministic local fake transports, never a live cloud or vehicle command. */
class NiuCloudCachePerfTest{
    private fun context()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun binding(id:String="a".repeat(64)):NiuCloudBinding{
        val v=AssetId.new();val b=AssetId.new()
        return NiuCloudBinding(UUID.randomUUID().toString(),NiuCloudScope(v.value,AssetId.new().value+"|"+b.value,v,b),
            "https://example.com/motodash/v1/status","r".repeat(40),id,"A",true,60)
    }
    private fun snapshot(b:NiuCloudBinding,query:Long=System.currentTimeMillis()-1000,pct:Int=78)=
        NiuCloudRead(b.cloudVehicle,"FX",query-60_000,query,true,false,true,true,NiuCloudCompartment(true,pct),null,null,null,null,null,
            serverCachedAt=query,serverCacheHit=true,serverRefreshing=false,clientResponseMs=41)
    private fun state(b:NiuCloudBinding)=NiuCloudRuntime.states.value.getValue(b.generation)
    private fun cleanup(c:Context,b:NiuCloudBinding){NiuCloudRuntime.clear(b);NiuCloudStore.remove(c,b.scope)}

    @Test fun cacheMetadataNeverSubstitutesVehicleReportOrQueryTime(){
        val id="a".repeat(64)
        val now=2_000_000L
        val raw="""{"schema":1,"vehicle":"$id","queriedAt":1999000,"reportedAt":1580000,"vehicleReportedAt":1580000,"cachedAt":1999500,"cacheHit":true,"refreshing":true,"refreshError":"upstream_retry","online":true,"charging":true,"batteries":{"A":{"connected":true,"soc":74}}}"""
        val r=NiuCloudRead.parse(raw,now)
        assertEquals(1580000L,r.reportAt);assertEquals(1999000L,r.queryAt);assertEquals(1999500L,r.serverCachedAt)
        assertEquals(true,r.serverCacheHit);assertEquals(true,r.serverRefreshing);assertEquals("upstream_retry",r.serverRefreshError)
        assertNull(r.clientResponseMs)
        val b=binding(id)
        val cloud=NiuCloudRuntime.presentation(b,NiuCloudRuntimeState(read=r))!!
        assertFalse(HomeCloudChargePolicy.eligible(cloud.charge,b.scope,now,false,false))
        val fresh=NiuCloudRuntime.presentation(b,NiuCloudRuntimeState(read=r.copy(serverRefreshing=false,serverRefreshError=null)))!!
        assertTrue(HomeCloudChargePolicy.eligible(fresh.charge,b.scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(NiuCloudRuntime.presentation(b,NiuCloudRuntimeState(read=r.copy(serverRefreshing=false,serverRefreshError=null),refreshPending=true))!!.charge,b.scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(NiuCloudRuntime.presentation(b,NiuCloudRuntimeState(read=r.copy(serverRefreshing=false,serverRefreshError=null),streak=1))!!.charge,b.scope,now,false,false))
        assertFalse(HomeCloudChargePolicy.eligible(cloud.charge.copy(vehicleReportedAt=now-HomeCloudChargePolicy.FRESH_MS),b.scope,now,false,false))
        val historical=NiuCloudRuntime.presentation(b,NiuCloudRuntimeState(read=r,cached=true))!!
        assertTrue(historical.soc!!.cached);assertFalse(HomeCloudChargePolicy.eligible(historical.charge,b.scope,now,false,false))
        assertEquals(r.reportAt,cloud.soc?.reportedAt)
        val malformed=NiuCloudRead.parse(raw.replace("1999500","2000001").replace("upstream_retry","UNTRUSTED_PRIVATE_TEXT"),now)
        assertNull(malformed.serverCachedAt);assertNull(malformed.serverRefreshError);assertEquals(r.reportAt,malformed.reportAt)
    }

    @Test fun concurrentManualAndAutomaticShareOneActualFetch(){
        runBlocking{
            val c=context();val b=binding()
            try{
                assertTrue(NiuCloudStore.save(c,b))
                val started=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val calls=AtomicInteger()
                val one=async(Dispatchers.Default){NiuCloudRuntime.request(c,b,{true},manual=false){
                    calls.incrementAndGet();started.complete(Unit);release.await();snapshot(b)
                }}
                try{
                    withTimeout(5000L){started.await()}
                    val duplicates=(1..8).map{i->async(Dispatchers.Default){NiuCloudRuntime.request(c,b,{true},manual=i%2==0){calls.incrementAndGet();snapshot(b)}}}
                    duplicates.awaitAll()
                    assertEquals(1,calls.get());assertEquals(1,state(b).requests);assertEquals(8,state(b).coalesced);assertTrue(state(b).busy)
                }finally{release.complete(Unit)}
                one.await()
                assertFalse(state(b).busy);assertEquals(78,state(b).read?.a?.soc);assertEquals(41L,state(b).responseMs)
            }finally{cleanup(c,b)}
        }
    }

    @Test fun pendingKeepsLastGoodAndCooldownWithoutFailureCount(){
        runBlocking{
            val c=context();val b=binding();val other=binding("b".repeat(64))
            try{
                assertTrue(NiuCloudStore.save(c,b));assertTrue(NiuCloudStore.save(c,other))
                val last=snapshot(b)
                NiuCloudRuntime.seed(c,b,last)
                NiuCloudRuntime.request(c,b,{true},manual=true){throw NiuCloudFailure("服务器正在更新",30,pending=true,responseMs=87)}
                val pending=state(b)
                assertEquals(last,pending.read);assertEquals(0,pending.failures);assertTrue(pending.refreshPending);assertEquals(87L,pending.responseMs)
                assertEquals(1L,NiuCloudRuntime.dueFor(pending,b,true,pending.nextElapsed-1))
                assertEquals(0L,NiuCloudRuntime.dueFor(pending,b,false,pending.nextElapsed))
                NiuCloudRuntime.request(c,b,{true},manual=true){throw AssertionError("must honor pending cooldown")}
                assertEquals(2,state(b).requests) // one seed + one actual request
                val otherLast=snapshot(other)
                NiuCloudRuntime.seed(c,other,otherLast)
                NiuCloudRuntime.request(c,other,{true},manual=true){throw NiuCloudFailure("网络或 TLS 异常",responseMs=150)}
                assertEquals(otherLast,state(other).read);assertEquals(1,state(other).failures);assertFalse(state(other).authPaused)
                assertEquals(150L,state(other).responseMs)
            }finally{cleanup(c,b);cleanup(c,other)}
        }
    }

    @Test fun restoredCacheIsHistoricalAndImmediatelyDueButAuthTombstoneCannotRevive(){
        runBlocking{
            val c=context();val b=binding()
            try{
                assertTrue(NiuCloudStore.save(c,b))
                val previous=NiuCloudRuntimeState(read=snapshot(b),requests=1,responseMs=41)
                NiuCloudCache.save(c,b,previous)
                NiuCloudRuntime.restore(c,b)
                assertTrue(state(b).cached);assertEquals(78,NiuCloudRuntime.soc(b,state(b))?.percent);assertEquals(0L,NiuCloudRuntime.due(b))
                NiuCloudRuntime.request(c,b,{true},manual=false){throw NiuCloudFailure("认证或授权失效",failClosed=true,responseMs=31)}
                assertTrue(state(b).authPaused);assertNull(state(b).read);assertNull(NiuCloudRuntime.presentation(b,state(b)))
                NiuCloudCache.save(c,b,previous) // delayed earlier disk write must not revive the invalidated cache.
                NiuCloudRuntime.clear(b);NiuCloudRuntime.restore(c,b)
                assertTrue(state(b).authPaused);assertNull(state(b).read);assertEquals(Long.MAX_VALUE,NiuCloudRuntime.due(b,true))
                val calls=AtomicInteger()
                NiuCloudRuntime.request(c,b,{true},manual=true){calls.incrementAndGet();snapshot(b)}
                assertEquals(0,calls.get())
            }finally{cleanup(c,b)}
        }
    }

    @Test fun olderSnapshotAndIdentityChangeNeverPolluteOtherBinding(){
        runBlocking{
            val c=context();val a=binding();val b=binding("b".repeat(64))
            try{
                assertTrue(NiuCloudStore.save(c,a));assertTrue(NiuCloudStore.save(c,b))
                val current=snapshot(a);val other=snapshot(b,pct=52)
                NiuCloudRuntime.seed(c,a,current);NiuCloudRuntime.seed(c,b,other)
                NiuCloudRuntime.request(c,a,{true},manual=true){snapshot(a,query=current.queryAt-1000,pct=10)}
                assertEquals(current,state(a).read);assertEquals(1,state(a).rejected)
                assertEquals(other,state(b).read)
                NiuCloudCache.save(c,a,NiuCloudRuntimeState(read=snapshot(a,query=current.queryAt-1000,pct=10),requests=1))
                assertEquals(78,NiuCloudCache.restore(c,a)?.read?.a?.soc)
                NiuCloudRuntime.request(c,a,{true},manual=true){other}
                assertTrue(state(a).authPaused);assertNull(NiuCloudCache.restore(c,a)?.read)
                assertEquals(52,state(b).read?.a?.soc);assertFalse(state(b).authPaused)
            }finally{cleanup(c,a);cleanup(c,b)}
        }
    }

    @Test fun newerQueryWithOlderVehicleOrBatteryReportCannotReplaceGoodSnapshot(){
        runBlocking{
            val c=context();val b=binding()
            try{
                assertTrue(NiuCloudStore.save(c,b))
                val old=snapshot(b).let{it.copy(a=it.a!!.copy(reportedAt=it.reportAt))}
                NiuCloudRuntime.seed(c,b,old)
                val staleReport=old.copy(queryAt=old.queryAt+100,reportAt=old.reportAt!!-1000,a=old.a!!.copy(soc=10))
                NiuCloudRuntime.request(c,b,{true},manual=true){staleReport}
                assertEquals(old,state(b).read);assertEquals(1,state(b).rejected)
                assertTrue(state(b).vehicleEvidenceUncertain)
                val staleBattery=old.copy(queryAt=old.queryAt+200,a=old.a!!.copy(soc=11,reportedAt=old.a!!.reportedAt!!-1000))
                NiuCloudRuntime.request(c,b,{true},manual=true){staleBattery}
                assertEquals(old,state(b).read);assertEquals(2,state(b).rejected)
                NiuCloudCache.save(c,b,state(b).copy(read=staleBattery))
                assertEquals(78,NiuCloudCache.restore(c,b)?.read?.a?.soc)
            }finally{cleanup(c,b)}
        }
    }
    @Test fun successfulHttpWithUpstreamErrorHonorsRetryAndKeepsEvidenceUncertain(){
        runBlocking{
            val c=context();val b=binding()
            try{
                assertTrue(NiuCloudStore.save(c,b))
                val old=snapshot(b);NiuCloudRuntime.seed(c,b,old)
                NiuCloudRuntime.request(c,b,{true},manual=true){old.copy(serverRefreshError="upstream_retry",responseRetryAfter=120)}
                val s=state(b)
                assertEquals(1,s.streak);assertEquals(1,s.failures)
                assertTrue(s.vehicleEvidenceUncertain);assertTrue(NiuCloudRuntime.due(b,true)>100_000L)
                assertFalse(HomeCloudChargePolicy.eligible(NiuCloudRuntime.presentation(b,s)!!.charge,b.scope,System.currentTimeMillis(),false,false))
                NiuCloudRuntime.clear(b);NiuCloudRuntime.restore(c,b)
                assertTrue(state(b).vehicleEvidenceUncertain);assertTrue(NiuCloudRuntime.due(b,true)>100_000L)
            }finally{cleanup(c,b)}
        }
    }
    @Test fun lateResultAfterAdmissionLossCannotReplaceCache(){
        runBlocking{
            val c=context();val b=binding()
            try{
                assertTrue(NiuCloudStore.save(c,b))
                val old=snapshot(b);NiuCloudRuntime.seed(c,b,old)
                val admitted=AtomicBoolean(true)
                NiuCloudRuntime.request(c,b,{admitted.get()},manual=true){
                    admitted.set(false)
                    snapshot(b,query=old.queryAt+100,pct=11)
                }
                assertEquals(old,state(b).read);assertEquals(1,state(b).rejected)
                assertEquals(78,NiuCloudCache.restore(c,b)?.read?.a?.soc)
                assertTrue(NiuCloudRuntime.due(b,true)>0)
                NiuCloudRuntime.clear(b);NiuCloudRuntime.restore(c,b)
                assertTrue(NiuCloudRuntime.due(b,true)>0)
            }finally{cleanup(c,b)}
        }
    }

    @Test fun rateLimitBeforeFirstReadAndPendingServerHoldSurviveRestart(){
        runBlocking{
            val c=context();val b=binding();val other=binding("b".repeat(64))
            try{
                assertTrue(NiuCloudStore.save(c,b));assertTrue(NiuCloudStore.save(c,other))
                NiuCloudRuntime.request(c,b,{true},manual=true){throw NiuCloudFailure("接口限流/退避",120,responseMs=9)}
                assertNull(state(b).read)
                NiuCloudRuntime.clear(b);NiuCloudRuntime.restore(c,b)
                assertEquals(1,state(b).failures);assertNull(state(b).read)
                assertTrue(NiuCloudRuntime.due(b,true)>100_000)
                val calls=AtomicInteger()
                NiuCloudRuntime.request(c,b,{true},manual=true){calls.incrementAndGet();snapshot(b)}
                assertEquals(0,calls.get())
                NiuCloudRuntime.seed(c,other,snapshot(other))
                NiuCloudRuntime.request(c,other,{true},manual=true){throw NiuCloudFailure("服务器正在更新",900,pending=true,responseMs=10)}
                assertTrue(NiuCloudRuntime.due(other,true)>800_000)
                NiuCloudRuntime.clear(other);NiuCloudRuntime.restore(c,other)
                assertTrue(state(other).refreshPending)
                assertEquals(78,state(other).read?.a?.soc)
                assertTrue(NiuCloudRuntime.due(other,true)>800_000)
                val meta=NiuCloudStore.metadata(c,other.scope)!!
                assertEquals(other.generation,meta.generation)
                assertNull(NiuCloudStore.metadata(c,other.scope.copy(witness="different")))
                assertEquals(other.generation,NiuCloudStore.metadata(c,other.scope)?.generation)
                assertFalse(meta.toString().contains(other.token))
                assertTrue(NiuCloudCache.restoreMetadata(c,meta)?.refreshPending==true)
                assertFalse(NiuCloudCache.restoreMetadata(c,meta.copy(generation="different"))!=null)
            }finally{cleanup(c,b);cleanup(c,other)}
        }
    }
}
