package com.sockc.motodash.niudiag;
import android.app.Activity;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;
public final class SetupActivity extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll=new ScrollView(this);
        TextView text=new TextView(this);
        int p=(int)(24*getResources().getDisplayMetrics().density);
        text.setPadding(p,p*2,p,p);text.setTextSize(17);
        text.setText("MotoDash BLE 诊断 · 0.4.0\n\n"
            +"仅启用 LSPosed 作用域：小牛官方 App（com.niu.cloud）。\n\n"
            +"停车后关闭移动数据和 Wi-Fi，保留蓝牙。强行停止小牛 App，再打开它，等待连接。回到桌面观察数据。保持停车，关闭再打开蓝牙，先用 MotoDash 观察，再打开小牛恢复连接。最后强行停止并导出日志。\n\n"
            +"记录普通连接配置调用来源、系统配对状态、首次遥测、蓝牙开关、订阅结果、通知间隔、前后台、网络状态、时间戳及白名单遥测；不保存握手载荷，不发送车辆指令，不访问网络。\n\n"
            +"日志：/data/user/0/com.niu.cloud/no_backup/motodash_niu_diag_v04_*.log\n\n"
            +"时间戳及遥测仍可能属于私人数据，分享前检查。测试后关闭模块。\n"
            +"本页面不能确认 LSPosed 是否注入，请通过日志确认。");
        scroll.addView(text);setContentView(scroll);
    }
}
