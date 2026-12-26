package com.sockc.motodash

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** Private local ledger, one user confirmation per stable raw charge-session ID. */
object ChargeBills{
    const val FILE="motodash_charge_bills"
    val state=MutableStateFlow<Map<String,ChargeBill>>(emptyMap())
    private fun prefs(c:Context)=c.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    fun validKey(id:String)=Regex("[0-9a-fA-F-]{36}").matches(id)
    @Synchronized fun load(c:Context){
        state.value=prefs(c).all.mapNotNull{(k,v)->if(validKey(k)&&v is String)runCatching{k to ChargeBill.decode(v)}.getOrNull()else null}.toMap()
    }
    @Synchronized fun save(c:Context,id:String,bill:ChargeBill?):Boolean{
        if(!validKey(id))return false
        val edit=prefs(c).edit()
        if(bill==null)edit.remove(id)else edit.putString(id,bill.encode())
        if(!edit.commit())return false
        load(c);return true
    }
}
