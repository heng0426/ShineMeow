# ShineMeow（拾影喵）

尼康相机 → 安卓手机的照片传输与遥控拍摄 App（包名 `com.shinemeow.app`）。支持 **USB 直连（PTP over bulk）**、**Wi-Fi（PTP/IP）** 以及 **U 盘 / 读卡器（SAF 直读）** 三种接入方式，覆盖照片/视频网格浏览、高清预览与 EXIF、单张/批量下载到系统相册、机内管理以及实时取景遥控拍摄。

- 实测机型：Nikon Z 6_2（`feat/z52` 独立分支含 Z5 适配）
- 运行环境：Android 9+（`minSdk 28` / `targetSdk 37`），仅 `arm64-v8a`
- 当前版本：`v1.3.0`（`versionCode 3`）

---

## 核心功能

### 三源接入与连接管理
- **USB 直连（推荐）**：数据线插入自动拉起并请求授权（`device_filter.xml` 收录 20 款尼康 PID + class 兜底，`NikonRegistry` 识别机型）；枚举优先走尼康专有 `0x9434` 全量表（886 张 ~1 秒），不支持时自动回退逐对象枚举；支持进程异常退出后的三段自愈（含 USB 级 `0x66` Reset，免拔线）。
- **U 盘 / 读卡器模式**：通过系统 SAF 选择可移动存储目录树（自动拦截误选手机内部存储），直接复用照片/视频网格、JPG+NEF 合并、高清预览、多选与下载队列；自动连接顺序为 **USB 相机 → 已授权 U 盘/读卡器 → Wi-Fi**。
- **Wi-Fi（PTP/IP）**：上次 IP 直探 → mDNS（`_ptp._tcp` / `_nikon._tcp`）→ 网段扫描兜底；分层网络策略区分手机热点直连与受管 Wi-Fi；支持网络回调即时判失联、5s / 15s / 45s 退避自动重连 3 次及前台保活服务（`connectedDevice`）。

### 浏览、筛选与选择
- 按拍摄日期分组并支持**日期折叠**（只藏不见：全选、下载、删除与预览翻页仍包含折叠日期）。
- **JPG + NEF 合并视图**与**短/长按反转**快捷开关位于网格顶栏；支持分块加载（每块 100）。
- 全屏高清预览（JPG 读 MPF 内嵌大图、NEF 解析嵌入 JPEG、展示 EXIF 胶囊与格式徽章），**网格锚点跟随预览翻页**（250ms 一次滚到位）。
- **自绘像素空间快速滚动条**（阈值 100 / 200 / 500 / 1000 可调）、多选 / 选当天 / 格式与日期区间筛选 / 跳过已下载；支持自适应深浅色主题与等宽数字排版（`tnum`）。

### 下载与本地存储
- 相机双通道统一 **1MB 偏移读分块**下载（Wi-Fi `0x9431` / USB `0x101B`，失败自动回退整对象），按拍摄日期/格式归档至系统相册（JPG → `MediaStore.Images`，NEF → `MediaStore.Files`，视频 → `Movies/ShineMeow`）。
- 独立下载队列侧板：缩略图、总览卡（计数 / 实时速率 / 字节加权总进度）、滑动移出与一键全部取消；**断联自动冻结队列，重连后自动续传**。
- 支持已下载统计（JPG / RAW 计数与空间占用）及文件整理。

### 机内管理与遥控拍摄
- **机内删除与容量**：`0x100B` 双通道删除（下载冲突前置拦截 + 限流写保护预检 + `0x200D` 兜底）；`0x1005` 双卡槽容量聚合展示。
- **实时取景与辅助叠加**：优先 `0x9428`（失败回退 `0x9203` 并周期重试）、点按对焦（`0x9205` + `0x90C1` + `0x90C8`）、多种构图网格、单轴机身水平仪（`0xD067`）、**实时直方图**（亮度 / RGB）与 **App 端 Sobel 峰值对焦**（四色三档，切入 MF 自动开启）。
- **拍照与视频双套参数面板**：基于真机 `GetDevicePropDesc` 动态枚举与写后读回验证，支持 `0x4006` 事件驱动同步与互斥/档位联动灰置；照片档支持按住大快门连拍与机身快门拍摄自动刷新，视频档支持 Wi-Fi 通道启停录像（`0x9435` + `0x920A/B`）。
- **相机时钟偏差提醒**：连接后比对 `0x5011`，与手机相差 ≥3 分钟给出提示。

