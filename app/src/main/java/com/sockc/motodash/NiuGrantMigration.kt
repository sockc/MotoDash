package com.sockc.motodash

/** Old address-only consent must not be reused for a different vehicle or BLE
 * binding. Only an accepted, same-phone migration receipt and the verified
 * exact selected physical binding can promote a local persistent grant. */
internal object NiuGrantMigration{
    fun eligible(receipt:AssetMigrationReceipt,scope:NiuVehicleScope.Scope?,boundDevice:AssetId?,originalBinding:AssetId?,
        legacyAddress:String?,selectedAddress:String?,paired:Boolean,manualPaused:Boolean):Boolean{
        return receipt.state=="VERIFIED"&&receipt.originalGrantReference&&paired&&!manualPaused&&
            legacyAddress!=null&&legacyAddress==selectedAddress&&scope!=null&&scope.profile==receipt.vehicle?.value&&
            boundDevice!=null&&boundDevice==receipt.vehicleDevice&&originalBinding!=null&&scope.binding==originalBinding.value+":"+boundDevice.value
    }
}
