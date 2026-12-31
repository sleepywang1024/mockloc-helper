# MockLoc Helper

一个免 Root 的 Android 模拟位置辅助 App，用于测试 App 的位置相关功能。通过 Android 官方的 Test Provider 机制，向系统 `LocationManagerService` 持续注入指定坐标，同时覆盖 `gps` 和 `network` 两个 provider，使设备上读取定位的应用都拿到同一坐标。

- 包名：`dev.mockloc.helper`
- 支持系统：Android 6.0（API 23）及以上
- 签名：debug keystore（仅用于测试，不要分发到正式环境）
- 依赖：纯 Java 实现，无第三方库

## 工作原理

`MockLocationService` 作为前台服务运行，注册 `gps` 与 `network` 两个 test provider 并强制启用，每秒推送一次完全相同的 `Location` 对象（包含 `elapsedRealtimeNanos`，否则部分系统会忽略更新）。服务停止时移除这两个 test provider，恢复系统真实定位。

注入的坐标会被系统标记为模拟位置：`Location.isFromMockProvider()`（API 18+）与 `Location.isMock()`（API 31+）返回 `true`。这是系统级行为，免 Root 方案无法清除。

## 安装

任选一种：

- **手机侧载**：把 `mockloc-helper.apk` 传到手机，允许「安装未知来源应用」后点击安装。
- **电脑 adb**：`adb install -r mockloc-helper.apk`

## 使用方式

授权与 adb 控制是**两种可选的使用方式，二选一即可**，不需要都做。

### 方式一：纯手机操作（推荐，无需电脑 / adb）

1. 设置 → 关于手机 → 连续点击「版本号」7 次，开启开发者选项。
2. 开发者选项 →「选择模拟位置信息应用」→ 选中 **MockLoc Helper**。
3. 打开 App，按顺序输入**经度**、**纬度**，点击「开始模拟」。
4. 点击「停止模拟」结束，并移除测试 provider。

> 关闭「开发者选项」总开关会撤销所有应用的 `android:mock_location` 授权，因此使用期间需保持开发者选项开启。仅关闭「USB 调试」子开关在 AOSP 层面不影响已授予的授权，但部分厂商 ROM 会联动清理。

### 方式二：电脑 adb 控制（适合自动化测试）

前提：手机开启「USB 调试」并用数据线连接电脑，首次连接时在手机上点「允许 USB 调试」。在电脑的命令行终端（PowerShell / CMD / Git Bash / Terminal）中执行，先用 `adb devices` 确认能看到设备序列号。

```bash
# 1. 授权模拟位置（也可在开发者选项里选，二选一）
adb shell appops set dev.mockloc.helper android:mock_location allow

# 2. 授予定位权限
adb shell pm grant dev.mockloc.helper android.permission.ACCESS_FINE_LOCATION

# 3. 启动或热更新坐标（经度在前，纬度在后）
adb shell am start-foreground-service -n dev.mockloc.helper/.MockLocationService \
  --es lng 116.4074 --es lat 39.9042

# 4. 停止模拟并移除测试 provider
adb shell am stopservice -n dev.mockloc.helper/.MockLocationService

# 5. 撤销授权
adb shell appops set dev.mockloc.helper android:mock_location deny
```

启动命令还支持可选参数：`--es accuracy 5`、`--es speed 0`、`--es bearing 0`、`--es altitude 10`（均为字符串形式，兼容新旧 Android 的 `am`）。App 界面底部提供了上述命令的可点击复制卡片。

## 界面功能

- **坐标输入**：经度在前、纬度在后；顶部提示「地址的GPS坐标可问大模型」。
- **开始 / 停止模拟**：互斥状态管理，可点击为蓝色，不可点击为置灰。
- **保存 / 加载**：名称输入框右侧并排「保存」「加载」链接。命名坐标保存在应用私有目录 `files/locations.json`，同名保存会覆盖；模拟运行中保存以输入框当前值为准，并立即热更新服务。加载选中后回填输入框并立即应用。
- **读取当前系统位置**：调用 `getLastKnownLocation()` 读取系统缓存的最后位置（不是主动发起实时定位），分别显示 `GPS:` 与 `NET:` 的 `经度, 纬度` 及 `mock=` 标记；模拟运行时读到的就是模拟坐标。
- **授权状态**：显示当前是否拥有 `android:mock_location` 授权。

## 注意事项

- **坐标系**：注入的是 WGS-84 坐标（Android `Location` 的标准）。国内地图（高德 / 腾讯）显示的是 GCJ-02，同一点相差约 300–600 米；从地图软件直接抄坐标时需先转换。
- **模拟标记与风控**：`isFromMockProvider()` / `isMock()` 恒为 `true`，部分金融、出行、游戏类 App 会据此拒绝运行。
- **其他定位来源**：部分 App 的融合定位 SDK 还会读取 Wi-Fi / 基站扫描结果。若坐标跳回真实位置，可关闭系统「WLAN 扫描」「蓝牙扫描」，并 `am force-stop <被测包名>` 后重新打开。
- **全局唯一**：同一时间只能有一个应用充当模拟位置源，且模拟位置对全机所有 App 生效。
- **使用范围**：仅用于自有测试机与测试账号的功能调试，请勿用于绕过真实位置校验。

## 从源码构建

需要本机 Android SDK（`build-tools/36.0.0`、`platforms/android-36`）、JDK 17 与 Python 3，设置 `ANDROID_HOME` 后执行：

```bash
bash build-apk.sh
```

脚本使用 `aapt2` / `javac` / `d8` / `zipalign` / `apksigner` 离线完成资源编译、打包与签名，输出 `mockloc-helper.apk`，无需 Gradle 或联网。默认使用 `$HOME/.android/debug.keystore`，可通过环境变量 `MOCKLOC_KEYSTORE` 指定其他签名文件。

## 目录结构

```text
mockloc-helper/
├── build-apk.sh                                   # 离线构建与签名脚本
├── mockloc-helper.apk                             # 已签名 APK
├── README.md
└── app/src/main/
    ├── AndroidManifest.xml
    ├── res/values/strings.xml
    └── java/dev/mockloc/helper/
        ├── MainActivity.java                      # 输入、命名坐标存取、状态与探测、帮助说明
        └── MockLocationService.java               # 前台服务，向 gps/network 注入坐标
```
