package com.sockc.motodash.niudiag;
import android.app.Activity;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;

public final class SetupActivity extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        TextView text = new TextView(this);
        int p = (int)(24 * getResources().getDisplayMetrics().density);
        text.setPadding(p,p*2,p,p);
        text.setTextSize(17);
        text.setText("MotoDash BLE 诊断 · 0.1.0\n\n"
            + "在 LSPosed 中启用本模块，仅勾选小牛官方 App（com.niu.cloud）。\n"
            + "停车后强行停止小牛 App，再打开它并等待车辆连接；完成后再次强行停止。\n\n"
            + "本模块只观察官方 App 自己发出的 BLE 请求和接收的数据，不替它发送命令，不访问网络。\n"
            + "日志：/data/user/0/com.niu.cloud/no_backup/motodash_niu_diag_*.log\n\n"
            + "日志原始载荷可能包含认证数据，不要公开分享。测试后关闭模块并强行停止小牛 App。\n"
            + "本页面无法确认 LSPosed 是否已注入；请通过日志确认。");
        scroll.addView(text);
        setContentView(scroll);
    }
}
