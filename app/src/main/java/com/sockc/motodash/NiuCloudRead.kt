package com.sockc.motodash

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.net.URI
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Display-only scope. Legacy witness is a binding fingerprint, NOT an asset ID.
 * Actual assets require the exact current installation ID and matching monitored pack. */
internal data class NiuCloudScope(val key:String,val witness:String,val vehicle:AssetId?,val battery:AssetId?,val controlKey:String=key){
    companion object{
        fun resolve(c:Context,catalog:AssetCatalog?,pack:String?):NiuCloudScope?{
            if(AssetCaptureRuntime.ENABLED||AssetRuntimeCutover.usesAssetPaths){
                val a=catalog?:return null
                val v=a.selection.vehicle?:return null
                val b=a.selection.monitoredBattery?:return null
                val i=a.installed(v)?.takeIf{it.battery==b}?:return null
                if(a.vehicles.none{it.id==v&&it.archivedAt==null}||a.batteries.none{it.id==b&&it.archivedAt==null})return null
                return NiuCloudScope(v.value,i.id.value+"|"+b.value,v,b)
            }
            return legacy(c,pack)
        }
        fun legacy(c:Context,pack:String?):NiuCloudScope?{
            val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
            val vehicle=p.getString(VehicleProbeService.SAVED_ADDRESS,null)?.takeIf{it.isNotBlank()}?:return null
            val saved=p.getString("address",null)?.takeIf{it.isNotBlank()}?.let(SessionStore::pack)?:return null
            val battery=pack?.takeIf{it==saved}?:return null
            return NiuCloudScope("legacy",digest("cloud-legacy-v1|"+vehicle+"|"+battery),null,null,digest("cloud-control-vehicle|"+vehicle))
        }
        /** Uses the already installed, immutable capture projection; no DB query or mutation. */
        fun current(c:Context,d:Dashboard):NiuCloudScope?{
            val asset=AssetCaptureRuntime.ENABLED||AssetRuntimeCutover.usesAssetPaths
            val catalog=if(asset){AssetProjectionCache.current()?.catalog?:return null}else null
            val pack=if(asset)UnifiedEnergy.pack(d)else d.pack?:d.chosen?.let(SessionStore::pack)
            return resolve(c,catalog,pack)
        }
        private fun digest(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
    }
}
internal object NiuCloudPolicy {
    fun blocks(d:Dashboard,live:Boolean,target:Boolean=false):Boolean{
        if(live)return true
        // Explicit transport state distinguishes browsing/scanning/permanent refusal
        // from an admitted connection, subscription, data-ready or recovery attempt.
        // A saved connection target alone is not a live transport.
        if(d.bmsLink!=BmsLinkState.UNSPECIFIED)return d.bmsLink.blocksCloud
        // Old/default fixtures and launches before a transport state is published
        // retain the previous conservative admission gate.
        if(target)return true
        if(!d.active)return false
        if(d.status.contains("离车休眠"))return false
        return true
    }
    fun validEndpoint(text:String):String?=runCatching{
        val u=URI(text.trim())
        require(u.scheme=="https"&&!u.host.isNullOrBlank()&&u.userInfo==null&&u.query==null&&u.fragment==null&&(u.path.isNullOrEmpty()||u.path=="/"))
        require(u.port==-1||u.port in 1..65535)
        u.resolve("/motodash/v1/status").toASCIIString()
    }.getOrNull()
    fun validToken(s:String)=s.matches(Regex("[A-Za-z0-9_-]{32,128}"))
    fun interval(seconds:Int)=seconds.coerceIn(60,1800)
    fun delaySeconds(failures:Int,retry:Int?)=maxOf(listOf(30,60,120,240,300,600,1800,3600)[(failures-1).coerceIn(0,7)],retry?.coerceIn(15,3600)?:0)
    fun accepts(expected:String,actual:String,admitted:Boolean)=admitted&&expected==actual
    fun pendingDelaySeconds(retry:Int?,count:Int):Int=maxOf(retry?.coerceIn(1,300)?:5, (count.coerceIn(0,5)-1).coerceAtLeast(0)*5).coerceIn(1,300)
    fun pendingResponse(code:Int,error:String?)=code==202||code==503&&error=="refresh_pending"
    fun retryAfter(value:String?,wall:Long):Int?{
        val raw=value?.trim()?.takeIf{it.isNotEmpty()}?:return null
        val seconds=raw.toLongOrNull()?.takeIf{it>=0} ?: runCatching{
            val date=java.time.ZonedDateTime.parse(raw,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            ((date-wall).coerceAtLeast(0L)+999L)/1000L
        }.getOrNull()?:return null
        return seconds.coerceAtMost(3600L).toInt()
    }
    /** Remaining per-binding hold across an app restart. Never persist elapsedRealtime
     * itself; a wall-clock rollback cannot lengthen the original bounded hold. */
    fun restoredDelayMs(savedWall:Long?,delay:Long?,nowWall:Long):Long{
        val duration=delay?.coerceIn(0L,3_600_000L)?:return 0L
        val saved=savedWall?.takeIf{it>0}?:return 0L
        val passed=if(nowWall>=saved)nowWall-saved else 0L
        return (duration-passed.coerceAtMost(duration)).coerceAtLeast(0L)
    }
}
internal data class NiuCloudVehicle(val id:String,val model:String,val name:String)
internal object NiuCloudVehicles {
    fun parse(raw:String):List<NiuCloudVehicle>{
        val o=JSONObject(raw);require(o.opt("schema")==1)
        val a=o.getJSONArray("vehicles");require(a.length() in 1..32)
        val list=(0 until a.length()).map{i->
            val v=a.getJSONObject(i);val id=v.getString("vehicle");require(id.matches(Regex("[0-9a-f]{64}")))
            NiuCloudVehicle(id,v.optString("model","").take(120),v.optString("name","").take(120))
        }
        require(list.map{it.id}.distinct().size==list.size);return list
    }
}
internal data class NiuCloudCompartment(val connected:Boolean?,val soc:Int?,val reportedAt:Long?=null)
internal data class NiuCloudRead(val cloudVehicle:String,val model:String,val reportAt:Long?,val queryAt:Long,
    val online:Boolean?,val acc:Boolean?,val locked:Boolean?,val charging:Boolean?,
    val a:NiuCloudCompartment?,val b:NiuCloudCompartment?,val controllerSoc:Int?,val rangeRaw:Double?,val frontRaw:Double?,val rearRaw:Double?,
    val serverCachedAt:Long?=null,val serverCacheHit:Boolean?=null,val serverRefreshing:Boolean?=null,val serverRefreshError:String?=null,
    val clientResponseMs:Long?=null,val responseRetryAfter:Int?=null,
    val mileageTotalRaw:Double?=null,val mileageTodayRaw:Double?=null,val mileageTotalKm:Double?=null,val mileageTodayKm:Double?=null,
    val mileageReportedAt:Long?=null,val mileageProvenance:String?=null,val mileageQueriedAt:Long?=null,
    val lastRideDistanceM:Double?=null,val lastRideDurationSeconds:Long?=null){
    fun compartment(slot:String)=if(slot=="A")a else if(slot=="B")b else null
    fun snapshotSocAt(slot:String)=compartment(slot)?.reportedAt?:reportAt
    // A previously valid cached response may become future-dated after a wall-clock change.
    fun validVehicleReportAt(now:Long):Long?=reportAt?.takeIf{queryAt in 1L..now&&it in 1L..queryAt}
    /** A newer HTTP query can carry an older server snapshot. Compare the
     * independent evidence clocks, never substitute query time for reporting. */
    fun regresses(previous:NiuCloudRead):Boolean{
        fun older(next:Long?,prior:Long?)=next!=null&&prior!=null&&next<prior
        return queryAt<previous.queryAt||older(reportAt,previous.reportAt)||
            older(a?.reportedAt,previous.a?.reportedAt)||older(b?.reportedAt,previous.b?.reportedAt)||
            older(mileageReportedAt,previous.mileageReportedAt)||older(mileageQueriedAt,previous.mileageQueriedAt)
    }
    val upstreamDegraded get()=serverRefreshError in setOf("upstream_retry","upstream_unavailable")
    val vehicleEvidenceUncertain get()=serverRefreshing==true||serverRefreshError!=null
    fun encode():JSONObject{
        fun slot(x:NiuCloudCompartment?)=x?.let{JSONObject().put("connected",it.connected?:JSONObject.NULL).put("soc",it.soc?:JSONObject.NULL).put("reportedAt",it.reportedAt?:JSONObject.NULL)}?:JSONObject.NULL
        return JSONObject().put("schema",1).put("vehicle",cloudVehicle).put("model",model).put("vehicleReportedAt",reportAt?:JSONObject.NULL)
            .put("queriedAt",queryAt).put("online",online?:JSONObject.NULL).put("acc",acc?:JSONObject.NULL).put("locked",locked?:JSONObject.NULL).put("charging",charging?:JSONObject.NULL)
            .put("batteries",JSONObject().put("A",slot(a)).put("B",slot(b))).put("controllerSoc",controllerSoc?:JSONObject.NULL)
            .put("rangeRaw",rangeRaw?:JSONObject.NULL).put("frontPressureRaw",frontRaw?:JSONObject.NULL).put("rearPressureRaw",rearRaw?:JSONObject.NULL)
            .put("mileageTotalRaw",mileageTotalRaw?:JSONObject.NULL).put("mileageTodayRaw",mileageTodayRaw?:JSONObject.NULL)
            .put("mileageTotalKm",mileageTotalKm?:JSONObject.NULL).put("mileageTodayKm",mileageTodayKm?:JSONObject.NULL)
            .put("lastRideDistanceM",lastRideDistanceM?:JSONObject.NULL).put("lastRideDurationSeconds",lastRideDurationSeconds?:JSONObject.NULL)
            .put("mileageQueriedAt",mileageQueriedAt?:JSONObject.NULL).put("mileageReportedAt",mileageReportedAt?:JSONObject.NULL).put("mileageProvenance",mileageProvenance?:JSONObject.NULL)
            .put("cachedAt",serverCachedAt?:JSONObject.NULL).put("cacheHit",serverCacheHit?:JSONObject.NULL).put("refreshing",serverRefreshing?:JSONObject.NULL).put("refreshError",serverRefreshError?:JSONObject.NULL)
    }
    companion object{
        fun parse(raw:String,now:Long):NiuCloudRead{
            val j=JSONObject(raw)
            fun num(o:JSONObject,k:String,lo:Double=0.0,hi:Double=Double.MAX_VALUE)=(o.opt(k) as? Number)?.toDouble()?.takeIf{it.isFinite()&&it in lo..hi}
            fun stamp(k:String)=(j.opt(k) as? Number)?.toLong()?.takeIf{it>0}
            fun flag(o:JSONObject,k:String)=o.opt(k) as? Boolean
            fun pct(o:JSONObject,k:String)=num(o,k,0.0,100.0)?.roundToInt()
            require(j.opt("schema")==1)
            val id=j.getString("vehicle").takeIf{it.matches(Regex("[0-9a-f]{64}"))}?:error("identity")
            val q=stamp("queriedAt")?.takeIf{it<=now}?:error("query time")
            val report=(stamp("vehicleReportedAt")?:stamp("reportedAt"))?.takeIf{it<=q}
            val slots=j.optJSONObject("batteries")
            fun slot(s:String)=slots?.optJSONObject(s)?.let{o->val connected=flag(o,"connected");NiuCloudCompartment(connected,pct(o,"soc").takeIf{connected==true},(o.opt("reportedAt") as? Number)?.toLong()?.takeIf{it in 1..q})}
            return NiuCloudRead(id,j.optString("model","").take(120),report,q,flag(j,"online"),flag(j,"acc"),flag(j,"locked"),flag(j,"charging"),
                slot("A"),slot("B"),pct(j,"controllerSoc"),num(j,"rangeRaw"),num(j,"frontPressureRaw",.000001),num(j,"rearPressureRaw",.000001),
                stamp("cachedAt")?.takeIf{it in q..now},flag(j,"cacheHit"),flag(j,"refreshing"),
                (j.opt("refreshError") as? String)?.takeIf{it in setOf("upstream_unavailable","upstream_retry","refresh_pending","upstream_auth","vehicle_changed")},
                mileageTotalRaw=num(j,"mileageTotalRaw"),mileageTodayRaw=num(j,"mileageTodayRaw"),
                mileageTotalKm=num(j,"mileageTotalKm"),mileageTodayKm=num(j,"mileageTodayKm"),
                mileageReportedAt=stamp("mileageReportedAt")?.takeIf{it<=q},
                mileageProvenance=(j.opt("mileageProvenance") as? String)?.takeIf{it in setOf("ride_stats_raw","vehicle_snapshot")},mileageQueriedAt=stamp("mileageQueriedAt")?.takeIf{it<=now},
                lastRideDistanceM=num(j,"lastRideDistanceM",0.0,1e9),
                lastRideDurationSeconds=num(j,"lastRideDurationSeconds",0.0,31536000.0)?.takeIf{it%1.0==0.0}?.toLong())
        }
    }
}
/** A private encrypted credential, never placed in ConfigBackup, diagnostics or saved UI state. */
internal class NiuCloudBinding(val generation:String,val scope:NiuCloudScope,val endpoint:String,val token:String,
    val cloudVehicle:String,val slot:String,val automatic:Boolean,val interval:Int){
    fun matches(s:NiuCloudScope?)=s!=null&&scope==s
    override fun toString()="NiuCloudBinding(redacted)"
}
/** Portable draft only. Restore never recreates a binding or credential. */
internal object NiuCloudDraft{
    private val keys=Regex("cloud_read_draft_(legacy|[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})")
    fun matches(key:String)=keys.matches(key)
    fun normalized(value:String):String?=runCatching{
        val j=JSONObject(value)
        require(j.keys().asSequence().toSet()==setOf("server","interval","automatic"))
        val server=j.getString("server")
        require(NiuCloudPolicy.validEndpoint(server)!=null)
        val interval=j.getInt("interval");require(interval in 60..1800)
        val auto=j.get("automatic");require(auto is Boolean)
        JSONObject().put("server",server).put("interval",interval).put("automatic",auto).toString()
    }.getOrNull()
    fun read(c:Context,scope:NiuCloudScope):JSONObject?=c.getSharedPreferences("motodash",Context.MODE_PRIVATE).getString("cloud_read_draft_"+scope.key,null)?.let{normalized(it)}?.let(::JSONObject)
    fun save(c:Context,b:NiuCloudBinding){
        val j=JSONObject().put("server",URI(b.endpoint).resolve("/").toString()).put("interval",b.interval).put("automatic",b.automatic).toString()
        c.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit().putString("cloud_read_draft_"+b.scope.key,normalized(j)).apply()
    }
    fun remove(c:Context,s:NiuCloudScope){c.getSharedPreferences("motodash",Context.MODE_PRIVATE).edit().remove("cloud_read_draft_"+s.key).apply()}
}
/** Binding metadata for the read-only diagnostic; never decrypts or exposes the token. */
internal data class NiuCloudMetadata(val generation:String,val scope:NiuCloudScope,val cloud:String,val slot:String,val interval:Int){
    companion object{
        fun from(b:NiuCloudBinding)=NiuCloudMetadata(b.generation,b.scope,b.cloudVehicle,b.slot,b.interval)
    }
    override fun toString()="NiuCloudMetadata(redacted)"
}
internal object NiuCloudStore{
    val revision=MutableStateFlow(0L)
    private const val PREF="niu_cloud_local_v1"
    private const val KEY="motodash_niu_cloud_aes_v1"
    private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(KEY,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    /** Read metadata only; never decrypt or invalidate another vehicle's grant. */
    @Synchronized fun alreadyBound(c:Context,endpoint:String,cloud:String,exclude:String?=null,permitLegacy:Boolean=false):Boolean=prefs(c).all.any{(key,value)->
        key!=exclude&&!(permitLegacy&&key=="legacy")&&value is String&&runCatching{val j=JSONObject(value);AssetCloudIdentity.hash(j.getString("endpoint"),j.getString("cloud"))==AssetCloudIdentity.hash(endpoint,cloud)}.getOrDefault(false)
    }
    @Synchronized fun boundIdentity(c:Context,identity:String,exclude:String?=null,permitLegacy:Boolean=false):Boolean=prefs(c).all.any{(key,value)->
        key!=exclude&&!(permitLegacy&&key=="legacy")&&value is String&&runCatching{val j=JSONObject(value);AssetCloudIdentity.hash(j.getString("endpoint"),j.getString("cloud"))==identity}.getOrDefault(false)
    }
    @Synchronized fun metadata(c:Context,s:NiuCloudScope?):NiuCloudMetadata?{
        if(s==null)return null
        return runCatching{
            val j=JSONObject(prefs(c).getString(s.key,null)?:return null)
            require(j.getString("witness")==s.witness)
            val generation=j.getString("generation").takeIf{it.isNotBlank()&&it.length<=128}?:return null
            val cloud=j.getString("cloud").takeIf{it.matches(Regex("[0-9a-f]{64}"))}?:return null
            val slot=j.getString("slot").takeIf{it in setOf("A","B")}?:return null
            val endpoint=j.getString("endpoint")
            require(NiuCloudPolicy.validEndpoint(URI(endpoint).resolve("/").toString())==endpoint)
            require(j.has("credential")&&j.has("iv"))
            val interval=NiuCloudPolicy.interval(j.getInt("interval"))
            NiuCloudMetadata(generation,s,cloud,slot,interval)
        }.getOrNull()
    }
    @Synchronized fun matches(c:Context,b:NiuCloudBinding):Boolean=runCatching{
        val j=JSONObject(prefs(c).getString(b.scope.key,null)?:return false)
        j.getString("witness")==b.scope.witness&&j.getString("generation")==b.generation&&j.getString("cloud")==b.cloudVehicle&&j.getString("slot")==b.slot&&j.getString("endpoint")==b.endpoint
    }.getOrDefault(false)
    @Synchronized fun <T> ifCurrent(c:Context,b:NiuCloudBinding,write:()->T):T?=if(matches(c,b))write() else null
    @Synchronized fun read(c:Context,s:NiuCloudScope?,invalidateMismatch:()->Boolean={true}):NiuCloudBinding?{
        if(s==null)return null
        return runCatching{
            val j=JSONObject(prefs(c).getString(s.key,null)?:return null)
            if(j.getString("witness")!=s.witness){if(invalidateMismatch()&&prefs(c).edit().remove(s.key).commit()){NiuCloudCache.clear(c,s);revision.value++};return null}
            val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{
                init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(j.getString("iv"),Base64.NO_WRAP)))
                updateAAD((s.key+"|"+s.witness).toByteArray())
            }
            val token=String(cipher.doFinal(Base64.decode(j.getString("credential"),Base64.NO_WRAP)),Charsets.UTF_8)
            val endpoint=j.getString("endpoint")
            require(NiuCloudPolicy.validToken(token)&&NiuCloudPolicy.validEndpoint(URI(endpoint).resolve("/").toString())==endpoint)
            NiuCloudBinding(j.getString("generation"),s,endpoint,token,j.getString("cloud"),j.getString("slot"),j.getBoolean("automatic"),NiuCloudPolicy.interval(j.getInt("interval")))
        }.getOrNull()
    }
    @Synchronized fun save(c:Context,b:NiuCloudBinding):Boolean=runCatching{
        require(NiuCloudPolicy.validToken(b.token))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,key());updateAAD((b.scope.key+"|"+b.scope.witness).toByteArray())}
        val encrypted=Base64.encodeToString(cipher.doFinal(b.token.toByteArray()),Base64.NO_WRAP)
        val j=JSONObject().put("witness",b.scope.witness).put("generation",b.generation).put("endpoint",b.endpoint)
            .put("cloud",b.cloudVehicle).put("slot",b.slot).put("automatic",b.automatic).put("interval",NiuCloudPolicy.interval(b.interval))
            .put("credential",encrypted).put("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP))
        prefs(c).edit().putString(b.scope.key,j.toString()).commit().also{if(it){runCatching{NiuCloudDraft.save(c,b)};revision.value++}}
    }.getOrDefault(false)
    /** UI settings never overwrite a concurrently replaced credential. */
    @Synchronized fun update(c:Context,b:NiuCloudBinding):Boolean=matches(c,b)&&save(c,b)
    @Synchronized fun replace(c:Context,b:NiuCloudBinding,expectedGeneration:String?,admitted:()->Boolean):Boolean{
        if(!admitted())return false
        val current=prefs(c).getString(b.scope.key,null)?.let{runCatching{JSONObject(it)}.getOrNull()}
        val observed=current?.takeIf{it.optString("witness")==b.scope.witness}?.optString("generation")
        if(observed!=expectedGeneration){
            // Explicit verified rebind can recover an unreadable credential; never overwrite a newer usable grant.
            if(expectedGeneration!=null||read(c,b.scope){false}!=null)return false
        }
        if(!admitted())return false
        return save(c,b).also{if(it)NiuCloudCache.clear(c,b.scope)}
    }
    @Synchronized fun removeBinding(c:Context,b:NiuCloudBinding):Boolean{
        if(!matches(c,b))return false
        NiuControlStore.remove(c,b)
        return remove(c,b.scope)
    }
    @Synchronized fun remove(c:Context,s:NiuCloudScope):Boolean=prefs(c).edit().remove(s.key).commit().also{if(it){NiuCloudCache.clear(c,s);NiuCloudDraft.remove(c,s);revision.value++}}
}
internal class NiuCloudFailure(val kind:String,val retry:Int?=null,val pending:Boolean=false,
    val failClosed:Boolean=false,val responseMs:Long?=null):Exception(kind)
