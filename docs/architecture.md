# ShineMeow 系统架构与核心设计

> 本文档整理自真机代码与实证记录，覆盖源码地图、三源接入架构、PTP 协议子系统、缓存与 UI 设计、设置项清单及离线演示/诊断入口。

---

## 1. 源码地图

### 主模块 `app/src/main/java/com/shinemeow/app/`

UI 层按页面拆为 `MainActivity` 扩展函数文件（`internal fun MainActivity.Xxx`），共享 Activity 内部成员：

| 文件 | 规模 | 核心职责 |
| --- | --- | --- |
| `MainViewModel.kt` | ~10.5k 行 | 业务核心：三源连接状态机、Wi-Fi 发现与网络绑定、U 盘/读卡器 SAF 枚举、缩略图/高清预览管线、配对缓存、分块加载、筛选/折叠/多选、下载 IO、机内删除、拍照/连拍/录像、实时取景、照片+视频双套参数读写与事件同步、演示模式与诊断探针 |
| `MainActivity.kt` | ~3.3k 行 | Activity 宿主（`singleTask`）+ `MainScreen`（三卡连接页 / 紧凑重连条 / 双模式网格 / 筛选 / 多选浮层 / 相机时钟提醒条）+ 毛玻璃系统 `glassBackdropModifier` + `followGrid` 锚点跟随 + 悬浮快门球 + 全部 adb 诊断入口接线 |
| `RemoteScreen.kt` | ~1.7k 行 | 遥控拍摄页：磨砂半透背景、持久化取景框比例动画、`FinderBadge`/`ModeGlyphBadge`、顶栏（关闭/电池/取景/构图/直方图/峰值）、互斥面板（照片参数/视频参数/构图/对焦/直方图/峰值）与底行大快门/REC |
| `GridParts.kt` | ~1.5k 行 | 合并/单格 Cell、`CanvasBadge`、`ProtBadge`、置顶日期胶囊、筛选面板、Popup 日期选择器、自绘像素空间快速滚动条（`GridScrollGeo` / `GridScrollbarOverlay` / `rememberThumbDragModifier`） |
| `SettingsScreens.kt` | ~1.4k 行 | 设置页与全部组件（外观/传输/存储统计与整理/关于与软件更新/默认隐藏的性能诊断五组） |
| `UpdateDialog.kt` | ~295 行 | 毛玻璃应用内升级弹窗（发现新版本 / 断点下载校验进度 / 授权引导 / 失败重试与导出，含活跃传输/录像冲突提示） |
| `update/*.kt` | ~1.7k 行 | 应用内升级核心引擎：配置与清单（`UpdateConfig`/`UpdateManifest`）、独立持久化（`UpdateStore`）、相机绑定绕行公网选路（`UpdateHttp`）、双通道检查（`UpdateChecker`）、断点下载（`ApkDownloader`）、四重校验（`ApkVerifier`）、前台 `ACTION_VIEW` 安装（`ApkInstaller`）、Android 10+ 导出兜底（`ApkExporter`）与状态机编排（`UpdateRepository`/`UpdateManager`） |
| `UsbPtpSession.kt` | ~980 行 | USB 通道：纯 Kotlin 自研 PTP over USB bulk、`0x9434` 快路径、OpenSession 三段自愈（含 `0x66` Reset）、`0x101B` 分块读、删除/容量/拍照/取景/事件/通用 `rawOpWithData` |
| `DownloadsQueue.kt` | ~940 行 | 下载队列侧板、总览卡、轻量手势划走（`DismissibleQueueRow` 同时驱动滑出+塌缩+淡出）与两段式全部取消 |
| `PreviewPagers.kt` | ~940 行 | 合并/单格式全屏预览 Pager、缩放手势、EXIF 胶囊、视频占位防跳动与删除入口 |
| `CardsIcons.kt` | ~740 行 | USB / Wi-Fi / U 盘读卡器连接卡片、全部 Canvas 自绘图标与连接详情浮层 |
| `AppLog.kt` | ~500 行 | 自建异步运行日志（内存 5000 行环形缓冲、滚动会话文件、崩溃现场留档、2.5s ANR 看门狗、zip 导出） |
| `UiSpec.kt` | ~380 行 | **设计令牌中心**：动画三档、圆角双档、浅/深成对主题色、毛玻璃统一参数、布局尺寸与滚动条参数 |
| `DbgPerf.kt` | ~260 行 | 应用内帧率/帧耗时录制器与滚动条诊断浮窗 |
| `LvOverlays.kt` | ~230 行 | 取景叠加算路（共用 400px 降采样：256 桶亮度/RGB 直方图 + App 端 3×3 Sobel 峰值对焦，约 4.9ms/帧） |
| `DownloadManager.kt` | ~210 行 | 下载队列状态管理、串行 worker 调度、断联冻结与重连续传 |
| `PerfTrace.kt` | ~155 行 | Choreographer 帧率采样（1000 帧窗口 + 瞬时帧计数差值供 HUD 使用） |
| `CompositionGrid.kt` | ~120 行 | 构图网格与单轴机身水平仪叠层（`CameraLevelOverlay`） |
| `ParamWheel.kt` | ~110 行 | 业务侧胶囊滚轮包装（`ParamNumbersBar` / `ParamCapsule`），底层调用 `:wheelcapsule` |
| `GPhoto2Bridge.kt` | ~100 行 | Wi-Fi 通道 JNI 桥接声明与 assets 解包 |
| `CameraKeepAliveService.kt` | ~90 行 | `connectedDevice` 前台保活服务 + WifiLock（仅 Wi-Fi 通道） |
| `NikonRegistry.kt` | ~45 行 | 20 款尼康机型 USB PID 档案表（宽容连接未知尼康设备） |
| `ui/theme/{Color,Theme,Type}.kt` | ~145 行 | Material 3 主题与全局等宽数字排版（`fontFeatureSettings = "tnum"`） |

