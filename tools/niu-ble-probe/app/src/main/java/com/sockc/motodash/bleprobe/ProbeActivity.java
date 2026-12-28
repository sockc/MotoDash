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
    private Button start, stop, launch, refresh, rootCheck, verify, parkedStart, unattendedStart;
    private TextView rootState;
    private boolean checking;
    private TextView speed, log;
    private CheckBox auto, resumeBt, smartStop;
    private long parkedUntil=-1;
    private boolean parkedAutoStop;
    private android.content.SharedPreferences prefs;
    private final Runnable render=new Runnable(){@Override public void run(){draw();h.postDelayed(this,1000);}};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(16,24,16,12);
        TextView title=new TextView(this);title.setText("MotoDash Smart BLE V0.7.1");title.setTextSize(23);root.addView(title);
        TextView info=new TextView(this);info.setText("独立测试 · 标准BLE · 无GPS\n锁屏保持监听；只在链路断开时有限重连。停车一键启动可按需初始化；另可授权锁屏无人值守实验（非默认）。");root.addView(info);
        SmartService.restore(this);prefs=getSharedPreferences("settings",MODE_PRIVATE);
        picker=new Spinner(this);root.addView(picker);
        LinearLayout row1=new LinearLayout(this);root.addView(row1);
        refresh=small(row1,"刷新设备",v->load());start=small(row1,"开始监听",v->begin(false));
        parkedStart=button(root,"停车一键启动（连接后按需初始化）",v->confirmParked());
        unattendedStart=button(root,"锁屏无人值守实验（本次授权）",v->confirmUnattended());
        speed=new TextView(this);speed.setTextSize(26);root.addView(speed);
        rootState=new TextView(this);root.addView(rootState);
        LinearLayout row2=new LinearLayout(this);root.addView(row2);
        rootCheck=small(row2,"检测/授权 Root",v->checkRoot());verify=small(row2,"核验官方已停止",v->send(SmartService.VERIFY));
        auto=new CheckBox(this);auto.setText("初始化后自动Root停止（记忆设置，启动时确认）");auto.setChecked(prefs.getBoolean("autoStop",false));root.addView(auto);
        auto.setOnCheckedChangeListener((b1,checked)->prefs.edit().putBoolean("autoStop",checked).apply());
        smartStop=new CheckBox(this);smartStop.setText("智能省电停止（实验；不勾选=稳定模式）");smartStop.setChecked(false);root.addView(smartStop);
        resumeBt=new CheckBox(this);resumeBt.setText("蓝牙恢复时自动重连（本次监听期间）");resumeBt.setChecked(prefs.getBoolean("autoResume",true));root.addView(resumeBt);
        resumeBt.setOnCheckedChangeListener((b1,checked)->prefs.edit().putBoolean("autoResume",checked).apply());
        launch=button(root,"停车：启动官方 App 初始化",v->launchOfficial());
        LinearLayout row3=new LinearLayout(this);root.addView(row3);
        small(row3,"取消自动操作",v->{parkedUntil=-1;if(SmartService.active)send(SmartService.CANCEL);auto.setChecked(false);});
        stop=small(row3,"停止监听",v->{parkedUntil=-1;send(SmartService.STOP);});
        LinearLayout row4=new LinearLayout(this);root.addView(row4);
        small(row4,"复制报告",v->{getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Smart BLE",SmartService.snapshot()));});
        small(row4,"官方入口检查",v->inspectOfficial());
        ScrollView sc=new ScrollView(this);log=new TextView(this);log.setTextIsSelectable(true);sc.addView(log);root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);load();draw();
    }
    private Button button(LinearLayout root,String text,View.OnClickListener action){Button b=new Button(this);b.setText(text);b.setOnClickListener(action);root.addView(b);return b;}
    private Button small(LinearLayout row,String text,View.OnClickListener action){Button b=new Button(this);b.setText(text);b.setOnClickListener(action);row.addView(b,new LinearLayout.LayoutParams(0,-2,1));return b;}
    private void checkRoot(){
        if(checking||SmartService.rootBusy)return;
        if(!SmartService.ownerUser()){SmartService.rootInfo="仅支持手机主用户";draw();return;}
        checking=true;SmartService.rootGranted=false;SmartService.rootInfo="检测中，请在停车时授权";draw();
        new Thread(()->{
            RootOps.Result r=new RootOps(getCacheDir()).check();
            h.post(()->{checking=false;SmartService.rootGranted=r.root();SmartService.rootInfo=(r.root()?"已授权 ":"未授权 ")+r.diagnostic(true);draw();});
        },"root-check").start();
    }
    private void inspectOfficial(){
        StringBuilder b=new StringBuilder("仅检查系统公开入口，不启动任何服务。\n");
        try{
            android.content.pm.PackageInfo info=getPackageManager().getPackageInfo(SmartService.NIU,PackageManager.GET_SERVICES);
            b.append("正常启动入口：").append(OfficialLaunch.resolve(this).detail).append('\n');
            int count=0;if(info.services!=null)for(android.content.pm.ServiceInfo s:info.services)if(s.enabled&&s.exported){count++;b.append(s.name).append(s.permission==null?" · 未声明组件权限":" · 需权限").append('\n');}
            b.append("公开服务数：").append(count).append("。公开不代表可安全初始化；不尝试未知入口。");
        }catch(PackageManager.NameNotFoundException e){b.append("未安装官方 App");}
        new AlertDialog.Builder(this).setTitle("官方入口检查").setMessage(b.toString()).setPositiveButton("关闭",null).setNeutralButton("复制",(d,w)->getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("官方入口",b.toString()))).show();
    }
    private boolean allowed(){return Build.VERSION.SDK_INT<31||checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;}
    private void load(){
        if(SmartService.active)return;
        if(!allowed()){requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},10);return;}
        devices.clear();ArrayList<String> names=new ArrayList<>();
        BluetoothManager bm=getSystemService(BluetoothManager.class);BluetoothAdapter a=bm==null?null:bm.getAdapter();
        if(a!=null&&a.isEnabled())for(BluetoothDevice d:a.getBondedDevices()){devices.add(d);names.add((d.getName()==null?"未命名":d.getName())+" · "+d.getAddress());}
        picker.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,names));
        String remembered=prefs.getString("address","");
        for(int i=0;i<devices.size();i++)if(remembered.equals(devices.get(i).getAddress())){picker.setSelection(i);break;}
        draw();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==10&&allowed())load();}
    private void begin(boolean parked){begin(parked,false);}
    private void begin(boolean parked,boolean unattended){
        if(!allowed()||SmartService.active||picker.getSelectedItemPosition()<0)return;
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},11);return;}
        String address=devices.get(picker.getSelectedItemPosition()).getAddress();
        prefs.edit().putString("address",address).apply();
        Intent i=new Intent(this,SmartService.class).setAction(SmartService.START).putExtra("address",address).putExtra("autoResume",resumeBt.isChecked()).putExtra("unattended",unattended).putExtra("smartStop",smartStop.isChecked());
        try{startForegroundService(i);parkedUntil=parked?SystemClock.elapsedRealtime()+60000:-1;parkedAutoStop=auto.isChecked()&&SmartService.rootGranted;}
        catch(RuntimeException e){parkedUntil=-1;Toast.makeText(this,"无法开启前台监听",Toast.LENGTH_LONG).show();}
    }
    private void send(String action){if(SmartService.active)startService(new Intent(this,SmartService.class).setAction(action));}
    private String stopCriteria(){return smartStop.isChecked()?"实验模式：3帧有效车速或5帧严格校验的已知非车速报文后停止，停止后继续核验":"稳定模式：3帧有效车速后停止";}
    private void confirmUnattended(){
        if(!SmartService.rootGranted){Toast.makeText(this,"请先检测并授权Root",Toast.LENGTH_LONG).show();return;}
        new AlertDialog.Builder(this).setTitle("锁屏无人值守（最多4小时）")
          .setMessage("请停车确认。仅在屏幕熄灭且系统锁屏或设备锁定、订阅后20秒无速度、官方已核验停止时，通过Root请求系统已核验的公开启动入口，最多等待5分钟；"+stopCriteria()+"。停止官方可能暂停其后台通知。最多3次；冷启动最多3次95秒CPU限时保活（不亮屏），首个速度帧即释放；不解锁、不修改锁屏、不发送车辆指令。锁屏亮屏暂停停止，熄屏重新累计有效帧；真正解锁取消本次自动停止；可随时取消授权或停止监听。")
          .setNegativeButton("取消",null).setPositiveButton("授权本次",(d,w)->begin(false,true)).show();
    }
    private void confirmParked(){
        if(auto.isChecked()&&!SmartService.rootGranted){Toast.makeText(this,"请先检测Root，或关闭自动停止选项",Toast.LENGTH_LONG).show();return;}
        new AlertDialog.Builder(this).setTitle("停车一键启动").setMessage("请确认车辆已停稳。开始监听并留在此页，订阅后20秒没有有效车速才打开一次官方 App；离开此页即取消自动打开。"+(auto.isChecked()?" 最多等待5分钟，"+stopCriteria()+"。":" 官方需手动停止。"))
          .setNegativeButton("取消",null).setPositiveButton("确认",(d,w)->begin(true)).show();
    }
    private void launchOfficial(){
        if(!SmartService.active||!SmartService.ready||SmartService.rootBusy||checking)return;
        if(auto.isChecked()&&!SmartService.rootGranted){Toast.makeText(this,"请先检测Root，或关闭自动停止选项",Toast.LENGTH_LONG).show();return;}
        boolean opt=auto.isChecked()&&SmartService.rootGranted;
        if(SmartPolicy.fresh(SystemClock.elapsedRealtime(),SmartService.lastSpeed)){Toast.makeText(this,"当前已有速度数据，无需重新初始化",Toast.LENGTH_LONG).show();return;}
        if(SmartService.cooldown()>0){Toast.makeText(this,"请等待初始化退避结束",Toast.LENGTH_SHORT).show();return;}
        new AlertDialog.Builder(this).setTitle("仅停车时执行").setMessage(opt?"将打开正常官方界面；最多等待5分钟，"+stopCriteria()+"。官方原有后台任务也会停止。":"将打开官方 App 正常连接车辆。完成后可返回本工具，手动停止官方。")
            .setNegativeButton("取消",null).setPositiveButton("确认", (d,w)->openOfficial(opt)).show();
    }
    private void openOfficial(boolean opt){
        Intent launchIntent=getPackageManager().getLaunchIntentForPackage(SmartService.NIU);
        if(launchIntent==null){Toast.makeText(this,"未安装官方 App 或入口不可用",Toast.LENGTH_LONG).show();return;}
        if(!SmartService.beginOfficial(opt)){Toast.makeText(this,"当前无需初始化或仍在退避",Toast.LENGTH_SHORT).show();return;}
        try{startActivity(launchIntent);}
        catch(RuntimeException e){SmartService.launchFailed();Toast.makeText(this,"官方启动请求失败",Toast.LENGTH_LONG).show();}
    }
    private void draw(){
        boolean running=SmartService.active;
        start.setText(running&&SmartService.waiting?"恢复连接":"开始监听");
        if(running&&SmartService.waiting){start.setEnabled(SmartService.canRetry());start.setOnClickListener(v->send(SmartService.RETRY));}
        else {start.setEnabled(!running&&!devices.isEmpty());start.setOnClickListener(v->begin(false));}
        parkedStart.setEnabled(!running&&!devices.isEmpty()&&!checking&&!SmartService.rootBusy);
        unattendedStart.setEnabled(!running&&!devices.isEmpty()&&!checking&&!SmartService.rootBusy&&SmartService.rootGranted);
        refresh.setEnabled(!running);picker.setEnabled(!running);stop.setEnabled(running);resumeBt.setEnabled(!running);smartStop.setEnabled(!running);
        long cooldown=SmartService.cooldown();
        launch.setText(cooldown>0?"初始化退避 · "+((cooldown+999)/1000)+"秒":"停车：启动官方 App 初始化");
        launch.setEnabled(running&&SmartService.ready&&!SmartService.rootBusy&&!checking&&cooldown==0);
        rootCheck.setEnabled(!checking&&!SmartService.rootBusy);verify.setEnabled(running&&SmartService.rootGranted&&!SmartService.rootBusy&&!checking);
        auto.setEnabled(!checking&&!SmartService.rootBusy);
        rootState.setText("Root: "+SmartService.rootInfo);
        boolean fresh=SmartPolicy.fresh(SystemClock.elapsedRealtime(),SmartService.lastSpeed);
        speed.setText(fresh?"原车候选 "+SmartService.latest+" km/h"+(SmartService.latest>25?" · 高速未验证":""):"原车速度 —（等待新帧）");
        String report=SmartService.snapshot();if(!report.contentEquals(log.getText()))log.setText(report);
        if(parkedUntil>=0){
            if(SystemClock.elapsedRealtime()>parkedUntil||SmartService.sessionHadSpeed||SmartService.waiting){parkedUntil=-1;}
            else if(running&&SmartService.initSuggested&&hasWindowFocus()&&!checking&&!SmartService.rootBusy){
                parkedUntil=-1;openOfficial(parkedAutoStop&&auto.isChecked());
            }
        }
    }
    @Override protected void onResume(){super.onResume();h.removeCallbacks(render);h.post(render);}
    @Override protected void onPause(){parkedUntil=-1;h.removeCallbacks(render);super.onPause();}
}