private data class NiuCloudHttpReply(val body:String,val responseMs:Long,val retryAfter:Int?)
internal object NiuCloudClient{
    suspend fun fetch(endpoint:String,token:String,vehicle:String):NiuCloudRead{
        require(vehicle.matches(Regex("[0-9a-f]{64}")))
        val reply=read(endpoint,token,endpoint+"/"+vehicle)
        // An explicitly different identity is authoritative rejection, never just a transient parse failure.
        val json=runCatching{JSONObject(reply.body)}.getOrNull()
        val returned=json?.opt("vehicle") as? String
        if(returned!=null&&returned!=vehicle||json?.opt("refreshError")=="vehicle_changed")throw NiuCloudFailure("云端车辆已变化 · 需重新确认",failClosed=true,responseMs=reply.responseMs)
        if(json?.opt("refreshError")=="upstream_auth")throw NiuCloudFailure("认证或授权失效",failClosed=true,responseMs=reply.responseMs)
        return try{NiuCloudRead.parse(reply.body,System.currentTimeMillis()).copy(clientResponseMs=reply.responseMs,responseRetryAfter=reply.retryAfter)}
        catch(_:Exception){throw NiuCloudFailure("响应或时间无效",responseMs=reply.responseMs)}
    }
    suspend fun vehicles(endpoint:String,token:String):List<NiuCloudVehicle>{
        val reply=read(endpoint,token,endpoint.substringBeforeLast("/status")+"/vehicles")
        return try{NiuCloudVehicles.parse(reply.body)}catch(_:Exception){throw NiuCloudFailure("车辆列表无效",responseMs=reply.responseMs)}
    }
    private suspend fun read(endpoint:String,token:String,url:String):NiuCloudHttpReply{
        val start=SystemClock.elapsedRealtime()
        return withTimeoutOrNull(75_000L){fetchBounded(endpoint,token,url,start)}?:throw NiuCloudFailure("请求超时",responseMs=SystemClock.elapsedRealtime()-start)
    }
    private suspend fun fetchBounded(endpoint:String,token:String,url:String,start:Long):NiuCloudHttpReply=suspendCancellableCoroutine{cont->
        val socket=AtomicReference<HttpsURLConnection?>(null)
        val job=CoroutineScope(Dispatchers.IO).launch{
            val result=runCatching{
                require(NiuCloudPolicy.validToken(token)&&NiuCloudPolicy.validEndpoint(URI(endpoint).resolve("/").toString())==endpoint)
                val h=(URL(url).openConnection() as HttpsURLConnection)
                socket.set(h)
                try{
                    if(!cont.isActive)throw CancellationException()
                    h.requestMethod="GET";h.instanceFollowRedirects=false;h.useCaches=false;h.connectTimeout=8000;h.readTimeout=65000
                    h.setRequestProperty("Authorization","Bearer "+token);h.setRequestProperty("Accept","application/json")
                    val code=h.responseCode
                    val retry=NiuCloudPolicy.retryAfter(h.getHeaderField("Retry-After"),System.currentTimeMillis())
                    if(code!=200){
                        // Only the fixed protocol category is consumed. Never display raw server error bodies.
                        val error=runCatching{h.errorStream?.use{input->
                            val buffer=java.io.ByteArrayOutputStream();val chunk=ByteArray(2048)
                            while(true){val n=input.read(chunk);if(n<0)break;require(buffer.size()+n<=16384);buffer.write(chunk,0,n)}
                            JSONObject(buffer.toString("UTF-8")).opt("error") as? String
                        }}.getOrNull()
                        val elapsed=SystemClock.elapsedRealtime()-start
                        val pending=NiuCloudPolicy.pendingResponse(code,error)
                        throw NiuCloudFailure(when{pending->"服务器正在更新";code in setOf(401,403)->"认证或授权失效";code==429->"接口限流/退避";else->"服务器异常"},
                            retry,pending,code in setOf(401,403),elapsed)
                    }
                    val raw=h.inputStream.use{input->
                        val buffer=java.io.ByteArrayOutputStream();val chunk=ByteArray(4096)
                        while(true){val n=input.read(chunk);if(n<0)break;require(buffer.size()+n<=65536);buffer.write(chunk,0,n)}
                        buffer.toString("UTF-8")
                    }
                    NiuCloudHttpReply(raw,SystemClock.elapsedRealtime()-start,retry)
                }finally{socket.set(null);h.disconnect()}
            }
            if(cont.isActive)cont.resumeWith(result.fold({Result.success(it)},{Result.failure(if(it is NiuCloudFailure)it else NiuCloudFailure("网络或 TLS 异常",responseMs=SystemClock.elapsedRealtime()-start))}))
        }
        cont.invokeOnCancellation{socket.getAndSet(null)?.disconnect();job.cancel()}
    }
}
internal data class NiuCloudRuntimeState(val read:NiuCloudRead?=null,val requests:Int=0,val failures:Int=0,val streak:Int=0,
    val lastError:String?=null,val nextElapsed:Long=0,val busy:Boolean=false,val rejected:Int=0,val authPaused:Boolean=false,val ticket:Long=0,
    val bindingRequests:Int=0,val manualRequests:Int=0,val automaticRequests:Int=0,val cached:Boolean=false,val successElapsed:Long?=null,
    val responseMs:Long?=null,val refreshPending:Boolean=false,val pendingCount:Int=0,val coalesced:Int=0,val retryNotBefore:Long?=null){
    val vehicleEvidenceUncertain get()=cached||authPaused||refreshPending||streak>0||lastError!=null||read?.vehicleEvidenceUncertain==true
}
/** Private, display-only cache; binding generation, installation witness, cloud identity and compartment
 * must all match. Never restored by ordinary configuration backup or read by collectors. */
