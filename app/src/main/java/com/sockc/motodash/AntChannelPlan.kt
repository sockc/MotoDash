package com.sockc.motodash

/** Bounded candidate ANT FFE0 routes, built only from advertised properties.
 * Multi-channel mapping is an experimental inference, not a confirmed firmware specification.
 */
data class AntGattFeature(val id:Int,val properties:Int,val hasCcc:Boolean){
    val canWrite get()=properties and 0x0c!=0
    val canNotify get()=hasCcc&&properties and 0x30!=0
}
data class AntRoute(val tx:Int,val rx:Int,val profile:AntLinkProfile){
    private fun hex(id:Int)=id.toString(16).uppercase()
    val key get()="${hex(tx)}>${hex(rx)}:${profile.noResponse}:${profile.full}"
    val label get()="${hex(tx)}→${hex(rx)} / ${profile.label}"
}
object AntChannelPlan{
    fun routes(features:List<AntGattFeature>,preferred:String?=null):List<AntRoute>{
        val byId=features.associateBy{it.id}
        val pairs=listOf(0xfff1 to 0xfff2,0xfff3 to 0xfff4,0xfff5 to 0xfff6,0xffe1 to 0xffe1,0xfff2 to 0xfff2,0xfff4 to 0xfff4,0xfff6 to 0xfff6)
        val options=pairs.mapNotNull{(tx,rx)->
            val a=byId[tx]?:return@mapNotNull null
            val b=byId[rx]?:return@mapNotNull null
            if(!a.canWrite||!b.canNotify)return@mapNotNull null
            val profiles=AntLinkProfile.options(a.properties and 4!=0,a.properties and 8!=0)
            if(profiles.isEmpty())null else profiles.map{AntRoute(tx,rx,it)}
        }
        // Try each plausible channel before repeating it with a different wire mode.
        val interleaved=(0..3).flatMap{i->options.mapNotNull{it.getOrNull(i)}}.distinctBy{it.key}
        val saved=interleaved.firstOrNull{it.key==preferred}
        return if(saved==null)interleaved else listOf(saved)+interleaved.filter{it!=saved}
    }
}
