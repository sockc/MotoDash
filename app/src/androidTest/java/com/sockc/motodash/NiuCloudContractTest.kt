package com.sockc.motodash
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class NiuCloudContractTest{
    @Test fun parseStrictTimesSlotsAndUnknownPressure(){
        val id="a".repeat(64)
        val raw="""{"schema":1,"vehicle":"$id","model":"FX","queriedAt":2000,"reportedAt":1000,"online":true,"batteries":{"A":{"connected":true,"soc":84},"B":{"connected":false,"soc":95}},"controllerSoc":101,"rangeRaw":126,"frontPressureRaw":0,"rearPressureRaw":2.5}"""
        val r=NiuCloudRead.parse(raw,3000)
        assertEquals(84,r.a?.soc);assertNull(r.b?.soc);assertNull(r.frontRaw);assertEquals(2.5,r.rearRaw!!,0.0);assertNull(r.controllerSoc)
        assertEquals(1000L,r.reportAt);assertEquals(2000L,r.queryAt)
        assertNull(NiuCloudRead.parse(raw.replace("1000","2500"),3000).reportAt)
        assertTrue(runCatching{NiuCloudRead.parse(raw,1999)}.isFailure)
        assertTrue(runCatching{NiuCloudRead.parse(raw.replace(id,"bad"),3000)}.isFailure)
    }
    @Test fun multipleOwnedVehiclesStrictList(){
        val a="a".repeat(64);val b="b".repeat(64)
        val raw="""{"schema":1,"vehicles":[{"vehicle":"$a","model":"FX","name":"第一辆"},{"vehicle":"$b","model":"N1","name":"第二辆"}]}"""
        val rows=NiuCloudVehicles.parse(raw)
        assertEquals(listOf(a,b),rows.map{it.id})
        assertTrue(runCatching{NiuCloudVehicles.parse(raw.replace(b,a))}.isFailure)
    }
    @Test fun privateCredentialAndInstallationRevalidation(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val v=AssetId.new();val b=AssetId.new()
        val scope=NiuCloudScope(v.value,AssetId.new().value+"|"+b.value,v,b)
        val token="test_"+"x".repeat(32)
        val binding=NiuCloudBinding(java.util.UUID.randomUUID().toString(),scope,"https://example.com/motodash/v1/status",token,"a".repeat(64),"A",true,60)
        try{
            assertTrue(NiuCloudStore.save(c,binding))
            assertEquals(token,NiuCloudStore.read(c,scope)?.token)
            val saved=c.getSharedPreferences("niu_cloud_local_v1",android.content.Context.MODE_PRIVATE).getString(scope.key,"")!!
            assertFalse(saved.contains(token))
            assertFalse(binding.toString().contains(token))
            val draft=NiuCloudDraft.read(c,scope)!!
            assertFalse(draft.toString().contains(token));assertFalse(draft.toString().contains(binding.cloudVehicle))
            assertNull(NiuCloudDraft.normalized(draft.put("token",token).toString()))
            assertNull(NiuCloudStore.read(c,scope.copy(witness=AssetId.new().value+"|"+b.value)))
            assertNull(NiuCloudStore.read(c,scope))
        }finally{NiuCloudStore.remove(c,scope)}
    }
    @Test fun optionalMileageRemainsRawAndCacheRoundTrips(){
        val raw="""{"schema":1,"vehicle":"${"a".repeat(64)}","queriedAt":3000,"vehicleReportedAt":1000,"mileageTotalRaw":4687908,"mileageReportedAt":1000,"mileageProvenance":"vehicle_snapshot"}"""
        val r=NiuCloudRead.parse(raw,3000)
        assertEquals("4687908（单位待核对）",cloudRawMetric(r.mileageTotalRaw,r.mileageTotalKm))
        assertEquals("—",cloudRawMetric(r.mileageTodayRaw,r.mileageTodayKm))
        assertEquals(r,NiuCloudRead.parse(r.encode().toString(),3000))
        assertNull(NiuCloudRead.parse(raw.replace("\"mileageReportedAt\":1000","\"mileageReportedAt\":4000"),3000).mileageReportedAt)
    }
    @Test fun confirmedLastRideUnitsAndCacheRoundTrip(){
        val raw="""{"schema":1,"vehicle":"${"a".repeat(64)}","queriedAt":3000,"rangeRaw":93,"mileageTotalRaw":4687908,"mileageProvenance":"ride_stats_raw","mileageQueriedAt":2000,"lastRideDistanceM":1516,"lastRideDurationSeconds":264}"""
        val r=NiuCloudRead.parse(raw,3000)
        assertEquals("4687.91 km",cloudKm(cloudTotalKm(r)))
        assertEquals("1.52 km",cloudKm(r.lastRideDistanceM?.div(1000.0)))
        assertEquals("4分24秒",cloudRideTime(r.lastRideDurationSeconds))
        assertEquals("93 km",cloudKm(r.rangeRaw))
        assertNull(r.mileageTodayKm)
        assertEquals(r,NiuCloudRead.parse(r.encode().toString(),3000))
        assertNull(NiuCloudRead.parse(raw.replace("264","-1"),3000).lastRideDurationSeconds)
        assertNull(cloudTotalKm(r.copy(mileageProvenance="vehicle_snapshot")))
    }
}