internal object NiuCloudCache {
    private fun prefs(c:Context)=c.getSharedPreferences("niu_cloud_cache_v2",Context.MODE_PRIVATE)
    fun clear(c:Context,s:NiuCloudScope){prefs(c).edit().remove(s.key).commit()}
    fun restore(c:Context,b:NiuCloudBinding,now:Long=System.currentTimeMillis()):NiuCloudRuntimeState?=
        restoreMetadata(c,NiuCloudMetadata.from(b),now)
    /** Diagnostic callers use this same exact witness/generation check without
     * reading or decrypting a credential, and without installing a runtime state. */
    internal fun restoreMetadata(c:Context,b:NiuCloudMetadata,now:Long=System.currentTimeMillis(),
        elapsed:Long=SystemClock.elapsedRealtime()):NiuCloudRuntimeState?=runCatching{
        val j=JSONObject(prefs(c).getString(b.scope.key,null)?:return null)
        require(j.getString("witness")==b.scope.witness&&j.getString("generation")==b.generation&&j.getString("cloud")==b.cloud&&j.getString("slot")==b.slot)
        val paused=j.optBoolean("authPaused",false)
        val r=if(paused)null else j.optJSONObject("read")?.let{NiuCloudRead.parse(it.toString(),now)}
        require(r==null||r.cloudVehicle==b.cloud&&r.serverRefreshError !in setOf("upstream_auth","vehicle_changed"))
        val remaining=NiuCloudPolicy.restoredDelayMs((j.opt("holdSavedAt") as? Number)?.toLong(),(j.opt("holdMs") as? Number)?.toLong(),now)
        val streak=j.optInt("streak").coerceIn(0,1_000_000)
        val pending=j.optBoolean("refreshPending",false)
        // A normal snapshot is immediately due on a new admitted Home open;
        // a server-directed pending/failure/cancel hold is not bypassed by restart.
        NiuCloudRuntimeState(read=r,requests=j.optInt("requests"),failures=j.optInt("failures"),rejected=j.optInt("rejected"),
            bindingRequests=j.optInt("bindingRequests"),manualRequests=j.optInt("manualRequests"),automaticRequests=j.optInt("automaticRequests"),
            coalesced=j.optInt("coalesced"),responseMs=(j.opt("responseMs") as? Number)?.toLong()?.takeIf{it>=0},
            authPaused=paused,lastError=if(paused)"认证或车辆身份需重新核验" else if(streak>0)"上次查询失败 · 等待退避" else null,
            nextElapsed=elapsed+remaining,cached=r!=null,streak=streak,refreshPending=pending,pendingCount=j.optInt("pendingCount").coerceIn(0,1_000_000),
            retryNotBefore=(elapsed+remaining).takeIf{remaining>0})
    }.getOrNull()
    fun save(c:Context,b:NiuCloudBinding,s:NiuCloudRuntimeState){
        val r=s.read
        val elapsed=SystemClock.elapsedRealtime()
        val hold=maxOf(s.retryNotBefore?:0L,if(s.refreshPending||s.streak>0)s.nextElapsed else 0L)
        val holdMs=(hold-elapsed).coerceIn(0L,3_600_000L)
        if(!s.authPaused&&r==null&&holdMs==0L||r!=null&&r.cloudVehicle!=b.cloudVehicle)return
        NiuCloudStore.ifCurrent(c,b){
            val old=prefs(c).getString(b.scope.key,null)?.let{runCatching{JSONObject(it)}.getOrNull()}
            val same=old!=null&&old.optString("generation")==b.generation&&old.optString("witness")==b.scope.witness&&old.optString("cloud")==b.cloudVehicle&&old.optString("slot")==b.slot
            val oldRead=old?.optJSONObject("read").takeIf{same}
            if(same&&!s.authPaused){
                // A slow previous disk write can never revive data after revocation,
                // regress newer evidence or shorten the newer request's server hold.
                if(old?.optBoolean("authPaused",false)==true)return@ifCurrent false
                val oldQuery=oldRead?.optLong("queriedAt",0L)?:0L
                val oldSnapshot=oldRead?.let{runCatching{NiuCloudRead.parse(it.toString(),System.currentTimeMillis())}.getOrNull()}
                if((old?.optInt("requests",0)?:0)>s.requests||r!=null&&(oldQuery>r.queryAt||oldSnapshot?.let(r::regresses)==true))return@ifCurrent false
            }
            val wall=System.currentTimeMillis()
            val j=JSONObject().put("witness",b.scope.witness).put("generation",b.generation).put("cloud",b.cloudVehicle).put("slot",b.slot)
                .put("authPaused",s.authPaused).put("read",if(s.authPaused)JSONObject.NULL else r?.encode()?:oldRead?:JSONObject.NULL)
                .put("requests",s.requests).put("failures",s.failures).put("rejected",s.rejected)
                .put("bindingRequests",s.bindingRequests).put("manualRequests",s.manualRequests).put("automaticRequests",s.automaticRequests)
                .put("coalesced",s.coalesced).put("responseMs",s.responseMs?:JSONObject.NULL)
                .put("holdSavedAt",wall).put("holdMs",holdMs).put("streak",s.streak).put("refreshPending",s.refreshPending).put("pendingCount",s.pendingCount)
            // A tombstone replaces the previous snapshot on authoritative authorization
            // or identity rejection; app restart may not resurrect the old SOC.
            prefs(c).edit().putString(b.scope.key,j.toString()).commit()
        }
    }
}
/** Redacted current-binding status. All fields are bounded numeric/boolean diagnostics;
 * no binding identity, endpoints, secrets, error bodies or control state. */
