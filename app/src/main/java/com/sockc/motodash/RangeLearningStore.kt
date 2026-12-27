package com.sockc.motodash

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow

/** Independent app-private derived model, keyed by battery and verified speed source. */
object RangeLearningStore{
    data class State(val pack:String?=null,val source:SpeedSource=SpeedSource.GPS,val profile:RangeProfile=RangeProfile(),val profiles:Map<SpeedSource,RangeProfile> = emptyMap())
    val state=MutableStateFlow(State())
    private var previous:EnergySample?=null
    private var dirty=false
    private var lastWrite=0L
    private var offlinePack:String?=null
    private var offlineProfiles:Map<SpeedSource,RangeProfile> = emptyMap()
    @Synchronized fun invalidate(){offlinePack=null;offlineProfiles=emptyMap();previous=null;dirty=false;lastWrite=0;state.value=State()}
    private fun key(pack:String,source:SpeedSource)="range4_"+pack+"_"+source.name
    private fun prefs(c:Context)=c.getSharedPreferences("range_learning",Context.MODE_PRIVATE)
    private fun read(c:Context,pack:String,source:SpeedSource):RangeProfile=runCatching{
        val json=JSONObject(prefs(c).getString(key(pack,source),"{}")?:"{}")
        val bins=mutableMapOf<Int,SpeedBin>()
        val b=json.optJSONArray("bins")?:JSONArray()
        for(i in 0 until b.length()){val a=b.getJSONArray(i);val s=a.getInt(0);val km=a.getDouble(1);val wh=a.getDouble(2);val wall=a.getLong(3)
            if(s in 10..120&&s%10==0&&km.isFinite()&&km>=0&&wh.isFinite()&&wall>0)bins[s]=SpeedBin(km,wh,wall,a.optDouble(4,0.0).takeIf{it.isFinite()&&it>=0}?:0.0)}
        val recent=mutableListOf<EnergySlice>();val r=json.optJSONArray("recent")?:JSONArray()
        for(i in 0 until minOf(r.length(),1000)){val a=r.getJSONArray(i);val km=a.getDouble(0);val wh=a.getDouble(1)
            if(km.isFinite()&&km>0&&km<=0.25&&wh.isFinite())recent+=EnergySlice(km,wh)}
        RangeProfile(bins,recent.takeIf{it.sumOf{r->r.km}<=10.00001}?:emptyList())
    }.getOrDefault(RangeProfile())
    @Synchronized fun flush(c:Context){
        val s=state.value;val pack=s.pack?:return
        if(!dirty)return
        val b=JSONArray();s.profile.bins.forEach{(n,v)->b.put(JSONArray().put(n).put(v.km).put(v.wh).put(v.wall).put(v.observedKm))}
        val r=JSONArray();s.profile.recent.forEach{r.put(JSONArray().put(it.km).put(it.wh))}
        prefs(c).edit().putString(key(pack,s.source),JSONObject().put("bins",b).put("recent",r).toString()).apply()
        dirty=false
    }
    @Synchronized fun select(c:Context,pack:String?,source:SpeedSource){
        if(state.value.pack==pack&&state.value.source==source)return
        flush(c);previous=null
        val profiles=if(pack==state.value.pack)state.value.profiles+(state.value.source to state.value.profile)
            else if(pack!=null)SpeedSource.entries.associateWith{read(c,pack,it)}else emptyMap()
        offlinePack=null
        state.value=State(pack,source,profiles[source]?:RangeProfile(),profiles)
    }
    /** Merge independent verified sources; recent window comes from the current or most recently updated source.
     * Legacy bins remain valid observations; no retrospective duplication of stored samples. */
    @Synchronized fun prediction(c:Context,pack:String?,wall:Long):RangeProfile?{
        if(pack==null)return null
        val s=state.value
        val profiles=if(s.pack==pack)s.profiles+(s.source to s.profile)else{
            if(offlinePack!=pack){offlineProfiles=SpeedSource.entries.associateWith{read(c,pack,it)};offlinePack=pack}
            offlineProfiles
        }
        val recent=if(s.pack==pack&&s.profile.recent.isNotEmpty())s.profile.recent else profiles.values.filter{it.recent.isNotEmpty()}
            .maxByOrNull{p->p.bins.values.maxOfOrNull{it.wall}?:0L}?.recent.orEmpty()
        return DynamicRange.merge(profiles.values,recent,wall)
    }
    @Synchronized fun step(c:Context,sample:EnergySample?,wall:Long){
        if(sample==null){previous=null;flush(c);return}
        select(c,sample.pack,sample.source)
        if(previous?.at==sample.at)return
        val segments=RangeSegments.slices(previous,sample,includeIdle=true);previous=sample
        if(segments.isNotEmpty()){
            val profile=segments.fold(state.value.profile){p,(slice,bin)->p.add(slice,bin,wall)}
            state.value=state.value.copy(profile=profile)
            dirty=true
            if(sample.at-lastWrite>=15000L){flush(c);lastWrite=sample.at}
        }
    }
}

