# Z传 vs 影控台 —— Wi-Fi / USB 双通道「相机信息与参数」差异对照

| | Z传 | 影控台 |
| --- | --- | --- |
| 包名 | `com.ztransfer` | `com.dongzhang.zconsole.official` |
| 版本 | 1.93（versionCode 66） | 2.2.1-official（221001） |
| 技术栈 | 纯 Kotlin + Compose，单 dex，R8 深度混淆（4554 类） | Flutter(Dart AOT `libapp.so`) + Kotlin 引擎，40 个 Pigeon 通道方法 |
| 产品定位 | **传输/备份为主，控制为辅** | **完整远程控制台**（拍摄/录像/连拍/对焦/菜单预设/UVC 采集） |
| 同一底座 | ISO 15740 PTP；Wi-Fi = PTP/IP over TCP 15740；USB = PTP over USB | 同左 |

> 结论先行：**两者是同一台相机的两种"人格"**。影控台把相机当"可被完整操控的设备"，Z传 把相机当"可被可靠读取的数据源"。所以它们的差异不在 PTP 方言，而在**取哪些、取多少、怎么保持同步**。

---

## 1. 会话建立：握手与身份

| 步骤 | Z传 | 影控台 |
| --- | --- | --- |
| Init Command Request | `16 字节 ASCII hex 身份` + ASCII `ZTransfer\0\0` + `u32 0x00010000` | 标准变体：`GUID 5fd2e6f2-1915-4d2e-82c6-7f2c3c42a001`(编译期固定) + `u16 BOM` + UTF-16LE 主机名 `ZControl Android` + `u32 1.0` |
| 私有变体 | `TK.d()`：随机 16 字节 + `NikonPTP\0\0` + **`u16` 1**（非标准尾），**v1.93 零调用者**（死代码） | `NikonMaster`：`2 字节保留 + 8 字节序号 + 6 字节 masterId`，不带主机名 |
| 身份持久化 | ✅ `SharedPreferences("ptpip_identity")` 随机生成后**永久复用** | ❌ GUID 编译期硬编码 |
| 事件通道 | 第二条 TCP 到同端口，`Type=3` + ConnectionNumber → `Type=4` | 同 |
| 配对 | `0x952B` 查询 → `0x935A` 提交 → 等事件 `0x4008` → `0x1003 CloseSession` 重开；结果存 `sta_paired_<guid>` | 同样有 `0x952B`（`rm.smali`：*"0x952B parsed pairing code"*）与 `0x935A`；结果存 `pairings` / `quick_connection_id` |

**差异点**：Z传 每次连接都用同一身份（相机侧可识别"老客户"），影控台每次都是同一个写死的 GUID。两者配对 opcode 是**同一对**，不是两套。

## 2. 建链后做什么（这一步最能看出定位差异）

**Z传（传输优先）**
```
OpenSession(1) → 0x941C GetEventEx（必须 0x2001）
  → 0x1004 GetStorageIDs → 0x1001 GetDeviceInfo
  → [若 operations == {0x1001,0x1002,0x1003,0x952B,0x935A} → 强制配对]
  → 相册基线：0x1007 GetObjectHandles + 抽样 0x1008 GetObjectInfo
  → 失败才 0x9435 ChangeApplicationMode(1)
```

**影控台（控制优先）**
```
OpenSession(1) → 0x1001 GetDeviceInfo（用它裁剪 UI）
  → 0x90C2 ChangeCameraMode(PC camera) → 0x9435 ChangeApplicationMode(1)
  → 轮询 0x90C8 DeviceReady → 写 0xD406 = "ZControl Android"
  → 属性目录 0x9439/0x90CA → 0xD1A6 LiveViewSelector → 取景 0x9203/0x9428
```