### 诊断、更新与离线演练
- **应用内更新**：基于 GitHub Releases（`update.json` + `shinemeow.apk`），支持直连 / `api.github.com` 双通道回落与通道记忆、HTTP `Range` 断点续传、四重校验（大小 / SHA-256 / 包名与版本号 / 签名指纹）、前置安装授权与 Android 10+ 导出到「下载/ShineMeow」兜底；支持启动 24h 节流静默检查（仅主页设置齿轮角标提示，不打断连接与拍图）以及相机 Wi-Fi 绑定态下的公网选路绕行。
- **可导出运行日志 `AppLog`**：异步落盘（单条 ~5µs）、内存 5000 行环形缓冲、崩溃现场留档（含崩溃前 80 行）与主线程 ANR 看门狗；在 设置 → 关于 连点版本号 6 次可展开「性能/诊断」分区导出日志包（详见 [docs/logging.md](docs/logging.md)）。
- **全功能演示模式**：离线模拟照片网格、参数读写、动态实时取景、水平仪、直方图/峰值、拍摄与下载压测。

---

## 仓库结构

```text
ShineMeow/
├── app/                         # 主应用模块（Kotlin + Jetpack Compose + JNI/CMake）
│   ├── libs/gphoto2/arm64-v8a/  # 预编译 16KB 对齐 libgphoto2 / libgphoto2_port 与头文件
│   └── src/main/
│       ├── assets/gphoto2/      # camlibs/ptp2.so、iolibs/ptpip.so（首运行解包 dlopen）
│       ├── cpp/                 # gphoto2_jni.c + CMakeLists.txt
│       └── java/com/shinemeow/app/
├── wheelcapsule/                # 独立可复用的 Compose 胶囊滚轮库（可发布 AAR）
├── buildSrc/                    # 构建时从 img/logo.png 自动生成各密度 mipmap 图标
├── gradle/                      # Gradle Wrapper + libs.versions.toml + Daemon JVM 21 配置
├── img/logo.png                 # 应用图标源文件（替换后重新编译即生效）
├── docs/                        # 整合后的架构、坑点、路线图、日志、Native 构建与协议参考文档
├── tools/perf_test.sh           # 离线演示模式流畅度自动化测试脚本
├── AGENTS.md                    # 项目级工程红线与 AI 协作指南
├── version.properties           # 版本号、仓库与更新日志唯一真源（驱动 APK 与 update.json 生成）
└── build.gradle.kts / settings.gradle.kts / gradle.properties / gradlew(.bat)
```

> `wheelcapsule/` 为无业务依赖的纯 Jetpack Compose 组件库，单独接入或发布 AAR 方式见 [`wheelcapsule/README.md`](wheelcapsule/README.md)。

---

## 构建与安装

### 环境要求
- **JDK 21**（Daemon JVM 已在 `gradle/gradle-daemon-jvm.properties` 锁定 21）
- **Gradle 9.7.1**（内置 Wrapper）+ **AGP 9.4.1** + **Kotlin 2.2.10**
- **Android SDK 37** + **NDK `30.0.16248370`** + **CMake `4.1.2`**
- 建议显式配置环境变量：`JAVA_HOME`、`ANDROID_HOME`、`GRADLE_USER_HOME`、`ANDROID_USER_HOME`（本机默认统一落盘 `D:\Develop\Android\*`）。

### 编译命令

```powershell
# Debug 包
.\gradlew.bat assembleDebug
# 产物：app\build\outputs\apk\debug\app-debug.apk

# Release 包（推荐用于性能/流畅度测试，AOT 编译明显更顺滑）
.\gradlew.bat assembleRelease
# 产物：app\build\outputs\apk\release\app-release.apk

# 发布产物一键出包（同步生成 dist/shinemeow.apk、dist/拾影喵-v<版本>.apk 与 dist/update.json）
.\gradlew.bat :app:releaseArtifacts
```

