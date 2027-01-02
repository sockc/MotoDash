package com.sockc.motodash

import android.content.ContentValues
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.abs

/** Actual renderer geometry checks, not a simulated telemetry/vehicle acceptance claim. */
class VehicleFullscreenLayoutTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    private fun screenshot(name:String){
        val image=compose.onNodeWithTag("vehicle-fullscreen").captureToImage().asAndroidBitmap()
        val resolver=InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val uri=checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{
            put(MediaStore.MediaColumns.DISPLAY_NAME,"RC38RC3-LAYOUT-$name.png")
            put(MediaStore.MediaColumns.MIME_TYPE,"image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/MotoDashV182")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }))
        checkNotNull(resolver.openOutputStream(uri)).use{assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
        resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)
    }
    private fun rect(tag:String):Rect=compose.onNodeWithTag(tag,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
    private fun overlaps(a:Rect,b:Rect)=a.left<b.right-.5f&&a.right>b.left+.5f&&a.top<b.bottom-.5f&&a.bottom>b.top+.5f
    @Test fun vehicleHeightContourMetricPlacementAndThemes(){
        compose.runOnUiThread{compose.activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE}
        compose.waitUntil(15000){compose.activity.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE}
        var light by mutableStateOf(false)
        var narrow by mutableStateOf(false)
        var charge by mutableStateOf(false)
        var aa by mutableStateOf(false)
        val wall=System.currentTimeMillis()
        val stopped=FullscreenRenderFixture.make("RIDE_0",wall).presentation
        assertTrue(stopped.temporaryStop)
        assertEquals("临时停车",stopped.status)
        val stale=FullscreenRenderFixture.make("STALE",wall).presentation
        assertFalse(stale.temporaryStop)
        assertFalse(stale.regen)
        val ride=FullscreenRenderFixture.make("RIDE_50",wall)
        val recovering=ride.data.copy(battery=ride.data.battery?.copy(current=-12.0,power=-936))
        val regen=vehicleFullscreenPresentation(recovering,ride.evidence,ride.scene,ride.run,wall)
        assertTrue(regen.regen)
        assertEquals("动能回收",regen.status)

        val chargeCase=FullscreenRenderFixture.make("CHARGING",wall)
        val wrongPack=chargeCase.data.copy(pack="another-pack")
        val isolated=vehicleFullscreenPresentation(wrongPack,chargeCase.evidence,chargeCase.scene,chargeCase.run,wall,PhoneChargeVisual.SESSION)
        assertFalse(isolated.liveFlow)
        assertNull(isolated.eta)
        assertNotEquals(FullscreenArtMode.CHARGING,isolated.mode)
        val contradictory=vehicleFullscreenPresentation(chargeCase.data,chargeCase.evidence.copy(chargePaused=true),chargeCase.scene,chargeCase.run,wall)
        assertFalse(contradictory.liveFlow)
        val cloud=FullscreenRenderFixture.make("CLOUD_CHARGE",wall)
        assertNotEquals(FullscreenArtMode.CHARGING,vehicleFullscreenPresentation(cloud.data,cloud.evidence,cloud.scene,cloud.run,wall).mode)
        assertEquals(FullscreenArtMode.CHARGING,cloud.presentation.mode)
        assertNotEquals(FullscreenArtMode.CHARGING,vehicleFullscreenPresentation(cloud.data,cloud.evidence.copy(motion=SmartHomeMotion.MOVING),cloud.scene,cloud.run,wall,cloudChargeAllowed=true).mode)
        assertNotEquals(FullscreenArtMode.CHARGING,vehicleFullscreenPresentation(cloud.data,cloud.evidence.copy(bmsConnected=true),cloud.scene,cloud.run,wall,cloudChargeAllowed=true).mode)
        val ready=FullscreenRenderFixture.make("READY",wall)
        assertEquals(FullscreenArtMode.STANDBY,ready.presentation.mode)
        assertNotEquals(FullscreenArtMode.STANDBY,vehicleFullscreenPresentation(ready.data,ready.evidence.copy(vehicleRx=false),ready.scene,ready.run,wall).mode)
        var actualDensity=1f
        var actualFontScale=1f
        compose.setContent{
            val f=remember(charge){FullscreenRenderFixture.make(if(charge)"CHARGING" else "RIDE_50",wall)}
            val d=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density,if(narrow)1.6f else d.fontScale)){
                actualDensity=LocalDensity.current.density;actualFontScale=LocalDensity.current.fontScale
                MaterialTheme{
                    Box(if(narrow)Modifier.widthIn(max=480.dp).fillMaxHeight()else Modifier.fillMaxSize()){
                        val appearance=HomeAppearanceState(HomeVehicleAppearance(fullscreen=FullscreenMotionOptions(
                            theme=if(light)FullscreenDisplayTheme.LIGHT else FullscreenDisplayTheme.DARK)),0L,false)
                        // Static frame to inspect exactly the same art and dashboard layout
                        // without the road animation changing the comparison pixels.
                        VehicleFullscreenDashboard(f.data,f.evidence,f.presentation,appearance,f.soc,false,aa,wall,{})
                    }
                }
            }
        }
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val stock=BitmapFactory.decodeResource(ctx.resources,R.drawable.home_fx_vehicle)
        val pw=stock.width;val ph=stock.height
        val pixels=IntArray(pw*ph)
        stock.getPixels(pixels,0,pw,0,0,pw,ph)
        stock.recycle()
        fun verify(name:String,requireHeight:Boolean){
            compose.waitUntil(8000){
                compose.onAllNodesWithTag("vehicle-fullscreen-art-ready",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()||
                    compose.onAllNodesWithTag("home-vehicle-image",useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty()
            }
            val root=rect(if(charge)"vehicle-fullscreen-charge-layout" else "vehicle-fullscreen-ride-layout")
            val vehicle=rect("vehicle-fullscreen-visible-vehicle")
            val g=RideHudGeometry.solve(root.width/actualDensity,root.height/actualDensity,actualFontScale,true,charge)
            val coverage=vehicle.height/root.height
            android.util.Log.i("FullscreenLayout","RC3 $name measured visibleVehicle=${vehicle.width}x${vehicle.height}px body=${root.width}x${root.height}px heightFraction=$coverage")
            if(requireHeight){
                // Reference aspect supports the height-first target. Narrow layouts
                // are not required to distort or crop the image to reach the target.
                if(root.width/root.height >= 1.7f)assertTrue("visible height $coverage",coverage>=.85f&&coverage<=.92f)
            }
            assertEquals(g.visibleArt.width*actualDensity,vehicle.width,2f)
            assertEquals(g.visibleArt.height*actualDensity,vehicle.height,2f)
            val last=if(charge)5 else 4
            val left=(0..last).map{rect("vehicle-fullscreen-left-slot-$it")}
            val right=(0..last).map{rect("vehicle-fullscreen-right-slot-$it")}
            val slots=left+right
            slots.forEachIndexed{i,a->
                assertTrue("slot $i offscreen",a.left>=root.left-1&&a.top>=root.top-1&&a.right<=root.right+1&&a.bottom<=root.bottom+1)
                for(j in i+1 until slots.size)assertFalse("overlapping metrics $i/$j",overlaps(a,slots[j]))
                // Check the slot against the real source alpha, transformed through
                // the same centered aspect-fit rectangle, not merely a dummy box.
                val artLeft=root.left+g.art.x*actualDensity;val artTop=root.top+g.art.y*actualDensity
                val aw=g.art.width*actualDensity;val ah=g.art.height*actualDensity
                val x0=floor((a.left-artLeft)/aw*pw).toInt().coerceIn(0,pw)
                val x1=ceil((a.right-artLeft)/aw*pw).toInt().coerceIn(0,pw)
                val y0=floor((a.top-artTop)/ah*ph).toInt().coerceIn(0,ph)
                val y1=ceil((a.bottom-artTop)/ah*ph).toInt().coerceIn(0,ph)
                for(y in y0 until y1)for(x in x0 until x1)
                    if((pixels[y*pw+x] ushr 24)>8)fail("slot $i covers opaque vehicle at $x,$y")
            }
            if(!charge){
            val trip=rect("vehicle-fullscreen-trip")
            val delta=rect("vehicle-fullscreen-delta")
            assertTrue("wheel metrics outside bike sides",trip.right<=vehicle.left+vehicle.width*.14f&&delta.left>=vehicle.right-vehicle.width*.14f)
            assertTrue("wheel metrics at lower perimeter",trip.top>vehicle.top+vehicle.height*.64f&&delta.top>vehicle.top+vehicle.height*.64f)
            for(i in 2..4)assertEquals(right[1].left,right[i].left,1f)
            compose.onNodeWithTag("vehicle-fullscreen-speed").assertIsDisplayed()
            }else{
                compose.onNodeWithTag("vehicle-fullscreen-charge").assertIsDisplayed()
                compose.onNodeWithTag("vehicle-fullscreen-eta").assertIsDisplayed()
                listOf("充电电流","总电压","实测充入","剩余容量","实测充入电能","电池温度",
                    "开始充电","有效充电","预计剩余","预计充满").forEach{compose.onNodeWithText(it).assertIsDisplayed()}
                for(i in 2..5)assertEquals(right[1].left,right[i].left,1f)
            }
            compose.onNodeWithTag("vehicle-fullscreen-soc").assertIsDisplayed()
            compose.onNodeWithTag("vehicle-fullscreen-exit").assertIsDisplayed()
            if(!charge)listOf("功率","总电压","电流","本次里程","估算续航","剩余容量","电池温度","电芯压差").forEach{
                compose.onNodeWithText(it).assertIsDisplayed()
            }
            if(aa)compose.onNodeWithTag("vehicle-fullscreen-aa").assertIsDisplayed()
            screenshot(name)
        }
        try{
            verify("RIDE-DARK",true)
            compose.runOnIdle{light=true}
            verify("RIDE-LIGHT",true)
            compose.runOnIdle{narrow=true;aa=true}
            verify("NARROW-LARGE-FONT",false)
            compose.runOnIdle{narrow=false;aa=false;charge=true}
            compose.onNodeWithTag("vehicle-fullscreen-charge").assertIsDisplayed()
            compose.onNodeWithTag("vehicle-fullscreen-eta").assertIsDisplayed()
            compose.onNodeWithTag("vehicle-fullscreen-ride-layout").assertDoesNotExist()
            verify("CHARGE-ENLARGED",true)
        }finally{
            compose.runOnUiThread{compose.activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED}
        }
    }
}
