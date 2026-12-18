# ShineMeow 踩坑手册（硬件固件 + Compose / Android）

> 收录全部经真机与源码实证的高频深坑，按领域归类。改动相关模块前请先核对对应条目。

---

## 一、尼康 PTP / USB / Wi-Fi 协议坑

### 1.1 通道能力不对等与操作码陷阱
1. **部分读取操作码差异**：尼康 USB 不支持标准 `0x1014`（返 `0x2006`）或 `0x95C1`（返 `0x2005`），唯一可用部分读取通道是 **`0x101B`**（32KB→1MB 自适应，遇 `0x2006` 减半）；Wi-Fi 走 **`0x9431`**（上限 1MB，末块长度必须精确到文件尾）。
2. **`0x1014` 同码异义**：在能力查询中 USB 与 Wi-Fi 均走 1 参 `0x1014 GetDevicePropDesc`；但 `0x1008 GetObjectInfo` 在 Wi-Fi PTP/IP 传输会话被拒（`0x200F`），且对视频对象双通道均拒（`0x200A`）。**新增原语必须双通道实证**。
3. **受保护拒绝码是 `0x200D`，不是 `0x2009`**：Z6 II 对受保护照片执行 `0x100B DeleteObject` 返回 `0x200D`（`ReadOnlyObject`），`0x2009` 是 `InvalidObjectHandle`。删除预检必须带三重预算（≤24 个 / ≤800ms / 连续 3 败即停），否则全选删除会长时间占住 `camMutex`。
4. **双卡槽 `StorageID` 不能只取 `ids[0]`**：Z6 II `0x1004` 返回两个卡槽，空槽对 `0x1005` 返回 `0x2013`（`StoreNotAvailable`）；必须遍历全部 StorageID 聚合可用容量。
5. **USB ZLP 与杀进程残留会话**：
   - bulk 数据载荷恰为 512 字节整数倍时相机发零长度包（ZLP），读响应前必须吸收 `n == 0`，否则管道错位永久死亡。
   - 进程被杀未执行 `CloseSession` 时，重开后 `OpenSession` 会卡死超时，必须执行 USB 级 Reset（`controlTransfer(0x21, 0x66)`）后等待 600ms 重开。
6. **PTP/IP `StartData` 发送帧格式**：data-out 事务中 `StartData(type=9)` 的载荷为 `tid(u32) + totalLen(u64)` 紧跟 8B 帧头（总长 20B），不能在载荷前多垫 4B 零；帧错时相机返回极具误导性的 `0x201F AccessDenied`。
7. **事件记录步长两通道不同**：USB `0x90c7` 为 **6B/条**（`u16 code + u32 param`），Wi-Fi `0x941c` 为 **8B/条**（`u16 code + u16 nParams + u32 param`）；`pending_collect` 必须按 `(dlen - off) / cnt` 自适应 6/8 步长。且事件是“谁读谁拿走”，USB 启用常驻事件线程后 `ObjectAdded` 必须统一缓冲进 `usbPendingHandles`。
8. **事件通道活着不等于命令通道活着**：`0x941c` 与命令通道是两条 socket，需在事件轮询中每 4 拍穿插一次 `0x90C8 DeviceReady` 检测假连接；受管 Wi-Fi 掉线由 `NetworkCallback` 即时判定，但**手机热点直连（`camNetwork == null`）绝不能用 Wi-Fi 断网回调判失联**，也不能强制 `bindProcessToNetwork`。

### 1.2 属性编码与固件策略坑
9. **`0xD100` 快门小数挡不约分**：相机按分母固定 10 编码（如 `1.3"` = `13/10` = `0x000D000A`），数学约分形式 `4/3` 会被拒绝；`0xD164` AutoISO 最慢快门复用同套 `num<<16 | den` 编码（`0xFFFFFFFF` = 自动）。
10. **EV `0x5010` 千分位向零截断**：1/3 EV 步进必须按 `k * 1000 / 3` 向零截断（如 `-4.7EV` = `-4666`，写 `-4700` 会被拒）。
11. **历史属性码勘误（切勿回退）**：
    - 水平仪是 **`0xD067`**（不是 `0xD057`）；不支持的可选属性只能用无自愈 `readPropOnce` 并在首次被拒后锁停，避免触发 USB 会话重建风暴。
    - AutoISO 是 **`0xD054`（开关）+ `0xD183`（上限）**（不是 `0xD040`/`0xD059`）。
    - 连拍最大张数是 **`0xD069`**（1~200），`0x5018` 与机身菜单不一致。
    - HDR 曝光差异是 **`0xD131`**（1/6EV 单位），`0xD132` 实为 3 档 HDR 平滑；包围类型拆在 **`0xD078`**，`0xD0C2` 同义重复码需 `EnumSpec.exact` + `normalize` 归一。
    - 白平衡 `0x5005` 遵循 libgphoto2 尼康码表：`0x0005` 荧光、`0x0006` 白炽。
    - 动态 D-Lighting `0xD14E` 在 Z6 II 上 `5` = 超高、`65535` = 自动（`261/517` 为 Z8/Z9 口径）。