### Native 与独立模块
- `app/src/main/cpp/gphoto2_jni.c`（~1.7k 行）+ `CMakeLists.txt`：链接 `app/libs/gphoto2/arm64-v8a/` 预编译 `libgphoto2.so` / `libgphoto2_port.so`，实现配对探针、`0x9434` ∪ BFS 枚举、`0x9431` 偏移读、PTP/IP data-in/data-out 事务、事件台账与通用 `nativeRawOpNative`。
- `wheelcapsule/`（`WheelCapsule.kt`，~415 行）：无业务依赖的纯 Jetpack Compose 胶囊滚轮库（支持按住 130ms 防误触、自动缩字号、触感与无障碍、Maven Publish AAR），参见 [`wheelcapsule/README.md`](../wheelcapsule/README.md)。
- `buildSrc/`（`GenerateAppIconTask.java`）：`preBuild` 自动读取 `img/logo.png` 生成 5 密度方形与圆形 mipmap 图标。

---

## 2. 三源接入与连接架构

```text
                    ┌──────────────── UI（MainActivity / RemoteScreen）────────────────┐
                    │       photoRows / pairSections / 预览 / 下载队列 / 遥控拍摄       │
                    └───────────────────────────────┬──────────────────────────────────┘
                                                    │ 统一业务模型与数据原语（MainViewModel）
               ┌────────────────────────────────────┼────────────────────────────────────┐
               ▼                                    ▼                                    ▼
      USB 相机（PTP bulk）                 U 盘 / 读卡器（SAF）                Wi-Fi 相机（PTP/IP）
   UsbPtpSession（纯 Kotlin）           ContentResolver / Tree URI        GPhoto2Bridge → gphoto2_jni.c
   UsbManager → bulk → PTP 容器         0x7000_0000 伪句柄直读文件          ptpip:IP + 尼康配对 + 保活
```

### 自动连接优先级
`autoConnect()` 按 **① USB 相机（vendor `0x04B0`）→ ② 上次已授权且可读的 U 盘/读卡器卷 → ③ Wi-Fi** 顺序分发。

### 通道 1：USB 相机直连（`UsbPtpSession.kt`）
- **插线拉起**：`device_filter.xml`（20 款尼康精确 PID + `vendor-id` 限定的 class 6/1/1 兜底）+ `singleTask` + `synchronized(this)` 防双开抢占设备。
- **OpenSession 三段自愈**：① 直接 `OpenSession` → ② 遇 `0x201E` 先 `CloseSession` 再开 → ③ 仍失败/超时则发 USB 级 Reset（`controlTransfer(0x21, 0x66)`）清相机残留会话，600ms 后重开。
- **USB 能力与快路径**：枚举优先 `0x9434` 全量表（886 张 ~1 秒），空则回退递归 `GetObjectHandles` + `0x1008`；部分读取走尼康专有 **`0x101B`**（32KB 起步升档至 1MB，遇 `0x2006` 减半），失败回退 `0x1009` 整对象。

