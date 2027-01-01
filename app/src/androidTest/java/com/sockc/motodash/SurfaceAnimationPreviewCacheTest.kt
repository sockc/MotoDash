package com.sockc.motodash

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SurfaceAnimationPreviewCacheTest{
    @Test fun previewFxSourceDecodesOnceAndSpritesMatchActualViewport()=runBlocking{
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val assets=SurfaceAnimationPreviewAssets()
        val before=SurfaceAnimationPreviewDiagnostics.snapshot()
        val wide=SurfaceGeometry.sample(true);val split=SurfaceGeometry.sample(false)
        for((g,scene) in listOf(wide to SurfaceAnimationScene.STANDBY,split to SurfaceAnimationScene.CHARGING)){
            val expected=checkNotNull(assets.spriteRect(g.viewport()!!,scene))
            val a=checkNotNull(assets.sprite(context,g,scene))
            assertEquals(expected.width,a.width);assertEquals(expected.height,a.height)
            val b=checkNotNull(assets.sprite(context,g,scene))
            assertSame(a,b);assertFalse(a.isRecycled)
        }
        val after=SurfaceAnimationPreviewDiagnostics.snapshot()
        assertEquals(1L,after.spriteDecodes-before.spriteDecodes)
        assertTrue(after.spriteHits-before.spriteHits>=2)
        assertTrue(after.spriteBytes in 1L..6L*1024*1024)
        assertNull(assets.sprite(context,ProbeRect(0,0,1025,500)))
    }
    @Test fun differentActualHostBoundsProduceDifferentApprovedCrops()=runBlocking{
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val cache=SurfaceAnimationThumbnailCache()
        val a=SurfaceGeometry(1600,1000,320,ProbeRect(20,90,1580,960),ProbeRect(50,160,1550,940),
            hostApi=7,nativeTabs=true,calibrated=false)
        val b=a.copy(visible=ProbeRect(350,180,1240,970),stable=ProbeRect(370,240,1200,950))
        suspend fun tile(g:SurfaceGeometry):Bitmap{
            val viewport=checkNotNull(SurfaceAnimationPreviewBudget.sourceRaster(g)).viewport
            val (w,h)=SurfaceAnimationPreviewBudget.thumbSize(viewport.crop.width,viewport.crop.height)
            val bitmap=checkNotNull(cache.render(c,g,SurfaceAnimationScene.STANDBY,false,SurfaceAnimationOptions(),
                SurfaceOptions(),null,0L,1767168000000L))
            assertEquals(w,bitmap.width);assertEquals(h,bitmap.height)
            return bitmap
        }
        val first=tile(a);val second=tile(b)
        assertNotSame(first,second)
        assertTrue(first.width!=second.width||first.height!=second.height)
    }
    @Test fun sameStaticTileIsReusedAndWallOrSceneChangesInvalidateIt()=runBlocking{
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val assets=SurfaceAnimationPreviewAssets()
        val cache=SurfaceAnimationThumbnailCache(assets=assets)
        val g=SurfaceGeometry.sample(false)
        val scene=SurfaceAnimationScene.STANDBY
        val o=SurfaceAnimationOptions(standbyTheme=StandbyAnimationTheme.FX)
        val dashboard=SurfaceOptions()
        val wall=1767168000000L
        val wallpaper=Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.BLUE)}
        try{
            suspend fun tile(day:Boolean=false,s:SurfaceAnimationScene=scene,art:SurfaceAnimationOptions=o,rev:Long=1L)=
                checkNotNull(cache.render(context,g,s,day,art,dashboard,wallpaper,rev,wall))
            val before=SurfaceAnimationPreviewDiagnostics.snapshot()
            val results=(1..4).map{async{tile()}}.awaitAll()
            val first=results.first()
            results.forEach{assertSame(first,it)}
            assertTrue(first.width<=320&&first.height<=190)
            assertTrue(first.width<g.width&&first.height<g.height)
            assertSame(first,tile(art=o.copy(rate=SurfaceAnimationRate.LOW,random=true,chargeTheme=ChargeAnimationTheme.BAR)))
            assertNotSame(first,tile(day=true))
            assertNotSame(first,tile(rev=2L))
            val halo=tile(art=o.copy(standbyTheme=StandbyAnimationTheme.HALO))
            assertFalse("FX failed to render its real sprite",first.sameAs(halo))
            val paused=tile(s=SurfaceAnimationScene.PAUSED,art=o.copy(chargeTheme=ChargeAnimationTheme.RING))
            assertNotSame(first,paused)
            val after=SurfaceAnimationPreviewDiagnostics.snapshot()
            assertTrue(after.thumbnailHits-before.thumbnailHits>=4L)
            assertEquals(5L,after.thumbnailRenders-before.thumbnailRenders)
            assertTrue(after.thumbnailBytes<=2L*1024*1024)
            val tiny=SurfaceAnimationThumbnailCache(maxBytes=1,assets=assets)
            suspend fun tinyTile()=checkNotNull(tiny.render(context,g,scene,false,o,dashboard,null,0L,wall))
            val old=tinyTile()
            assertNotSame(old,tinyTile())
            assertFalse("eviction recycled a published bitmap",old.isRecycled)
        }finally{wallpaper.recycle()}
    }
}
