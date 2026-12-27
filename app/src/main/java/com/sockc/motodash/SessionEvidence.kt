package com.sockc.motodash

/** Measured, same-source adjacent intervals only. This never changes range learning. */
data class RideBin(val km:Double=0.0,val seconds:Double=0.0,val outWh:Double=0.0,val inWh:Double=0.0,
    val outAh:Double=0.0,val inAh:Double=0.0,val count:Long=0){
    operator fun plus(b:RideBin)=RideBin(km+b.km,seconds+b.seconds,outWh+b.outWh,inWh+b.inWh,outAh+b.outAh,inAh+b.inAh,count+b.count)
    val netWh get()=outWh-inWh
    val netAh get()=outAh-inAh
    val whKm get()=if(km>0&&netWh>0)netWh/km else null
    val kmAh get()=if(km>0&&netAh>0)km/netAh else null
    val watts get()=if(seconds>0)netWh*3600/seconds else null
    val rankable get()=km>=1&&seconds>=60&&count>=30&&whKm!=null
}
data class RouteFix(val at:Long,val latitude:Double,val longitude:Double)
data class RouteDot(val at:Long,val latitude:Double,val longitude:Double,val km:Double,val netWh:Double,val gap:Boolean)
data class SessionEvidence(
    val bins:Map<Int,RideBin> = emptyMap(),val outW:Double=0.0,val inW:Double=0.0,val outA:Double=0.0,val inA:Double=0.0,
    val minV:Double?=null,val firstAh:Double?=null,val lastAh:Double?=null,
    val sources:Set<String> = emptySet(),val sourceSwitches:Int=0,val lastSource:String?=null,val socJumps:Int=0,
    val route:List<RouteDot> = emptyList(),val routeTruncated:Boolean=false,val routeBroken:Boolean=false,
    val firstV:Double?=null,val lastV:Double?=null,val firstChargeSeconds:Long?=null,val lastChargeSeconds:Long?=null,val chargeProof:ChargeProof?=null
){
    fun sample(s:SessionSample,previous:SessionSample?,km:Double,netWh:Double,routeGap:Boolean=false):SessionEvidence{
        val source=s.speedSource?.name?.takeIf{s.speed!=null}
        val volt=s.voltage?.takeIf{it.isFinite()&&it>0}
        val next=copy(outW=maxOf(outW,s.power),inW=maxOf(inW,-s.power),outA=maxOf(outA,s.current),inA=maxOf(inA,-s.current),
            minV=if(volt==null)minV else minV?.let{minOf(it,volt)}?:volt,
            lastAh=s.remaining?.takeIf{it.isFinite()&&it>=0},lastV=volt,
            lastChargeSeconds=s.chargeCounterSeconds?.takeIf{lastChargeSeconds!=null&&it>=lastChargeSeconds},sources=if(source==null)sources else sources+source,
            sourceSwitches=sourceSwitches+if(source!=null&&lastSource!=null&&source!=lastSource)1 else 0,lastSource=source?:lastSource,
            socJumps=socJumps+if(previous!=null&&kotlin.math.abs(s.soc-previous.soc)>2)1 else 0,
            routeBroken=routeBroken||routeGap||s.fix==null)
        val fix=s.fix?:return next
        if(fix.at<=0||!fix.latitude.isFinite()||fix.latitude !in -90.0..90.0||!fix.longitude.isFinite()||fix.longitude !in -180.0..180.0)return next
        val last=route.lastOrNull()
        if(last!=null&&(fix.at<=last.at||fix.at-last.at<10000))return next
        if(route.size>=1024)return next.copy(routeTruncated=true)
        return next.copy(route=route+RouteDot(fix.at,fix.latitude,fix.longitude,km,netWh,last==null||next.routeBroken||fix.at-last.at>30000),routeBroken=false)
    }
    fun interval(a:SessionSample,b:SessionSample,dt:Double,km:Double,outWh:Double,inWh:Double,outAh:Double,inAh:Double):SessionEvidence{
        val x=a.speed?:return this;val y=b.speed?:return this
        if(a.speedSource==null||a.speedSource!=b.speedSource||x !in 5.0..215.0||y !in 5.0..215.0||
            kotlin.math.abs(x-y)>5||dt !in 0.001..2.5||km<=0)return this
        val i=(x/10).toInt()
        if(i!=(y/10).toInt())return this
        return copy(bins=bins+(i to ((bins[i]?:RideBin())+RideBin(km,dt,outWh,inWh,outAh,inAh,1))))
    }
    fun merge(b:SessionEvidence):SessionEvidence=copy(
        outW=maxOf(outW,b.outW),inW=maxOf(inW,b.inW),outA=maxOf(outA,b.outA),inA=maxOf(inA,b.inA),
        minV=listOfNotNull(minV,b.minV).minOrNull(),lastAh=b.lastAh,sources=sources+b.sources,sourceSwitches=sourceSwitches+b.sourceSwitches,
        socJumps=socJumps+b.socJumps,lastV=b.lastV,lastChargeSeconds=b.lastChargeSeconds?.takeIf{lastChargeSeconds!=null&&b.firstChargeSeconds!=null&&b.firstChargeSeconds>=lastChargeSeconds},route=emptyList(),routeTruncated=false,routeBroken=true)
    companion object{
        fun start(s:SessionSample)=SessionEvidence(firstAh=s.remaining?.takeIf{it.isFinite()&&it>=0},firstV=s.voltage?.takeIf{it.isFinite()&&it>0},firstChargeSeconds=s.chargeCounterSeconds?.takeIf{it>=0},lastChargeSeconds=s.chargeCounterSeconds?.takeIf{it>=0}).sample(s,null,0.0,0.0)
        fun bins(rows:List<SessionRecord>):Map<Int,RideBin>{
            val out=sortedMapOf<Int,RideBin>()
            rows.filter{it.kind==SessionKind.RIDE}.forEach{r->r.evidence?.bins?.forEach{(i,b)->out[i]=(out[i]?:RideBin())+b}}
            return out
        }
    }
}