### 通道 2：U 盘 / 读卡器模式（`MainViewModel.openUsbStorageTree`）
- 主页第三张卡触发系统 SAF 选择可移动存储目录树；拦截 `primary:`（手机内部存储）防误选已下载目录。
- 递归扫描支持 `JPG/JPEG/NEF/NRW/MOV/MP4`（深度 ≤ 8，跳过系统隐藏目录），生成 `0x7000_0000` 段伪句柄与真实 `fileNo`（保留同名 JPG+NEF 合并配对）。
- 缩略图、高清预览与下载统一走 `ContentResolver`，完全不碰 PTP 会话；动态调高 `thumbMem` 内存预算（按文件数最高 256MB / 半堆），退出模式时立即恢复 64MB 相机预算。
- 支持监听非尼康 USB 存储拔出与重新接入自动重载。

### 通道 3：Wi-Fi PTP/IP（`GPhoto2Bridge.kt` + `gphoto2_jni.c`）
- **发现链路**：上次 IP（`camera_ip`）直探 → **mDNS**（`NsdManager` 订阅 `_ptp._tcp` / `_nikon._tcp`，8 秒窗口，命中提前结束，每 200ms 响应取消）→ 网段扫描兜底。
- **分层网络路由**：相机连手机热点（非受管网段）**不绑定网络**，命中内核直连路由表；手机连相机 AP（受管 Wi-Fi）执行 `bindProcessToNetwork`。
- **连接健壮性**：
  - `CameraKeepAliveService`（`connectedDevice` 类型，无 Android 15 `dataSync` 6 小时上限）+ `WifiLock`。
  - 事件轮询（`0x941c`）每 4 拍插一次 `0x90C8 DeviceReady` 检测命令通道假活。
  - 受管 Wi-Fi 注册 `ConnectivityManager.NetworkCallback`（`onLost` 1 秒内判失联，`onAvailable` 提前唤醒重连；热点直连 `camNetwork == null` 不介入）。
  - 失联后按 **5s / 15s / 45s** 退避自动重连 3 次（存活 ≥10s 才重置计数），断联卡片主行保留断联原因、琥珀色副行实时显示倒计时。

---

## 3. 核心协议与业务子系统

### 枚举与视频识别
- **双通道统一枚举**：递归文件夹（BFS ≤ 3 层）∪ 尼康 `0x9434` 全量时间戳表（16B/条）排序去重，输出 `"handle:YYYYMMDD-HHMMSS:TYPE"`。
- **文件类型**：JPG 高 8 位 `0x2a`、NEF `0x0a`；视频不固定（MP4 `0x62`、MOV `0x5a`），`0x9434` 表内未知段统一收下后由 Kotlin 侧 `probeContainerType()` 读前 32B `ftyp` 判 `MP4` / `MOV`（`qt` 开头为 `MOV`）。
- **视频特殊规则**：`0x1014 GetObjectInfo` 对视频返 `0x200A`，大小走 `0x9421`、时间取 `0x9434`、文件名按容器合成 `VID_*.mp4/.mov`；缩略图双通道均可用（Wi-Fi 首段 128KB 提取内嵌 JPEG / USB `GetThumb`），预览页只展示缩略图不拉高清并在 EXIF 槽等高占位防跳动。

### 下载、删除与容量
- **下载管线**：双通道默认 1MB 分块读（Wi-Fi `0x9431` / USB `0x101B`，支持 `set_usb_whole` 切 USB 整包 `0x1009`）；断联自动冻结队列（`paused`），重连后自动解冻并重排失败项续传；落盘按类型写入 `MediaStore.Images` / `MediaStore.Files` / `MediaStore.Video`（支持按日期与按格式建夹）。
- **机内删除（`0x100B`）**：先拦截下载队列中的冲突项 → 写保护预检带三重预算（≤24 句柄 / ≤800ms / 连续 3 次失败即停，视频跳过）→ 相机侧 `0x200D`（及 `0x2009` 兼容）兜底跳过受保护文件并回写 `ProtBadge`。全成功只弹底部短气泡，局部失败才弹窗汇总。
- **存储容量（`0x1005`）**：遍历 `0x1004` 返回的全部 `StorageID` 聚合可用容量与剩余张数，空槽 `0x2013` 自动跳过。

