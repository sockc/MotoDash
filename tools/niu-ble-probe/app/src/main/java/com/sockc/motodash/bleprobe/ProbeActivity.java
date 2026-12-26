package com.sockc.motodash.bleprobe;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.util.*;

@SuppressLint("MissingPermission")
public final class ProbeActivity extends Activity {
    private static final UUID SERVICE=UUID.fromString("8ec94e30-f315-4f60-9fb8-838830daea52");
    private static final UUID NOTIFY=UUID.fromString("8ec94e31-f315-4f60-9fb8-838830daea52");
    private static final UUID CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private final Handler h=new Handler(Looper.getMainLooper());
    private final ArrayList<BluetoothDevice> devices=new ArrayList<>();
    private BluetoothAdapter adapter;
    private BluetoothGatt link;
    private BluetoothDevice selected;
    private BluetoothGattCharacteristic target;
    private ProbeStats stats=new ProbeStats();
    private Spinner spinner;
    private TextView output;
    private Button refresh, baseline, enhanced, stop;
    private CheckBox cold;
    private final StringBuilder events=new StringBuilder();
    private long start;
    private boolean running, plus, retried;
    private int phase; // 1 connect, 2 discover, 3 CCCD, 4 MTU, 5 PHY, 6 observe
    private int generation;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        adapter=getSystemService(BluetoothManager.class).getAdapter();
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(16,32,16,16);
        TextView heading=new TextView(this);heading.setText("MotoDash BLE V0.5 · 独立实验");heading.setTextSize(22);root.addView(heading);
        TextView info=new TextView(this);info.setText("只选择已配对的原车设备。请停车测试。无定位、无后台、无车辆命令。每次监听最多60秒。"); root.addView(info);
        spinner=new Spinner(this);root.addView(spinner);
        refresh=button(root,"刷新已配对设备",v->load());
        cold=new CheckBox(this);cold.setText("已手动停止官方 App 并重新开关蓝牙（自报）");root.addView(cold);
        baseline=button(root,"A · 标准订阅",v->begin(false));
        enhanced=button(root,"B · 标准订阅 + MTU / PHY 观察",v->begin(true));
        stop=button(root,"停止",v->finishRun("manual stop"));
        button(root,"复制脱敏报告",v->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("BLE V0.5",report()));Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show();});
        ScrollView scroll=new ScrollView(this);output=new TextView(this);output.setTextIsSelectable(true);scroll.addView(output);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
        controls();load();
    }
    private Button button(LinearLayout p,String text,View.OnClickListener action){Button b=new Button(this);b.setText(text);b.setOnClickListener(action);p.addView(b);return b;}
    private boolean allowed(){return Build.VERSION.SDK_INT<31||checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    private void load(){
        if(running)return;
        if(!allowed()){requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},10);return;}
        devices.clear();ArrayList<String> names=new ArrayList<>();
        if(adapter!=null&&adapter.isEnabled())for(BluetoothDevice d:adapter.getBondedDevices()){devices.add(d);names.add((d.getName()==null?"未命名":d.getName())+" · "+d.getAddress());}
        spinner.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names));
        controls();
        if(devices.isEmpty())output.setText("没有已配对设备。请检查蓝牙与系统配对状态。");
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==10&&allowed())load();}
    private void controls(){refresh.setEnabled(!running);spinner.setEnabled(!running);cold.setEnabled(!running);baseline.setEnabled(!running&&!devices.isEmpty());enhanced.setEnabled(!running&&!devices.isEmpty());stop.setEnabled(running);}
    private String report(){return "MotoDash BLE V0.5 | standard BLE only | "+(running?"running":"stopped")+"\n"+stats.report()+"\n"+events;}
    private void render(){output.setText(report());}
    private void event(String s){events.append("+").append(SystemClock.elapsedRealtime()-start).append("ms ").append(s).append('\n');render();}
    private void begin(boolean advanced){
        if(running||!allowed()||adapter==null||!adapter.isEnabled()||spinner.getSelectedItemPosition()<0)return;
        selected=devices.get(spinner.getSelectedItemPosition());
        if(selected.getBondState()!=BluetoothDevice.BOND_BONDED){output.setText("设备未配对，请先使用官方授权流程。");return;}
        running=true;plus=advanced;retried=false;stats=new ProbeStats();events.setLength(0);start=SystemClock.elapsedRealtime();generation++;
        controls();event("profile="+(plus?"B":"A")+" coldSelfReported="+cold.isChecked()+" bond=BONDED");
        int run=generation;h.postDelayed(()->{if(running&&generation==run)finishRun("60s limit");},60000);
        connect();
    }
    private void connect(){
        if(!running)return;
        phase=1;target=null;event("connect LE");
        try{link=selected.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);if(link==null){finishRun("connect start failed");return;} deadline(link,1);}
        catch(SecurityException|IllegalStateException e){finishRun("connect unavailable");}
    }
    private boolean live(BluetoothGatt g){return running&&g==link;}
    private void deadline(BluetoothGatt g,int p){h.postDelayed(()->{if(live(g)&&phase==p){event("phase timeout="+p);if(p==4||p==5){phase=6;event("observe; optional configuration incomplete");}else finishRun("GATT timeout");}},9000);}
    private void closeLink(){BluetoothGatt old=link;link=null;target=null;if(old!=null){try{old.disconnect();}catch(RuntimeException ignored){}try{old.close();}catch(RuntimeException ignored){}}}
    private void finishRun(String reason){if(!running)return;running=false;generation++;event(reason);closeLink();controls();}
    private void disconnected(int status){event("disconnect status="+status);closeLink();if(!retried&&adapter.isEnabled()){retried=true;event("one bounded reconnect");int run=generation;h.postDelayed(()->{if(running&&generation==run&&adapter.isEnabled())connect();else if(running&&generation==run)finishRun("Bluetooth off");},1500);}else finishRun("disconnected");}
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){h.post(()->{if(!live(g))return;if(status!=0||state==BluetoothProfile.STATE_DISCONNECTED){disconnected(status);return;}if(state==BluetoothProfile.STATE_CONNECTED&&phase==1){event("connected bond="+selected.getBondState());phase=2;if(g.discoverServices())deadline(g,2);else finishRun("discover start failed");}});}
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){h.post(()->{if(!live(g)||phase!=2)return;event("discovery status="+status);if(status!=0){finishRun("discovery failed");return;}
            BluetoothGattService svc=g.getService(SERVICE);target=svc==null?null:svc.getCharacteristic(NOTIFY);
            if(target==null||(target.getProperties()&BluetoothGattCharacteristic.PROPERTY_NOTIFY)==0){finishRun("known notify missing");return;}
            BluetoothGattDescriptor d=target.getDescriptor(CCCD);
            if(d==null||!g.setCharacteristicNotification(target,true)){finishRun("notification setup failed");return;}
            phase=3;boolean ok;if(Build.VERSION.SDK_INT>=33)ok=g.writeDescriptor(d,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)==BluetoothStatusCodes.SUCCESS;
            else{d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);ok=g.writeDescriptor(d);}
            event("standard CCCD start="+ok);if(ok)deadline(g,3);else finishRun("CCCD start failed");
        });}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){h.post(()->{if(!live(g)||phase!=3||d.getCharacteristic()!=target||!CCCD.equals(d.getUuid()))return;event("CCCD callback="+status);if(status!=0){finishRun("CCCD failed");return;}if(!plus){phase=6;event("observe A");return;}phase=4;boolean ok=g.requestMtu(512);event("requestMtu(512)="+ok);if(ok)deadline(g,4);else{phase=6;event("observe; MTU request declined");}});}
        @Override public void onMtuChanged(BluetoothGatt g,int mtu,int status){h.post(()->{if(!live(g))return;event("MTU callback value="+mtu+" status="+status);if(phase!=4)return;phase=5;g.readPhy();deadline(g,5);});}
        @Override public void onPhyRead(BluetoothGatt g,int tx,int rx,int status){h.post(()->{if(!live(g)||phase!=5)return;event("PHY tx="+tx+" rx="+rx+" status="+status);phase=6;event("observe B");});}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){capture(g,c,value);}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){if(Build.VERSION.SDK_INT<33)capture(g,c,c.getValue());}
    };
    private void capture(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){
        if(!NOTIFY.equals(c.getUuid())||!SERVICE.equals(c.getService().getUuid()))return;
        byte[] copy=value==null?null:value.clone();long when=SystemClock.elapsedRealtime();
        h.post(()->{if(!live(g)||phase<3)return;stats.receive(copy,when-start);render();});
    }
    @Override protected void onStop(){finishRun("screen left; link closed");super.onStop();}
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);closeLink();super.onDestroy();}
}
