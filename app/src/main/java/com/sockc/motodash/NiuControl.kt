package com.sockc.motodash

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.URI
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

internal enum class NiuControlAction(val wire:String,val title:String){
    ON("acc_on","开机"),OFF("acc_off","关机"),SEAT("seat","打开座筒");
    companion object{fun parse(s:String)=entries.firstOrNull{it.wire==s}}
}
internal enum class NiuControlState(val label:String){
    PENDING("待执行"),ACCEPTED("已受理 · 待确认"),SUCCESS("执行成功"),FAILED("执行失败"),UNKNOWN("结果未知");
    companion object{fun parse(s:String)=entries.firstOrNull{it.name.lowercase()==s}}
}
internal class NiuControlGrant(val token:String,val enabled:Boolean,val actions:Set<NiuControlAction>){
    override fun toString()="NiuControlGrant(redacted)"
}
internal data class NiuControlOutcome(val state:NiuControlState,val resolved:Boolean=false,val diagnostic:NiuControlDiagnostic?=null)
/** Local bridge capability response is never a live owner/vehicle safety proof. */
internal data class NiuControlCapabilities(val actions:Set<NiuControlAction>,val localAuthorization:Boolean?,val ownerVerified:Boolean?,val blocked:Boolean?,val responseMs:Long)
internal data class NiuControlReceipt(val requestId:String,val action:NiuControlAction,val state:NiuControlState,val resolved:Boolean=false,val at:Long=System.currentTimeMillis()){
    val unresolved get()=!resolved&&state in setOf(NiuControlState.PENDING,NiuControlState.ACCEPTED,NiuControlState.UNKNOWN)
    val label get()=if(resolved&&state==NiuControlState.UNKNOWN)"结果未知 · 已现场核对" else state.label
}
internal class NiuControlChallenge(val requestId:String,val action:NiuControlAction,val challenge:String,val expiresElapsed:Long,val diagnostic:NiuControlDiagnostic?=null){
    override fun toString()="NiuControlChallenge(redacted)"
}
internal object NiuControlPolicy{
    fun validId(s:String)=runCatching{UUID.fromString(s).toString()==s}.getOrDefault(false)
    fun validToken(token:String,readToken:String)=token!=readToken&&NiuCloudPolicy.validToken(token)
    fun localConflict(d:Dashboard,now:Long,moving:Boolean)=moving||d.recording||d.tripLive?.kind==SessionKind.RIDE||
        d.session?.kind in setOf(SessionKind.RIDE,SessionKind.CHARGE)||d.aaConnected||
        (d.active&&LiveHistory.fresh(now,d.batteryAt)&&d.battery?.current?.let{it<0}==true)
    fun powerState(r:NiuCloudRead?,now:Long,cached:Boolean):Boolean?=
        r?.acc?.takeIf{!cached&&!r.vehicleEvidenceUncertain&&r.online==true&&r.validVehicleReportAt(now)?.let{now-it in 0L..30_000L}==true}
    fun historicalPower(r:NiuCloudRead?,now:Long):Boolean?=r?.acc?.takeIf{r.validVehicleReportAt(now)!=null}
    fun validChallenge(c:NiuControlChallenge,now:Long)=now<c.expiresElapsed&&validId(c.requestId)
}
internal fun controlScopeCurrent(c:Context,b:NiuCloudBinding,revision:Long):Boolean{
    if(!MonitorService.phoneVisible.value||AssetCatalogService.revision.value!=revision||
        AssetOperationFence.blocksConnections()||AssetControlledMigration.connectionBlocked(c))return false
    val d=MonitorService.data.value
    val pack=if(AssetCaptureRuntime.ENABLED)UnifiedEnergy.pack(d)else d.pack?:d.chosen?.let(SessionStore::pack)
    return if(b.scope.vehicle==null)NiuCloudScope.resolve(c,null,pack)==b.scope
        else AssetCaptureRuntime.ENABLED&&AssetRuntimeCutover.usesAssetPaths
}
/** Called on IO immediately before network work; no asset database accesses on UI thread. */
internal fun controlExactScope(c:Context,b:NiuCloudBinding,revision:Long):Boolean=runCatching{
    if(!controlScopeCurrent(c,b,revision)||!NiuCloudStore.matches(c,b))return false
    if(b.scope.vehicle==null)return true
    val d=MonitorService.data.value
    val catalog=AssetCatalogService.read(c)?:return false
    NiuCloudScope.resolve(c,catalog,UnifiedEnergy.pack(d))==b.scope&&controlScopeCurrent(c,b,revision)
}.getOrDefault(false)
internal fun controlLocallySafe(c:Context,b:NiuCloudBinding,revision:Long):Boolean{
    val now=SystemClock.elapsedRealtime()
    return controlScopeCurrent(c,b,revision)&&!NiuControlPolicy.localConflict(MonitorService.data.value,now,VehicleMotion.assess(now).possibleMotion())
}
/** Independent vehicle authorization. Battery replacement invalidates the read mapping,
 * not the control grant for the same vehicle/server/owner identity. Nothing is exported. */
