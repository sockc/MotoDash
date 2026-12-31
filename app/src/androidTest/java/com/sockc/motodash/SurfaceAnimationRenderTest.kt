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
                fieldHit={hits+=it},animation=a)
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
                    val a=art(scene,SurfaceAnimationOptions(chargeTheme=t))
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
