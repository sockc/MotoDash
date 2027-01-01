package com.sockc.motodash

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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
            val p=c.getSharedPreferences("motodash",Context.MODE_PRIVATE)
            val vehicle=p.getString(VehicleProbeService.SAVED_ADDRESS,null)?.takeIf{it.isNotBlank()}?:return null
            val saved=p.getString("address",null)?.takeIf{it.isNotBlank()}?.let(SessionStore::pack)?:return null
            val battery=pack?.takeIf{it==saved}?:return null
            return NiuCloudScope("legacy",digest("cloud-legacy-v1|"+vehicle+"|"+battery),null,null,digest("cloud-control-vehicle|"+vehicle))
        }
        private fun digest(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
    }
}
internal object NiuCloudPolicy {
    fun blocks(d:Dashboard,live:Boolean):Boolean{
        if(live)return true
        if(!d.active)return false
        if(d.status.contains("离车休眠"))return false
        // An active monitor may be retrying even if this instant has no telemetry.
        // Be conservative; no parallel cloud querying while connecting/awaiting data.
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
    val a:NiuCloudCompartment?,val b:NiuCloudCompartment?,val controllerSoc:Int?,val rangeRaw:Double?,val frontRaw:Double?,val rearRaw:Double?){
    fun compartment(slot:String)=if(slot=="A")a else if(slot=="B")b else null
    fun snapshotSocAt(slot:String)=compartment(slot)?.reportedAt?:reportAt
    fun encode():JSONObject{
        fun slot(x:NiuCloudCompartment?)=x?.let{JSONObject().put("connected",it.connected?:JSONObject.NULL).put("soc",it.soc?:JSONObject.NULL).put("reportedAt",it.reportedAt?:JSONObject.NULL)}?:JSONObject.NULL
        return JSONObject().put("schema",1).put("vehicle",cloudVehicle).put("model",model).put("vehicleReportedAt",reportAt?:JSONObject.NULL)
            .put("queriedAt",queryAt).put("online",online?:JSONObject.NULL).put("acc",acc?:JSONObject.NULL).put("locked",locked?:JSONObject.NULL).put("charging",charging?:JSONObject.NULL)
            .put("batteries",JSONObject().put("A",slot(a)).put("B",slot(b))).put("controllerSoc",controllerSoc?:JSONObject.NULL)
            .put("rangeRaw",rangeRaw?:JSONObject.NULL).put("frontPressureRaw",frontRaw?:JSONObject.NULL).put("rearPressureRaw",rearRaw?:JSONObject.NULL)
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
                slot("A"),slot("B"),pct(j,"controllerSoc"),num(j,"rangeRaw"),num(j,"frontPressureRaw",.000001),num(j,"rearPressureRaw",.000001))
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
internal class NiuCloudFailure(val kind:String,val retry:Int?=null):Exception(kind)
internal object NiuCloudClient{
    suspend fun fetch(endpoint:String,token:String,vehicle:String):NiuCloudRead{
        require(vehicle.matches(Regex("[0-9a-f]{64}")))
        val raw=read(endpoint,token,endpoint+"/"+vehicle)
        return try{NiuCloudRead.parse(raw,System.currentTimeMillis())}catch(_:Exception){throw NiuCloudFailure("响应或时间无效")}
    }
    suspend fun vehicles(endpoint:String,token:String):List<NiuCloudVehicle>{
        val raw=read(endpoint,token,endpoint.substringBeforeLast("/status")+"/vehicles")
        return try{NiuCloudVehicles.parse(raw)}catch(_:Exception){throw NiuCloudFailure("车辆列表无效")}
    }
    private suspend fun read(endpoint:String,token:String,url:String):String=withTimeoutOrNull(75_000L){fetchBounded(endpoint,token,url)}?:throw NiuCloudFailure("请求超时")
    private suspend fun fetchBounded(endpoint:String,token:String,url:String):String=suspendCancellableCoroutine{cont->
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
                    if(code!=200)throw NiuCloudFailure(when(code){401,403->"认证或授权失效";429->"接口限流/退避";else->"服务器异常"},h.getHeaderField("Retry-After")?.toIntOrNull())
                    val raw=h.inputStream.use{input->
                        val buffer=java.io.ByteArrayOutputStream();val chunk=ByteArray(4096)
                        while(true){val n=input.read(chunk);if(n<0)break;require(buffer.size()+n<=65536);buffer.write(chunk,0,n)}
                        buffer.toString("UTF-8")
                    }
                    raw
                }finally{socket.set(null);h.disconnect()}
            }
            if(cont.isActive)cont.resumeWith(result.fold({Result.success(it)},{Result.failure(if(it is NiuCloudFailure)it else NiuCloudFailure("网络或 TLS 异常"))}))
        }
        cont.invokeOnCancellation{socket.getAndSet(null)?.disconnect();job.cancel()}
    }
}
internal data class NiuCloudRuntimeState(val read:NiuCloudRead?=null,val requests:Int=0,val failures:Int=0,val streak:Int=0,
    val lastError:String?=null,val nextElapsed:Long=0,val busy:Boolean=false,val rejected:Int=0,val authPaused:Boolean=false,val ticket:Long=0,
    val bindingRequests:Int=0,val manualRequests:Int=0,val automaticRequests:Int=0,val cached:Boolean=false,val successElapsed:Long?=null)
