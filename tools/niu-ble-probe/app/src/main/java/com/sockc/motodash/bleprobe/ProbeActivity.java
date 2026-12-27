package com.sockc.motodash.bleprobe;
import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;

@SuppressLint("MissingPermission")
public final class ProbeActivity extends Activity {
    private final Handler h=new Handler(Looper.getMainLooper());
    private final ArrayList<BluetoothDevice> devices=new ArrayList<>();
    private Spinner picker;
    private Button start, stop, launch, refresh;
    private TextView speed, log;
    private CheckBox auto;
    private final Runnable render=new Runnable(){@Override public void run(){draw();h.postDelayed(this,500);}};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(16,24,16,12);
        TextView title=new TextView(this);title.setText("MotoDash Smart BLE V0.1");title.setTextSize(23);root.addView(title);
        TextView info=new TextView(this);info.setText("独立测试 · 标准BLE · 无GPS\n锁屏保持监听；只在链路断开时有限重连。停车初始化官方，不自动弹出界面。");root.addView(info);
        picker=new Spinner(this);root.addView(picker);
        refresh=button(root,"刷新已配对设备",v->load());
        start=button(root,"开始持续监听",v->begin());
        speed=new TextView(this);speed.setTextSize(26);root.addView(speed);
        auto=new CheckBox(this);auto.setText("本次启动官方后，收到有效帧时自动Root停止（默认关闭）");root.addView(auto);
        launch=button(root,"停车：启动官方 App 初始化",v->launchOfficial());
        button(root,"取消自动停止授权",v->{if(SmartService.active)send(SmartService.CANCEL);auto.setChecked(false);});
        stop=button(root,"停止监听并休眠",v->send(SmartService.STOP));
        button(root,"复制脱敏报告",v->{getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Smart BLE",SmartService.snapshot()));});
        ScrollView sc=new ScrollView(this);log=new TextView(this);log.setTextIsSelectable(true);sc.addView(log);root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);load();draw();
    }
    private Button button(LinearLayout root,String text,View.OnClickListener action){Button b=new Button(this);b.setText(text);b.setOnClickListener(action);root.addView(b);return b;}
    private boolean allowed(){return Build.VERSION.SDK_INT<31||checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    private void load(){
        if(SmartService.active)return;
        if(!allowed()){requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},10);return;}
        devices.clear();ArrayList<String> names=new ArrayList<>();
        BluetoothManager bm=getSystemService(BluetoothManager.class);BluetoothAdapter a=bm==null?null:bm.getAdapter();
        if(a!=null&&a.isEnabled())for(BluetoothDevice d:a.getBondedDevices()){devices.add(d);names.add((d.getName()==null?"未命名":d.getName())+" · "+d.getAddress());}
        picker.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names));draw();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==10&&allowed())load();}
    private void begin(){
        if(!allowed()||SmartService.active||picker.getSelectedItemPosition()<0)return;
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},11);return;}
        Intent i=new Intent(this,SmartService.class).setAction(SmartService.START).putExtra("address",devices.get(picker.getSelectedItemPosition()).getAddress());
        try{startForegroundService(i);}catch(RuntimeException e){Toast.makeText(this,"无法开启前台监听",Toast.LENGTH_LONG).show();}
    }
    private void send(String action){if(SmartService.active)startService(new Intent(this,SmartService.class).setAction(action));}
    private void launchOfficial(){
        if(!SmartService.active||!SmartService.ready)return;
        Intent launchIntent=getPackageManager().getLaunchIntentForPackage(SmartService.NIU);
        if(launchIntent==null){Toast.makeText(this,"未安装官方 App 或入口不可用",Toast.LENGTH_LONG).show();return;}
        boolean opt=auto.isChecked();
        if(opt&&SmartPolicy.fresh(SystemClock.elapsedRealtime(),SmartService.lastSpeed)){Toast.makeText(this,"当前已有速度数据，无需重新初始化",Toast.LENGTH_LONG).show();return;}
        new AlertDialog.Builder(this).setTitle("仅停车时执行").setMessage(opt?"将打开正常官方界面；若90秒内收到至少3帧有效速度，将通过Root强行停止官方 App。官方原有后台任务也会停止。":"将打开官方 App 正常连接车辆。完成后可返回本工具，手动停止官方。")
            .setNegativeButton("取消",null).setPositiveButton("确认", (d,w)->{
                try{
                    startService(new Intent(this,SmartService.class).setAction(SmartService.ARM).putExtra("autoStop",opt));
                    startActivity(launchIntent);auto.setChecked(false);
                }catch(RuntimeException e){send(SmartService.CANCEL);Toast.makeText(this,"官方启动请求失败",Toast.LENGTH_LONG).show();}
            }).show();
    }
    private void draw(){
        boolean running=SmartService.active;
        start.setEnabled(!running&&!devices.isEmpty());refresh.setEnabled(!running);picker.setEnabled(!running);stop.setEnabled(running);launch.setEnabled(running&&SmartService.ready);
        boolean fresh=SmartPolicy.fresh(SystemClock.elapsedRealtime(),SmartService.lastSpeed);
        speed.setText(fresh?"原车候选 "+SmartService.latest+" km/h"+(SmartService.latest>25?" · 高速未验证":""):"原车速度 —（等待新帧）");
        String report=SmartService.snapshot();if(!report.contentEquals(log.getText()))log.setText(report);
    }
    @Override protected void onResume(){super.onResume();h.removeCallbacks(render);h.post(render);}
    @Override protected void onPause(){h.removeCallbacks(render);super.onPause();}
}