安装到真机：

```powershell
adb install -r app\build\outputs\apk\release\app-release.apk
```

### 关于 Release 正式签名与调试差异
- Release 签名通过仓库根目录的 `keystore.properties`（已 `.gitignore`，不入库）加载独立发布证书，格式如下：
  ```properties
  storeFile=D:/Develop/Android/keys/shinemeow-release.jks
  storePassword=<口令>
  keyAlias=shinemeow
  keyPassword=<口令>
  ```
- 缺失 `keystore.properties` 时 Gradle 会打印告警并产出未签名 Release 包，不会回退到 `debug.keystore`。
- Release 与 Debug 证书不同，**不能互相 `adb install -r` 覆盖**；手机若装有旧自测包或 Debug 包，首次切换正式 Release 需先卸载一次，后续 Release 版本均可直接覆盖升级。`.jks` 与口令需离线双备份。
- Release 默认关闭 R8（`isMinifyEnabled = false`），避免裁剪 Compose 与 JNI 反射符号。
- Release 与 Debug 仅存在 `FLAG_DEBUGGABLE == 0` 带来的差异：`run-as` 与 `com.shinemeow.app.PERF` 广播不可用；Intent Extra 诊断探针（如 `--ez demo true`、`--ez exportlog true`）及 `AppLog` / logcat 均正常可用。

### 无线 ADB（相机占用手机 USB-C 口时）

```powershell
# 1. 先用数据线连 PC 开启一次（手机重启后需重新开启）
adb tcpip 5555
# 2. 拔线后通过局域网 IP 连接
adb connect <手机IP>:5555
adb -s <手机IP>:5555 install -r app\build\outputs\apk\release\app-release.apk
# 3. 调试结束切回 USB 模式
adb -s <手机IP>:5555 usb
```

---

## 使用简述

- **USB 相机直连**：相机 USB 连接模式选择 **MTP/PTP**，OTG 线连接手机后在弹窗中授权即可。
- **U 盘 / 读卡器**：插上读卡器或 U 盘，点主页「U 盘 / 读卡器」卡片选择对应外置存储卷。
- **Wi-Fi 直连**：相机开启内置 Wi-Fi（PTP 模式），手机连入相机热点或相机连入手机热点，打开 App 自动发现并首次在相机屏幕上确认配对。

---

## 已知限制

- 仅支持 `arm64-v8a` 设备。
- 相机需支持尼康 PTP 扩展（实测 Z6 II）；不支持 `0x9434` 全量表的机型会自动回退较慢的逐对象枚举。
- USB 通道受限于 `0x9435` 机身权限，不支持 App 端启停录像（需改用 Wi-Fi 通道）；长曝降噪与电子前帘在 USB 通道不可写。
- 不支持手机 ↔ 电脑传输与标准 `MtpDevice` API。

---

## 文档导航

| 文档 | 内容 |
| --- | --- |
| [`AGENTS.md`](AGENTS.md) | 项目工程红线、代码约定、构建与诊断速查（AI / 开发者必读） |
| [`docs/architecture.md`](docs/architecture.md) | 源码地图、三源接入架构、PTP/视频/参数协议机制、缓存与设置项清单 |
| [`docs/pitfalls.md`](docs/pitfalls.md) | 尼康固件 quirks、Compose/Android 性能与运行时踩坑手册 |
| [`docs/roadmap.md`](docs/roadmap.md) | 功能路线图（R1–R19、U 盘模式与后续待办） |
| [`docs/logging.md`](docs/logging.md) | `AppLog` 日志级别、记录项、导出包结构与检索方式 |
| [`docs/native-gphoto2-build.md`](docs/native-gphoto2-build.md) | WSL2 交叉编译 16KB 页对齐 `libgphoto2` 完整指南 |
| [`docs/protocol/`](docs/protocol/) | 尼康 PTP 协议逆向数据、Z6 II 339 属性普查表与抓包解析脚本 |
| [`wheelcapsule/README.md`](wheelcapsule/README.md) | `wheelcapsule` 独立组件库接入与 API 说明 |
