package com.sockc.motodash.capture;
import android.app.Activity;
import android.os.Bundle;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.*;
import android.text.InputType;
import android.view.View;
public class CaptureActivity extends Activity {
    private SharedPreferences prefs;
    private EditText mac;
    private TextView status;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        ScrollView scroll=new ScrollView(this);
        LinearLayout l=new LinearLayout(this); l.setOrientation(1); l.setPadding(40,40,40,40); scroll.addView(l); setContentView(scroll);
        TextView title=new TextView(this);title.setText("充电器 BLE 诊断");title.setTextSize(25);l.addView(title);
        TextView help=new TextView(this);help.setText("仅微信、指定 MAC、AE30/AE01 与 AE02。只观察应用现有通信，不发送指令。有效期10分钟。先在 LSPosed 中启用本模块与微信作用域，再重启微信进程。");l.addView(help);
        mac=new EditText(this);mac.setSingleLine(true);mac.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);mac.setHint("充电器 MAC 地址");l.addView(mac);
        status=new TextView(this);l.addView(status);
        Button start=new Button(this);start.setText("开始10分钟采集");l.addView(start);
        Button stop=new Button(this);stop.setText("停止采集");l.addView(stop);
        TextView export=new TextView(this);export.setText("采集结束后在 Termux 导出 MotoDashBleCapture 标签日志。日志可能含设备协议数据，请仅向可信人员分享。");l.addView(export);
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
            if(ok)showState();else status.setText("配置保存失败，未确认开启。");
        });
        stop.setOnClickListener(v->{if(prefs.edit().putLong("stop",0L).commit())showState();else status.setText("保存失败；采集最多10分钟后自动停止。");});
    }
    private void showState(){
        long now=System.currentTimeMillis(), start=prefs.getLong("start",0), stop=prefs.getLong("stop",0);
        String a=prefs.getString("mac","");
        status.setText(Policy.allowed(a,start,stop,now,a)?"配置已开启，约 "+((stop-now+59999)/60000)+" 分钟后自动结束。实际 Hook 状态以日志为准。":"未开启采集");
    }
}