/** Compact versioned text, strict parser also used by backup import. No Android dependency. */
object EvidenceCodec{
    private fun d(v:Double?)=v?.toString()?:""
    fun encode(e:SessionEvidence):String=(listOf(if(e.chargeProof==null)"2" else "3",
        listOf(d(e.outW),d(e.inW),d(e.outA),d(e.inA),d(e.minV),d(e.firstAh),d(e.lastAh),e.sourceSwitches,e.socJumps,e.sources.sorted().joinToString("+"),e.lastSource?:"",if(e.routeTruncated)1 else 0,d(e.firstV),d(e.lastV),e.firstChargeSeconds?.toString()?:"",e.lastChargeSeconds?.toString()?:"").joinToString(","),
        e.bins.toSortedMap().entries.joinToString(";"){(i,b)->listOf(i,b.km,b.seconds,b.outWh,b.inWh,b.outAh,b.inAh,b.count).joinToString(",")},
        e.route.joinToString(";"){p->listOf(p.at,p.latitude,p.longitude,p.km,p.netWh,if(p.gap)1 else 0).joinToString(",")})+listOfNotNull(e.chargeProof?.let{p->listOf(p.phase.name,p.pausedSeconds,p.offlineSeconds,p.gaps,p.recoveredAh,p.referenceAh,p.gapChargeSeconds,p.unknownGaps,if(p.inferred)1 else 0).joinToString(",")})).joinToString("|")
    fun decode(s:String):SessionEvidence{
        require(s.length<=200000)
        val parts=s.split("|");require(parts[0] in listOf("1","2","3")&&parts.size==if(parts[0]=="3")5 else 4)
        fun num(v:String)=v.toDouble().also{require(it.isFinite())}
        fun positive(v:String)=num(v).also{require(it>=0)}
        fun optional(v:String)=v.takeIf{it.isNotEmpty()}?.let(::positive)
        val a=parts[1].split(",");require(a.size==if(parts[0]=="1")12 else 16)
        val sources=a[9].split("+").filter{it.isNotEmpty()}.toSet()
        require(sources.all{it in setOf("GPS","FUSED","VEHICLE")})
        require(a[10].isEmpty()||a[10] in sources)
        val bins=linkedMapOf<Int,RideBin>()
        if(parts[2].isNotEmpty())parts[2].split(";").forEach{line->
            val p=line.split(",");require(p.size==8);val i=p[0].toInt();require(i in 0..21&&i !in bins)
            bins[i]=RideBin(positive(p[1]),positive(p[2]),positive(p[3]),positive(p[4]),positive(p[5]),positive(p[6]),p[7].toLong().also{require(it>=0)})
        }
        val route=if(parts[3].isEmpty())emptyList() else parts[3].split(";").map{line->
            val p=line.split(",");require(p.size==6&&p[5] in setOf("0","1"))
            RouteDot(p[0].toLong().also{require(it>0)},num(p[1]).also{require(it in -90.0..90.0)},num(p[2]).also{require(it in -180.0..180.0)},positive(p[3]),num(p[4]),p[5]=="1")
        }
        require(route.size<=1024&&route.zipWithNext().all{(x,y)->y.at>x.at&&y.km>=x.km}&&a[11] in setOf("0","1"))
        return SessionEvidence(bins,positive(a[0]),positive(a[1]),positive(a[2]),positive(a[3]),optional(a[4]),optional(a[5]),optional(a[6]),sources,
            a[7].toInt().also{require(it>=0)},a[10].takeIf{it.isNotEmpty()},a[8].toInt().also{require(it>=0)},route,a[11]=="1",firstV=a.getOrNull(12)?.let(::optional),lastV=a.getOrNull(13)?.let(::optional),firstChargeSeconds=a.getOrNull(14)?.takeIf{it.isNotEmpty()}?.toLong()?.also{require(it>=0)},lastChargeSeconds=a.getOrNull(15)?.takeIf{it.isNotEmpty()}?.toLong()?.also{require(it>=0)},chargeProof=parts.getOrNull(4)?.split(",")?.let{p->
                require(p.size==9&&p[8] in setOf("0","1"))
                val gaps=p[3].toInt().also{require(it>=0)}
                ChargeProof(ChargePhase.valueOf(p[0]),positive(p[1]),positive(p[2]),gaps,positive(p[4]),positive(p[5]),p[6].toLong().also{require(it>=0)},p[7].toInt().also{require(it in 0..gaps)},p[8]=="1")
            })
    }
}
