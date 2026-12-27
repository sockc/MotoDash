package com.sockc.motodash

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SurfaceThemeTest {
    @get:Rule val compose=createComposeRule()
    @Test fun previewUsesRealRendererAndFieldHitTargets(){
        for(wide in listOf(false,true))for(theme in SurfaceView.choices(SurfacePage.DASH))for(day in listOf(false,true))for(scene in 0..3){
            val curve=theme==SurfaceView.CURVE
            val options=SurfaceOptions().withTheme(theme)
            val r=SurfaceThemePreview.render(wide,options,day,null,scene)
            assertEquals(if(wide)618 else 329,r.bitmap.width)
            assertTrue(r.bitmap.height>=if(wide)237 else 301)
            assertTrue(r.hits.isNotEmpty())
            r.hits.forEach{h->
                assertTrue(h.rect.usable)
                assertTrue(h.rect.left>=0&&h.rect.top>=0&&h.rect.right<=r.bitmap.width&&h.rect.bottom<=r.bitmap.height)
            }
            val group=when{curve->if(wide)SurfaceFieldGroup.CURVE_WIDE else SurfaceFieldGroup.CURVE_TOP
                theme==SurfaceView.POINTER->SurfaceFieldGroup.PRIMARY
                wide->SurfaceFieldGroup.STYLED_WIDE
                else->SurfaceFieldGroup.STYLED_COMPACT}
            assertEquals(if(curve){if(wide)6 else 2}else if(theme==SurfaceView.POINTER)3 else 4,r.hits.count{it.slot.group==group})
            if(theme!=SurfaceView.POINTER){
                assertFalse(r.hits.any{it.slot.group==SurfaceFieldGroup.BOTTOM})
                if(!day&&scene==0){
                    export(r.bitmap,"${theme.name}-${if(wide)"wide" else "compact"}.png")

                }
            }
            r.bitmap.recycle()
        }
    }
    private fun export(bitmap:android.graphics.Bitmap,name:String){
        // Encode to a real file first. MediaStore test-only export persists if
        // the Android Gradle plugin cleans up test APKs after instrumentation.
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val folder=java.io.File(context.filesDir,"theme-render-v182").apply{mkdirs()}
        val file=java.io.File(folder,name)
        file.outputStream().use{assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
        if(android.os.Build.VERSION.SDK_INT>=29){
            val values=android.content.ContentValues().apply{
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE,"image/png")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,"Download/MotoDashV182")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING,1)
            }
            val resolver=context.contentResolver
            val uri=checkNotNull(resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
            checkNotNull(resolver.openOutputStream(uri)).use{out->file.inputStream().use{it.copyTo(out)}}
            resolver.update(uri,android.content.ContentValues().apply{put(android.provider.MediaStore.MediaColumns.IS_PENDING,0)},null,null)
        }
    }
    @Test fun gtSplitDynamicScenesAndWallpaper(){
        val options=SurfaceOptions().withTheme(SurfaceView.GT)
        val wallpaper=android.graphics.Bitmap.createBitmap(640,410,android.graphics.Bitmap.Config.ARGB_8888)
        wallpaper.eraseColor(android.graphics.Color.rgb(50,85,125))
        try{
            for(scene in 0..4)for(day in listOf(false,true)){
                val result=SurfaceThemePreview.render(false,options,day,if(scene==0&&day)wallpaper else null,scene)
                try{
                    assertEquals(329,result.bitmap.width)
                    assertEquals(4,result.hits.count{it.slot.group==SurfaceFieldGroup.STYLED_COMPACT})
                    assertEquals(2,result.hits.count{it.slot.group==SurfaceFieldGroup.TOP})
                    assertFalse(result.hits.any{it.slot.group==SurfaceFieldGroup.BOTTOM})
                    export(result.bitmap,"GT-${if(day)"day" else "night"}-$scene.png")
                }finally{result.bitmap.recycle()}
            }
        }finally{wallpaper.recycle()}
    }
    @Test fun legacyPreferencesMigrateAndEditorShowsOnlySelectedTheme(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val p=context.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val old=SurfaceOptions.read(context)
        try{
            p.edit().remove("aa_dashboard_theme").putString("aa_compact_metrics","SOC,TEMP,DELTA").remove("aa_wide_primary_metrics")
                .remove("aa_curve_top_fields").putBoolean("aa_curve_compact",false).putBoolean("aa_curve_wide",true).commit()
            val migrated=SurfaceOptions.read(context)
            assertEquals(migrated.compact,migrated.widePrimary)
            assertTrue(migrated.curveWide);assertTrue(migrated.curveCompact)
            assertEquals(SurfaceOptions.curveTopDefault,migrated.curveTopFields)
            migrated.copy(widePrimary=SurfaceOptions.compactDefault).save(context)
            assertEquals(listOf(SurfaceMetric.SOC,SurfaceMetric.TEMP,SurfaceMetric.DELTA),SurfaceOptions.read(context).compact)
            compose.setContent{MaterialTheme{Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())){Rc4SurfaceSettings()}}}
            compose.onNodeWithText("数字指针").performClick()
            compose.onNodeWithText("曲线参数").assertDoesNotExist()
            compose.onNodeWithText("Telemetry 遥测").performClick()
            compose.onNodeWithText("曲线参数").assertExists()
            compose.onNodeWithText("全屏").performClick()
            compose.onNodeWithText("曲线参数").assertExists()
            compose.onNodeWithText("数字指针").performClick()
            compose.onNodeWithText("曲线参数").assertDoesNotExist()
            compose.runOnIdle{
                val actual=SurfaceOptions.read(context)
                assertFalse(actual.curveCompact);assertFalse(actual.curveWide)
            }
        }finally{old.save(context)}
    }
    @Test fun viewOrderAndSharedThemePersist(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val old=SurfaceOptions.read(c)
        val before=p.getString("aa_views_RANGE",null);val current=p.getString("aa_view_RANGE",null)
        val dashBefore=p.getString("aa_views_DASH_v18",null)
        try{
            SurfaceViewOptions.save(c,SurfacePage.RANGE,listOf(SurfaceView.RANGE_HISTORY,SurfaceView.RANGE_SPEED))
            p.edit().remove("aa_view_RANGE").commit()
            assertEquals(SurfaceView.RANGE_HISTORY,SurfaceViewOptions.current(c,SurfacePage.RANGE))
            assertTrue(SurfaceViewOptions.advance(c,SurfacePage.RANGE))
            assertEquals(SurfaceView.RANGE_SUMMARY,SurfaceViewOptions.current(c,SurfacePage.RANGE))
            assertTrue(SurfaceViewOptions.advance(c,SurfacePage.RANGE))
            SurfaceViewOptions.save(c,SurfacePage.RANGE,listOf(SurfaceView.RANGE_HISTORY))
            assertFalse(SurfaceViewOptions.advance(c,SurfacePage.RANGE))
            SurfaceViewOptions.save(c,SurfacePage.DASH,SurfaceView.defaults(SurfacePage.DASH))
            SurfaceOptions.read(c).withTheme(true,true).saveTheme(c,true)
            assertTrue(SurfaceOptions.read(c).isCurve(false))
            assertTrue(SurfaceViewOptions.advance(c,SurfacePage.DASH))
            assertFalse(SurfaceOptions.read(c).isCurve(false))
            assertEquals(SurfaceView.GT,SurfaceOptions.read(c).theme)
            val gt=SurfaceOptions.read(c)
            gt.copy(compact=listOf(SurfaceMetric.SOC,SurfaceMetric.TEMP,SurfaceMetric.DELTA),styledCompactFields=listOf(SurfaceMetric.TRIP_DISTANCE,SurfaceMetric.CURRENT,SurfaceMetric.DELTA,SurfaceMetric.TEMP)).save(c)
            SurfaceViewOptions.selectTheme(c,SurfaceView.RACE)
            val race=SurfaceOptions.read(c)
            race.copy(compact=listOf(SurfaceMetric.VOLTAGE,SurfaceMetric.CURRENT,SurfaceMetric.RANGE)).save(c)
            SurfaceViewOptions.selectTheme(c,SurfaceView.GT)
            assertEquals(listOf(SurfaceMetric.SOC,SurfaceMetric.TEMP,SurfaceMetric.DELTA),SurfaceOptions.read(c).compact)
            assertEquals(SurfaceMetric.TRIP_DISTANCE,SurfaceOptions.read(c).styledCompactFields.first())
            SurfaceViewOptions.selectTheme(c,SurfaceView.RACE)
            assertEquals(listOf(SurfaceMetric.VOLTAGE,SurfaceMetric.CURRENT,SurfaceMetric.RANGE),SurfaceOptions.read(c).compact)
            gt.save(c);race.save(c)

        }finally{
            old.save(c)
            p.edit().putString("aa_views_RANGE",before).putString("aa_view_RANGE",current).putString("aa_views_DASH_v18",dashBefore).commit()
        }
    }
    @Test fun allDetailViewsRenderAtCalibratedSurface(){
        val v=WebDashboardSnapshot(0.0,3000,0.0,3000,28,30.0,9,78.4,0.0,38.0,135.0,23,26,10.0,40.0,List(20){3900+it},"online",false, recentRange=25.0, ratedCapacity=135.0, averageCellV=3.91, chargeMos=1, dischargeMos=1,energyKwh=2.46,speedRanges=(20..80 step 10).map{it to (52.0-it/2)},referenceRanges=setOf(80),surfaceTrip=SurfaceTripSummary(false,12.3,1200.0,8.2,7.8,1.58,.65,.4,52.8,37.0,68.0,elapsedSeconds=1400.0,movingSeconds=1190.0,regenWh=28.0,regenRate=4.2))
        val r=ProbeRect(11,106,629,399);val safe=ProbeRect(11,162,629,399)
        val b=android.graphics.Bitmap.createBitmap(640,410,android.graphics.Bitmap.Config.ARGB_8888)
        try{
            for(day in listOf(false,true))for(view in SurfaceView.entries.filter{it.page!=SurfacePage.DASH}){
                SurfaceDashboardRenderer().draw(android.graphics.Canvas(b),r,true,SurfaceFrame(v,0.0,0.0),day,page=view.page,pagesEnabled=true,nativeTabs=true,criticalBounds=safe,view=view)
                if(view in listOf(SurfaceView.RANGE_SUMMARY,SurfaceView.TRIP_CURRENT,SurfaceView.BATTERY_LIVE)){
                    val cropped=android.graphics.Bitmap.createBitmap(b,safe.left,safe.top,safe.width,safe.height)
                    try{export(cropped,"detail-${view.page.name}-${if(day)"day" else "night"}.png")}finally{cropped.recycle()}
                }
            }
        }finally{b.recycle()}
    }
}
