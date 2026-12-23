package com.sockc.motodash

/** Explicitly selected channels shown by the user's official ANT App.
 * Never probe the charger channel B or unconfirmed UUID pairs.
 */
enum class AntChannel(val title:String){
    STANDARD("默认通道 FFE1"), A("备用通道 A");
    companion object{fun parse(raw:String?)=entries.firstOrNull{it.name==raw}?:STANDARD}
}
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
    fun routes(features:List<AntGattFeature>,channel:AntChannel,preferred:String?=null):List<AntRoute>{
        val byId=features.associateBy{it.id}
        val (tx,rx)=when(channel){AntChannel.STANDARD->0xffe1 to 0xffe1;AntChannel.A->0xfff3 to 0xfff4}
        val a=byId[tx]?:return emptyList()
        val b=byId[rx]?:return emptyList()
        if(!a.canWrite||!b.canNotify)return emptyList()
        val profiles=AntLinkProfile.options(a.properties and 4!=0,a.properties and 8!=0)
        val options=if(channel==AntChannel.A)profiles.sortedWith(compareBy<AntLinkProfile>{!it.noResponse}.thenBy{!it.full}) else profiles
        val routes=options.map{AntRoute(tx,rx,it)}
        val saved=routes.firstOrNull{it.key==preferred}
        return if(saved==null)routes else listOf(saved)+routes.filter{it!=saved}
    }
}
