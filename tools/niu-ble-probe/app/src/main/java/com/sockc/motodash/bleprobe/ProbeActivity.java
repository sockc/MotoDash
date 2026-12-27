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
    private Spinner spinner, scenario, planPicker;
    private EditText ageInput;
    private TextView output;
    private Button refresh, baseline, enhanced, stop;
    private final ArrayList<String> summaries=new ArrayList<>();
    private long cycleStart, observeStart=-1, end, lastClose=-1, wallStart, ageAtStart=-1;
    private SessionPlan plan=SessionPlan.at(0);
    private Timeline timeline=new Timeline();
    private final StringBuilder timeBins=new StringBuilder();
    private int cycle, planned;
    private boolean between;
    private String condition="unspecified";
    private final StringBuilder events=new StringBuilder();
    private long start;
    private boolean running, plus;
    private int phase; // 1 connect, 2 discover, 3 CCCD, 4 MTU, 5 PHY, 6 observe
    private int generation;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        adapter=getSystemService(BluetoothManager.class).getAdapter();
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(16,32,16,16);
        TextView heading=new TextView(this);heading.setText("MotoDash BLE V0.7 · 会话实验");heading.setTextSize(22);root.addView(heading);
        TextView info=new TextView(this);info.setText("只选择已配对的原车设备。请停车测试。无定位、无后台、无车辆命令。独立对照：每次重新完成官方初始化，选定一个方案。"); root.addView(info);
        spinner=new Spinner(this);root.addView(spinner);
        refresh=button(root,"刷新已配对设备",v->load());
        scenario=new Spinner(this);scenario.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"请选择实际条件（自报）","官方停止＋手机蓝牙重启","官方已连接，保留后台","官方已连接后强行停止","官方停止后原车关电再上电","其他"}));root.addView(scenario);
        planPicker=new Spinner(this);planPicker.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"单次60秒","断开20秒（60+20+60秒）","断开30秒（60+30+60秒）","断开45秒（60+45+60秒）","断开60秒（60+60+60秒）","不断开140秒（20秒对照）","不断开150秒（30秒对照）","不断开165秒（45秒对照）","不断开180秒（60秒对照）"}));root.addView(planPicker);
        ageInput=new EditText(this);ageInput.setSingleLine(true);ageInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);ageInput.setHint("官方停止至现在约几秒（可留空）");root.addView(ageInput);
        baseline=button(root,"开始 · 标准订阅",v->begin(false));
        enhanced=button(root,"单次60秒 · MTU / PHY",v->{planPicker.setSelection(0);begin(true);});
        stop=button(root,"停止",v->finishRun("manual stop"));
        button(root,"复制脱敏报告",v->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("BLE V0.7",report()));Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show();});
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
    private void controls(){refresh.setEnabled(!running);spinner.setEnabled(!running);scenario.setEnabled(!running);planPicker.setEnabled(!running);ageInput.setEnabled(!running);baseline.setEnabled(!running&&!devices.isEmpty());enhanced.setEnabled(!running&&!devices.isEmpty());stop.setEnabled(running);}
    private String report(){
        long now=running?SystemClock.elapsedRealtime():end;
        StringBuilder r=new StringBuilder("MotoDash BLE V0.7 | standard BLE only | "+(running?"running":"stopped"))
            .append("\nconditionSelfReported=").append(condition).append(" elapsedMs=").append(start==0?0:Math.max(0,now-start)).append(" cycle=").append(cycle).append("/").append(planned).append(running&&between?" waiting":"").append(" plan=").append(plan.label()).append(" wallStartMs=").append(wallStart).append(" ageAtStartApproxMs=").append(ageAtStart)
            .append("\n");
        for(String summary:summaries)r.append(summary).append('\n');
        if(running&&!between)r.append("current cycle ").append(cycle).append(" ").append(stats.report()).append(" fieldCandidates=").append(stats.fieldReport()).append('\n');
        return r.append(events).append("\n5s bins (relative to run start; unverified fields):\n").append(timeBins).toString();
    }
    private void render(){output.setText(report());}
    private void event(String s){events.append("+").append(SystemClock.elapsedRealtime()-start).append("ms ").append(s).append('\n');render();}
    private void begin(boolean advanced){
        if(running||!allowed()||adapter==null||!adapter.isEnabled()||spinner.getSelectedItemPosition()<0)return;
        if(scenario.getSelectedItemPosition()==0){Toast.makeText(this,"请先选择实际测试条件",Toast.LENGTH_SHORT).show();return;}
        selected=devices.get(spinner.getSelectedItemPosition());
        if(selected.getBondState()!=BluetoothDevice.BOND_BONDED){output.setText("设备未配对，请先使用官方授权流程。");return;}
        condition=(String)scenario.getSelectedItem();
        plan=SessionPlan.at(planPicker.getSelectedItemPosition());
        ageAtStart=-1;
        String age=ageInput.getText().toString().trim();
        if(!age.isEmpty()){
            try{long sec=Long.parseLong(age);if(sec<0||sec>86400)throw new NumberFormatException();ageAtStart=sec*1000;}
            catch(NumberFormatException e){Toast.makeText(this,"请输入0—86400秒或留空",Toast.LENGTH_SHORT).show();return;}
        }
        running=true;plus=advanced;planned=plan.rounds();cycle=0;between=false;summaries.clear();events.setLength(0);timeBins.setLength(0);
        lastClose=-1;start=SystemClock.elapsedRealtime();wallStart=System.currentTimeMillis();generation++;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        controls();event("profile="+(plus?"B":"A")+" planned="+planned+" bond=BONDED");
        int run=generation;h.postDelayed(()->{if(running&&generation==run)finishRun("overall safety limit");},300000);
        nextCycle();
    }
    private void nextCycle(){
        if(!running)return;
        between=false;cycle++;stats=new ProbeStats();timeline=new Timeline();cycleStart=SystemClock.elapsedRealtime();observeStart=-1;
        event("cycle "+cycle+" start actualClientGapMs="+(lastClose<0?-1:cycleStart-lastClose)+" systemGattBefore="+systemGatt());connect();
    }
    private void observe(String label){
        phase=6;observeStart=SystemClock.elapsedRealtime();event(label);
        BluetoothGatt g=link;int run=generation;
        h.postDelayed(()->{if(running&&generation==run&&live(g)&&phase==6)completeCycle();},plan.observeMs());
    }
    private void archive(String reason){
        long now=SystemClock.elapsedRealtime();
        timeBins.append("cycle=").append(cycle).append('\n').append(timeline.report(cycleStart-start,now-cycleStart));
        summaries.add("cycle="+cycle+" result="+reason+" observeMs="+(observeStart<0?0:now-observeStart)+" startMs="+(cycleStart-start)+" "+stats.report()+" fieldCandidates="+stats.fieldReport());
    }
    private void completeCycle(){
        archive("observation complete");closeLink();lastClose=SystemClock.elapsedRealtime();phase=0;between=true;
        event("client closed; systemGattAfter="+systemGatt());
        if(cycle>=planned){finishRun("series complete");return;}
        if(stats.rx==0){finishRun("no initial notifications; paired comparison inconclusive");return;}
        long pause=plan.pauseMs();
        event("cycle "+cycle+" closed; wait "+pause+"ms");
        int run=generation;h.postDelayed(()->{if(running&&generation==run&&between){if(allowed()&&adapter.isEnabled())nextCycle();else finishRun("Bluetooth unavailable during gap");}},pause);
    }
    private String systemGatt(){
        try{return Integer.toString(getSystemService(BluetoothManager.class).getConnectionState(selected,BluetoothProfile.GATT));}
        catch(RuntimeException e){return "unavailable";}
    }
    private void connect(){
        if(!running)return;
        phase=1;target=null;event("connect LE");
        try{link=selected.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);if(link==null){finishRun("connect start failed");return;} deadline(link,1);}
        catch(SecurityException|IllegalStateException e){finishRun("connect unavailable");}
    }
    private boolean live(BluetoothGatt g){return running&&g==link;}
    private void deadline(BluetoothGatt g,int p){h.postDelayed(()->{if(live(g)&&phase==p){event("phase timeout="+p);if(p==4||p==5){observe("observe; optional configuration incomplete");}else finishRun("GATT timeout");}},9000);}
    private void closeLink(){BluetoothGatt old=link;link=null;target=null;if(old!=null){try{old.disconnect();}catch(RuntimeException ignored){}try{old.close();}catch(RuntimeException ignored){}}}
    private void finishRun(String reason){if(!running)return;if(!between&&cycle>0)archive(reason);end=SystemClock.elapsedRealtime();running=false;generation++;event(reason);closeLink();getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);controls();}
    private void disconnected(int status){event("disconnect status="+status);finishRun("unexpected disconnect; separate retry required");}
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
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){h.post(()->{if(!live(g)||phase!=3||d.getCharacteristic()!=target||!CCCD.equals(d.getUuid()))return;event("CCCD callback="+status);if(status!=0){finishRun("CCCD failed");return;}if(!plus){observe("observe A");return;}phase=4;boolean ok=g.requestMtu(512);event("requestMtu(512)="+ok);if(ok)deadline(g,4);else{observe("observe; MTU request declined");}});}
        @Override public void onMtuChanged(BluetoothGatt g,int mtu,int status){h.post(()->{if(!live(g))return;event("MTU callback value="+mtu+" status="+status);if(phase!=4)return;phase=5;g.readPhy();deadline(g,5);});}
        @Override public void onPhyRead(BluetoothGatt g,int tx,int rx,int status){h.post(()->{if(!live(g)||phase!=5)return;event("PHY tx="+tx+" rx="+rx+" status="+status);observe("observe B");});}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){capture(g,c,value);}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){if(Build.VERSION.SDK_INT<33)capture(g,c,c.getValue());}
    };
    private void capture(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){
        if(!NOTIFY.equals(c.getUuid())||!SERVICE.equals(c.getService().getUuid()))return;
        byte[] copy=value==null?null:value.clone();long when=SystemClock.elapsedRealtime();
        h.post(()->{if(!live(g)||phase<3)return;stats.receive(copy,when-cycleStart);timeline.receive(copy,when-cycleStart);render();});
    }
    @Override protected void onStop(){finishRun("screen left; link closed");super.onStop();}
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);closeLink();super.onDestroy();}
}
