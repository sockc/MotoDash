package com.sockc.motodash

import android.graphics.Bitmap
import android.graphics.Canvas

/** Simulated data never reaches MonitorService or learning/storage. Same renderer and calibrated rectangles as AA. */
object SurfaceThemePreview {
    data class Result(val bitmap:Bitmap,val hits:List<SurfaceFieldHit>)
    fun render(wide:Boolean,options:SurfaceOptions,day:Boolean,wallpaper:Bitmap?,scene:Int=0,
               geometry:SurfaceGeometry=SurfaceGeometry.sample(wide),view:SurfaceView=SurfaceView.POINTER,animation:SurfaceAnimationFrame?=null):Result{
        val vp=checkNotNull(geometry.viewport())
        require(vp.wide==wide)
        val full=Bitmap.createBitmap(geometry.width,geometry.height,Bitmap.Config.ARGB_8888)
        val now=360_000L
        val samples=(0..300).map{i->
            val phase=i/8.0
            val speed=44+14*kotlin.math.sin(phase)+5*kotlin.math.sin(phase*2.7)
            val power=1.8+1.6*kotlin.math.sin(phase+.3)+.9*kotlin.math.sin(phase*3)
            LiveDetailPoint(now-(300-i)*1000L,now-(300-i)*1000L,speed,power,78.4,power*1000/78.4,76.0,102.6,6.0,14.0,19.0)
        }
        val base=WebDashboardSnapshot(56.0,3000,2.84,3000,76,186.0,6,78.4,36.2,102.6,135.0,24,29,626.0,35.0,emptyList(),"online",day,
            speedSource=if(options.theme==SurfaceView.GT)SpeedSource.VEHICLE else SpeedSource.GPS,gtVehicleConnected=options.theme==SurfaceView.GT,recentConsumption=38.0,dynamicRange=186.0,energyKwh=6.9,peakPower=5.1,averageConsumption=35.0,minCell="#3 3.919V",maxCell="#8 3.925V",
            speedRanges=(20..80 step 10).map{it to (345.0-it*2)},tripDistance=6.25,tripNetAh=2.8,tripKmPerAh=2.23,tripNetKwh=.219,tripReturnedAh=.23,
            recentRange=181.0,ratedCapacity=135.0,rawSoc=76,rawRemaining=102.6,dashSoc=75.4,dashRemaining=101.8,dashConfidence="参考",
            averageCellV=3.92,chargeMos=1,dischargeMos=1,
            surfaceTrip=SurfaceTripSummary(true,6.25,900.0,3.03,2.8,2.23,.219,.23,35.0,25.0,68.0,elapsedSeconds=1000.0,movingSeconds=900.0,regenWh=15.0,regenRate=6.4),
            historyViews=SurfaceHistoryViews(SurfacePeriod(2,20.0,9.0,750.0,37.5,1800.0,false),SurfacePeriod(12,101.0,46.0,3650.0,36.1,9000.0,true),
                (1..7).map{"12-"+(20+it) to (32.0+it)},SurfaceCycle(1766818800000,40.5,18.3,1460.0,4,false,0.2,18.5)))
        val snapshot=when(scene){
            1->base.copy(speed=78.0,power=options.powerLimit*.85,current=options.powerLimit*.85*1000/78.4)
            2->base.copy(soc=9,rawSoc=9,remaining=12.1,range=18.0,dynamicRange=18.0,energyKwh=.78,state="warning")
            3->base.copy(power=-1.28,current=-16.3)
            4->base.copy(speed=null,power=null,current=null,voltage=null,soc=null,rawSoc=null,range=null,dynamicRange=null,delta=null,temp=null,state="waiting")
            5->base.copy(speed=72.0,speedEstimated=true)
            6->base.copy(speed=null)
            7->base.copy(speed=0.0,power=-2.5,current=-31.9,gtChargeSession=true,gtExternalCharge=true)
            9->base.copy(speed=0.0,power=0.0,current=0.0)
            8->base.copy(state="protection",protectionBits=1L shl 8,temp=75,delta=140,tempReminder=true)
            else->base
        }
        val hits=mutableListOf<SurfaceFieldHit>()
        val selected=if(wide)view else SurfaceView.POINTER
        val displaySnapshot=if(view==SurfaceView.BATTERY_CELLS) snapshot.copy(cells=List(20){3919+it%7},speed=0.0) else snapshot
        SurfaceDashboardRenderer().draw(Canvas(full),vp.body,wide,SurfaceFrame(displaySnapshot,displaySnapshot.speed,displaySnapshot.power),day,options,wallpaper,
            page=selected.page,dpi=vp.dpi,pagesEnabled=wide,nativeTabs=vp.nativeTabs,topBand=vp.statusBand,criticalBounds=vp.safe,history=samples,now=now,fieldHit={hits+=it},view=selected,animation=animation)
        val crop=vp.crop
        val result=Bitmap.createBitmap(full,crop.left,crop.top,crop.width,crop.height)
        if(result!==full)full.recycle()
        return Result(result,hits.map{h->h.copy(rect=ProbeRect(h.rect.left-crop.left,h.rect.top-crop.top,h.rect.right-crop.left,h.rect.bottom-crop.top))})
    }
}