| 动作 | Z传 | 影控台 |
| --- | --- | --- |
| `0x941C GetEventEx` | ✅ 建链必做，失败即断 | ❌ 未见 |
| `0x1004 GetStorageIDs` | ✅ 建链必做 | 用但非首步 |
| `0x90C2 ChangeCameraMode` | ✅ `m80.z0`（字典里叫 SetControlMode），写 `z?1:0` | ✅ PC camera 模式 |
| `0x90C8 DeviceReady` | ✅ `m80.T`/`m80.K0`，4 s 窗口、Busy 退避 20 ms；失败读 `0xD1A4` 位图 | ✅ 轮询到 `0x2001`，Busy 退避 |
| `0x9435 ChangeApplicationMode` | ✅ **仅当相册访问失败时**才发 | ✅ 建链常规步骤 |
| `0xD406 SessionInitiatorVersionInfo` | ❌ **dex 中该常量零匹配**（54278） | ✅ 写入 `"ZControl Android"` |

**差异点**：Z传 一上来就要"存储 + 对象句柄"（它在乎文件），影控台一上来就要"模式 + 就绪 + 属性目录"（它在乎控制面）。

## 3. 相机信息：`0x1001 GetDeviceInfo` —— 同一份，用法不同

两者都解析 PTP 规范的 **14 个字段**（StandardVersion … SerialNumber），字段顺序完全一致。差别在"拿它干什么"：

| 用途 | Z传 | 影控台 |
| --- | --- | --- |
| `OperationsSupported` | **能力总闸**：`0x941C`/`0x9435`/`0x9805` 有无看它；**还用于判定是否需要配对**（operations 恰好等于 5 个码） | 裁剪 UI（"not advertised 就不显示"） |
| `DevicePropertiesSupported` | 决定 UI 显示哪些参数 | 与内置 339 属性表做交集 |
| Manufacturer / Model / SN | 拼成**相机身份缓存键**（含 USB 序列号或 responder GUID） | 显示为"型号 + 固件 + 序列号" |
| CaptureFormats / ImageFormats | **丢弃** | 解析并用于拍摄格式选择 |

## 4. 相机参数：获取方式 —— 最本质的区别

| | Z传 | 影控台 |
| --- | --- | --- |
| 批量目录 | ❌ **没有**。`0x9439`/`0x90CA` 只出现在 `uy` 名字字典里（`GetVendorCodes` / `GetVendorPropCodes`），`m80`/`TK` 中**无调用** | ✅ `0x9439`（现代，首选）→ 失败回退 `0x90CA`（传统） |
| 单条 | `0x1014 GetDevicePropDesc` + `0x1015 GetDevicePropValue` | `0x1014`/`0x943A` + `0x1015`/`0x943B` |
| 增量 | ❌ 无推送，**靠拉取** | ✅ `0x943D RegisterDevicePropGroup` → 事件 `DevicePropValueList` 批量推送 |
| 属性名/枚举 | 仅 **~34 条**（`uy` 字典） | **339 条属性 + 115 张枚举表 / 512 个取值**内置 |
| 机型适配 | **回退链**：ISO `0x500F→0xD0B4`；曝光补偿 `0x5010→0xD058`；快门 `0xD100→0x500D`；AF `0x500A→0xD061→0xD161` | 靠内置表硬映射，未见等价回退链 |
| 枚举缺失处理 | **快门枚举合成**：Desc 无枚举时按 `min/max/step` 抽稀生成 ≤256 档 | 未见 |
| 值 → 文本 | 内置格式化器 `m80.E`：`f/4.0`、`ISO640`、`1/244s`、`-0.5EV`、`Bulb`/`x200`/`Time` | 内置 `nh0` 枚举表 + Flutter `NikonCameraValueLocalizer` 中文化 |

**一句话**：影控台知道每个参数的**名字与每个取值的含义**，Z传 只知道**那几十个它要显示的参数怎么格式化**。要做全量参数字典，必须影控台；要做一个能适配多机型、读不通就换码的健壮客户端，看 Z传。

## 5. 参数写入

| | Z传 | 影控台 |
| --- | --- | --- |
| 命令 | `0x1016`，无回退 | `0x1016`，失败回退 `0x943C` |
| 数据阶段 | **Start(9) + End(12) 两包**，载荷全放 EndDataPacket（不用 DataPacket 10），三包一次性写出 | 标准 `9 / 10 / 12` |
| 写后校验 | **强制**：`0x2019 DeviceBusy` 重试 2 次（退避 120/240 ms）；成功后延迟 `40 / 90 / 160 ms` 三档读回比对 `current == 写入值` | 有 "did not retain…" 类判断 |
| 实际写入面 | 极窄：`0xD1AC LiveViewImageSize`（0/1/2/3/6）、`0xD1F0 ApplicationMode`（1） | 极宽：几乎所有 UI 控件 |