### 遥控拍摄、取景与参数体系
- **实时取景**：优先 `0x9428 GetLvImgEx`，失败锁回 `0x9203` 并每 30 帧重试自愈；起取景失败读 `0xD1A4` 诊断原因；帧比例持久化至 `lv_frame_aspect` 并带 320ms 过渡动画。
- **取景辅助**：
  - 点按对焦：`ChangeAfArea(0x9205)` → `AfDrive(0x90C1)` → `DeviceReady(0x90C8)` 轮询；坐标空间按「手动标定 > LV 帧头 > `0x5003` > JPEG 像素」自适应。
  - 单轴水平仪：取景循环内 200ms（5fps）单读 `0xD067`（Q16.16 定点 `/65536`），不支持则本会话锁停。
  - 叠加层（`LvOverlays.kt`）：取景线程共用 400px 降采样计算 256 桶亮度/RGB 直方图 + App 端 Sobel 峰值对焦（四色三档，进 MF 自动开启，离开 MF 仅收回自动开的）。
- **参数体系与事件同步**：
  - 所有拍照/视频属性走 `0x1014 GetDevicePropDesc` 动态枚举优先 + 静态表兜底，写入走 `writePropBusyRetry`（`0x2019` 退避 ×2）+ `writePropVerified`（40/90/160ms 读回验证）。
  - **三条同步路径**：① `0x4006 DevicePropChanged` 事件驱动（经 `EVENT_PROPS` 白名单，每轮回读 ≤4 项、间隔 120ms）；② 兜底轮询（Wi-Fi 120s / USB 30s）；③ 写成功直接更新本地 state（相机不回推自身写入的 `0x4006`）。连接枚举后 1.5s 执行一次静默预热（15s 新鲜期内进遥控页不重读）。
  - **联动灰置**：`paramBlockHint()` 单点收敛 UI 灰置与写值拦截（按曝光档分项禁用光圈/快门/ISO、HDR ↔ 包围曝光前置互斥、父开关联动子项、USB 通道灰置 `0xD06B`/`0xD20D`、MF 档灰置 `0x9204` 对焦步进）。
  - **视频模式（`0xD1A6`）**：独立 `VIDEO_SPECS`（20 项）、独立 `videoState` 与首次切视频档拉取的 `videoDescCache`；切档时先读齐参数再切 UI 防数值跳动；大按钮切为 REC，仅 Wi-Fi 支持录像（`0x9435[1]` → `0x920A` → `0x920B` → `0x9435[0]`）。
  - **机身快门拍摄刷新**：USB `0x400D` / Wi-Fi 事件台账防抖后经 `0x9434` 差集增量插行；按住大快门支持 App 端连拍（首张按设置 AF，后续 `0x9207` 直拍，上限取 `0xD069`）。
- **相机时钟检查**：连接后读 `0x5011`（跳过 1B 长度前缀，UTF-16LE）与手机比对，偏差 ≥3 分钟在列表顶栏下提醒（不自动改时）。
- **应用内升级（`update/` + `UpdateDialog.kt`）**：版本真源收口到根目录 `version.properties`，由 `:app:releaseArtifacts` 同步产出 `dist/shinemeow.apk` 与 `dist/update.json`。客户端支持直连 / `api.github.com` 双通道记忆回落、启动 24h 节流静默检查（仅亮主页齿轮角标，USB 拉起与演示模式让位）、相机 AP `bindProcessToNetwork` 下的公网 `Network.openConnection` 绕行、Range 断点续传、四重安装前校验（大小 / SHA-256 / 包名版本号 / 签名指纹）、前台 Activity `ACTION_VIEW + FileProvider`（`cacheDir/update/`）覆盖安装，以及 Android 10+ MediaStore 导出到「下载/ShineMeow」兜底；升级状态独立存 `update_prefs`（交接关键位用 `commit()` 同步落盘）。

---

