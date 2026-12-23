# MotoDash 智能仪表 · V0.2.0

Android 原生 Kotlin / Compose。固定包名 `com.sockc.motodash`。面向小牛 FX 风速 + ANT@BLE24CBUB / 20S 电池的只读监控候选版本。

- ANT 新版 7E A1 / FFE0-FFE1，500–1000ms 目标刷新（当前 750ms）；支持通知分片、CRC、附加段和断线重连。
- 电压、电流、功率、SOC、容量、各电芯及压差、温度、保护状态。
- GPS 速度；本次里程、采集放电能量、配对采样电耗与估算续航。无有效数据时显示 —，不会冒充实时值。
- 前台服务、扫描选择、记住设备、手动停止。尚未接入小牛车速、长期历史、Room 或旧版 ANT。未进行真车兼容性验证。
- 不发送控制、提权或修改保护板参数命令；首次测试在车辆停稳时进行，关闭官方 ANT App 后再连接。不要把手机仪表作为唯一安全仪表。

## V0.2.0
- 横竖屏独立布局，速度、功率双仪表，电量固定展示，其他指标可隐藏和调序（本地保存）。
- 监控服务每秒采样，最近 2 分钟速度、功率、电压曲线；缺失与过期值不连线。无长期历史存储。
- 启动时自动连接已保存的设备（已有蓝牙权限、未运行服务），屏幕常亮设置。电池充/放电状态提示，提供 GitHub 最新版本入口。
- BLE 协议、请求周期和读取算法均沿用 V0.1.0，需实际设备对照验证；没有添加车辆控制命令。

## 固定签名（首次配置）
在自己可信电脑安装 Java、openssl、GitHub CLI，登录有仓库权限的 GitHub 账户后执行：

```bash
git clone https://github.com/sockc/MotoDash.git
cd MotoDash
bash scripts/setup-signing.sh
```

脚本创建或复用一份私有 PKCS12，保存在 `~/.motodash-signing/`；需离线备份全部文件。不要上传私钥到公开仓库或 Actions artifacts。之后在 [Actions](https://github.com/sockc/MotoDash/actions/workflows/android.yml) 手动 Run workflow。成功后下载 `MotoDash-v0.2.0-fixed-signed` 产物。CI 核验签名指纹，只有配置固定密钥才会输出正式可安装 APK，不分发临时 debug 签名。

后续升级必须使用原签名与包名，并提高 versionCode。不要重复生成密钥。现有项目固定签名已配置，后续不应重新生成。

## 本地构建
JDK 17、Gradle 8.11.1、Android SDK 35：`gradle :app:testDebugUnitTest :app:assembleDebug`。调试 APK 不用于正式升级链。

## 协议依据
独立实现，参考 https://github.com/yosle/ant-bms-ble/blob/main/PROTOCOL.md 和 https://github.com/syssi/esphome-ant-bms ，以及同名设备记录 https://github.com/patman15/BMS_BLE-HA/issues/675 。不是对其客户端 UI 的复刻。协议样本测试为合成数据；实际固件字段和符号必须真机比对。
