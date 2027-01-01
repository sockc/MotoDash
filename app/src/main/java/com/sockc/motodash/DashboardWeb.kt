package com.sockc.motodash

import android.content.Context
import android.os.SystemClock
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow

data class WebDashboardState(val url:String?=null,val starting:Boolean=false,val error:Boolean=false)

/** Explicit, session-only loopback endpoint. No LAN, CORS, commands, persistent tokens or telemetry uploads. */
object DashboardWeb {
    val state=MutableStateFlow(WebDashboardState())
    private class Run(val token:String){
        @Volatile var stopped=false
        @Volatile var server:ServerSocket?=null
        @Volatile var client:Socket?=null
    }
    private var current:Run?=null
    @Synchronized fun start(context:Context){
        if(current!=null)return
        val run=Run(UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-",""))
        current=run
        state.value=WebDashboardState(starting=true)
        val app=context.applicationContext
        Thread({serve(app,run)},"MotoDash-loopback").apply{isDaemon=true;start()}
    }
    @Synchronized fun stop(){
        val run=current
        current=null
        if(run!=null){
            run.stopped=true
            runCatching{run.client?.close()}
            runCatching{run.server?.close()}
        }
        state.value=WebDashboardState()
    }
    private fun serve(context:Context,run:Run){
        var failed=false
        try{
            val page=context.assets.open("dashboard.html").use{it.readBytes()}
            ServerSocket().use{server->
                run.server=server
                server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),4)
                val root="/"+run.token+"/"
                val host="127.0.0.1:"+server.localPort
                synchronized(this){
                    if(current!==run||run.stopped)return
                    state.value=WebDashboardState(url="http://"+host+root)
                }
                while(!run.stopped){
                    val socket=server.accept()
                    run.client=socket
                    socket.use{if(!run.stopped)runCatching{handle(context,it,host,root,page)}}
                    run.client=null
                }
            }
        }catch(e:Exception){failed=!run.stopped}
        finally{
            synchronized(this){if(current===run){current=null;state.value=WebDashboardState(error=failed)}}
        }
    }
    private fun handle(context:Context,socket:Socket,host:String,root:String,page:ByteArray){
        if(!socket.inetAddress.isLoopbackAddress)return
        socket.soTimeout=1200
        val input=socket.getInputStream()
        val end=SystemClock.elapsedRealtime()+1500
        val request=StringBuilder()
        while(request.length<8192&&SystemClock.elapsedRealtime()<end){
            val c=input.read()
            if(c<0)return
            request.append(c.toChar())
            if(request.endsWith("\r\n\r\n"))break
        }
        if(!request.endsWith("\r\n\r\n"))return
        val lines=request.toString().split("\r\n")
        val first=lines.first().split(" ")
        val hosts=lines.drop(1).filter{it.substringBefore(':').equals("Host",true)}
        if(first.size!=3||first[0]!="GET"||first[2]!="HTTP/1.1"||hosts.size!=1||
            hosts[0].substringAfter(':').trim()!=host){
            reply(socket,"400 Bad Request","text/plain",byteArrayOf());return
        }
        when(first[1]){
            root,root+"?theme=day",root+"?theme=night",root+"?layout=full",root+"?layout=compact"->reply(socket,"200 OK","text/html; charset=utf-8",page)
            root+"data"->{
                val d=MonitorService.data.value
                val now=SystemClock.elapsedRealtime()
                val pack=UnifiedEnergy.pack(d)
                val raw=UnifiedEnergy.live(d,pack,now)
                val offline=if(raw==null)BatterySnapshotStore.read(context,pack,d.bmsFamily)else null
                val selected=BatteryEngineStore.display(context,pack,raw?:offline?.battery,raw?.let{System.currentTimeMillis()-(now-d.batteryAt).coerceAtLeast(0)}?:offline?.capturedAt,raw!=null)
                val sample=WebDashboardSnapshot.sample(d,now,SessionStore.state.value.rows,RidePreferences.read(context,pack),profile=RangeLearningStore.prediction(context,pack,System.currentTimeMillis()),offline=offline,pack=pack,selected=selected)
                reply(socket,"200 OK","application/json; charset=utf-8",sample.json().toByteArray(Charsets.UTF_8))
            }
            else->reply(socket,"404 Not Found","text/plain",byteArrayOf())
        }
    }
    private fun reply(socket:Socket,status:String,type:String,body:ByteArray){
        val headers="HTTP/1.1 "+status+"\r\nContent-Type: "+type+"\r\nContent-Length: "+body.size+
            "\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer"+
            "\r\nContent-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n\r\n"
        socket.getOutputStream().apply{write(headers.toByteArray(Charsets.US_ASCII));write(body);flush()}
    }
}

