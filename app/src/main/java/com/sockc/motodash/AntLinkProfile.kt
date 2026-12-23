package com.sockc.motodash

/** Pure compatibility plan. Only modes advertised by the ANT FFE1 characteristic. */
data class AntLinkProfile(val noResponse:Boolean,val full:Boolean){
    val label get()=(if(noResponse)"WRITE_NO_RESPONSE" else "WRITE_DEFAULT")+" / "+(if(full)"F5" else "BE")
    companion object{
        fun options(noResponse:Boolean,write:Boolean):List<AntLinkProfile> = buildList{
            if(noResponse){add(AntLinkProfile(true,false));add(AntLinkProfile(true,true))}
            if(write){add(AntLinkProfile(false,true));add(AntLinkProfile(false,false))}
        }
        fun pick(options:List<AntLinkProfile>,index:Int):AntLinkProfile? =
            if(options.isEmpty())null else options[index.coerceAtLeast(0)%options.size]
    }
}
