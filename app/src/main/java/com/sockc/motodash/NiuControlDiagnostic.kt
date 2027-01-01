package com.sockc.motodash

import org.json.JSONObject

internal enum class NiuControlStage(val wire:String,val title:String){
    CAPABILITIES("capabilities","接口核验"),PREPARE("prepare","准备核验"),EXECUTE("execute","最终复核与提交"),RESULT("result","结果查询");
    companion object{fun parse(s:String)=entries.firstOrNull{it.wire==s}}
}
/** Strict allowlist. Do not display arbitrary server text, tokens, IDs, payloads or URLs. */
internal object NiuControlReasons{
    val labels=mapOf(
        "telemetry_stale" to "车辆上报过期","telemetry_time_unknown" to "车辆上报时间未知","telemetry_time_future" to "车辆上报时间异常",
        "vehicle_offline_or_unknown" to "车辆离线或在线状态未知","vehicle_offline" to "车辆离线","vehicle_online_unknown" to "车辆在线状态未知","speed_unknown" to "车速未知","vehicle_moving" to "车辆未静止",
        "charging_or_unknown" to "正在充电或充电状态未知","charging" to "车辆正在充电","charging_unknown" to "充电状态未知","acc_unknown" to "电源状态未知","acc_state_mismatch" to "电源状态不符合该操作",
        "model_unverified" to "车型尚未验证","lock_unconfirmed" to "车锁状态未确认","preflight_deadline" to "现场确认或安全复核已超时",
        "auth_not_ready" to "小牛账号授权尚不可用","owner_unverified" to "车主身份未核验","control_not_allowed" to "该动作未获控车授权",
        "previous_unresolved" to "上一操作尚未现场核对","rate_limited" to "控车请求频率受限",
        "invalid_request" to "请求格式无效","request_not_found" to "未找到该请求","request_already_used" to "该请求已经使用",
        "confirmation_invalid" to "现场确认无效","control_pending" to "存在待处理控车","control_precondition_failed" to "安全条件不满足",
        "cloud_access_restricted" to "云端访问受限","control_unavailable" to "控车服务不可用","upstream_unavailable" to "上游服务不可用",
        "control_disabled" to "服务端控车未启用","control_auth" to "控车授权无效","method_not_allowed" to "接口方法不允许","busy" to "服务端处理中"
    )
}
internal data class NiuControlDiagnostic(
    val stage:NiuControlStage,val reasons:List<String> = emptyList(),val ageSeconds:Double?=null,
    val retryAfter:Int?=null,val sent:Boolean?=null,val httpCode:Int?=null
){
    val ageText:String? get()=ageSeconds?.let{age->
        val n=age.toLong()
        if(n>=60)"${n/60}分${n%60}秒（${n}秒）" else "${n}秒"
    }
    fun brief():String=buildList{
        add(stage.title)
        if(reasons.isNotEmpty())add(reasons.joinToString(" / "){NiuControlReasons.labels[it]?:"未知原因"})
        if(sent==false)add("未发送车辆指令")
        if(sent==true)add("已发送 · 不代表实际成功")
        ageText?.let{add("核验时上报年龄 "+it)}
        retryAfter?.let{add("等待 ${it}秒")}
        httpCode?.let{add("HTTP $it")}
    }.joinToString(" · ")
    fun detail():String=brief()+(if(reasons.isNotEmpty())"\n原因码："+reasons.joinToString(", ") else "")
    fun encode()=JSONObject().put("stage",stage.wire).put("reasons",org.json.JSONArray(reasons))
        .put("ageSeconds",ageSeconds?:JSONObject.NULL).put("retryAfter",retryAfter?:JSONObject.NULL)
        .put("sent",sent?:JSONObject.NULL).put("httpCode",httpCode?:JSONObject.NULL)
    companion object{
        /** Use the requested endpoint stage, never an unrelated stage asserted by a response. */
        fun decode(j:JSONObject,stage:NiuControlStage,code:Int?=null):NiuControlDiagnostic{
            val matching=j.opt("stage")==stage.wire
            val a=j.optJSONArray("reasons")
            val reasons=if(matching&&a!=null)(0 until minOf(a.length(),32)).mapNotNull{i->
                (a.opt(i) as? String)?.takeIf{it in NiuControlReasons.labels}
            }.distinct() else emptyList()
            val age=if(matching)(j.opt("ageSeconds") as? Number)?.toDouble()?.takeIf{it.isFinite()&&it in 0.0..315360000.0} else null
            val retry=if(matching)(j.opt("retryAfter") as? Number)?.toDouble()?.takeIf{it.isFinite()&&it in 0.0..86400.0&&it==it.toInt().toDouble()}?.toInt() else null
            val sent=if(matching)j.opt("sent") as? Boolean else null
            return NiuControlDiagnostic(stage,reasons,age,retry,sent,code?.takeIf{it in 100..599})
        }
        fun restore(j:JSONObject):NiuControlDiagnostic?{
            val stage=NiuControlStage.parse(j.optString("stage"))?:return null
            return decode(j,stage,(j.opt("httpCode") as? Number)?.toInt())
        }
    }
}
internal class NiuControlFailure(val userLabel:String,val diagnostic:NiuControlDiagnostic,val neverSent:Boolean=false):Exception(userLabel)
