package com.sockc.motodash

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class SurfaceAnimationRenderTest {
    private val fxCache=SurfaceFxSpriteCache()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun attachFx(a:SurfaceAnimationFrame,l:SurfaceFxRingLayout?):SurfaceAnimationFrame =
        if(l!=null&&a.isCharge&&a.options.chargeTheme==ChargeAnimationTheme.RING)a.copy(ringVehicle=fxCache.prepare(context,l))else a
    private val wall=java.time.Instant.parse("2026-12-31T23:55:00Z").toEpochMilli()
    private fun battery(day:Boolean)=WebDashboardSnapshot(0.0,3000,-1.02,3000,84,101.0,8,79.9,-12.8,113.4,135.0,25,29,0.0,null,emptyList(),"online",day)
    private fun art(scene:SurfaceAnimationScene,o:SurfaceAnimationOptions)=SurfaceAnimationFrame(
        scene,o,900,wall-5160000,5160,208,wall+208*60000,"恒流参考",18.0,1450.0,
        full=scene==SurfaceAnimationScene.COMPLETE,liveData=scene!=SurfaceAnimationScene.AWAITING,effectiveSeconds=4390,observedWall=wall)
    private fun snapshot(day:Boolean,scene:SurfaceAnimationScene):WebDashboardSnapshot {
        val v=battery(day)
        return when(scene){
            SurfaceAnimationScene.CHARGING->v
            SurfaceAnimationScene.BOOT,SurfaceAnimationScene.STANDBY,SurfaceAnimationScene.PAUSED->v.copy(power=0.0,current=0.0)
            SurfaceAnimationScene.AWAITING->v.copy(power=null,current=null,voltage=null,batteryTtl=0,state="waiting",capacitySnapshotAt=wall-2000)
            SurfaceAnimationScene.COMPLETE->v.copy(soc=100,remaining=135.0,power=0.0,current=0.0)
        }
    }
    @Test fun allThemesAndStatesRenderWithRealHostGeometryAndWallpaper(){
        val wallpaper=Bitmap.createBitmap(640,410,Bitmap.Config.ARGB_8888)
        // Deliberately bright wallpaper stresses foreground contrast.
        wallpaper.eraseColor(Color.rgb(250,229,196))
        try{
            for(wide in listOf(false,true))for(day in listOf(false,true)){
                val host=SurfaceGeometry.sample(wide)
                val mode=if(wide)"wide"else"split"
                val theme=if(day)"day"else"night"
                for(t in StandbyAnimationTheme.entries)
                    render(host,wide,day,wallpaper,art(SurfaceAnimationScene.STANDBY,SurfaceAnimationOptions(standbyTheme=t)),"RC836-$mode-$theme-standby-${t.name}.png")
                for(t in ChargeAnimationTheme.entries)
                    render(host,wide,day,wallpaper,art(SurfaceAnimationScene.CHARGING,SurfaceAnimationOptions(chargeTheme=t)),"RC836-$mode-$theme-charge-${t.name}.png")
                for(scene in listOf(SurfaceAnimationScene.BOOT,SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.AWAITING,SurfaceAnimationScene.COMPLETE))
                    render(host,wide,day,wallpaper,art(scene,SurfaceAnimationOptions(chargeTheme=ChargeAnimationTheme.RING)),"RC836-$mode-$theme-state-${scene.name}.png")
            }
        }finally{wallpaper.recycle()}
    }
    private fun render(geometry:SurfaceGeometry,wide:Boolean,day:Boolean,wallpaper:Bitmap,a:SurfaceAnimationFrame,name:String){
        val vp=checkNotNull(geometry.viewport())
        val v=snapshot(day,a.scene)
        val full=Bitmap.createBitmap(geometry.width,geometry.height,Bitmap.Config.ARGB_8888)
        val hits=mutableListOf<SurfaceFieldHit>()
        try{
            SurfaceDashboardRenderer().draw(Canvas(full),vp.body,wide,SurfaceFrame(v,v.speed,v.power),day,SurfaceOptions(),wallpaper,
                dpi=vp.dpi,pagesEnabled=wide,nativeTabs=vp.nativeTabs,topBand=vp.statusBand,criticalBounds=vp.safe,
                fieldHit={hits+=it},animation=if(!a.isCharge&&a.options.standbyTheme==StandbyAnimationTheme.FX)
                    a.copy(ringVehicle=SurfaceFxStandbyLayout.fromViewport(vp)?.let{fxCache.prepare(context,it.vehicle)})
                else attachFx(a,SurfaceFxRingLayout.fromViewport(vp)))
            if(!wide)assertEquals("split status preserved",3,hits.count{it.slot.group==SurfaceFieldGroup.TOP})
            // The charging/standby art stays within the safe body; sampling
            // across the centre must find significant pixels of different tones.
            val safe=vp.safe
            val pixels=mutableSetOf<Int>()
            for(yy in safe.top until safe.bottom step 3)
                for(xx in safe.left until safe.right step 3)pixels+=full.getPixel(xx,yy)
            assertTrue("blank render $name",pixels.size>16)
            val crop=vp.crop
            val image=Bitmap.createBitmap(full,crop.left,crop.top,crop.width,crop.height)
            try{export(image,name)}finally{if(image!==full)image.recycle()}
        }finally{full.recycle()}
    }
    @Test fun staticStatesAndNarrowGeometryRespectClipAndNeverAnimate(){
        val renderer=SurfaceAnimationRenderer()
        for((w,h) in listOf(210 to 340,329 to 301,618 to 237,640 to 410,1013 to 522)){
            val r=ProbeRect(9,11,9+w,11+h)
            val b1=Bitmap.createBitmap(w+20,h+25,Bitmap.Config.ARGB_8888)
            val b2=Bitmap.createBitmap(w+20,h+25,Bitmap.Config.ARGB_8888)
            try{
                for(scene in listOf(SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.AWAITING,SurfaceAnimationScene.COMPLETE))for(t in ChargeAnimationTheme.entries){
                    b1.eraseColor(Color.MAGENTA);b2.eraseColor(Color.MAGENTA)
                    val a=attachFx(art(scene,SurfaceAnimationOptions(chargeTheme=t)),SurfaceFxRingLayout.calculate(r,r,w>h*1.5f))
                    val v=snapshot(false,scene)
                    renderer.draw(Canvas(b1),r,w>h*1.5f,v,a,false)
                    renderer.draw(Canvas(b2),r,w>h*1.5f,v,a.copy(phaseMs=2100),false)
                    assertTrue("static scene changed with phase $scene $t",b1.sameAs(b2))
                    for(x in 0 until b1.width){
                        assertEquals(Color.MAGENTA,b1.getPixel(x,r.top-1))
                        assertEquals(Color.MAGENTA,b1.getPixel(x,r.bottom))
                    }
                    assertEquals(Color.MAGENTA,b1.getPixel(r.left-1,(r.top+r.bottom)/2))
                    assertEquals(Color.MAGENTA,b1.getPixel(r.right,(r.top+r.bottom)/2))
                    assertNotEquals("empty art",Color.MAGENTA,b1.getPixel(r.left+(minOf(w,h)*.03f).toInt(),(r.top+r.bottom)/2))
                }
            }finally{b1.recycle();b2.recycle()}
        }
    }
    @Test fun fxRingFullAndSplitUseActualPixelCacheAndMotionOnlyWhenConfirmed(){
        val renderer=SurfaceDashboardRenderer()
        val charge=art(SurfaceAnimationScene.CHARGING,SurfaceAnimationOptions(chargeTheme=ChargeAnimationTheme.RING))
        for(wide in listOf(true,false))for(day in listOf(false,true)){
            val geo=SurfaceGeometry.sample(wide)
            val vp=checkNotNull(geo.viewport())
            val layout=checkNotNull(SurfaceFxRingLayout.fromViewport(vp))
            assertEquals(if(wide)618 else 329,layout.safe.width)
            assertTrue(layout.vehicle.width>if(wide)180 else 120)
            assertTrue(layout.vehicle.top>=layout.art.top&&layout.vehicle.bottom<=layout.label.top)
            assertTrue(layout.data.top>=vp.safe.top&&layout.time.bottom<=vp.safe.bottom)
            if(wide)assertEquals(106,layout.art.top)else assertEquals(vp.safe,layout.art)
            val sprite=fxCache.prepare(context,layout)
            assertSame(sprite,fxCache.prepare(context,layout))
            assertEquals(layout.vehicle.width,sprite.width);assertEquals(layout.vehicle.height,sprite.height)
            assertTrue(sprite.hasAlpha())
            assertTrue("cached sprite should be smaller than resource",sprite.width<512)
            val a=charge.copy(ringVehicle=sprite)
            val b1=Bitmap.createBitmap(geo.width,geo.height,Bitmap.Config.ARGB_8888)
            val b2=Bitmap.createBitmap(geo.width,geo.height,Bitmap.Config.ARGB_8888)
            try{
                fun draw(b:Bitmap,f:SurfaceAnimationFrame,v:WebDashboardSnapshot){renderer.draw(Canvas(b),vp.body,wide,SurfaceFrame(v,v.speed,v.power),day,
                    dpi=vp.dpi,pagesEnabled=wide,nativeTabs=vp.nativeTabs,topBand=vp.statusBand,criticalBounds=vp.safe,animation=f)}
                val v=snapshot(day,SurfaceAnimationScene.CHARGING)
                draw(b1,a,v);draw(b2,a.copy(phaseMs=2500),v)
                assertFalse("confirmed charging light effects should move",b1.sameAs(b2))
                // The actual static purple vehicle should be visibly present, not
                // simply a different ring measurement or a blank polygon.
                var purple=0
                for(y in layout.vehicle.top until layout.vehicle.bottom)for(x in layout.vehicle.left until layout.vehicle.right){
                    val c=b1.getPixel(x,y);if(Color.blue(c)>Color.red(c)+5&&Color.red(c)>Color.green(c)+3&&Color.red(c)>40&&Color.green(c)>20)purple++
                }
                assertTrue("missing FX sprite $wide $day: $purple",purple>100)
                val crop=vp.crop
                val captured=Bitmap.createBitmap(b1,crop.left,crop.top,crop.width,crop.height)
                try{export(captured,"RC93-${if(wide)"wide"else"split"}-${if(day)"day"else"night"}-FX.png")}finally{if(captured!==b1)captured.recycle()}
                val static=a.copy(options=a.options.copy(rate=SurfaceAnimationRate.STATIC))
                draw(b1,static,v);draw(b2,static.copy(phaseMs=2500),v);assertTrue(b1.sameAs(b2))
                for(scene in listOf(SurfaceAnimationScene.PAUSED,SurfaceAnimationScene.AWAITING,SurfaceAnimationScene.COMPLETE)){
                    val state=art(scene,a.options).copy(ringVehicle=sprite)
                    val sample=snapshot(day,scene)
                    draw(b1,state,sample);draw(b2,state.copy(phaseMs=2800),sample)
                    assertTrue("$scene must be static",b1.sameAs(b2))
                }
            }finally{b1.recycle();b2.recycle()}
        }
    }
    @Test fun fxStandbyStaticSpriteAndBootEffectsUseSafeSize(){
        for(wide in listOf(false,true))for(day in listOf(false,true)){
            val geo=SurfaceGeometry.sample(wide)
            val vp=checkNotNull(geo.viewport())
            val l=checkNotNull(SurfaceFxStandbyLayout.fromViewport(vp))
            assertTrue(l.vehicle.width>if(wide)180 else 160)
            assertTrue(l.vehicle.top>=l.art.top&&l.vehicle.bottom<=l.safe.bottom)
            val sprite=fxCache.prepare(context,l.vehicle)
            assertSame(sprite,fxCache.prepare(context,l.vehicle))
            assertEquals(l.vehicle.width,sprite.width)
            assertEquals(l.vehicle.height,sprite.height)
            val r=SurfaceDashboardRenderer()
            val b1=Bitmap.createBitmap(geo.width,geo.height,Bitmap.Config.ARGB_8888)
            val b2=Bitmap.createBitmap(geo.width,geo.height,Bitmap.Config.ARGB_8888)
            val o=SurfaceAnimationOptions(standbyTheme=StandbyAnimationTheme.FX)
            try{
                fun draw(b:Bitmap,f:SurfaceAnimationFrame){
                    val v=snapshot(day,f.scene).copy(gtVehicleConnected=true)
                    r.draw(Canvas(b),vp.body,wide,SurfaceFrame(v,v.speed,v.power),day,
                        dpi=vp.dpi,pagesEnabled=wide,nativeTabs=vp.nativeTabs,topBand=vp.statusBand,
                        criticalBounds=vp.safe,animation=f)
                }
                val a=art(SurfaceAnimationScene.STANDBY,o).copy(ringVehicle=sprite)
                assertTrue(a.fxArt)
                draw(b1,a);draw(b2,a.copy(phaseMs=2600))
                assertFalse("FX standby ground light must move",b1.sameAs(b2))
                var purple=0
                for(yy in l.vehicle.top until l.vehicle.bottom)for(xx in l.vehicle.left until l.vehicle.right){
                    val q=b1.getPixel(xx,yy);if(Color.blue(q)>Color.red(q)+5&&Color.red(q)>Color.green(q)+3&&Color.red(q)>40&&Color.green(q)>20)purple++
                }
                assertTrue("FX vehicle must be visible",purple>100)
                // Opaque pixels of the cached car never change with phase.
                for(yy in 0 until sprite.height step 5)for(xx in 0 until sprite.width step 5){
                    if(Color.alpha(sprite.getPixel(xx,yy))==255&&yy<sprite.height*.80f)
                        assertEquals(b1.getPixel(l.vehicle.left+xx,l.vehicle.top+yy),b2.getPixel(l.vehicle.left+xx,l.vehicle.top+yy))
                }
                val stat=a.copy(options=o.copy(rate=SurfaceAnimationRate.STATIC))
                draw(b1,stat);draw(b2,stat.copy(phaseMs=2600));assertTrue(b1.sameAs(b2))
                val boot=a.copy(scene=SurfaceAnimationScene.BOOT,phaseMs=750)
                draw(b1,boot);draw(b2,boot.copy(phaseMs=1350));assertFalse(b1.sameAs(b2))
                for(scene in listOf(SurfaceAnimationScene.BOOT,SurfaceAnimationScene.STANDBY)){
                    draw(b1,a.copy(scene=scene,phaseMs=750))
                    val crop=vp.crop
                    val out=Bitmap.createBitmap(b1,crop.left,crop.top,crop.width,crop.height)
                    try{export(out,"RC364-${if(wide)"wide"else"split"}-${if(day)"day"else"night"}-${scene.name}-FX.png")}finally{if(out!==b1)out.recycle()}
                }
            }finally{b1.recycle();b2.recycle()}
        }
    }
    private fun export(bitmap:Bitmap,name:String){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val values=ContentValues().apply{
            put(MediaStore.MediaColumns.DISPLAY_NAME,name)
            put(MediaStore.MediaColumns.MIME_TYPE,"image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/MotoDashV182")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val resolver=context.contentResolver
        val uri=checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values))
        checkNotNull(resolver.openOutputStream(uri)).use{assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)
    }
}