## 6. USB 通道

| | Z传 | 影控台 |
| --- | --- | --- |
| 接口匹配 | **只判 `class==6` + 存在成对 bulk 端点**（不校验 6/1/1 —— 更宽容，也可能误匹配 MTP） | 严格 `class==6 && subclass==1 && protocol==1` |
| 事件 | Interrupt-IN 打开并持续 `queue`，但**缓冲区 `Oj0.r` 从未被读取** → USB 下不消费相机事件 | Interrupt-IN 由 `t5` 循环解码；无中断端点时回落 Bulk-IN，用 `zo0` 做**混流重组**（响应/数据/事件同一条 Bulk-IN） |
| 旁路 | 无 | `libuvc` / `libUSB` UVC 旁路（HDMI 采集卡，识别 class 14/2） |
| 握手/配对 | 无（USB 直接 OpenSession） | 无 |
| 分片 | bulk 分片 256 KB（旧 16 KB），拼包 64 KB，单次 IO 10 s | 有缓冲上限日志，具体数值未提取 |

## 7. 工程参数与可观测性

| | Z传 | 影控台 |
| --- | --- | --- |
| TCP | connect 3000 ms；RxBuffer 4 MB；soTimeout 5000 → 60000 | 未提取具体数值 |
| 事件线程 | `PTP-EvtThread`（daemon，`SoTimeout=0`），仅当相册基线已建立时才投递事件 | 事件是核心通路（增量同步/DeviceReady/ObjectAdded） |
| Probe | 收到 `Type=13` 立即回 `Type=14` | 未提及 |
| 日志落点 | `tk.p` 诊断列表：`GetDeviceInfo=0x2001 operations=27`；关键字 `Nikon STA initialization failed`、`STA album access unavailable` | `/data/data/.../no_backup/diagnostics` 目录 + `PTP tx/rx …` + `PTP/IP event 0x%04X`；TAG `ZConsoleCameraHost` |

---

## 8. 互补价值（合并这两份报告能得到什么）

```
影控台  →  给出「名字」：339 属性码 ↔ 英文名 ↔ 512 个枚举含义
Z传    →  给出「时序与容错」：逐条 Desc 的完整解析、机型回退链、
           写后读回校验状态机、USB 端点容错、握手身份持久化
合并    →  一个既能叫出每个参数名字、又能在多机型上稳定读写的 PTP 客户端
```

仍**未解**的项（两份报告都没搞定）：
- `0x9439` / `0x90CA` 批量目录的**二进制打包格式**（影控台有解析器 `xg0.h`/`g60.f`，jadx 未还原方法体）；Z传 不实现该命令，帮不上忙。
- `TK.d()` NikonPTP 握手变体在 Z传 中为何保留但无调用者。
- USB 中断事件在 Z传 中为何只排队不解析（是缺陷还是刻意简化，静态分析无法断定）。

---

## 9. 本次对照中修正的条目

| 项 | 修正前 | 修正后 |
| --- | --- | --- |
| Z传 是否轮询 DeviceReady | 误记为"不轮询" | ✅ 有：`m80.T` / `m80.K0` 用 `0x90C8`，4 s 窗口 + 20 ms 退避，失败读 `0xD1A4` |
| Z传 是否有 ChangeCameraMode | 误记为"不写" | ✅ 有：`m80.z0` 写 `0x90C2`（字典名 SetControlMode） |
| Z传 是否写 `0xD406` | 未提 | ❌ 无（54278 在 dex 中零匹配）；影控台写 `"ZControl Android"` |
| 影控台配对 opcode | 只记 `0x935A` | 还有 `0x952B`（`rm.smali` 内日志证实），与 Z传 同一对 |
| Z传 批量目录 | 结论不变 | ❌ 确实无调用，`uy` 里仅存名字 |
