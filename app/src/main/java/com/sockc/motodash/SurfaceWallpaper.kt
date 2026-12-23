package com.sockc.motodash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.AtomicFile
import java.io.File

/** User selected static image, bounded decode; app-private copy. */
object SurfaceWallpaper{
    private fun file(c:Context,day:Boolean)=File(c.filesDir,if(day)"aa_wall_day.jpg" else "aa_wall_night.jpg")
    private fun prefs(c:Context)=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
    fun revision(c:Context,day:Boolean)=prefs(c).getLong(if(day)"aa_wall_day_revision" else "aa_wall_night_revision",0)
    private fun changed(c:Context,day:Boolean){
        prefs(c).edit().putLong(if(day)"aa_wall_day_revision" else "aa_wall_night_revision",System.nanoTime()).apply()
    }
    fun load(c:Context,day:Boolean):Bitmap?=runCatching{BitmapFactory.decodeFile(file(c,day).absolutePath)}.getOrNull()
    fun remove(c:Context,day:Boolean){AtomicFile(file(c,day)).delete();changed(c,day)}
    fun importImage(c:Context,uri:Uri,day:Boolean){
        val bitmap=if(Build.VERSION.SDK_INT>=28){
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,uri)){decoder,info,_->
                val w=info.size.width;val h=info.size.height
                require(w in 1..24000&&h in 1..24000)
                val scale=minOf(1.0,1280.0/maxOf(w,h))
                decoder.setTargetSize((w*scale).toInt().coerceAtLeast(1),(h*scale).toInt().coerceAtLeast(1))
                decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }else{
            val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            c.contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,options)}
            require(options.outWidth in 1..24000&&options.outHeight in 1..24000)
            var scale=1
            while(maxOf(options.outWidth,options.outHeight)/scale>1280)scale*=2
            options.inJustDecodeBounds=false;options.inSampleSize=scale
            requireNotNull(c.contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,options)})
        }
        try{
            val target=AtomicFile(file(c,day));val out=target.startWrite()
            try{check(bitmap.compress(Bitmap.CompressFormat.JPEG,90,out));target.finishWrite(out)}
            catch(t:Throwable){target.failWrite(out);throw t}
        }finally{bitmap.recycle()}
        changed(c,day)
    }
}
