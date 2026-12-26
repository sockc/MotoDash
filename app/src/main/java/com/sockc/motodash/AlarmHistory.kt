package com.sockc.motodash

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class AlarmEvent(val pack:String,val at:Long,val kind:Reminder,val measured:Int,val threshold:Int){
    companion object{
        fun from(pack:String,at:Long,kind:Reminder,b:Battery,p:RidePreferences):AlarmEvent{
            val measured=when(kind){
                Reminder.DELTA->b.delta
                Reminder.TEMP->(b.temperatures+listOf(b.mos,b.balanceTemp)).maxOrNull()?:b.mos
                Reminder.SOC->b.soc
            }
            val threshold=when(kind){Reminder.DELTA->p.deltaMv;Reminder.TEMP->p.temperatureC;Reminder.SOC->p.lowSoc}
            return AlarmEvent(pack,at,kind,measured,threshold)
        }
    }
    val unit get()=when(kind){Reminder.DELTA->"mV";Reminder.TEMP->"°C";Reminder.SOC->"%"}
}
data class AlarmHistoryState(val loaded:Boolean=false,val events:List<AlarmEvent> = emptyList(),val error:String?=null)
object AlarmHistory{
    @Synchronized fun invalidate(){state.value=AlarmHistoryState()}
    val state=MutableStateFlow(AlarmHistoryState())
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences("motodash_alarm_history",Context.MODE_PRIVATE)
    @Synchronized fun load(c:Context){
        if(state.value.loaded)return
        runCatching{
            val a=JSONArray(prefs(c).getString("events","[]"))
            List(a.length()){i->
                val o=a.getJSONObject(i)
                AlarmEvent(o.getString("pack"),o.getLong("at"),Reminder.valueOf(o.getString("kind")),o.getInt("value"),o.getInt("threshold"))
            }
        }.onSuccess{state.value=AlarmHistoryState(true,it)}.onFailure{
            // Preserve unreadable original data; never overwrite it on subsequent alarm.
            state.value=AlarmHistoryState(true,error="报警历史读取失败，原文件保留")
        }
    }
    @Synchronized fun append(c:Context,events:List<AlarmEvent>){
        if(events.isEmpty())return
        load(c)
        val old=state.value
        if(old.error!=null)return
        runCatching{
            val rows=old.events+events
            val a=JSONArray()
            rows.forEach{e->a.put(JSONObject().put("pack",e.pack).put("at",e.at).put("kind",e.kind.name).put("value",e.measured).put("threshold",e.threshold))}
            prefs(c).edit().putString("events",a.toString()).apply()
            rows
        }.onSuccess{state.value=AlarmHistoryState(true,it)}.onFailure{state.value=old.copy(error="报警历史保存失败")}
    }
}

