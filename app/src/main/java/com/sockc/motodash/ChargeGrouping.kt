package com.sockc.motodash
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** Explicit per-boundary overrides, not destructive edits to raw sessions. */
object ChargeGrouping{
    const val FILE="motodash_charge_grouping"
    val state=MutableStateFlow<Map<String,ChargeLink>>(emptyMap())
    private fun prefs(c:Context)=c.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    @Synchronized fun load(c:Context){
        state.value=prefs(c).all.mapNotNull{(k,v)->if(ChargeBills.validKey(k)&&v is String)runCatching{k to ChargeLink.decode(v)}.getOrNull()else null}.toMap()
    }
    @Synchronized fun save(c:Context,left:SessionRecord,right:SessionRecord,join:Boolean?):Boolean{
        if(!ChargeBills.validKey(left.id)||!ChargeBills.validKey(right.id)||left.id==right.id||!ChargeContinuity.adjacent(left,right))return false
        if(join==true&&right.id in ChargeBills.state.value)return false
        val edit=prefs(c).edit()
        if(join==null)edit.remove(right.id)else edit.putString(right.id,ChargeLink(left.id,join).encode())
        if(!edit.commit())return false
        load(c);return true
    }
}
