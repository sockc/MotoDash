# MotoDash 智能仪表 · V0.4.0

Android 原生 Kotlin / Compose。固定包名 `com.sockc.motodash`。面向小牛 FX 风速 + ANT@BLE24CBUB / 20S 电池的只读监控候选版本。

- ANT 新版 7E A1 / FFE0-FFE1，500–1000ms 目标刷新（当前 750ms）；支持通知分片、CRC、附加段和断线重连。
- 电压、电流、功率、SOC、容量、各电芯及压差、温度、保护状态。
- GPS 速度；本次里程、采集放电能量、配对采样电耗与估算续航。无有效数据时显示 —，不会冒充实时值。
- 前台服务、扫描选择、记住设备、手动停止。尚未接入小牛车速、连续骑行历史、Room 或旧版 ANT。未进行真车兼容性验证。
- 不发送控制、提权或修改保护板参数命令；首次测试在车辆停稳时进行，关闭官方 ANT App 后再连接。不要把手机仪表作为唯一安全仪表。

## V0.2.1
- 横竖屏独立布局，速度、功率双仪表，电量固定展示，其他指标可隐藏和调序（本地保存）。
- 监控服务每秒采样，最近 2 分钟速度、功率、电压曲线；缺失与过期值不连线。无长期历史存储。
- 启动时自动连接已保存的设备（已有蓝牙权限、未运行服务），屏幕常亮设置。电池充/放电状态提示，提供 GitHub 最新版本入口。
- BLE 协议、请求周期和读取算法均沿用 V0.1.0，需实际设备对照验证；没有添加车辆控制命令。

## V0.3.0 小牛 BLE 实验性诊断
- 连接页新增独立小牛 BLE 扫描（NIU 名称）、手动选择、服务发现和手动监听通知/指示；不主动认证，不写车辆特征值。仅在订阅时写标准 CCCD 描述符。
- 蚂蚁与小牛分别持有 GATT 连接和前台服务，停止小牛不停止蚂蚁。双连接硬件兼容性仍需实车测试。
- 通知帧上限 64 条，每条 256 字节，关联新鲜 GPS 参考值；仅本地内存，可手动复制报告。报告不主动附加设备 MAC/名称，原始字节可能包含私密信息，请检查后分享。
- FX 实际车速字段未确认，仪表及统计仍使用 GPS；没有发出任意车辆读写协议指令或控制请求。停车操作，不作为唯一安全仪表。

## V0.4.0 蚂蚁内部历史日志
- 电池页「BMS 历史」：停车时手动输入序号查询，每页最多 20 条；可继续或停止并复制本页。切换页面前请复制，当前仅本机内存保留所读的这一页，无自动持久化。
- 按 [ANT 官方协议](https://support-wiki.antbms.com/docs/app-help-documentation/bluetooth-protocol/connection-protocol/chinese/index.html) 实现 0x03/0x13，只读日志序号、累计运行秒数、事件代码及对应快照。未知字段保留编码与原值。
- 校验 CRC、长度、序号和帧尾，交错发送普通实时读及日志查询，单个日志索引在途；无响应或格式不兼容则停止本页，不推断记录数量。无日期推算，不改参数、不清除日志。
- 合成测试不代表 24CBUB00-241008A 固件实际支持；需要停车真机对照。完整骑行和充电统计由后续本机记录功能实现。

## 固定签名（首次配置）
在自己可信电脑安装 Java、openssl、GitHub CLI，登录有仓库权限的 GitHub 账户后执行：

```bash
git clone https://github.com/sockc/MotoDash.git
cd MotoDash
bash scripts/setup-signing.sh
```

脚本创建或复用一份私有 PKCS12，保存在 `~/.motodash-signing/`；需离线备份全部文件。不要上传私钥到公开仓库或 Actions artifacts。之后在 [Actions](https://github.com/sockc/MotoDash/actions/workflows/android.yml) 手动 Run workflow。成功后下载 `MotoDash-v0.4.0-fixed-signed` 产物。CI 核验签名指纹，只有配置固定密钥才会输出正式可安装 APK，不分发临时 debug 签名。

后续升级必须使用原签名与包名，并提高 versionCode。不要重复生成密钥。现有项目固定签名已配置，后续不应重新生成。

## 本地构建
JDK 17、Gradle 8.11.1、Android SDK 35：`gradle :app:testDebugUnitTest :app:assembleDebug`。调试 APK 不用于正式升级链。

## 协议依据
独立实现，参考 https://github.com/yosle/ant-bms-ble/blob/main/PROTOCOL.md 和 https://github.com/syssi/esphome-ant-bms ，以及同名设备记录 https://github.com/patman15/BMS_BLE-HA/issues/675 。不是对其客户端 UI 的复刻。协议样本测试为合成数据；实际固件字段和符号必须真机比对。
