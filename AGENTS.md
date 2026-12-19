# AGENTS.md — ShineMeow 项目级协作与工程准则

> 本文件供 AI Agent 与开发者快速接手 **ShineMeow（拾影喵）**，提炼核心红线与入口；架构细节与硬件坑点见 `docs/architecture.md` 与 `docs/pitfalls.md`。

---

## 1. 项目概览与已验证工具链

- **应用**：拾影喵 / ShineMeow，包名 `com.shinemeow.app`，独立组件库 `com.shinemeow.wheelcapsule`
- **架构**：三源接入 — USB PTP（自研 `UsbPtpSession.kt`）、Wi-Fi PTP/IP（`libgphoto2` JNI）、U 盘/读卡器（SAF `ContentResolver`）
- **实测基线**：Nikon Z 6_2 · Android 12–16（`minSdk 28` / `compileSdk 37` / `targetSdk 37`）· 仅 `arm64-v8a`

| 项 | 已验证版本 / 配置 |
| --- | --- |
| 语言 / UI | Kotlin `2.2.10` + Jetpack Compose（BOM `2024.12.01`，Material 3） |
| 构建链 | AGP `9.4.1` · Gradle `9.7.1`（Wrapper）· JDK `21`（`gradle/gradle-daemon-jvm.properties` 锁定） |
| Native | NDK `30.0.16248370` · CMake `4.1.2` · 预编译 16KB 页对齐 `libgphoto2`（`app/libs/gphoto2/arm64-v8a/`） |
| 版本真源 | 根目录 `version.properties`（`app/build.gradle.kts` 读取并驱动 `releaseArtifacts`；`AppLog` 与设置页从 `PackageInfo` 动态读取） |

---

## 2. 强制工程红线（违反必返工）

1. **所有 UI 视觉与交互参数统一进 `UiSpec.kt`**
   - 颜色、圆角、尺寸、间距、动画时长、毛玻璃参数、滚动条参数一律收口到 `UiSpec.kt`，禁止在调用点写散值。
   - 新增文本样式必须保留 `tnum` 等宽数字特性（参见 `ui/theme/Type.kt`）。
2. **新增相机参数必须走表驱动与真机双通道实证**
   - 拍照枚举参数走 `ENUM_SPECS`、视频参数走 `VIDEO_SPECS`，确保自动纳入 `EVENT_PROPS`（`0x4006` 事件白名单）。
   - `docs/protocol/` 中的逆向 CSV 备注为跨机型合集，**不可轻信**；真实枚举与可写性一律以真机 `GetDevicePropDesc` 返回为准。
   - 写属性测试前先确认**可写回原值**（如 `0xD130` 写 `0` 返回 `0x201B` 无法由 App 关闭）。
   - 新属性或新协议原语必须通过 **USB + Wi-Fi 双通道真机实证**才算收口，单通道通过仅标记待验。
3. **性能验证与真机交互边界**
   - 交互手感与真机相机联动由用户手动测试；AI 负责代码、编译、装机与 logcat/只读探针核验，**不以 `input swipe` 替代用户体感下性能结论**。
   - **流畅度评估只看 Release 包**（Debug 下 ART 解释执行会显著放大 Compose 重组与测量开销）。
4. **并发与状态铁律**
   - `SnapshotStateList`（如 `photoRows`）必须在主线程修改（或 `Snapshot.withMutableSnapshot` 原子提交），禁止在 IO 线程直接变更列表。
   - `derivedStateOf` 内禁止无条件读取逐行状态（避免 O(N) 依赖爆炸）。
   - 新增 adb 诊断入口必须同时挂在 `MainActivity.onCreate` 与 `onNewIntent` 两处。
5. **应用图标与依赖约束**
   - 更换应用图标只需替换仓库根 `img/logo.png` 并重新编译（`buildSrc` `GenerateAppIconTask` 在 `preBuild` 自动生成 5 密度 mipmap）。
   - 快速滚动条与胶囊滚轮均为自绘实现（不引入第三方滚动条/滚轮库）。
   - Release 保持 `isMinifyEnabled = false`（防止 R8 裁剪 JNI 反射符号与 Compose 入口）。
6. **文档同步**
   - 修改架构、参数表、设置项或踩到新硬件/框架坑时，同步更新 `README.md`、`docs/architecture.md`、`docs/pitfalls.md` 或 `docs/roadmap.md`。

---

## 3. 构建与常用诊断命令

```powershell
# Debug / Release 构建（在仓库根目录执行，依赖已配置的 JAVA_HOME / ANDROID_HOME / GRADLE_USER_HOME / ANDROID_USER_HOME）
.\gradlew.bat assembleDebug --console=plain
.\gradlew.bat assembleRelease --console=plain
# 发布产物一键出包（生成 dist/shinemeow.apk、dist/拾影喵-v<版本>.apk、dist/update.json）
.\gradlew.bat :app:releaseArtifacts --console=plain

# 覆盖装机（Release 使用根目录 keystore.properties 指定的正式发布证书；
# 与 Debug 证书不同，从 Debug 或旧自测包切换需先卸载一次，同证书 Release 可直接覆盖升级）
adb install -r app\build\outputs\apk\release\app-release.apk
```

常用诊断 Intent（`adb shell am start -n com.shinemeow.app/.MainActivity ...`）：

| 参数 | 作用 |
| --- | --- |
| `--ez demo true` | 开启离线全功能演示模式（无需连接相机） |
| `--ez exportlog true` | 导出 `AppLog` 诊断 zip 到系统 `下载/ShineMeow日志/` |
| `--ez diag true` / `false` | 显隐设置页「性能/诊断」分区 |
| `--ez verblog true` / `false` | 开关详细日志（`V` 级逐帧/逐块写文件） |
| `--ez overlays true` | 内存态开启直方图与峰值对焦 |
| `--ei scanFrom 53546 --ei scanTo 53570` | 扫描十进制属性码区间的 `GetDevicePropDesc` |
| `--ei setProp 53353 --ei setVal 171` | 按十进制属性码写入单个值（需先确认还原值） |
| `--ez eventprobe true` | 60 秒全量监听相机推送事件（期间勿再触发 `am start`） |
| `--ez dropsession true` | 模拟失联以验证 Wi-Fi 自动重连 |
| `--ez checkupdate true` | 触发应用内手动检查更新（与「设置 → 关于」同链路） |

---

## 4. 深入文档索引

- 系统架构、模块职责、协议原语、设置键清单 → [`docs/architecture.md`](docs/architecture.md)
- 尼康固件 quirks 与 Compose/Android 踩坑大全 → [`docs/pitfalls.md`](docs/pitfalls.md)
- 功能路线图与当前待办 → [`docs/roadmap.md`](docs/roadmap.md)
- `AppLog` 日志规范 → [`docs/logging.md`](docs/logging.md)
- 16KB 页对齐 `libgphoto2` 交叉编译 → [`docs/native-gphoto2-build.md`](docs/native-gphoto2-build.md)
- 尼康逆向参考与 Z6 II 属性普查 → [`docs/protocol/`](docs/protocol/)