12. **PTP `GetSet` 语义与 `0x5011` 时钟**：`GetSet == 0` 才是可读写，`1` 是只读；`0x5011` 返回 33B（含首字节长度前缀，须跳过 1B 再按 UTF-16LE 解码），`0x952A` 在 Wi-Fi 下写入会直接打挂会话。
13. **固件策略拒绝码 `0xA004` / `0x200F` / `0x201B`**：
    - `0x9204` 对焦步进在 **MF 档**返回 `0xA004`（AF 档正常），属机身策略，禁止偷切 AF-S。
    - 录像必须先 `0x9435[1]` 再 `0x920A`（否则 `0xA004`）；USB 通道对 `0x9435` 恒返 `0x200F`，因此 **USB 不可录像**。
    - HDR 与包围曝光硬互斥（互写返 `0x200F`），须在 UI 侧由 `paramBlockHint()` 前置灰置；此外 `0xD130` 写 `0` 在 Z6 II 返 `0x201B` 且断 Wi-Fi，当前需在机身上关 HDR。
    - 长曝降噪 `0xD06B` 与电子前帘 `0xD20D` 在 USB 通道写入无效，USB 下自动灰置。
14. **点按对焦 `0x9205` 坐标系**：采用照片/传感器原生分辨率（Z6 II 为 `6048×4024`），而非 LV JPEG 分辨率（`640×424`）。
15. **能力表按档位隔离 & 写回调不可省**：
    - 照片档与视频档返回的属性枚举不同（如 `0xD1F8`、`0xD1A9`），视频档必须独立维护 `videoDescCache`，切档先读齐参数再切 UI。
    - App 自身 `0x1016` 写成功不会触发相机推 `0x4006`，写后必须直接落本地 state。
    - 枚举读 `desc` 必须持有 `camMutex`，否则 Wi-Fi 下与取景/事件线程撞帧卡 4 秒。
16. **已证伪/撤销方向**：Z6 II 不支持 `0x9439`/`0x943D`/`0x9445–9447`/`0xD406`；USB 中断端点与 bulk 互扰致拍后刷新退化；无卡状态 USB 枚举卡死导致 SDRAM 拍摄回退不可用；`0x1001` 返回为 MTP 结构（前缀多 `u16 StandardVersion`），须完整解析。
17. **视频句柄段与 MIME**：MOV 档视频句柄落在 `0x5a` 段而非 `0x62`，必须靠 `ftyp` 判容器，且 MediaStore 的扩展名与 MIME 必须严格配对（`MP4 → video/mp4`、`MOV → video/quicktime`），否则系统会改写成 `.mov.mp4`。

---

## 二、Jetpack Compose 与 Android 运行时坑

### 2.1 状态、并发与依赖爆炸
1. **Kotlin `init` 顺序**：`init` 块按源码出现顺序执行，在属性声明前读取委托属性会运行时 NPE（如 `SB_MID_STEP` 写回必须放在属性声明之后）。
2. **`SnapshotStateList` 禁止跨线程写**：IO 线程修改 `photoRows` 会与主线程 `derivedStateOf` 并发抛 `ConcurrentModificationException`；所有列表结构写必须在主线程或 `Snapshot.withMutableSnapshot` 内原子提交。
3. **`derivedStateOf` 依赖爆炸**：禁止在 `derivedStateOf` 中无条件遍历读取逐行 `MutableState`（如 3030 行 `r.downloaded.value` 或表头 `rows.count { it.selected.value }`），会导致每次读取做 O(N) 失效检查拖垮帧率；须改为按需读取或写入口维护汇总 Map（`selectedByDay`）。
4. **Kotlin 属性 setter 命名冲突**：`var themeMode` 会自动生成 `setThemeMode(I)V`，再定义 `fun setThemeMode(Int)` 会触发 `Platform declaration clash`；写方法统一改用 `setAppearance` / `applyVerbose` 等非撞名动词。
5. **UI 依赖异步 `descCache` 必须订阅 `paramsVersion`**：按能力表决定显示/隐藏的分支必须显式读取 `vm.paramsVersion.value`，否则异步加载完成后不会触发重组。

### 2.2 滚动、网格与动画
6. **快速滚动条绝不用索引空间或大位移 `dispatchRawDelta`**：
   - 日期节头 1 item 占整行、照片 3 item 占一行，按索引映射跨节头必跳；必须走像素几何表 `GridScrollGeo`。
   - 大位移调 `dispatchRawDelta` 会让 `LazyGrid` 单帧物化 400+ 条目掉到 21fps；大位移必须 `scrollToItem(idx, off)`，小位移（≤2 行）用 `dispatchRawDelta`，追赶循环必须用 **`withFrameNanos`**（禁止 `delay(8)` 与 120Hz 拍频抖动）。
   - `isScrollInProgress` 不覆盖程序化滚动，滚动降级逻辑必须同时检查 `vm.scrollbarBusy`。
