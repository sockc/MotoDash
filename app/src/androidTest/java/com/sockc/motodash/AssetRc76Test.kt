package com.sockc.motodash

import android.database.sqlite.SQLiteDatabase
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AssetRc76Test{
    @get:Rule val compose=createComposeRule()
    @Test fun cloudProfileImportIsIndependentUniqueArchivedAndBackupCompatible(){
        val db=SQLiteDatabase.create(null);val shadow=SQLiteDatabase.create(null)
        try{
            AssetBackupMetadata.prepareSession(db);AssetBackupMetadata.prepareSession(shadow)
            val repo=AssetRepository(db)
            val v=repo.createVehicle(VehicleAsset(name="现有",createdAt=1000))
            val b=repo.createBattery(BatteryAsset(name="原电池",createdAt=1000))
            repo.install(BatteryInstallation(vehicle=v,battery=b,from=2000));repo.select(AssetSelection(v,b,b))
            val identity=AssetCloudIdentity.hash("https://example.invalid/motodash/v1/status","a".repeat(64))
            val draft=VehicleAsset(name="导入车辆",brand="小牛",model="FX",odometerBaselineMeters=2500,createdAt=3000)
            assertEquals(identity,AssetCloudIdentity.hash("https://EXAMPLE.invalid:443/motodash/v1/status","a".repeat(64)))
            val before=AssetCatalog.read(repo)
            val oldRevision=java.security.MessageDigest.getInstance("SHA-256").digest(before.copy(emptyDeletable=emptySet()).toString().removeSuffix(", cloudIdentities={})").plus(")").toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
            assertEquals(oldRevision,before.revision)
            fun apply(cmd:AssetCommand,at:Long)=AssetCatalogTransaction.apply(db,AssetCatalog.read(repo).revision,cmd,at,true)
            val bound=AssetCloudIdentity.hash("https://example.invalid/motodash/v1/status","b".repeat(64))
            apply(AssetCommand.ClaimCloudVehicle(v,bound),2500)
            assertEquals(bound,AssetCatalog.read(repo).cloudIdentities[v])
            assertTrue(runCatching{apply(AssetCommand.ImportCloudVehicle(draft,bound),2600)}.isFailure)
            val imported=apply(AssetCommand.ImportCloudVehicle(draft,identity),3000)
            assertEquals(v,imported.selection.vehicle);assertEquals(b,imported.selection.monitoredBattery)
            assertNull(imported.installed(draft.id));assertEquals(identity,imported.cloudIdentities[draft.id])
            assertFalse(repo.canDeleteEmpty(AssetRef(AssetKind.VEHICLE,draft.id)))
            assertTrue(runCatching{apply(AssetCommand.ImportCloudVehicle(draft.copy(id=AssetId.new()),identity),4000)}.isFailure)
            apply(AssetCommand.Archive(AssetRef(AssetKind.VEHICLE,draft.id)),4000)
            assertTrue(runCatching{apply(AssetCommand.ImportCloudVehicle(draft.copy(id=AssetId.new()),identity),5000)}.isFailure)
            apply(AssetCommand.Restore(AssetRef(AssetKind.VEHICLE,draft.id)),5000)
            val switched=apply(AssetCommand.SelectVehicle(draft.id),6000)
            assertNull(switched.selection.monitoredBattery);assertNull(switched.selection.viewedBattery)
            assertEquals(v,repo.installedAt(v,6500).single().vehicle)
            val rows=mutableListOf<AssetBackupMetadata.Row>()
            AssetBackupMetadata.export(db,false){rows+=it}
            AssetBackupMetadata.transaction(shadow){AssetBackupMetadata.applySession(shadow){emit->rows.forEach(emit)}}
            assertEquals(switched,AssetCatalog.read(AssetRepository(shadow)))
            assertFalse(AssetActivationPolicy.GLOBAL_READY)
        }finally{db.close();shadow.close()}
    }
    @Test fun headerEndsWithBellAndAlwaysOffersVehicleAddAtNarrowWidth(){
        val current=VehicleAsset(name="非常长的测试车型名称用于省略显示",createdAt=1000)
        val battery=BatteryAsset(name="主电池",createdAt=1000)
        val catalog=AssetCatalog(listOf(current),listOf(battery),emptyList(),listOf(BatteryInstallation(vehicle=current.id,battery=battery.id,from=2000)),emptyList(),AssetSelection(current.id,battery.id,battery.id))
        compose.setContent{val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,1.35f)){
                MaterialTheme{Column(Modifier.width(300.dp)){
                    SmartHomeHeader(HomeData(vehicleTitle=current.name,catalog=catalog),{}, {}, {}, {})
                }}
            }
        }
        val header=compose.onNodeWithTag("smart-home-fixed-header").fetchSemanticsNode().boundsInRoot
        val region=compose.onNodeWithTag("home-status-region").fetchSemanticsNode().boundsInRoot
        val bell=compose.onNodeWithTag("home-notice-center").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(header.right-region.right)<2)
        assertTrue(kotlin.math.abs(region.right-bell.right)<2)
        compose.onNodeWithTag("home-vehicle-dropdown",useUnmergedTree=true).assertExists()
        compose.onNodeWithTag("home-device-status").performClick()
        compose.onNodeWithTag("home-vehicle-row-"+current.id.value).assertExists()
        compose.onNodeWithTag("home-vehicle-selected",useUnmergedTree=true).assertExists()
        compose.onNodeWithTag("home-vehicle-management").assertExists()
        compose.onNodeWithTag("home-vehicle-add").assertExists()
        compose.onNodeWithText("关闭").performClick()
    }
}