internal object NiuControlStore{
    val revision=MutableStateFlow(0L)
    private const val PREF="niu_cloud_control_local_v1"
    private const val KEY="motodash_niu_control_aes_v1"
    private fun prefs(c:Context)=c.getSharedPreferences(PREF,Context.MODE_PRIVATE)
    private fun aad(b:NiuCloudBinding)=b.scope.controlKey+"|"+b.endpoint+"|"+b.cloudVehicle
    private fun bindingHash(b:NiuCloudBinding)=java.security.MessageDigest.getInstance("SHA-256").digest(aad(b).toByteArray()).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun key():SecretKey{
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey(KEY,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized fun read(c:Context,b:NiuCloudBinding):NiuControlGrant?=runCatching{
        val j=JSONObject(prefs(c).getString(b.scope.controlKey,null)?:return null)
        require(j.getString("binding")==bindingHash(b))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{
            init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(j.getString("iv"),Base64.NO_WRAP)))
            updateAAD(aad(b).toByteArray())
        }
        val decoded=JSONObject(String(cipher.doFinal(Base64.decode(j.getString("grant"),Base64.NO_WRAP)),Charsets.UTF_8))
        val token=decoded.getString("token")
        require(NiuControlPolicy.validToken(token,b.token))
        val a=decoded.getJSONArray("actions")
        val actions=(0 until a.length()).mapNotNull{NiuControlAction.parse(a.getString(it))}.toSet()
        NiuControlGrant(token,decoded.getBoolean("enabled"),actions)
    }.getOrNull()
    @Synchronized fun save(c:Context,b:NiuCloudBinding,g:NiuControlGrant):Boolean=runCatching{
        require(NiuControlPolicy.validToken(g.token,b.token))
        val data=JSONObject().put("token",g.token).put("enabled",g.enabled).put("actions",org.json.JSONArray(g.actions.map{it.wire}))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding").apply{init(Cipher.ENCRYPT_MODE,key());updateAAD(aad(b).toByteArray())}
        val j=JSONObject().put("binding",bindingHash(b)).put("grant",Base64.encodeToString(cipher.doFinal(data.toString().toByteArray()),Base64.NO_WRAP))
            .put("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP))
        prefs(c).edit().putString(b.scope.controlKey,j.toString()).commit().also{if(it)revision.value++}
    }.getOrDefault(false)
    @Synchronized fun remove(c:Context,b:NiuCloudBinding):Boolean{
        val raw=prefs(c).getString(b.scope.controlKey,null)?:return true
        if(runCatching{JSONObject(raw).getString("binding")}.getOrNull()!=bindingHash(b))return false
        return prefs(c).edit().remove(b.scope.controlKey).commit().also{if(it)revision.value++}
    }
    // Receipt is persisted before sending execute. Clearing credentials does not erase an unresolved receipt.
    private fun receiptKey(b:NiuCloudBinding)="receipt_"+bindingHash(b)
    private fun diagnosticKey(b:NiuCloudBinding)="diag_"+bindingHash(b)
    @Synchronized fun diagnostic(c:Context,b:NiuCloudBinding):NiuControlDiagnostic?=runCatching{NiuControlDiagnostic.restore(JSONObject(prefs(c).getString(diagnosticKey(b),null)?:return null))}.getOrNull()
    @Synchronized fun recordDiagnostic(c:Context,b:NiuCloudBinding,d:NiuControlDiagnostic):Boolean=prefs(c).edit().putString(diagnosticKey(b),d.encode().toString()).commit().also{if(it)revision.value++}
    @Synchronized fun receipt(c:Context,b:NiuCloudBinding):NiuControlReceipt?=runCatching{
        val j=JSONObject(prefs(c).getString(receiptKey(b),null)?:return null)
        val id=j.getString("id");require(NiuControlPolicy.validId(id))
        val state=NiuControlState.parse(j.getString("state"))?:error("state")
        NiuControlReceipt(id,NiuControlAction.parse(j.getString("action"))?:error("action"),state,j.optBoolean("resolved",false)&&state==NiuControlState.UNKNOWN,j.optLong("at",Long.MAX_VALUE))
    }.getOrNull()
    @Synchronized fun begin(c:Context,b:NiuCloudBinding,attempt:NiuControlReceipt):Boolean{
        if(receipt(c,b)?.unresolved==true)return false
        return writeReceipt(c,b,attempt)
    }
    @Synchronized fun record(c:Context,b:NiuCloudBinding,r:NiuControlReceipt):Boolean{
        if(receipt(c,b)?.requestId!=r.requestId)return false
        return writeReceipt(c,b,r)
    }
    private fun writeReceipt(c:Context,b:NiuCloudBinding,r:NiuControlReceipt):Boolean{
        val j=JSONObject().put("id",r.requestId).put("action",r.action.wire).put("state",r.state.name.lowercase()).put("resolved",r.resolved&&r.state==NiuControlState.UNKNOWN).put("at",r.at)
        return prefs(c).edit().putString(receiptKey(b),j.toString()).commit().also{if(it)revision.value++}
    }
}
internal object NiuControlClient{
    private fun path(b:NiuCloudBinding,tail:String):String{
        require(NiuCloudPolicy.validEndpoint(URI(b.endpoint).resolve("/").toString())==b.endpoint&&b.cloudVehicle.matches(Regex("[0-9a-f]{64}")))
        return b.endpoint.substringBeforeLast("/status")+"/control/"+b.cloudVehicle+"/"+tail
    }
    fun decodeCapabilities(j:JSONObject,elapsed:Long):NiuControlCapabilities{
        require(j.opt("ok")==true)
        val a=if(j.opt("enabled")==true)j.getJSONArray("actions")else null
        val actions=if(a==null)emptySet()else (0 until a.length()).mapNotNull{NiuControlAction.parse(a.getString(it))}.toSet()
        return NiuControlCapabilities(actions,j.opt("localAuthorization") as? Boolean,j.opt("ownerVerified") as? Boolean,j.opt("blocked") as? Boolean,elapsed.coerceAtLeast(0))
    }
    suspend fun capabilities(b:NiuCloudBinding,token:String):NiuControlCapabilities{
        val start=SystemClock.elapsedRealtime()
        val j=request(b,token,"capabilities",null)
        return decodeCapabilities(j,SystemClock.elapsedRealtime()-start)
    }
    suspend fun prepare(b:NiuCloudBinding,g:NiuControlGrant,action:NiuControlAction,id:String,admit:()->Boolean={true}):NiuControlChallenge{
        require(g.enabled&&action in g.actions&&NiuControlPolicy.validId(id))
        val start=SystemClock.elapsedRealtime()
        val j=request(b,g.token,"prepare",JSONObject().put("request_id",id).put("action",action.wire),admit)
        require(j.getString("request_id")==id&&j.getString("action")==action.wire)
        val challenge=j.getString("challenge").takeIf{it.length in 16..256&&it.all{c->c.code in 33..126}}?:error("challenge")
        val expiry=j.getInt("expires_in").takeIf{it in 1..60}?:error("expiry")
        return NiuControlChallenge(id,action,challenge,maxOf(start,SystemClock.elapsedRealtime()-1000L)+expiry*1000L,NiuControlDiagnostic.decode(j,NiuControlStage.PREPARE))
    }
    fun decodeResult(j:JSONObject,expected:String):NiuControlState{
        require(j.opt("ok")==true&&j.getString("request_id")==expected)
        return NiuControlState.parse(j.getString("state"))?:error("state")
    }
    fun decodeOutcome(j:JSONObject,expected:String,stage:NiuControlStage?=null):NiuControlOutcome{
        val state=decodeResult(j,expected)
        val d=stage?.let{NiuControlDiagnostic.decode(j,it)}?.let{if(it.sent==false&&state!=NiuControlState.FAILED)it.copy(sent=null) else it}
        return NiuControlOutcome(state,state==NiuControlState.UNKNOWN&&j.opt("resolved")==true,d)
    }
    suspend fun execute(c:Context,b:NiuCloudBinding,g:NiuControlGrant,p:NiuControlChallenge,admit:()->Boolean,dispatchAdmit:()->Boolean):NiuControlOutcome{
        require(g.enabled&&p.action in g.actions&&NiuControlPolicy.validChallenge(p,SystemClock.elapsedRealtime())&&admit())
        return decodeOutcome(request(b,g.token,"execute",JSONObject().put("request_id",p.requestId).put("challenge",p.challenge).put("confirmed",true)){
            val latest=NiuControlStore.read(c,b)
            admit()&&dispatchAdmit()&&NiuControlPolicy.validChallenge(p,SystemClock.elapsedRealtime())&&NiuCloudStore.matches(c,b)&&latest!=null&&latest.enabled&&latest.token==g.token&&p.action in latest.actions
        },p.requestId,NiuControlStage.EXECUTE)
    }
    suspend fun result(b:NiuCloudBinding,g:NiuControlGrant,id:String,admit:()->Boolean={true}):NiuControlOutcome{
        require(NiuControlPolicy.validId(id))
        return decodeOutcome(request(b,g.token,"result/"+id,null,admit),id,NiuControlStage.RESULT)
    }
    private fun stage(tail:String)=when(tail.substringBefore("/")){"prepare"->NiuControlStage.PREPARE;"execute"->NiuControlStage.EXECUTE;"result"->NiuControlStage.RESULT;else->NiuControlStage.CAPABILITIES}
    internal fun decodeFailure(j:JSONObject,stage:NiuControlStage,code:Int,expected:String?):NiuControlFailure{
        val d=NiuControlDiagnostic.decode(j,stage,code)
        val neverSent=stage==NiuControlStage.EXECUTE&&d.sent==false&&j.opt("request_id")==expected&&expected!=null&&NiuControlPolicy.validId(expected)
        val label=when(code){401,403->"控车授权不足或失效";429->"控车请求频率受限";409->"当前状态或未决请求不允许控车";else->"控车请求未通过"}
        // Do not claim not sent when the server did not prove the matching request.
        return NiuControlFailure(label,if(stage==NiuControlStage.EXECUTE&&(j.opt("request_id")!=expected||expected==null)||stage==NiuControlStage.PREPARE&&d.sent==true||stage==NiuControlStage.RESULT||stage==NiuControlStage.CAPABILITIES)d.copy(sent=null) else d,neverSent)
    }
    private suspend fun request(b:NiuCloudBinding,token:String,tail:String,body:JSONObject?,admit:()->Boolean={true}):JSONObject=
        withTimeoutOrNull(75_000L){suspendCancellableCoroutine{cont->
            val socket=AtomicReference<HttpsURLConnection?>(null)
            val job=CoroutineScope(Dispatchers.IO).launch{
                val r=runCatching{
                    require(NiuControlPolicy.validToken(token,b.token)&&admit())
                    val h=URL(path(b,tail)).openConnection() as HttpsURLConnection
                    socket.set(h)
                    try{
                        require(cont.isActive&&admit())
                        h.requestMethod=if(body==null)"GET" else "POST"
                        h.instanceFollowRedirects=false;h.useCaches=false;h.connectTimeout=8000;h.readTimeout=65000
                        h.setRequestProperty("Authorization","Bearer "+token);h.setRequestProperty("Accept","application/json")
                        if(body!=null){
                            val bytes=body.toString().toByteArray(Charsets.UTF_8)
                            h.setRequestProperty("Content-Type","application/json")
                            h.doOutput=true
                            // Fixed-length stream prohibits the implicit automatic POST resend used for buffered bodies.
                            h.setFixedLengthStreamingMode(bytes.size)
                            require(cont.isActive&&admit())
                            h.outputStream.use{out->out.write(bytes)}
                        }
                        val code=h.responseCode
                        if(code!=200){
                            val err=runCatching{h.errorStream?.use{input->
                                val buffer=java.io.ByteArrayOutputStream();val chunk=ByteArray(2048)
                                while(true){val n=input.read(chunk);if(n<0)break;require(buffer.size()+n<=32768);buffer.write(chunk,0,n)}
                                JSONObject(buffer.toString("UTF-8"))
                            }}.getOrNull()?:JSONObject()
                            throw decodeFailure(err,stage(tail),code,body?.optString("request_id"))
                        }
                        val raw=h.inputStream.use{input->
                            val buffer=java.io.ByteArrayOutputStream();val chunk=ByteArray(4096)
                            while(true){val n=input.read(chunk);if(n<0)break;require(buffer.size()+n<=32768);buffer.write(chunk,0,n)}
                            buffer.toString("UTF-8")
                        }
                        JSONObject(raw).also{require(it.opt("ok")==true)}
                    }finally{socket.set(null);h.disconnect()}
                }
                if(cont.isActive)cont.resumeWith(r.fold({Result.success(it)},{Result.failure(if(it is NiuControlFailure)it else NiuControlFailure("控车接口异常",NiuControlDiagnostic(stage(tail))))}))
            }
            cont.invokeOnCancellation{socket.getAndSet(null)?.disconnect();job.cancel()}
        }}?:throw NiuControlFailure("控车接口超时",NiuControlDiagnostic(stage(tail)))
}
