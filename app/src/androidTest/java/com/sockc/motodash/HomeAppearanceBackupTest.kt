package com.sockc.motodash

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class HomeAppearanceBackupTest{
    private fun waitFor(done:()->Boolean){
        val deadline=System.currentTimeMillis()+20000
        while(!done()&&System.currentTimeMillis()<deadline)Thread.sleep(100)
        assertTrue(done())
    }
    @Test fun isolatedVehicleProfilesAndPngBackupRoundTrip(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val p=HomeAppearanceStore.prefs(c)
        val a=HomeAppearanceStore.scope(AssetId.new());val b=HomeAppearanceStore.scope(AssetId.new())
        val f=File.createTempFile("home-appearance",".json",c.cacheDir)
        val img=HomeAppearanceStore.file(c,a)
        try{
            val motionA=FullscreenMotionOptions(false,FullscreenMotionQuality.ECONOMY,50,false,true,FullscreenChargeTheme.LIQUID,FullscreenDisplayTheme.DARK)
            val motionB=FullscreenMotionOptions(true,FullscreenMotionQuality.SMOOTH,90,true,false,FullscreenChargeTheme.CELLS,FullscreenDisplayTheme.LIGHT)
            HomeAppearanceStore.update(p,a){it.copy(color=HomeFxColor.BLUE,scale=83,fullscreen=motionA)}
            HomeAppearanceStore.update(p,b){it.copy(color=HomeFxColor.PURPLE,scale=96,fullscreen=motionB)}
            val bitmap=Bitmap.createBitmap(12,12,Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0x66336699)
            img.outputStream().use{assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
            bitmap.recycle()
            val bytes=img.readBytes()
            assertTrue(HomeAppearanceStore.validImage(bytes))
            assertFalse(HomeAppearanceStore.file(c,b).exists())
            ConfigBackup.start(c,Uri.fromFile(f),false)
            waitFor{!ConfigBackup.state.value.busy}
            assertTrue(f.readText().contains(HomeAppearanceStore.imageName(a)))
            p.edit().remove(HomeAppearanceStore.profileKey(a)).remove(HomeAppearanceStore.profileKey(b)).commit()
            img.delete()
            ConfigBackup.start(c,Uri.fromFile(f),true)
            waitFor{ConfigBackup.state.value.preview!=null||!ConfigBackup.state.value.busy}
            assertNotNull(ConfigBackup.state.value.preview)
            ConfigBackup.finish(c,true)
            waitFor{!ConfigBackup.state.value.busy}
            assertEquals(83,HomeAppearanceStore.read(p,a).scale)
            assertEquals(HomeFxColor.BLUE,HomeAppearanceStore.read(p,a).color)
            assertEquals(96,HomeAppearanceStore.read(p,b).scale)
            assertEquals(HomeFxColor.PURPLE,HomeAppearanceStore.read(p,b).color)
            assertEquals(motionA,HomeAppearanceStore.read(p,a).fullscreen)
            assertEquals(motionB,HomeAppearanceStore.read(p,b).fullscreen)
            assertArrayEquals(bytes,img.readBytes())
            assertFalse(HomeAppearanceStore.file(c,b).exists())
        }finally{
            ConfigBackup.finish(c,null)
            listOf(a,b).forEach{HomeAppearanceStore.file(c,it).delete();p.edit().remove(HomeAppearanceStore.profileKey(it)).remove(HomeAppearanceStore.revisionKey(it)).commit()}
            f.delete()
        }
    }
}