/** Private, display-only cache; binding generation, installation witness, cloud identity and compartment
 * must all match. Never restored by ordinary configuration backup or read by collectors. */
internal object NiuCloudCache {
    private fun prefs(c:Context)=c.getSharedPreferences("niu_cloud_cache_v2",Context.MODE_PRIVATE)
    fun clear(c:Context,s:NiuCloudScope){prefs(c).edit().remove(s.key).commit()}
    fun restore(c:Context,b:NiuCloudBinding,now:Long=System.currentTimeMillis()):NiuCloudRuntimeState?=runCatching{
        val j=JSONObject(prefs(c).getString(b.scope.key,null)?:return null)
        require(j.getString("witness")==b.scope.witness&&j.getString("generation")==b.generation&&j.getString("cloud")==b.cloudVehicle&&j.getString("slot")==b.slot)
        val r=NiuCloudRead.parse(j.getJSONObject("read").toString(),now)
        require(r.cloudVehicle==b.cloudVehicle)
        val wait=(b.interval*1000L-(now-r.queryAt)).coerceIn(0,b.interval*1000L)
        NiuCloudRuntimeState(read=r,requests=j.optInt("requests"),failures=j.optInt("failures"),rejected=j.optInt("rejected"),
            bindingRequests=j.optInt("bindingRequests"),manualRequests=j.optInt("manualRequests"),automaticRequests=j.optInt("automaticRequests"),
            nextElapsed=SystemClock.elapsedRealtime()+wait,cached=true,successElapsed=SystemClock.elapsedRealtime()-(now-r.queryAt))
    }.getOrNull()
    fun save(c:Context,b:NiuCloudBinding,s:NiuCloudRuntimeState){
        val r=s.read?:return
        if(r.cloudVehicle!=b.cloudVehicle)return
        NiuCloudStore.ifCurrent(c,b){
        val j=JSONObject().put("witness",b.scope.witness).put("generation",b.generation).put("cloud",b.cloudVehicle).put("slot",b.slot).put("read",r.encode())
            .put("requests",s.requests).put("failures",s.failures).put("rejected",s.rejected)
            .put("bindingRequests",s.bindingRequests).put("manualRequests",s.manualRequests).put("automaticRequests",s.automaticRequests)
        prefs(c).edit().putString(b.scope.key,j.toString()).commit()
        }
    }
}
internal object NiuCloudRuntime{
    val states=MutableStateFlow<Map<String,NiuCloudRuntimeState>>(emptyMap())
    private val sequence=java.util.concurrent.atomic.AtomicLong()
    private fun get(b:NiuCloudBinding)=states.value[b.generation]?:NiuCloudRuntimeState()
    private fun update(b:NiuCloudBinding,f:(NiuCloudRuntimeState)->NiuCloudRuntimeState){
        states.update{old->(old+(b.generation to f(old[b.generation]?:NiuCloudRuntimeState()))).entries.toList().takeLast(16).associate{it.key to it.value}}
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
        update(b){it.copy(read=r,requests=attempts,bindingRequests=attempts,failures=failures,nextElapsed=SystemClock.elapsedRealtime()+b.interval*1000L,successElapsed=SystemClock.elapsedRealtime())}
        withContext(Dispatchers.IO){NiuCloudCache.save(c,b,get(b))}
    }
    fun clear(b:NiuCloudBinding?){if(b!=null)states.update{it-b.generation}}
    fun due(b:NiuCloudBinding,manual:Boolean=false):Long{
        val s=get(b);if(s.authPaused)return Long.MAX_VALUE
        val now=SystemClock.elapsedRealtime()
        if(manual&&s.streak==0)return 0
        val next=if(s.streak==0)s.successElapsed?.let{it+b.interval*1000L}?:s.nextElapsed else s.nextElapsed
        return (next-now).coerceAtLeast(0L)
    }
    suspend fun request(c:Context,b:NiuCloudBinding,admitted:()->Boolean,manual:Boolean=false){
        if(!admitted()||!NiuCloudStore.matches(c,b)||due(b,manual)>0||get(b).busy)return
        val ticket=sequence.incrementAndGet()
        update(b){it.copy(requests=it.requests+1,busy=true,ticket=ticket,manualRequests=it.manualRequests+(if(manual)1 else 0),automaticRequests=it.automaticRequests+(if(manual)0 else 1))}
        try{
            val r=NiuCloudClient.fetch(b.endpoint,b.token,b.cloudVehicle)
            currentCoroutineContext().ensureActive()
            if(!NiuCloudPolicy.accepts(b.cloudVehicle,r.cloudVehicle,admitted()&&NiuCloudStore.matches(c,b))){
                val changed=b.cloudVehicle!=r.cloudVehicle
                finish(b,ticket){it.copy(read=if(changed)null else it.read,rejected=it.rejected+1,lastError=if(changed)"云端车辆已变化 · 需重新确认" else "迟到回调已拒绝",authPaused=changed,busy=false)}
                return
            }
            finish(b,ticket){it.copy(read=r,streak=0,lastError=null,nextElapsed=SystemClock.elapsedRealtime()+b.interval*1000L,busy=false,cached=false,successElapsed=SystemClock.elapsedRealtime())}
            withContext(Dispatchers.IO){if(admitted())NiuCloudCache.save(c,b,get(b))}
        }catch(e:CancellationException){finish(b,ticket){it.copy(busy=false,rejected=it.rejected+1)};throw e}
        catch(e:Exception){
            if(!admitted()){finish(b,ticket){it.copy(busy=false,rejected=it.rejected+1)};return}
            val f=e as? NiuCloudFailure
            finish(b,ticket){val n=it.streak+1;it.copy(failures=it.failures+1,streak=n,lastError=f?.kind?:"查询异常",busy=false,
                authPaused=f?.kind=="认证或授权失效",nextElapsed=SystemClock.elapsedRealtime()+NiuCloudPolicy.delaySeconds(n,f?.retry)*1000L)}
            withContext(Dispatchers.IO){if(admitted())NiuCloudCache.save(c,b,get(b))}
        }
    }
    fun presentation(b:NiuCloudBinding?,s:NiuCloudRuntimeState?):HomeCloudPresentation?{
        val binding=b?:return null;val r=s?.read?.takeIf{it.cloudVehicle==binding.cloudVehicle}?:return null
        return HomeCloudPresentation(soc(binding,s),HomeCloudCharge(binding.scope,r.charging,r.online,r.reportAt,r.queryAt,s?.cached==true))
    }
    fun soc(b:NiuCloudBinding?,s:NiuCloudRuntimeState?):HomeCloudSoc?{
        val binding=b?:return null;val r=s?.read?.takeIf{it.cloudVehicle==binding.cloudVehicle}?:return null
        val pct=r.compartment(binding.slot)?.soc?:return null
        return HomeCloudSoc(binding.scope.vehicle,binding.scope.battery,pct,r.snapshotSocAt(binding.slot),r.queryAt,binding.scope.witness.takeIf{binding.scope.vehicle==null},s?.cached==true)
    }
}