## 4. 缓存体系与 UI 性能要点

- **三层缩略图缓存**：内存 LRU `thumbMem`（相机模式堆/8 ≤64MB；U 盘模式动态至 ≤256MB）+ 无锁快读 `thumbFast`（`ConcurrentHashMap`）+ 磁盘缓存 `cacheDir/thumbs/`（JPEG 85%，串行 IO 队列 `thumbIoQueue`）；仅 `row.onScreen` 时写 UI State 且逐出不清空在屏格。
- **高清预览缓存**：`hiresCache`（堆/4，64~160MB，2048px 长边解码）；JPG 读 MPF 大图、NEF 解析 TIFF SubIFD 嵌入 JPEG；EXIF 从主文件头解析（非内嵌预览图）。
- **网格性能四件套**：合并配对预计算缓存 `pairRowsCache`、无障碍免疫 `clearAndSetSemantics{}`、前台请求设备最高刷新率（规避 HyperOS 60Hz 类别限频）、自绘像素空间滚动条 `GridScrollGeo`（`scrollToItem` 直跳 + `withFrameNanos` 追赶）。
- **弹窗毛玻璃**：`glassBackdropModifier` 统一录制主内容并叠加 `RenderEffect` 40dp 模糊 + 轮廓裁剪 tint + 1dp 描边 + 8dp 阴影；面板上二次弹层（日期选择器）采用 `Popup` 承载避免独立 Dialog Z 序遮挡。

---

## 5. SharedPreferences（`"cfg"`）主要键位

| 分类 | 键位 |
| --- | --- |
| 连接与通道 | `camera_ip`、`set_auto_connect`、`set_hotspot_hint`、`set_usb_whole`、`set_prot_scan`、`set_keep_on` |
| 浏览与外观 | `set_merge_pairs`、`set_swap_press`、`set_hires_preview`（默认开）、`set_chunked_load`、`set_scrollbar_threshold`、`set_theme_mode`（0 跟随/1 浅/2 深）、`set_ui_theme`、`set_topbar_gap`、`set_show_fps` |
| 存储与整理 | `save_dir_uri`、`purge_tree_uri`、`set_date_folder`、`set_format_folder`、`set_skip_downloaded`、`set_notify_done`、`set_thumb_cache_mb`、`downloaded_names` |
| 遥控与叠加 | `set_lv_level`、`set_lv_eco`、`set_capture_refresh`、`set_capture_bubble`、`set_shutter_ball_hide`、`set_af_cal`、`remote_grid`、`lv_frame_aspect`、`set_hist_mode`、`set_peak_on`、`set_peak_color`、`set_peak_sens` |
| 日志与诊断 | `set_diag_visible`（默认关，关于页版本号连点 6 次展开）、`set_log_enabled`（默认开）、`set_verbose_log`、`set_sb_mid_step`、`set_sb_fast_step`、`set_badge_round` |

---

## 6. 离线演示模式与诊断入口

- **演示模式（`--ez demo true`）**：底层注入假照片网格（200/886/3000 张）、假属性存储与能力表（完整跑通重试与读回验证链）、1200×800（3:2）动态假取景帧 + 同步水平仪 + 假拍摄落卡 + 假下载压测（默认 0.3s/张）。
- **主要诊断 Extra**（均在 `MainActivity.onCreate` 与 `onNewIntent` 双处注册）：`demo`、`exportlog`、`checkupdate`、`diag`、`verblog`、`fps`、`overlays`、`overlayprobe`、`anchorprobe`、`census`、`dircensus`、`openshoot`、`scanFrom`/`scanTo`、`setProp`/`setVal`、`dropsession`、`toolboxprobe`、`eventprobe`、`videoprobe`、`videorec`、`videodump`、`appmode`、`videowrite`、`sbm`/`sbf`、`dbgpanel`、`dbg_nosb`/`dbg_noanim`/`dbg_nopill`/`dbg_nochrome`/`dbg_noimg`、`dbgscroll`。
- **Debug 专属性能广播**：`com.shinemeow.app.PERF`（支持 `reset`/`select`/`clear`/`enqueue`/`download`/`stopdl`/`pace`/`step`/`tween`/`throttle`/`openDownloads`/`openSettings`/`dump`，参见 `tools/perf_test.sh`）。