7. **`animateItem` 淡入白闪与 `followGrid` 锚点**：
   - `fadeInSpec` 对滚入视口的旧项同样生效，须用 `rememberRecentKeys` 白名单仅对近 700ms 真正新增项启用淡入。
   - 网格跟随预览禁止使用 `animateScrollToItem`（整页闪）与逐行分段循环（末尾顿一下），统一走 `targetRowTop` 锚点一次计算总位移 + `animateScrollBy(250ms)`。
8. **下载队列划走退场**：
   - 弃用 M3 `SwipeToDismissBox`（每行独立状态机 + 布局阶段读 `offset`，实测 93fps/jank 23%），改用 float 状态 + `graphicsLayer` 绘制阶段读取（106fps/jank 12%）。
   - 划走后用单一 `exit` 进度**同步驱动滑出 + 行高塌缩 + 淡出**（行距做进行内底部 padding，去掉 `animateItem`），播完再移除数据，避免队尾行闪出再滑回。
9. **无障碍免疫与高刷锁定**：
   - 重网格容器必须加 `clearAndSetSemantics {}`，否则无障碍服务每帧遍历语义树吃掉 6–17ms。
   - HyperOS 默认把未声明 App 限在 60Hz，`onCreate` 必须设置 `window.attributes.preferredDisplayModeId` 为同分辨率最高刷新模式。

### 2.3 毛玻璃、弹层与组件手势
10. **`GraphicsLayer.record` 显式传 `Density`**：无参 `record {}` 会把 `DrawScope` 自身当作 `Density` 传入，块内一旦做 dp→px 换算即 `StackOverflowError`；必须写 `glass.record(Density(density, fontScale), layoutDirection, size.toIntSize()) { ... }`。
11. **弹窗玻璃与 Z 序**：
    - `glassBackdropModifier` 必须在 `Modifier.composed {}` 内读取 `LocalView.current`，否则 `AlertDialog` 拿到主窗口视图导致坐标偏移。
    - `ModalBottomSheet` 之上再弹日期选择器必须用 **`Popup`**（attached window），不能用独立 `DatePickerDialog`；Popup 内全屏点击层需 `requiredSize(screenWidthDp.dp, screenHeightDp.dp)`；DatePicker 透明化需外层+内层 `containerColor = Transparent` + `tonalElevation = 0.dp` + tint 走轮廓裁剪。
12. **胶囊滚轮三坑**：
    - `pointerInput` 闭包内读取 `selected`/`onSelect` 必须套 `rememberUpdatedState`，否则闭包冻结旧值。
    - 不要在松手瞬间加回弹兜底（异步写值会导致“先回弹再跳回”），写失败交由 `resetKey` 归位。
    - 按住 130ms 防误触必须用 `withTimeoutOrNull(130)` 计时并累计位移；滚轮文字必须 `maxLines = 1` + `TextMeasurer` 实测缩字号。
13. **删除后 Pager 越界防护**：删除后保留预览自动落下一张，Pager 内容与底栏均须 `rows.getOrNull(page) ?: return` 防收缩瞬帧越界，并给 `HorizontalPager` 设内容 `key` 确保换图后重置缩放状态。
14. **系统与日志杂项**：
    - 插线拉起必须 `launchMode="singleTask"` + `tryConnectUsbCore` 加锁；Android 13+ 广播必须显式 `RECEIVER_NOT_EXPORTED`。
    - `AppLog` 级别判断不可直接比较字符 ASCII（`'V' > 'E'`），必须映射数字优先级；批量替换 `Log.` 时检查并还原 `android.util.Log.` 全限定调用。

---

## 三、构建与诊断坑

1. **Daemon JVM 必须锁定 JDK 21**：JDK 25 编译超大 Composable 方法曾触发 d8/ART `VerifyError` 运行时闪退（已在 `gradle/gradle-daemon-jvm.properties` 锁定 21）。
2. **Kotlin DSL `file()` 重载坑**：`file(dir, child)` 会匹配到 `file(Object, PathValidation)` 编译报错，必须使用单参数 `file("$dir/$child")`。
3. **adb 诊断探针**：
   - 新增 Extra 必须同时注册在 `MainActivity.onCreate` 与 `onNewIntent`。
   - 需要访问相机的探针开头须等待前导 `resumeHealthCheck` 完成（`sleep(8000)`），避免抢总线导致假失联。
   - 若 5037 端口被宿主机其他软件占用导致 adb 报 `protocol fault (48 54 54 50)`，可在 PowerShell 设置 `$env:ANDROID_ADB_SERVER_PORT="5038"` 起独立 server，勿误杀宿主进程。