internal data class NiuCloudDiagnostic(
    val scopeValid:Boolean,val configured:Boolean,val bmsBlocked:Boolean,val runtimeLoaded:Boolean=false,
    val cached:Boolean=false,val busy:Boolean=false,val authPaused:Boolean=false,val refreshPending:Boolean=false,
    val requests:Int=0,val failures:Int=0,val rejected:Int=0,val coalesced:Int=0,val manualRequests:Int=0,val automaticRequests:Int=0,
    val reportAgeMs:Long?=null,val queryAgeMs:Long?=null,val batteryAgeMs:Long?=null,val responseMs:Long?=null,val nextAllowedMs:Long?=null
)
internal object NiuCloudRuntime{
    val states=MutableStateFlow<Map<String,NiuCloudRuntimeState>>(emptyMap())
    private val sequence=java.util.concurrent.atomic.AtomicLong()
    private fun get(b:NiuCloudBinding)=states.value[b.generation]?:NiuCloudRuntimeState()
    private fun update(b:NiuCloudBinding,f:(NiuCloudRuntimeState)->NiuCloudRuntimeState){
        states.update{old->old+(b.generation to f(old[b.generation]?:NiuCloudRuntimeState()))}
    }
    private fun finish(b:NiuCloudBinding,ticket:Long,f:(NiuCloudRuntimeState)->NiuCloudRuntimeState){
        states.update{old->val value=old[b.generation];if(value?.ticket==ticket)old+(b.generation to f(value))else old}
    }
    fun restore(c:Context,b:NiuCloudBinding){
        if(states.value.containsKey(b.generation))return
        val cached=NiuCloudCache.restore(c,b)?:return
        states.update{old->if(b.generation in old)old else old+(b.generation to cached)}
    }
    suspend fun seed(c:Context,b:NiuCloudBinding,r:NiuCloudRead,attempts:Int=1,failures:Int=0){
        if(r.cloudVehicle!=b.cloudVehicle)return
        val now=SystemClock.elapsedRealtime()
        val degraded=r.upstreamDegraded
        val pending=!degraded&&(r.serverRefreshing==true||r.serverRefreshError=="refresh_pending")
        val wait=if(degraded)NiuCloudPolicy.delaySeconds(1,r.responseRetryAfter) else if(pending)NiuCloudPolicy.pendingDelaySeconds(r.responseRetryAfter,1)else b.interval
        update(b){it.copy(read=r,requests=attempts,bindingRequests=attempts,failures=failures+(if(degraded)1 else 0),streak=if(degraded)1 else 0,
            lastError=if(degraded)"上游暂不可用 · 等待退避" else null,nextElapsed=now+wait*1000L,
            successElapsed=now,refreshPending=pending,pendingCount=if(pending)1 else 0,responseMs=r.clientResponseMs,
            retryNotBefore=r.responseRetryAfter?.coerceIn(1,3600)?.let{now+it*1000L})}
        withContext(Dispatchers.IO){NiuCloudCache.save(c,b,get(b))}
    }
    fun clear(b:NiuCloudBinding?){if(b!=null)states.update{it-b.generation}}
    internal fun dueFor(s:NiuCloudRuntimeState,b:NiuCloudBinding,manual:Boolean,now:Long):Long=
        dueForInterval(s,b.interval,manual,now)
    private fun dueForInterval(s:NiuCloudRuntimeState,interval:Int,manual:Boolean,now:Long):Long{
        if(s.authPaused)return Long.MAX_VALUE
        val hold=s.retryNotBefore?:0L
        if(s.refreshPending||s.streak>0)return (maxOf(s.nextElapsed,hold)-now).coerceAtLeast(0L)
        if(manual)return (hold-now).coerceAtLeast(0L)
        val next=s.successElapsed?.let{it+interval*1000L}?:s.nextElapsed
        return (maxOf(next,hold)-now).coerceAtLeast(0L)
    }
    internal fun diagnostic(c:Context,d:Dashboard,now:Long=SystemClock.elapsedRealtime(),wall:Long=System.currentTimeMillis()):NiuCloudDiagnostic{
        val blocked=NiuCloudPolicy.blocks(d,UnifiedEnergy.live(d,UnifiedEnergy.pack(d),now)!=null,MonitorService.hasConnectionTarget.value)
        val scope=NiuCloudScope.current(c,d)?:return NiuCloudDiagnostic(false,false,blocked)
        val meta=NiuCloudStore.metadata(c,scope)?:return NiuCloudDiagnostic(true,false,blocked)
        val live=states.value[meta.generation]
        val value=live?:NiuCloudCache.restoreMetadata(c,meta,wall,now)
        if(NiuCloudStore.metadata(c,scope)!=meta||NiuCloudScope.current(c,d)!=scope)return NiuCloudDiagnostic(false,false,blocked)
        val s=value?:return NiuCloudDiagnostic(true,true,blocked)
        val r=s.read?.takeIf{it.cloudVehicle==meta.cloud&&!s.authPaused}
        fun age(at:Long?)=at?.takeIf{it in 1L..wall}?.let{wall-it}
        return NiuCloudDiagnostic(true,true,blocked,live!=null,s.cached,s.busy,s.authPaused,s.refreshPending,
            s.requests.coerceAtLeast(0),s.failures.coerceAtLeast(0),s.rejected.coerceAtLeast(0),s.coalesced.coerceAtLeast(0),
            s.manualRequests.coerceAtLeast(0),s.automaticRequests.coerceAtLeast(0),age(r?.reportAt),age(r?.queryAt),age(r?.snapshotSocAt(meta.slot)),
            s.responseMs?.takeIf{it>=0},dueForInterval(s,meta.interval,false,now).takeIf{it!=Long.MAX_VALUE})
    }
    fun due(b:NiuCloudBinding,manual:Boolean=false)=dueFor(get(b),b,manual,SystemClock.elapsedRealtime())
    suspend fun awaitIdle(b:NiuCloudBinding){states.first{it[b.generation]?.busy!=true}}
    fun pending(b:NiuCloudBinding)=get(b).refreshPending
    /** Atomic admission: every caller (manual, automatic, details/home) observes one
     * shared request and its StateFlow result, never starts a duplicate transport. */
    private fun reserve(b:NiuCloudBinding,manual:Boolean):Long?{
        while(true){
            val old=states.value;val s=old[b.generation]?:NiuCloudRuntimeState()
            if(s.busy){
                if(states.compareAndSet(old,old+(b.generation to s.copy(coalesced=s.coalesced+1))))return null
                continue
            }
            if(dueFor(s,b,manual,SystemClock.elapsedRealtime())>0)return null
            val ticket=sequence.incrementAndGet()
            val next=s.copy(requests=s.requests+1,busy=true,ticket=ticket,manualRequests=s.manualRequests+(if(manual)1 else 0),automaticRequests=s.automaticRequests+(if(manual)0 else 1))
            if(states.compareAndSet(old,old+(b.generation to next)))return ticket
        }
    }
    private suspend fun invalidate(c:Context,b:NiuCloudBinding,ticket:Long,label:String,duration:Long?,identity:Boolean){
        // Local fail-closed persistence alone, not a background network operation.
        withContext(NonCancellable+Dispatchers.IO){
            if(!NiuCloudStore.matches(c,b)){finish(b,ticket){it.copy(busy=false,rejected=it.rejected+1)};return@withContext}
            finish(b,ticket){it.copy(read=null,cached=false,authPaused=true,busy=false,refreshPending=false,pendingCount=0,lastError=label,
                rejected=it.rejected+(if(identity)1 else 0),failures=it.failures+(if(identity)0 else 1),responseMs=duration)}
            NiuCloudCache.save(c,b,get(b))
        }
    }
    private suspend fun discard(c:Context,b:NiuCloudBinding,ticket:Long){
        // The request may already have reached the server when a screen/transport
        // changes. A small per-binding hold avoids an immediate re-request loop;
        // no late payload is admitted and no unrelated binding is modified.
        finish(b,ticket){s->
            if(!s.busy)s else{
                val now=SystemClock.elapsedRealtime()
                s.copy(busy=false,rejected=s.rejected+1,lastError="迟到或取消回调 · 未采纳",retryNotBefore=maxOf(s.retryNotBefore?:0L,now+15_000L))
            }
        }
        withContext(NonCancellable+Dispatchers.IO){
            val latest=get(b)
            if(latest.ticket==ticket&&NiuCloudStore.matches(c,b))runCatching{NiuCloudCache.save(c,b,latest)}
            Unit
        }
    }
    suspend fun request(c:Context,b:NiuCloudBinding,admitted:()->Boolean,manual:Boolean=false,
        fetcher:suspend ()->NiuCloudRead={NiuCloudClient.fetch(b.endpoint,b.token,b.cloudVehicle)}){
        if(!admitted()||!withContext(Dispatchers.IO){NiuCloudStore.matches(c,b)}||!admitted())return
        val ticket=reserve(b,manual)?:return
        try{
            val r=fetcher()
            if(r.cloudVehicle!=b.cloudVehicle||r.serverRefreshError=="vehicle_changed"){
                invalidate(c,b,ticket,"云端车辆已变化 · 需重新确认",r.clientResponseMs,true)
                return
            }
            if(r.serverRefreshError=="upstream_auth"){
                invalidate(c,b,ticket,"认证或授权失效",r.clientResponseMs,false)
                return
            }
            currentCoroutineContext().ensureActive()
            if(!admitted()||!withContext(Dispatchers.IO){NiuCloudStore.matches(c,b)}||!admitted()){
                discard(c,b,ticket)
                return
            }
            finish(b,ticket){s->
                val now=SystemClock.elapsedRealtime()
                val degraded=r.upstreamDegraded
                val pending=!degraded&&(r.serverRefreshing==true||r.serverRefreshError=="refresh_pending")
                val count=if(pending)(s.pendingCount+1).coerceAtMost(1_000_000) else 0
                val older=s.read?.let(r::regresses)==true
                val streak=if(degraded)(s.streak+1).coerceAtMost(1_000_000) else 0
                val wait=(if(degraded)NiuCloudPolicy.delaySeconds(streak,r.responseRetryAfter) else if(pending)NiuCloudPolicy.pendingDelaySeconds(r.responseRetryAfter,count)else b.interval)*1000L
                s.copy(read=if(older)s.read else r,streak=streak,failures=s.failures+(if(degraded)1 else 0),
                    lastError=when{older->"服务器返回较旧上报或快照 · 保留当前记录";degraded->"上游暂不可用 · 等待退避";else->null},
                    nextElapsed=now+wait,busy=false,cached=if(older)s.cached else false,successElapsed=now,
                    refreshPending=pending,pendingCount=count,responseMs=r.clientResponseMs,rejected=s.rejected+(if(older)1 else 0),
                    retryNotBefore=r.responseRetryAfter?.coerceIn(1,3600)?.let{now+it*1000L})
            }
            withContext(Dispatchers.IO){if(admitted())NiuCloudCache.save(c,b,get(b))}
        }catch(e:CancellationException){discard(c,b,ticket);throw e}
        catch(e:Exception){
            val f=e as? NiuCloudFailure
            if(f!=null&&(f.failClosed||f.kind=="认证或授权失效")){
                invalidate(c,b,ticket,f.kind,f.responseMs,f.kind=="云端车辆已变化 · 需重新确认")
                return
            }
            if(!admitted()){discard(c,b,ticket);return}
            if(f?.pending==true){
                finish(b,ticket){val n=(it.pendingCount+1).coerceAtMost(1_000_000);val now=SystemClock.elapsedRealtime()
                    it.copy(busy=false,refreshPending=true,pendingCount=n,responseMs=f.responseMs,
                        lastError=null,streak=0,retryNotBefore=f.retry?.coerceIn(1,3600)?.let{now+it*1000L},
                        nextElapsed=now+NiuCloudPolicy.pendingDelaySeconds(f.retry,n)*1000L)
                }
            }else{
                finish(b,ticket){val n=(it.streak+1).coerceAtMost(1_000_000);it.copy(failures=it.failures+1,streak=n,lastError=f?.kind?:"查询异常",busy=false,
                    refreshPending=false,pendingCount=0,responseMs=f?.responseMs,retryNotBefore=null,nextElapsed=SystemClock.elapsedRealtime()+NiuCloudPolicy.delaySeconds(n,f?.retry)*1000L)}
            }
            withContext(Dispatchers.IO){if(admitted())NiuCloudCache.save(c,b,get(b))}
        }
    }
    fun presentation(b:NiuCloudBinding?,s:NiuCloudRuntimeState?):HomeCloudPresentation?{
        val binding=b?:return null;val state=s?:return null
        if(state.authPaused)return null
        val r=state.read?.takeIf{it.cloudVehicle==binding.cloudVehicle}?:return null
        // An async refresh, failed query or upstream retry can retain a SOC snapshot,
        // but cannot animate charging as if its old state had been observed again.
        val uncertain=state.vehicleEvidenceUncertain
        return HomeCloudPresentation(soc(binding,state),HomeCloudCharge(binding.scope,r.charging,r.online,r.reportAt,r.queryAt,uncertain))
    }
    fun soc(b:NiuCloudBinding?,s:NiuCloudRuntimeState?):HomeCloudSoc?{
        val binding=b?:return null;val state=s?:return null
        if(state.authPaused)return null
        val r=state.read?.takeIf{it.cloudVehicle==binding.cloudVehicle}?:return null
        val pct=r.compartment(binding.slot)?.soc?:return null
        return HomeCloudSoc(binding.scope.vehicle,binding.scope.battery,pct,r.snapshotSocAt(binding.slot),r.queryAt,binding.scope.witness.takeIf{binding.scope.vehicle==null},state.cached)
    }
}
