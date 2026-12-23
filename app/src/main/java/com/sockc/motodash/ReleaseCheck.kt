package com.sockc.motodash

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseResult(val tag:String,val newer:Boolean,val page:String)
object ReleaseCheck{
    /** Explicit user-triggered check only. Never downloads or installs an APK. */
    fun check(current:String):ReleaseResult{
        val conn=URL("https://api.github.com/repos/sockc/MotoDash/releases/latest").openConnection() as HttpURLConnection
        try{
            conn.connectTimeout=7000;conn.readTimeout=7000;conn.instanceFollowRedirects=false
            conn.setRequestProperty("Accept","application/vnd.github+json")
            conn.setRequestProperty("User-Agent","MotoDash")
            check(conn.responseCode==200)
            val raw=conn.inputStream.bufferedReader().use{reader->
                val out=StringBuilder();val buf=CharArray(4096)
                while(true){val n=reader.read(buf);if(n<0)break;require(out.length+n<=512000);out.append(buf,0,n)}
                out.toString()
            }
            val j=JSONObject(raw);val tag=j.getString("tag_name")
            require(!j.getBoolean("draft")&&!j.getBoolean("prerelease")&&tag.startsWith("v"))
            val newer=ReleaseVersion.newer(current,tag)?:error("Unsupported version")
            val page="https://github.com/sockc/MotoDash/releases/tag/"+tag
            require(j.getString("html_url")==page)
            return ReleaseResult(tag,newer,page)
        }finally{conn.disconnect()}
    }
}
