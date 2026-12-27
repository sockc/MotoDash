package com.sockc.motodash

import android.graphics.Bitmap
import android.graphics.Canvas

/** Simulated data never reaches MonitorService or learning/storage. Same renderer and calibrated rectangles as AA. */
object SurfaceThemePreview {
    data class Result(val bitmap:Bitmap,val hits:List<SurfaceFieldHit>)
    fun render(wide:Boolean,options:SurfaceOptions,day:Boolean,wallpaper:Bitmap?,scene:Int=0):Result{
        val safe=if(wide)ProbeRect(11,162,629,399)else ProbeRect(20,87,349,388)
        val layout=checkNotNull(SurfaceProbeLayout.calculate(640,410,140,safe,safe))
        val plan=SurfaceExpansion.plan(layout,640,410,140,safe,safe,7,true,true)
        val full=Bitmap.createBitmap(640,410,Bitmap.Config.ARGB_8888)
        val now=360_000L
        val samples=(0..300).map{i->
            val phase=i/8.0
            val speed=44+14*kotlin.math.sin(phase)+5*kotlin.math.sin(phase*2.7)
            val power=1.8+1.6*kotlin.math.sin(phase+.3)+.9*kotlin.math.sin(phase*3)
            LiveDetailPoint(now-(300-i)*1000L,now-(300-i)*1000L,speed,power,78.4,power*1000/78.4,76.0,102.6,6.0,14.0,19.0)
        }
        val base=WebDashboardSnapshot(56.0,3000,2.84,3000,76,186.0,6,78.4,36.2,102.6,135.0,24,29,626.0,35.0,emptyList(),"online",day,
            speedSource=SpeedSource.GPS,recentConsumption=38.0,dynamicRange=186.0,energyKwh=6.9,peakPower=5.1,averageConsumption=35.0,minCell="#3 3.919V",maxCell="#8 3.925V",
            speedRanges=(20..80 step 10).map{it to (345.0-it*2)},tripDistance=6.25,tripNetAh=2.8,tripKmPerAh=2.23,tripNetKwh=.219,tripReturnedAh=.23)
        val snapshot=when(scene){
            1->base.copy(speed=78.0,power=options.powerLimit*.85,current=options.powerLimit*.85*1000/78.4)
            2->base.copy(soc=9,rawSoc=9,remaining=12.1,range=18.0,dynamicRange=18.0,energyKwh=.78,state="warning")
            3->base.copy(power=-1.28,current=-16.3)
            4->base.copy(speed=null,power=null,current=null,voltage=null,soc=null,rawSoc=null,range=null,dynamicRange=null,delta=null,temp=null,state="waiting")
            else->base
        }
        val hits=mutableListOf<SurfaceFieldHit>()
        SurfaceDashboardRenderer().draw(Canvas(full),plan.body,wide,SurfaceFrame(snapshot,snapshot.speed,snapshot.power),day,options,wallpaper,
            dpi=140,pagesEnabled=wide,nativeTabs=true,topBand=plan.statusBand,criticalBounds=safe,history=samples,now=now,fieldHit={hits+=it})
        val crop=if(wide)plan.body else ProbeRect(safe.left,plan.statusBand?.top?:safe.top,safe.right,safe.bottom)
        val result=Bitmap.createBitmap(full,crop.left,crop.top,crop.width,crop.height)
        if(result!==full)full.recycle()
        return Result(result,hits.map{h->h.copy(rect=ProbeRect(h.rect.left-crop.left,h.rect.top-crop.top,h.rect.right-crop.left,h.rect.bottom-crop.top))})
    }
}
