package com.sockc.motodash.presence;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.ScanFilter;
import android.companion.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public final class LabActivity extends Activity {
    private LinearLayout root;private TextView status,logs,chosen;private EditText threshold,seconds;
    private String selected=""; private CheckBox balanced;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refresh=new Runnable(){public void run(){update();handler.postDelayed(this,1000);}};
    private void label(String t){TextView x=new TextView(this);x.setText(t);x.setTextSize(16);x.setPadding(0,12,0,4);root.addView(x);}
    private void button(String t,Runnable action){Button b=new Button(this);b.setText(t);b.setAllCaps(false);b.setOnClickListener(v->action.run());root.addView(b);}
    private EditText number(int value,boolean signed){EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|(signed?android.text.InputType.TYPE_NUMBER_FLAG_SIGNED:0));e.setText(Integer.toString(value));root.addView(e);return e;}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        ScrollView scroll=new ScrollView(this);root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(16*getResources().getDisplayMetrics().density);root.setPadding(pad,pad,pad,pad);scroll.addView(root);setContentView(scroll);scroll.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;});
        TextView title=new TextView(this);title.setText("Smart Presence · 0.2");title.setTextSize(25);root.addView(title);
        label("独立测试 APK。仅监听指定蓝牙广播，不连接车辆、不启动小牛或正式 Dash。");
        status=new TextView(this);root.addView(status);
        button("授予蓝牙及通知权限",()->{
            ArrayList<String> ps=new ArrayList<>();ps.add(Manifest.permission.BLUETOOTH_SCAN);ps.add(Manifest.permission.BLUETOOTH_CONNECT);
            if(Build.VERSION.SDK_INT>=33)ps.add(Manifest.permission.POST_NOTIFICATIONS);
            requestPermissions(ps.toArray(new String[0]),11);
        });
        selected=Lab.p(this).getString("address","");
        chosen=new TextView(this);root.addView(chosen);showTarget();
        button("选择已配对的原车蓝牙",this::pick);
        label("靠近阈值 · dBm（建议初测 -70）");
        threshold=number(Lab.p(this).getInt("threshold",-70),true);
        label("连续确认秒数（1–10；至少3个有效样本）");
        seconds=number(Lab.p(this).getInt("seconds",3),false);
        label("远离阈值＝靠近阈值减15 dB，连续弱信号30秒重新布防。无广播不直接认定远离。");
        balanced=new CheckBox(this);balanced.setText("平衡扫描（实验：比较响应速度与耗电）");balanced.setChecked(Lab.p(this).getBoolean("balanced",false));root.addView(balanced);
        button("开启 / 重新布防（保存参数）",this::arm);
        button("关闭监听",()->{Lab.disable(this);update();});
        label("可选 Companion 关联：用于对比原生设备出现/消失回调，不代替 RSSI。");
        button("关联当前车辆（系统确认）",this::associate);
        button("开启 Companion 出现/离开监听",this::observe);
        button("解除 Companion 关联",this::disassociate);
        button("复制诊断日志",()->{
            ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Smart Presence",report()));
            Toast.makeText(this,"已复制",Toast.LENGTH_SHORT).show();
        });
        button("清空诊断日志",()->{Lab.p(this).edit().remove("log").commit();update();});
        logs=new TextView(this);logs.setTextSize(12);logs.setTypeface(android.graphics.Typeface.MONOSPACE);logs.setTextIsSelectable(true);root.addView(logs);update();
    }
    private void showTarget(){chosen.setText(selected.isEmpty()?"未选择车辆":"车辆已选 · "+selected.substring(Math.max(0,selected.length()-5)));}
    private void pick(){
        if(!Lab.permitted(this)){toast("先授予蓝牙权限");return;}
        if(Lab.p(this).getBoolean("enabled",false)){toast("请先关闭监听再切换车辆");return;}
        try{
            ArrayList<BluetoothDevice> ds=new ArrayList<>(Lab.adapter(this).getBondedDevices());
            ds.sort(Comparator.comparing(d->Objects.toString(d.getName(),"")));
            if(ds.isEmpty()){toast("无已配对设备");return;}
            String[] names=new String[ds.size()];
            for(int j=0;j<ds.size();j++){BluetoothDevice d=ds.get(j);names[j]=Objects.toString(d.getName(),"未知名称")+" · "+d.getAddress();}
            new AlertDialog.Builder(this).setTitle("仅选择你自己的小牛原车").setItems(names,(d,index)->{selected=ds.get(index).getAddress();showTarget();}).show();
        }catch(Exception e){toast("读取配对设备失败");}
    }
    private void arm(){
        if(!Lab.permitted(this)||!BluetoothAdapter.checkBluetoothAddress(selected)){toast("需要权限及已选车辆");return;}
        try{
            int r=Integer.parseInt(threshold.getText().toString()),s=Integer.parseInt(seconds.getText().toString());
            if(r< -85||r> -40||s<1||s>10){toast("阈值 -85～-40，秒数1～10");return;}
            Lab.arm(this,selected,r,s,balanced.isChecked());update();
        }catch(NumberFormatException e){toast("请输入有效数字");}
    }
    private CompanionDeviceManager cdm(){return getSystemService(CompanionDeviceManager.class);}
    private boolean cdmReady(){return getPackageManager().hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)&&cdm()!=null&&BluetoothAdapter.checkBluetoothAddress(selected);}
    private void associate(){
        if(!cdmReady()||!Lab.permitted(this)){toast("需要选定车辆及蓝牙权限");return;}
        if(!Lab.target(this,selected)){toast("请先开启当前车辆监听");return;}
        try{
            if(cdm().getAssociations().stream().anyMatch(a->a.equalsIgnoreCase(selected))){toast("已关联，可直接开启 Companion 监听");return;}
            BluetoothLeDeviceFilter f=new BluetoothLeDeviceFilter.Builder().setScanFilter(new ScanFilter.Builder().setDeviceAddress(selected).build()).build();
            cdm().associate(new AssociationRequest.Builder().addDeviceFilter(f).setSingleDevice(true).build(),new CompanionDeviceManager.Callback(){
                @Override public void onDeviceFound(IntentSender sender){try{startIntentSenderForResult(sender,22,null,0,0,0);}catch(Exception e){toast("系统关联窗口失败");}}
                @Override public void onFailure(CharSequence m){Lab.log(LabActivity.this,"CDM_ASSOCIATE_FAILED");toast("关联失败或未发现车辆");}
            },handler);
        }catch(Exception e){Lab.log(this,"CDM_ASSOCIATE_ERROR "+e.getClass().getSimpleName());toast("系统关联不可用");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==22){Lab.log(this,"CDM_ASSOCIATION_RESULT "+result);if(result==RESULT_OK)observe();}
    }
    private void observe(){
        if(!cdmReady()||!Lab.target(this,selected)){toast("请先开启当前车辆监听");return;}
        try{
            if(cdm().getAssociations().stream().noneMatch(a->a.equalsIgnoreCase(selected))){toast("未关联，请先完成系统确认");return;}
            Lab.observe(this,"USER");update();
        }catch(Exception e){Lab.log(this,"CDM_OBSERVE_ERROR "+e.getClass().getSimpleName());toast("开启失败，查看日志");}
    }
    private void disassociate(){
        if(!cdmReady())return;
        try{if(cdm().getAssociations().stream().anyMatch(a->a.equalsIgnoreCase(selected))){try{cdm().stopObservingDevicePresence(selected);}catch(Exception ignored){}cdm().disassociate(selected);Lab.p(this).edit().putBoolean("observe",false).commit();Lab.log(this,"CDM_DISASSOCIATED");}}catch(Exception e){Lab.log(this,"CDM_REMOVE_ERROR "+e.getClass().getSimpleName());}
    }
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    private String report(){return "Smart Presence Lab 0.2\nAndroid="+Build.VERSION.SDK_INT+"\nenabled="+Lab.p(this).getBoolean("enabled",false)+" visit="+Lab.gate(this).state+" requests="+Lab.gate(this).requests+" CDM="+Lab.associated(this,Lab.p(this).getString("address",""))+" observe="+Lab.p(this).getBoolean("observe",false)+" balanced="+Lab.p(this).getBoolean("balanced",false)+" latch="+Lab.p(this).getBoolean("latched",false)+" threshold="+Lab.p(this).getInt("threshold",-70)+" duration="+Lab.p(this).getInt("seconds",3)+"s\n"+Lab.p(this).getString("log","");}
    private void update(){if(status==null)return;status.setText((Lab.p(this).getBoolean("enabled",false)?"已请求监听":"已关闭")+" · "+("本次状态 "+Lab.gate(this).state)+" · "+(Lab.permitted(this)?"权限已授予":"需要授权"));logs.setText(report());}
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(refresh);Lab.log(this,"UI_RESUMED");handler.post(refresh);}
    @Override protected void onPause(){handler.removeCallbacks(refresh);super.onPause();}
}
