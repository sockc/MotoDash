package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class NiuGrantMigrationTest{
    @Test fun exactSamePhoneVehicleBindingOnly(){
        val v=AssetId.new();val d=AssetId.new();val relation=AssetId.new()
        val receipt=AssetMigrationReceipt(AssetId.new(),LegacyManifest("a".repeat(64),emptyMap(),emptyMap()),"local",v,null,d,null,true,0,0)
        val scope=NiuVehicleScope.Scope(v.value,relation.value+":"+d.value)
        val address="AA:BB:CC:DD:EE:01"
        assertTrue(NiuGrantMigration.eligible(receipt,scope,d,relation,address,address,true,false))
        assertFalse(NiuGrantMigration.eligible(receipt,scope,AssetId.new(),relation,address,address,true,false))
        assertFalse(NiuGrantMigration.eligible(receipt,scope,d,relation,address,"AA:BB:CC:DD:EE:02",true,false))
        assertFalse(NiuGrantMigration.eligible(receipt,scope,d,relation,address,address,false,false))
        assertFalse(NiuGrantMigration.eligible(receipt,scope,d,AssetId.new(),address,address,true,false))
        assertFalse(NiuGrantMigration.eligible(receipt,scope,d,relation,address,address,true,true))
        assertFalse(NiuGrantMigration.eligible(receipt.copy(originalGrantReference=false),scope,d,relation,address,address,true,false))
        assertFalse(NiuGrantMigration.eligible(receipt,NiuVehicleScope.Scope(AssetId.new().value,scope.binding),d,relation,address,address,true,false))
    }
}
