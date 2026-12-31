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
    @Test fun animationThemesRenderInBothHostLayouts(){
        val wall=1767168000000L
        for(wide in listOf(false,true))for(day in listOf(false,true)){
            for(theme in StandbyAnimationTheme.entries){
                val a=SurfaceAnimationFrame(SurfaceAnimationScene.STANDBY,SurfaceAnimationOptions(standbyTheme=theme),900)
                val result=SurfaceThemePreview.render(wide,SurfaceOptions(),day,null,9,animation=a)
                assertEquals(if(wide)618 else 329,result.bitmap.width)
                if(!day)export(result.bitmap,"RC834-${if(wide)"wide"else"split"}-standby-${theme.name}.png")
                result.bitmap.recycle()
            }
            for(theme in ChargeAnimationTheme.entries){
                val a=SurfaceAnimationFrame(SurfaceAnimationScene.CHARGING,SurfaceAnimationOptions(chargeTheme=theme),900,wall-5160000,5160,208,wall+208*60000,"恒流参考",18.0,1450.0)
                val result=SurfaceThemePreview.render(wide,SurfaceOptions(),day,null,7,animation=a)
                assertEquals(if(wide)618 else 329,result.bitmap.width)
                if(!day)export(result.bitmap,"RC834-${if(wide)"wide"else"split"}-charge-${theme.name}.png")
                result.bitmap.recycle()
            }
        }
    }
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
            assertEquals(if(curve){if(wide)6 else 3}else if(theme==SurfaceView.POINTER)3 else if(wide&&theme==SurfaceView.GT)6 else 4,r.hits.count{it.slot.group==group})
            if(theme!=SurfaceView.POINTER){
                assertFalse(r.hits.any{it.slot.group==SurfaceFieldGroup.BOTTOM})
                if(!day&&scene==0){
                    export(r.bitmap,"${theme.name}-${if(wide)"wide" else "compact"}.png")

                }
            }
            r.bitmap.recycle()
        }
    }
    @Test fun missingSpeedKeepsFieldGeometryAndThreeTopSlots(){
        for(wide in listOf(false,true))for(theme in SurfaceView.choices(SurfacePage.DASH)){
            val o=SurfaceOptions().withTheme(theme)
            val a=SurfaceThemePreview.render(wide,o,false,null,0)
            val b=SurfaceThemePreview.render(wide,o,false,null,6)
            val c=SurfaceThemePreview.render(wide,o,false,null,5)
            try{
                assertEquals(a.hits,b.hits);assertEquals(a.hits,c.hits)
                if(!wide)assertEquals(3,a.hits.count{it.slot.group==SurfaceFieldGroup.TOP||it.slot.group==SurfaceFieldGroup.CURVE_TOP})
            }finally{a.bitmap.recycle();b.bitmap.recycle();c.bitmap.recycle()}
        }
    }
    @Test fun wideGtAndTelemetryRealElookPreviewWithWallpaper(){
        val wallpaper=android.graphics.Bitmap.createBitmap(640,410,android.graphics.Bitmap.Config.ARGB_8888)
        wallpaper.eraseColor(android.graphics.Color.rgb(50,85,125))
        try{
            for(theme in listOf(SurfaceView.GT,SurfaceView.CURVE)){
                val options=SurfaceOptions().withTheme(theme)
                for(geometry in listOf(SurfaceGeometry.sample(true),SurfaceGeometry(1024,600,160,
                        ProbeRect(12,128,1012,584),ProbeRect(12,128,1012,584),calibrated=false))){
                    val base=SurfaceThemePreview.render(true,options,false,wallpaper,0,geometry)
                    try{
                        for(scene in listOf(1,5,6))for(day in listOf(false,true)){
                            val result=SurfaceThemePreview.render(true,options,day,wallpaper,scene,geometry)
                            try{
                                assertEquals(base.hits,result.hits)
                                assertEquals(6,result.hits.count{
                                    it.slot.group==(if(theme==SurfaceView.GT)SurfaceFieldGroup.STYLED_WIDE else SurfaceFieldGroup.CURVE_WIDE)})
                                assertTrue(result.bitmap.width>0&&result.bitmap.height>0)
                                if(geometry.width==640&&scene==1)export(result.bitmap,"UI-RC1-"+theme.name+"-"+(if(day)"day" else "night")+".png")
                            }finally{result.bitmap.recycle()}
                        }
                    }finally{base.bitmap.recycle()}
                }
            }
        }finally{wallpaper.recycle()}
    }
    @Test fun colorConfigAndLegacyTopFieldsPersist(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val old=SurfaceOptions.read(c)
        try{
            p.edit().putString("aa_dashboard_theme","GT").putString("aa_theme_GT_top_metrics","MOS,MIN")
                .putInt("aa_speed_scale",100).putInt("aa_power_scale",15).commit()
            val migrated=SurfaceOptions.read(c)
            assertEquals(listOf(SurfaceMetric.MOS,SurfaceMetric.MIN,SurfaceMetric.DELTA),migrated.topMetrics)
            assertEquals(100,migrated.speedLimit);assertEquals(15,migrated.powerLimit)
            val custom=GaugeColors(gradient=false,regen=0x123456)
            migrated.copy(speedLimit=85,powerLimit=12,gaugeColors=custom).save(c)
            val saved=SurfaceOptions.read(c)
            assertEquals(custom,saved.gaugeColors);assertEquals(85,saved.speedLimit);assertEquals(12,saved.powerLimit)
            saved.withTheme(SurfaceView.RACE).saveTheme(c,false)
            assertEquals(custom,SurfaceOptions.read(c).gaugeColors)
        }finally{old.save(c)}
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
            for(scene in listOf(0,1,2,3,4,5,6,7,8))for(day in listOf(false,true)){
                val result=SurfaceThemePreview.render(false,options,day,if(scene==0&&day)wallpaper else null,scene)
                try{
                    assertEquals(329,result.bitmap.width)
                    assertEquals(4,result.hits.count{it.slot.group==SurfaceFieldGroup.STYLED_COMPACT})
                    assertEquals(3,result.hits.count{it.slot.group==SurfaceFieldGroup.TOP})
                    assertFalse(result.hits.any{it.slot.group==SurfaceFieldGroup.BOTTOM})
                    export(result.bitmap,"GT-${if(day)"day" else "night"}-$scene.png")
                }finally{result.bitmap.recycle()}
            }
        }finally{wallpaper.recycle()}
    }
    @Test fun gtRc2RestoresFourAndSixSlotsWithoutChangingOtherThemes(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val p=context.getSharedPreferences("motodash",Context.MODE_PRIVATE)
        val old=SurfaceOptions.read(context)
        val backup=p.getString("aa_theme_GT_styled_wide",null)
        val fields=listOf(SurfaceMetric.VOLTAGE,SurfaceMetric.TRIP_DISTANCE,SurfaceMetric.DELTA,SurfaceMetric.TEMP)
        try{
            p.edit().putString("aa_dashboard_theme","GT").putString("aa_theme_GT_styled_wide",fields.joinToString(","){it.name}).commit()
            val gt=SurfaceOptions.read(context)
            assertEquals(fields+listOf(SurfaceMetric.CURRENT,SurfaceMetric.AVERAGE),gt.styledWideFields)
            gt.copy(gtRegenLimit=3,gtAccentMode=6,gtSpeedAlert=60).save(context)
            val read=SurfaceOptions.read(context)
            assertEquals(3,read.gtRegenLimit);assertEquals(6,read.gtAccentMode);assertEquals(60,read.gtSpeedAlert)
            assertEquals(gt.styledWideFields,read.styledWideFields)
            SurfaceViewOptions.selectTheme(context,SurfaceView.RACE)
            assertEquals(4,SurfaceOptions.read(context).styledWideFields.size)
            SurfaceViewOptions.selectTheme(context,SurfaceView.GT)
            assertEquals(gt.styledWideFields,SurfaceOptions.read(context).styledWideFields)
        }finally{
            old.save(context)
            p.edit().putString("aa_theme_GT_styled_wide",backup).commit()
        }
    }
    @Test fun gtRc2WideChargeRegenWarningsAndMissing(){
        val o=SurfaceOptions().withTheme(SurfaceView.GT)
        val base=SurfaceThemePreview.render(true,o,false,null)
        try{
            for(scene in listOf(3,4,7,8)){
                val r=SurfaceThemePreview.render(true,o,false,null,scene)
                try{
                    assertEquals(base.hits,r.hits)
                    assertEquals(6,r.hits.size)
                    export(r.bitmap,"UI-RC2-GT-wide-"+scene+".png")
                }finally{r.bitmap.recycle()}
            }
        }finally{base.bitmap.recycle()}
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
    /** Count non-background pixels in the reclaimed band: unlike the old
     * safe-only crop, this fails if drawDetail silently clamps to safe.top. */
    private fun bandInk(bitmap:android.graphics.Bitmap,band:ProbeRect):Int{
        var count=0
        for(y in band.top until band.bottom){
            val bg=bitmap.getPixel(0,y)
            for(x in band.left until band.right)if(bitmap.getPixel(x,y)!=bg)count++
        }
        return count
    }
    @Test fun allDetailViewsRenderAtCalibratedSurface(){
        val geometry=SurfaceGeometry.sample(true)
        val vp=checkNotNull(geometry.viewport())
        val safe=vp.safe
        val b=android.graphics.Bitmap.createBitmap(640,410,android.graphics.Bitmap.Config.ARGB_8888)
        val v=WebDashboardSnapshot(0.0,3000,0.0,3000,28,30.0,9,78.4,0.0,38.0,135.0,23,26,10.0,40.0,List(20){3900+it},"online",false,
            recentRange=25.0,ratedCapacity=135.0,averageCellV=3.91,chargeMos=1,dischargeMos=1,energyKwh=2.46,
            rawSoc=28,rawRemaining=38.0,dashSoc=27.8,dashRemaining=37.6,dashConfidence="参考",
            speedRanges=(20..80 step 10).map{it to (52.0-it/2)},referenceRanges=setOf(80),
            surfaceTrip=SurfaceTripSummary(false,12.3,1200.0,8.2,7.8,1.58,.65,.4,52.8,37.0,68.0,elapsedSeconds=1400.0,movingSeconds=1190.0,regenWh=28.0,regenRate=4.2))
        try{
            for(day in listOf(false,true))for(view in SurfaceView.entries.filter{it.page!=SurfacePage.DASH}){
                SurfaceDashboardRenderer().draw(android.graphics.Canvas(b),vp.body,true,SurfaceFrame(v,0.0,0.0),day,page=view.page,pagesEnabled=true,nativeTabs=true,criticalBounds=safe,view=view)
                assertTrue("empty expanded band: $view $day",bandInk(b,ProbeRect(vp.body.left,vp.body.top,vp.body.right,safe.top))>100)
                assertEquals("draw outside viewport: $view",0,bandInk(b,ProbeRect(vp.body.left,0,vp.body.right,vp.body.top)))
                val preview=SurfaceThemePreview.render(true,SurfaceOptions(),day,null,geometry=geometry,view=view)
                try{
                    assertEquals(618,preview.bitmap.width);assertEquals(293,preview.bitmap.height)
                    val name=when(view){SurfaceView.RANGE_SUMMARY,SurfaceView.TRIP_CURRENT,SurfaceView.BATTERY_LIVE->view.page.name;else->view.name}
                    export(preview.bitmap,"detail-$name-${if(day)"day" else "night"}.png")
                }finally{preview.bitmap.recycle()}
            }
            val safeOnly=checkNotNull(geometry.copy(calibrated=false).viewport())
            SurfaceDashboardRenderer().draw(android.graphics.Canvas(b),safeOnly.body,true,SurfaceFrame(v,0.0,0.0),false,page=SurfacePage.BATTERY,pagesEnabled=true,nativeTabs=true,criticalBounds=safeOnly.safe)
            assertEquals(0,bandInk(b,ProbeRect(vp.body.left,vp.body.top,vp.body.right,safe.top)))
        }finally{b.recycle()}
    }
    @Test fun previewsAndHitTargetsFitDifferentSurfaceSizes(){
        for((w,h) in listOf(800 to 480,1024 to 600,1280 to 720)){
            for(wide in listOf(false,true)){
                val geometry=SurfaceGeometry.sample(wide,w,h,160)
                val viewport=checkNotNull(geometry.viewport())
                val views=if(wide)SurfaceView.entries.filter{it.page!=SurfacePage.DASH}+SurfaceView.GT else listOf(SurfaceView.GT)
                for(view in views){
                    val p=SurfaceThemePreview.render(wide,SurfaceOptions().withTheme(SurfaceView.GT),true,null,geometry=geometry,view=view)
                    try{
                        assertEquals(viewport.crop.width,p.bitmap.width)
                        assertEquals(viewport.crop.height,p.bitmap.height)
                        p.hits.forEach{hit->assertTrue(hit.rect.usable&&hit.rect.left>=0&&hit.rect.top>=0&&hit.rect.right<=p.bitmap.width&&hit.rect.bottom<=p.bitmap.height)}
                    }finally{p.bitmap.recycle()}
                }
            }
        }
    }
}

