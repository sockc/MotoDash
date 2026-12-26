package com.sockc.motodash

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/** Separate, user-started GATT client. No BMS or vehicle service state is touched. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
internal class ChargerProbe(private val context:Context){
    companion object{
        val SERVICE:UUID=UUID.fromString("0000ae30-0000-1000-8000-00805f9b34fb")
        val TX:UUID=UUID.fromString("0000ae01-0000-1000-8000-00805f9b34fb")
        val RX:UUID=UUID.fromString("0000ae02-0000-1000-8000-00805f9b34fb")
        val CCCD:UUID=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val permissions:Array<String> get()=if(Build.VERSION.SDK_INT>=31)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    val state=MutableStateFlow(ChargerProbeState())
    private val handler=Handler(Looper.getMainLooper())
    private val adapter get()=context.getSystemService(BluetoothManager::class.java)?.adapter
    private var scan:ScanCallback?=null
    private var gatt:BluetoothGatt?=null
    private var target:ChargerDevice?=null
    private var log=ChargerDiagnosticLog()
    private var assembler=ChargerStatusAssembler()
    private var handshake=ChargerHandshakeAck()
    private var ackMode=false
    private var ackPending=false
    private var ackTx:BluetoothGattCharacteristic?=null
    private val retry=ChargerRetryPolicy()
    private var start=SystemClock.elapsedRealtime()
    private var connectedAt:Long?=null
    private var subscribedAt:Long?=null
    private var wanted=false
    private var autoRetry=true
    private var generation=0L
    private var deadline=0L
    private var closed=false
    private var timeout:Runnable?=null
    private var retryTask:Runnable?=null
    private var endTask:Runnable?=null
    private fun now()=SystemClock.elapsedRealtime()
    fun permitted()=permissions.all{context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED}
    private fun event(message:String){
        log.add(System.currentTimeMillis(),now()-start,message)
        state.value=state.value.copy(lines=log.recent(18))
    }
    private fun phase(message:String){state.value=state.value.copy(phase=message);event(message)}
    fun report():String=log.report()+ "Summary: notifications="+state.value.notifications+" bytes="+state.value.bytes+" attempts="+state.value.attempt+" last_disconnect="+(state.value.lastDisconnect?:"none")+"\nHandshake mode="+state.value.ackMode+" payload_bytes="+state.value.handshakeBytes+" ack_submitted="+state.value.ackSubmitted+" ack_callbacks="+state.value.ackCallbacks+" complete="+state.value.handshakeComplete+"\n"

    private fun stopScan(){
        val old=scan;scan=null
        if(old!=null)runCatching{adapter?.bluetoothLeScanner?.stopScan(old)}
        state.value=state.value.copy(scanning=false)
    }
    fun scan(address:String){
        if(closed||wanted)return
        stopScan()
        if(!permitted()){phase("需要蓝牙/定位权限");return}
        val normalized=address.trim().uppercase(java.util.Locale.ROOT)
        if(normalized.isNotEmpty()&&!BluetoothAdapter.checkBluetoothAddress(normalized)){phase("MAC 地址格式错误");return}
        val scanner=runCatching{adapter?.bluetoothLeScanner}.getOrNull()
        if(scanner==null){phase("蓝牙未开启或不可用");return}
        state.value=state.value.copy(devices=emptyList(),scanning=true)
        val callback=object:ScanCallback(){
            override fun onScanResult(callbackType:Int,result:ScanResult){handler.post{
                if(scan!==this||closed)return@post
                val device=result.device
                val addr=runCatching{device.address}.getOrNull()?:return@post
                val name=result.scanRecord?.deviceName?:runCatching{device.name}.getOrNull()?: ""
                if(if(normalized.isNotEmpty())!addr.equals(normalized,true) else !name.startsWith("MBJ_",true))return@post
                val item=ChargerDevice(name.ifBlank{"指定设备"},addr,result.rssi)
                state.value=state.value.copy(devices=(state.value.devices.filterNot{it.address==addr}+item).sortedByDescending{it.rssi?:-127})
            }}
            override fun onScanFailed(errorCode:Int){handler.post{if(scan===this){stopScan();phase("扫描失败 code="+errorCode)}}}
        }
        scan=callback
        try{
            scanner.startScan(null,ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),callback)
            phase("正在扫描充电器（15秒）")
            handler.postDelayed({if(scan===callback){stopScan();phase("扫描结束，请选择设备")}},15000L)
        }catch(e:Exception){stopScan();phase("扫描异常 "+e.javaClass.simpleName)}
    }
    fun connect(device:ChargerDevice,withRetry:Boolean,handshakeAck:Boolean=false){
        if(closed||wanted)return
        stopScan()
        if(!permitted()){phase("需要蓝牙权限");return}
        if(!BluetoothAdapter.checkBluetoothAddress(device.address)){phase("无效 MAC 地址");return}
        retry.reset();ackMode=handshakeAck;autoRetry=withRetry&&!ackMode;target=device;wanted=true;generation++
        val limit=if(ackMode)30_000L else 5*60*1000L
        start=now();deadline=start+limit;log=ChargerDiagnosticLog()
        state.value=ChargerProbeState(phase="准备连接",target=device,active=true,ackMode=ackMode)
        event("目标 "+device.name+" "+device.address+"; retry="+autoRetry+"; ack_mode="+ackMode+"; selected service="+SERVICE)
        val gen=generation
        val end=Runnable{if(gen==generation&&wanted)stop("达到诊断时限")}
        endTask=end;handler.postDelayed(end,limit)
        begin()
    }
    private fun clearTimeout(){timeout?.let{handler.removeCallbacks(it)};timeout=null}
    private fun armTimeout(g:BluetoothGatt,label:String,ms:Long){
        clearTimeout()
        val r=Runnable{if(wanted&&gatt===g){event(label+" 超时");lost(g,"阶段超时 "+label)}}
        timeout=r;handler.postDelayed(r,ms)
    }
    private fun closeGatt(g:BluetoothGatt?,disconnect:Boolean){
        if(g==null)return
        if(gatt===g)gatt=null
        if(disconnect)runCatching{g.disconnect()}
        runCatching{g.close()}
    }
    private fun begin(){
        if(!wanted||closed)return
        val d=target?:return
        if(!permitted()){stop("蓝牙权限失效");return}
        val a=adapter
        if(a==null||!runCatching{a.isEnabled}.getOrDefault(false)){stop("蓝牙已关闭");return}
        connectedAt=null;subscribedAt=null
        assembler=ChargerStatusAssembler()
        handshake=ChargerHandshakeAck();ackPending=false;ackTx=null
        state.value=state.value.copy(attempt=state.value.attempt+1,reading=null,crcOk=0,rejectedFrames=0)
        phase("连接尝试 "+state.value.attempt)
        val callback=object:BluetoothGattCallback(){
            override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int){handler.post{
                if(gatt!==g||!wanted)return@post
                event("connection status="+status+" newState="+newState)
                if(status!=BluetoothGatt.GATT_SUCCESS||newState==BluetoothProfile.STATE_DISCONNECTED){
                    lost(g,"GATT status="+status+" state="+newState);return@post
                }
                if(newState==BluetoothProfile.STATE_CONNECTED){
                    connectedAt=now();phase("已连接；发现服务")
                    if(!runCatching{g.discoverServices()}.getOrDefault(false)){lost(g,"发现服务调用失败")}
                    else armTimeout(g,"服务发现",10000L)
                }
            }}
            override fun onServicesDiscovered(g:BluetoothGatt,status:Int){handler.post{
                if(gatt!==g||!wanted)return@post
                event("services status="+status)
                if(status!=BluetoothGatt.GATT_SUCCESS){lost(g,"服务发现 status="+status);return@post}
                val svc=g.getService(SERVICE)
                val rx=svc?.getCharacteristic(RX)
                val desc=rx?.getDescriptor(CCCD)
                if(rx==null||desc==null||(rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY)==0){
                    stop("不匹配 AE30/AE02 通知协议；未发送任何业务指令");return@post
                }
                if(ackMode){
                    val tx=svc?.getCharacteristic(TX)
                    if(tx==null||(tx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)==0){
                        stop("不匹配 AE01 传输确认特征；未写入");return@post
                    }
                    ackTx=tx
                }
                event("verified service="+SERVICE+" characteristic="+RX+" cccd="+CCCD)
                if(!runCatching{g.setCharacteristicNotification(rx,true)}.getOrDefault(false)){
                    lost(g,"本地通知注册失败");return@post
                }
                // Standard CCCD; explicit ACK mode additionally allows two fixed transport confirmations.
                val ok=runCatching{
                    if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(desc,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)==0
                    else {desc.value=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;g.writeDescriptor(desc)}
                }.getOrDefault(false)
                if(!ok){lost(g,"CCCD订阅请求失败");return@post}
                phase("等待 AE02 订阅确认");armTimeout(g,"CCCD",8000L)
            }}
            override fun onDescriptorWrite(g:BluetoothGatt,descriptor:BluetoothGattDescriptor,status:Int){handler.post{
                if(gatt!==g||!wanted||descriptor.uuid!=CCCD||descriptor.characteristic.uuid!=RX||descriptor.characteristic.service.uuid!=SERVICE)return@post
                event("CCCD write status="+status)
                if(status==BluetoothGatt.GATT_SUCCESS){clearTimeout();subscribedAt=now();phase("AE02 已订阅，等待原始数据");if(ackMode)armTimeout(g,"握手首包",10000L)}
                else lost(g,"CCCD status="+status)
            }}
            override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,status:Int){handler.post{
                if(gatt!==g||!wanted||!ackMode||!ackPending||c.uuid!=TX||c.service.uuid!=SERVICE)return@post
                ackPending=false
                if(status!=BluetoothGatt.GATT_SUCCESS){stop("传输确认写入回调失败 status="+status);return@post}
                state.value=state.value.copy(ackCallbacks=state.value.ackCallbacks+1)
                event("ACK transport write callback success")
                if(handshake.state==ChargerHandshakeAck.State.COMPLETE){
                    clearTimeout()
                    stop("握手首段接收完整；尚未完成独立认证")
                }
            }}
            @Deprecated("Legacy Android callback")
            override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){
                @Suppress("DEPRECATION") val bytes=c.value?.clone()?:return
                received(g,c,bytes)
            }
            override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){received(g,c,value.clone())}
        }
        try{
            val g=a.getRemoteDevice(d.address).connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE)
            if(g==null){lost(null,"connectGatt 返回空");return}
            gatt=g;armTimeout(g,"连接",15000L)
        }catch(e:Exception){lost(null,"连接异常 "+e.javaClass.simpleName)}
    }
    private fun received(g:BluetoothGatt,c:BluetoothGattCharacteristic,bytes:ByteArray){
        handler.post{
            if(gatt!==g||!wanted||c.uuid!=RX||c.service.uuid!=SERVICE)return@post
            if(ackMode){receiveHandshake(g,bytes);return@post}
            val hex=ChargerDiagnosticLog.hex(bytes)
            val reading=assembler.accept(bytes,System.currentTimeMillis())
            state.value=state.value.copy(reading=reading?:state.value.reading,crcOk=assembler.crcOk,rejectedFrames=assembler.rejected,notifications=state.value.notifications+1,bytes=state.value.bytes+bytes.size,lastHex=hex,phase="收到 AE02 通知")
            event("RX AE02 len="+bytes.size+" "+hex)
        }
    }
    private fun receiveHandshake(g:BluetoothGatt,bytes:ByteArray){
        // No opaque handshake data in logs, exported report or UI in this mode.
        val action=handshake.accept(bytes)
        state.value=state.value.copy(notifications=state.value.notifications+1,bytes=state.value.bytes+bytes.size,
            handshakeBytes=handshake.payloadBytes,handshakeComplete=handshake.state==ChargerHandshakeAck.State.COMPLETE,
            lastHex="握手载荷已隐藏 · "+action.name)
        event("handshake RX len="+bytes.size+" result="+action.name+" payload_bytes="+handshake.payloadBytes)
        when(action){
            ChargerHandshakeAck.Action.REJECT->stop("收到非预期握手分包；停止，不再写入")
            ChargerHandshakeAck.Action.FRAGMENT->phase("接收握手首段 "+handshake.payloadBytes+"/136 字节")
            ChargerHandshakeAck.Action.HEADER_ACK,ChargerHandshakeAck.Action.END_ACK->{
                val limit=if(action==ChargerHandshakeAck.Action.HEADER_ACK)0 else 1
                val tx=ackTx
                if(tx==null||ackPending||state.value.ackSubmitted!=limit||subscribedAt==null){
                    stop("传输确认条件不满足；停止");return
                }
                // The only non-CCCD write in this explicit mode is fixed 0x06.
                val ack=byteArrayOf(0x06)
                ackPending=true
                val ok=runCatching{
                    if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(tx,ack,BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)==0
                    else{tx.writeType=BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;tx.value=ack;g.writeCharacteristic(tx)}
                }.getOrDefault(false)
                if(!ok){ackPending=false;stop("传输确认提交失败");return}
                state.value=state.value.copy(ackSubmitted=state.value.ackSubmitted+1)
                event("ACK transport submitted "+state.value.ackSubmitted)
                phase(if(limit==0)"已提交首包确认，等待分包" else "首段收齐，等待结束确认回调")
                armTimeout(g,if(limit==0)"握手分包" else "结束确认回调",if(limit==0)8000L else 2000L)
            }
        }
    }
    private fun lost(g:BluetoothGatt?,reason:String){
        if(!wanted||(g!=null&&gatt!==g))return
        clearTimeout();val t=now()
        val detail=reason+"; connected_ms="+(connectedAt?.let{t-it}?:0)+"; subscribed_ms="+(subscribedAt?.let{t-it}?:0)
        state.value=state.value.copy(lastDisconnect=detail);event("断开 "+detail)
        closeGatt(g,true)
        val delay=if(autoRetry)retry.nextDelay()else null
        if(delay==null||t+delay>=deadline){stop("诊断结束：已断开 / 重连次数用尽");return}
        phase("将在 "+delay+"ms 后重连")
        val gen=generation
        val r=Runnable{if(wanted&&gen==generation&&!closed)begin()}
        retryTask=r;handler.postDelayed(r,delay)
    }
    fun stop(reason:String="用户结束诊断"){
        wanted=false;generation++;ackPending=false;ackTx=null
        stopScan();clearTimeout()
        retryTask?.let{handler.removeCallbacks(it)};retryTask=null
        endTask?.let{handler.removeCallbacks(it)};endTask=null
        closeGatt(gatt,true)
        state.value=state.value.copy(active=false)
        phase(reason)
    }
    fun close(){if(!closed){stop("页面关闭");closed=true;handler.removeCallbacksAndMessages(null)}}
}
