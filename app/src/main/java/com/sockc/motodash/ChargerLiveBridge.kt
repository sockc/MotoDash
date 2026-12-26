package com.sockc.motodash

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.FutureTask

/** Scope is the existing opt-in capture module; this reader never connects to BLE. */
internal object ChargerBridgeStatus {
    const val FRESH_MS=15_000L
    const val SESSION_MS=600_000L
    private val sessionPattern=Regex("""MotoDashBleCapture ts=\d+ (?:session=(\d+) |PREF session=(\d+) |TARGET_CONNECT session=(\d+))""")
    data class Snapshot(val sessionMs:Long?,val reading:ChargerReading?,val count:Int)
    fun parse(text:String, now:Long):Snapshot{
        val latest=text.lineSequence().mapNotNull{line->
            val m=sessionPattern.find(line)?:return@mapNotNull null
            m.groupValues.drop(1).firstOrNull{it.isNotEmpty()}?.toLongOrNull()
        }.filter{it>0 && it<=now}.maxOrNull()?:return Snapshot(null,null,0)
        if(now-latest>SESSION_MS)return Snapshot(latest,null,0)
        val sessionText=text.lineSequence().filter{it.contains(" session=$latest ")}.joinToString("\n")
        val parsed=ChargerCaptureImport.parse(sessionText)
        val session=parsed.sessions.firstOrNull{it.sessionMs==latest}
        val reading=if(parsed.conflicts==0)session?.recent?.lastOrNull()?.takeIf{it.wallMs<=now} else null
        return Snapshot(latest,reading,session?.statusCount?:0)
    }
    fun isFresh(snapshot:Snapshot?, now:Long):Boolean{
        val sample=snapshot?.reading?:return false
        val session=snapshot.sessionMs?:return false
        return now-session in 0..SESSION_MS && now-sample.wallMs in 0..FRESH_MS
    }
}

/** Fixed read-only command; no user-controlled shell arguments, no files written. */
internal class ChargerRootLogReader {
    @Volatile private var process:Process?=null
    fun cancel(){process?.destroyForcibly()}
    fun poll():String{
        val command="""if [ ! -d /data/adb/lspd/log ]; then exit 2; fi
            grep -hF 'MotoDashBleCapture ts=' /data/adb/lspd/log/* 2>/dev/null | sort | tail -n 1200"""
        val p=ProcessBuilder("su","-c",command).redirectErrorStream(true).start()
        process=p
        val reader=FutureTask<String>{
            p.inputStream.use{input->
                val out=ByteArrayOutputStream();val block=ByteArray(8192)
                while(true){
                    val n=input.read(block);if(n<0)break
                    require(out.size()+n<=1024*1024){"日志窗口超过限制"}
                    out.write(block,0,n)
                }
                out.toString(Charsets.UTF_8.name())
            }
        }
        Thread(reader,"charger-bridge-read").apply{isDaemon=true;start()}
        try{
            check(p.waitFor(8,TimeUnit.SECONDS)){"Root 读取超时"}
            check(p.exitValue()==0){"Root 或 LSPosed 日志不可用"}
            return reader.get(1,TimeUnit.SECONDS)
        }finally{
            p.destroyForcibly();reader.cancel(true)
            if(process===p)process=null
        }
    }
}
