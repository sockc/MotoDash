package com.sockc.motodash

import kotlin.math.abs

/** NIU FX field confirmed against the original instrument at 0–25 km/h; higher values remain experimental. */
object NiuSpeedCandidate {
    const val SERVICE="8ec94e30-f315-4f60-9fb8-838830daea52"
    const val CHARACTERISTIC="8ec94e31-f315-4f60-9fb8-838830daea52"
    enum class Kind{OTHER,INVALID,CANDIDATE}
    data class Result(val kind:Kind,val kmh:Int?=null)
    fun matches(service:String,characteristic:String)=service.equals(SERVICE,true)&&characteristic.equals(CHARACTERISTIC,true)
    fun decode(service:String,characteristic:String,data:ByteArray):Result{
        if(!matches(service,characteristic))return Result(Kind.OTHER)
        fun u(i:Int)=data[i].toInt() and 255
        if(data.size<8)return Result(Kind.OTHER)
        if(u(4)!=0x02||u(5)!=0x43||u(6)!=0x33||u(7)!=0x35)return Result(Kind.OTHER)
        if(data.size!=11||u(0)!=0x5a||u(1)!=0xa5||u(2)!=0||u(3)!=7||u(10)!=0x96)return Result(Kind.INVALID)
        val checksum=(0..8).sumOf{u(it)} and 255
        val speed=u(8)-0x33
        if(checksum!=u(9)||speed !in 0..160)return Result(Kind.INVALID)
        return Result(Kind.CANDIDATE,speed)
    }
}
data class CandidateSpeedStats(
    val valid:Long=0,val rejected:Long=0,val other:Long=0,val zero:Long=0,
    val latest:Int?=null,val latestAt:Long=0,val max:Int?=null,
    val pairs:Long=0,val sumAbs:Double=0.0,val sumSigned:Double=0.0,
    val latestReference:Double?=null,val latestReferenceAge:Long?=null,
    val intervalCount:Long=0,val intervalTotal:Long=0,val lastInterval:Long?=null
){
    fun fresh(now:Long)=latest?.takeIf{latestAt>0&&now-latestAt in 0..2999}
    val mae get()=if(pairs>0)sumAbs/pairs else null
    val bias get()=if(pairs>0)sumSigned/pairs else null
    val meanInterval get()=if(intervalCount>0)intervalTotal.toDouble()/intervalCount else null
    fun step(result:NiuSpeedCandidate.Result,at:Long,gps:Double?,age:Long?):CandidateSpeedStats{
        return when(result.kind){
            NiuSpeedCandidate.Kind.OTHER->copy(other=other+1)
            NiuSpeedCandidate.Kind.INVALID->copy(rejected=rejected+1)
            NiuSpeedCandidate.Kind.CANDIDATE->{
                val v=result.kmh?:return this
                val ref=gps?.takeIf{it.isFinite()&&it>=0&&age!=null&&age in 0..1500}
                val delta=ref?.let{v-it}
                val interval=(at-latestAt).takeIf{latestAt>0&&it in 1..3000}
                copy(valid=valid+1,zero=zero+if(v==0)1 else 0,latest=v,latestAt=at,max=maxOf(max?:v,v),
                    pairs=pairs+if(ref!=null)1 else 0,sumAbs=sumAbs+(delta?.let{abs(it)}?:0.0),sumSigned=sumSigned+(delta?:0.0),
                    latestReference=ref,latestReferenceAge=age.takeIf{ref!=null},
                    intervalCount=intervalCount+if(interval!=null)1 else 0,intervalTotal=intervalTotal+(interval?:0L),lastInterval=interval)
            }
        }
    }
    fun clearLive()=copy(latest=null,latestAt=0,latestReference=null,latestReferenceAge=null,lastInterval=null)
}

