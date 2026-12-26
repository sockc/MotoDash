package com.sockc.motodash.capture;
import android.app.Activity;
import android.os.Bundle;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.*;
import android.text.InputType;
import android.view.View;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;
public class CaptureActivity extends Activity {
    private SharedPreferences prefs;
    private EditText mac;
    private TextView status;
    private TextView diagnosticStatus;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        Log.i(Policy.TAG,"UI_OPEN v0.1.2");
        ScrollView scroll=new ScrollView(this);
        LinearLayout l=new LinearLayout(this); l.setOrientation(1); l.setPadding(40,40,40,40); scroll.addView(l); setContentView(scroll);
        TextView title=new TextView(this);title.setText("充电器 BLE 诊断");title.setTextSize(25);l.addView(title);
        TextView help=new TextView(this);help.setText("仅微信、指定 MAC、AE30/AE01 与 AE02。只观察应用现有通信，不发送指令。有效期10分钟。先在 LSPosed 中启用本模块与微信作用域，再重启微信进程。");l.addView(help);
        mac=new EditText(this);mac.setSingleLine(true);mac.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);mac.setHint("充电器 MAC 地址");l.addView(mac);
        status=new TextView(this);l.addView(status);
        Button start=new Button(this);start.setText("开始10分钟采集");l.addView(start);
        Button stop=new Button(this);stop.setText("停止采集");l.addView(stop);
        diagnosticStatus=new TextView(this);diagnosticStatus.setText("尚未检查微信 Hook 状态");l.addView(diagnosticStatus);
        Button check=new Button(this);check.setText("检查 Hook / 收发计数（Root）");l.addView(check);
        check.setOnClickListener(v->checkLog(check));
        TextView export=new TextView(this);export.setText("采集结束后在 Termux 导出 LSPosed 的 MotoDashBleCapture 标签日志。日志可能含设备协议数据，请仅向可信人员分享。");l.addView(export);
        try {
            prefs=getSharedPreferences(Policy.PREF,Context.MODE_WORLD_READABLE);
            mac.setText(prefs.getString("mac",""));
            showState();
        } catch(Throwable e) {
            status.setText("LSPosed 共享配置不可用。请先启用模块并重新打开本工具。未开启采集。");
            start.setEnabled(false);stop.setEnabled(false);return;
        }
        start.setOnClickListener(v->{
            String a=Policy.normalize(mac.getText().toString());
            if(!Policy.validMac(a)){mac.setError("请输入完整 MAC");return;}
            long now=System.currentTimeMillis();
            boolean ok=prefs.edit().putString("mac",a).putLong("start",now).putLong("stop",now+Policy.WINDOW_MS).commit();
            if(ok){Log.i(Policy.TAG,"UI_START session="+now);showState();diagnosticStatus.setText("等待微信重启并连接后检查");}else status.setText("配置保存失败，未确认开启。");
        });
        stop.setOnClickListener(v->{if(prefs.edit().putLong("stop",0L).commit())showState();else status.setText("保存失败；采集最多10分钟后自动停止。");});
    }
    private void checkLog(Button check){
        if(prefs==null){diagnosticStatus.setText("配置不可用");return;}
        long session=prefs.getLong("start",0L);
        if(session<=0){diagnosticStatus.setText("请先开始采集");return;}
        check.setEnabled(false); diagnosticStatus.setText("读取本模块日志，请允许 Root（仅读取本模块 LSPosed 日志）");
        new Thread(()->{
            String result;
            Process proc=null;
            try{
                proc=new ProcessBuilder("su","-c","grep -hF 'MotoDashBleCapture ts=' /data/adb/lspd/log/* 2>/dev/null || true").redirectErrorStream(true).start();
                final Process child=proc;
                new android.os.Handler(getMainLooper()).postDelayed(()->{if(child.isAlive())child.destroyForcibly();},10000L);
                int boot=0,entry=0,ready=0,config=0,target=0,callback=0,tx=0,rx=0,error=0,limit=0;
                java.util.HashSet<String> seen=new java.util.HashSet<>();
                try(BufferedReader br=new BufferedReader(new InputStreamReader(proc.getInputStream()))){
                    String line;
                    while((line=br.readLine())!=null){
                        int tag=line.indexOf("MotoDashBleCapture ts=");
                        if(tag<0)continue;
                        line=line.substring(tag+"MotoDashBleCapture ts=".length());
                        int pos=line.indexOf(' ');
                        if(pos<=0)continue;
                        try{if(Long.parseLong(line.substring(0,pos))<session)continue;}catch(NumberFormatException e){continue;}
                        if(!seen.add(line))continue;
                        if(line.contains("LIMIT session="+session))limit++;
                        if(line.contains("BOOT v0.1.2"))boot++;
                        if(line.contains("ENTRY v0.1.2"))entry++;
                        if(line.contains("READY writeHooks="))ready++;
                        if(line.contains("PREF session="+session) && line.contains("active=true"))config++;
                        if(line.contains("TARGET_CONNECT session="+session))target++;
                        if(line.contains("CALLBACK hooks=")&&line.contains("session="+session))callback++;
                        if(line.contains("ERROR install="))error++;
                        if(line.contains("session="+session+" elapsed=")){
                            if(line.contains(" TX "))tx++;
                            if(line.contains(" RX "))rx++;
                        }
                    }
                }
                boolean done=proc.waitFor(1,TimeUnit.SECONDS);
                if(!done||proc.exitValue()!=0)result="Root 日志读取失败或超时，请检查授权。";
                else if(prefs.getLong("start",0L)!=session)result="采集窗口已变化，请重新检查。";
                else result="来源：LSPosed 日志\nLSPosed 注入："+boot+"\n微信进程入口："+entry+"\nHook 就绪："+ready+"\n配置读取："+config+"\n目标连接调用："+target+"\n回调准备："+callback+"\n发送 TX："+tx+" / 接收 RX："+rx+"\n安装错误："+error+"\n达到采集上限："+limit+(entry==0?"\n未观察到本次微信注入，检查 LSPosed 作用域和进程重启。":"");
            }catch(Throwable e){result="读取失败："+e.getClass().getSimpleName();}
            finally{if(proc!=null&&proc.isAlive())proc.destroyForcibly();}
            final String report=result;runOnUiThread(()->{if(!isFinishing()){diagnosticStatus.setText(report);check.setEnabled(true);}});
        },"capture-diagnostics").start();
    }
    private void showState(){
        long now=System.currentTimeMillis(), start=prefs.getLong("start",0), stop=prefs.getLong("stop",0);
        String a=prefs.getString("mac","");
        status.setText(Policy.allowed(a,start,stop,now,a)?"配置已开启，约 "+((stop-now+59999)/60000)+" 分钟后自动结束。实际 Hook 状态以日志为准。":"未开启采集");
    }
}
