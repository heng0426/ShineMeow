# Z传（com.ztransfer 1.93）Wi-Fi 与 USB 双通道「获取相机信息与参数」完整逆向报告

| 项目 | 内容 |
| --- | --- |
| 目标应用 | Z传 / ZTransfer |
| 包名 | `com.ztransfer` |
| 版本 | 1.93（versionCode 66，minSdk 26，targetSdk 35） |
| APK SHA-256 | `34ed1fcd246859f6da007603ee4146c0ee56cc5c48c8b652a2bb5afb60197393` |
| 技术栈 | Kotlin + Jetpack Compose + R8 深度混淆（单 dex，4554 类） |
| 分析机 | 小米 M2011K2C（Android），adb 直连，`pm path` → `adb pull` 取包 |
| 工具 | **REA 6.5.0**（`inspect-android-package` / `search-android-classes` / `inspect-android-class` / `inspect-android-method`）+ jadx 1.5.4 + aapt2 34.0.0 |
| 分析日期 | 2026-10-18 |

---

## 0. 结论摘要（先看这段）

1. **两个通道跑的都是 ISO 15740 PTP**。Wi-Fi 上是 **PTP/IP（TCP 15740）**，USB 上是 **PTP over USB（Bulk-Only，Still Image 类）**。Z传 的业务层（`m80`）对传输方式**完全无感**——`TK` 里每个收发函数都是 `if (g != null) {走USB} else {走TCP}` 的二分支，所以**参数体系在两条通道上 1:1 通用**。
2. **相机信息 = 一次 `0x1001 GetDeviceInfo`**，Z传 用 `TK.m()` 解析出 **14 个字段**（`C2628wy` = `LabDeviceInfo`），并把 `operationsSupported` 当作"能力总闸"：后面所有功能都先问这张表。
3. **相机参数 = 两条 PTP 命令**：
   - `0x1014 GetDevicePropDesc` —— 拿类型 / 可写性 / 出厂值 / **当前值** / 范围或枚举表（= "这个参数能取什么值"）；
   - `0x1015 GetDevicePropValue` —— 只拿**当前值**（= "现在是多少"）。
   - 写是 `0x1016 SetDevicePropValue`，Z传 **强制走完整三包数据阶段事务**，且**写完必读回校验**。
4. **Z传 没有"批量属性目录"**：影控台用的 `0x9439`/`0x90CA` 在 Z传 里**完全不存在**（`uy` 字典里只留了 `0x90CA` 名字但无调用）。Z传 是**逐条 `GetDevicePropDesc`**，代价是慢，好处是每条都拿到完整边界。
5. **Wi-Fi 握手用的不是标准友好名**。Z传 发的是 `16 字节 ASCII 身份串(来自 SharedPreferences) + "ZTransfer\0\0" + u32 0x00010000`；代码里另有一份 `"NikonPTP"` 变体（`TK.d`），但 **v1.93 中没有任何调用者**（死代码）。
6. **USB 通道不解析事件**：中断端点（Interrupt-IN）被 open 并持续 `queue`，但缓冲区 `Oj0.r` 从未被读取解析——USB 下 Z传 只保持连接存活、不吃相机事件。
7. **配对只发生在 Wi-Fi**：`0x952B` 查询 → `0x935A` 提交 → 等事件 `0x4008` → `0x1003 CloseSession` 重开。USB 无配对流程。

---

## 1. 分析方法与 REA 证据

### 1.1 工具链

| 环节 | 工具 | 说明 |
| --- | --- | --- |
| 取包 | `android-sdk/platform-tools/adb.exe` | `pm path com.ztransfer` → `adb pull` |
| 元数据 | `android-sdk/build-tools/34.0.0/aapt2.exe` | 包名/版本/**中文标签 Z传**/权限 |
| 结构化逆向 | **REA 6.5.0**（worktree + 官方发布包恢复 Windows 原生插件） | 产出带 SHA-256 的 Evidence JSON |
| 反编译 | `tools/jadx/lib/jadx-1.5.4-all.jar`（JDK21，`jadx.cli.JadxCLI`） | 3150 类 / 4553 java 文件 |
| 常量核对 | 全量 grep 十进制常量 + `uy` 字典表 | 操作码/属性码均以十进制硬编码 |

> REA 在源码检出里缺 Windows 原生插件（`native/windows/build/rea-windows-x64.node`），按官方 README 从 `rea-agents@6.5.0` 发布包恢复后可用；另需 `REA_JADX_MCP_JAR` 指向 jadx-headless-mcp 0.7.1，且 `JAVA_HOME` 必须是完整 JDK（`jdk.compiler`）。

### 1.2 REA Evidence 索引（全部落盘在 `rea/`）

| Evidence | 内容 |
| --- | --- |
| `ev_afb16b98…` | `inspect-android-package`：4554 类 / 92 资源 / 21 项权限 |
| `ev_12acf1f2…` | `defpackage.TK` 成员清单（传输层，3666 行） |
| `ev_c3e61d88…` | `defpackage.Oj0` 成员清单（USB 传输，261 行） |
| `ev_a83aa118…` | `defpackage.m80` 成员清单（业务层，5352 行） |
| `ev_96242251…` | `defpackage.uy` 成员清单（操作码/属性码字典） |
| `ev_1435d800…` | `defpackage.d30` 成员清单（参数轮/AutoISO 集） |
| `ev_ef92482a…` / `ev_895680df…` | `defpackage.aK`（Wi-Fi 建链协程）/ `defpackage.cK`（USB 建链协程） |
| `ev_ffb8cba9…` | `defpackage.f6`（USB 端点枚举 `f6.J`） |
| `ev_c7089ff7…` | `defpackage.jH`（PTP/IP 分包读取器） |
| `ev_c1771bc6…` | `defpackage.FW`（mDNS 发现） |
| `ev_b0da764e…` | `TK.m` —— **GetDeviceInfo 解析器** |
| `ev_5af6ca4e…` | `TK.i0` —— OperationRequest 拼装 |
| `ev_d5fd62b9…` / `ev_1964df10…` / `ev_31ef3ca8…` | `TK.j0`（写属性三包）/ `TK.u`（Wi-Fi 建链）/ `TK.v`（USB 建链） |
| `ev_aec78860…` / `ev_c57b361d…` | `TK.d0`（响应+数据）/ `TK.c0`（响应码） |
| `ev_f877e15c…` / `ev_519538a1…` | `TK.d`（NikonPTP 握手变体）/ `TK.e`（**实际使用的**握手包） |
| `ev_356590b8…` / `ev_cf6cc8a2…` | `TK.b`（会话初始化全流程）/ `TK.s`（配对流程） |
| `ev_583313ae…` | `m80.a0` —— GetDevicePropDesc 解析器 |
| `ev_fa9c2d25…` | `m80.b0` —— 能力查询用的 Desc 解析器（布尔特判） |
| `ev_47a54d51…` / `ev_2ac1c058…` | `m80.u0`（能力查询）/ `m80.y0`（读当前值） |
| `ev_ba5ef573…` / `ev_6e6ce92a…` | `m80.A0`（按类型编码写入值）/ `m80.B0`（写+读回校验状态机） |
| `ev_68310f52…` / `ev_4a3cc534…` | `m80.E`（值格式化）/ `m80.S`（写属性入口） |
| `ev_39e9f725…` | `m80.T`（实时取景启动） |
| `ev_a69345a5…` / `ev_e920702b…` / `ev_d182cdb1…` / `ev_17d4c071…` | `Oj0.e`（USB 命令容器）/ `Oj0.c`（读 12 字节头）/ `Oj0.d`（bulk IN）/ `Oj0.g`（bulk OUT） |

---

## 2. 代码地图

> 注意：jadx 会把 `defpackage.m80` 重命名为 `AbstractC1714m80`（前面拼上编号）。下表给出**真实 dex 名**（REA `inspect-android-class` 只认真实名）与 jadx 名的对照。

```
UI（Compose）
   └ d30  参数轮清单 / AutoISO 属性集 / LiveViewImageSize 写入
        ↓
业务层  m80（5352 行）  ← 全部读/写/校验/取景/对焦/拍摄逻辑
   ├ uy   操作码 + 属性码字典（3 张静态表）
   ├ FY / JY  AF 区域表（28 种）/ 对焦模式值→文本
   └ OZ   远控会话入口（ApplicationMode + StartMovieRec）
        ↓
传输层  TK（3666 行）  ← 二分支：g==null 走 Wi-Fi，否则走 USB
   ├ Wi-Fi: Socket(b) + BufferedInputStream(d) + OutputStream(f)  端口 15740
   │        事件通道：第二条 Socket(c) + InputStream(e)  线程 "PTP-EvtThread"
   │        分包器 jH（命令）/ jH（事件）
   └ USB  : Oj0（UsbDeviceConnection + BulkIN + BulkOUT + 可选 InterruptIN）
        ↓
发现层  FW（NsdManager） 服务类型 "_ptp._tcp." / "_nikon._tcp."
```

| 真实名 | jadx 名 | 职责 |
| --- | --- | --- |
| `TK` | `TK` | 传输层：`i0`(发命令) `j0`(带数据阶段事务) `d0`(响应+数据) `c0`(响应码) `m`(解析 DeviceInfo) `e`/`d`(握手包) `b`(会话初始化) `s`(配对) `u`(Wi-Fi 建链) `v`(USB 建链) |
| `Oj0` | `Oj0` | PTP/USB：`e`(拼命令容器) `g`(bulk OUT) `d`(bulk IN) `c`(读容器头) |
| `m80` | `AbstractC1714m80` | 业务层：`u0`(能力) `y0`(读值) `a0`/`b0`(Desc 解析) `A0`(编码) `S`(写) `B0`(写+校验) `E`(格式化) `T`(取景) `L0`(对焦) `K0`(拍摄) |
| `uy` | `AbstractC2458uy` | 三张字典表：操作码、变焦属性、通用属性 |
| `d30` | `AbstractC0940d30` | 参数轮顺序 `a`/`b`、AutoISO 集、LiveViewImageSize 写入 |
| `jH` | `C1469jH` | PTP/IP 分包：`p`(读 8 字节头) `n`→`KN(type,payload)` `o`→`LN` |
| `f6` | `C1116f6` | USB：`p`(找 class 6 接口) `o`(挑 bulk 端点) `J`(open+claim+建 Oj0) |
| `FW` | `FW` | mDNS 发现 |
| `qW` | `AbstractC2079qW` | PTP 响应码 → 中文文案 |
| `C0111Eh` | `C0111Eh` | PTP 值读取器：`j`=u8 `g`=u16 `i`=u32 `h`=u32[] `e`=PTP 字符串 `f(type)`=定值 |

---

## 3. 通道一：Wi-Fi（PTP/IP over TCP 15740）

### 3.1 相机发现

```java
// defpackage/FW.java  (REA: ev_c1771bc6…)
public static final List b = Y("_ptp._tcp.", "_nikon._tcp.");
```
- 用系统 `NsdManager` + `WifiManager.MulticastLock` 做 DNS-SD 解析，拿到 host/port。
- 过滤掉蜂窝接口名（`^(rmnet|ccmni|pdp|wwan|tun|tap|v4-rmnet)`），只走 Wi-Fi。
- 权限：`CHANGE_WIFI_MULTICAST_STATE`、`ACCESS_FINE_LOCATION`。

### 3.2 建链时序（`TK.u` → `C0706aK`，REA: ev_ef92482a… / ev_1964df10…）

| # | 动作 | 关键参数 |
| --- | --- | --- |
| 1 | `new Socket()`，可选 `bind(localInetAddress)` 绑到相机所在网络 | 支持 `Network.getSocketFactory()` 场景 |
| 2 | `setTcpNoDelay(true)` / `setSoTimeout(5000)` / `setReceiveBufferSize(4194304)` | 接收缓冲 4 MB |
| 3 | `connect(host, 15740)`，超时 **3000 ms** | 端口写死 15740 |
| 4 | `d = BufferedInputStream(in, 65536)`；`f = out` | 命令通道 |
| 5 | 发 `TK.e()`（Init Command Request） | 见 3.3 |
| 6 | 收 Init Command Ack，取 `u32 ConnectionNumber`；**payload[4:20] → hex 作为 responder GUID** | 用于比对"是不是我认识的那台相机" |
| 7 | 若调用方传了期望的 responder 且不匹配 → 抛 `Unexpected Nikon STA responder: <guid>` | |
| 8 | **第二条 TCP** 连同一 host:15740，发 `u32 12 \| u32 3 \| u32 connNumber` | Init Event Request |
| 9 | 收 Init Event Ack（type 必须为 4） | |
| 10 | `j = -1`（事务号归零）；`i0(0x1002, 1)` **OpenSession(sessionID=1)** | 接受 `0x2001` 或 `0x201E` |
| 11 | `X = true`；`TK.j(tk)` 启动事件线程 `PTP-EvtThread` | |
| 12 | **`TK.b(tk, …)` 会话初始化**（GetEventEx → GetStorageIDs → GetDeviceInfo → 配对判定） | 见 3.6 |
| 13 | 两条 socket 的 `SoTimeout` 提到 **60000 ms** | |
| 14 | `TK.k(tk)` 事件线程常驻 | |

### 3.3 Init Command Request —— 逐字节

**(a) 实际使用的变体 `TK.e()`**（REA: ev_519538a1…）

```
偏移  长度  内容
0     4     u32 Length = 39            (LE)
4     4     u32 Type   = 1             (InitCommandRequest)
8     16    initiator_id 的 ASCII（16 个小写 hex 字符）
24    11    "ZTransfer" + 0x00 0x00
35    4     u32 0x00010000             (协议版本 1.0)
```
- `initiator_id` 来自 `SharedPreferences("ptpip_identity")`，键名按身份枚举取：
  - `PAIRED_COMPUTER`(0) → `initiator_id`
  - `ALBUM_EXPLORER`(1) → `sta_album_explorer_id`
  - 若不存在或不匹配 `[0-9a-f]{16}`，用 `SecureRandom` 生成 8 字节取 hex 后**持久化保存**（下次复用同一身份）。

**(b) 未使用的变体 `TK.d()`**（REA: ev_f877e15c…）

```
0     4     u32 Length = 36
4     4     u32 Type   = 1
8     16    SecureRandom 随机字节          ← 没有 ASCII 身份串
24    10    "NikonPTP" + 0x00 0x00
34    2     u16 1                        ← 不是 u32 版本号
```
> **重要**：全量 grep 确认 v1.93 中 `TK.d()` **无任何调用者**，"NikonPTP" 字符串只在 `TK.d` 内部出现。这是保留的尼康私有握手实现（与影控台的 `NikonMaster` 变体同源），当前版本走的是 (a)。

### 3.4 PTP/IP 分包格式（`jH`，REA: ev_c7089ff7…）

```
u32 Length (含 8 字节头) | u32 Type | payload[Length-8]
```
非法长度（<8 或 >268435456）抛 `error_bad_packet_length`。

| Type | 名称 | payload |
| --- | --- | --- |
| 1 | InitCommandRequest | 见 3.3 |
| 2 | InitCommandAck | u32 ConnectionNumber + u32 ResponderGUID×4 + … |
| 3 | InitEventRequest | u32 ConnectionNumber |
| 4 | InitEventAck | — |
| 5 | InitFail | 相机拒绝 → `error_camera_refused` |
| 6 | OperationRequest | u32 DataPhaseInfo \| u16 OpCode \| u32 TID \| u32 Param[] |
| 7 | OperationResponse | u16 ResponseCode \| u32 TID \| u32 Param[] |
| 8 | Event | u16 EventCode \| u32 TID \| u32 Param[] |
| 9 | StartDataPacket | u32 TID \| u64 总长度 |
| 10 | DataPacket | u32 TID \| 数据 |
| 11 | CancelTransaction | |
| 12 | EndDataPacket | u32 TID \| 末尾数据 |
| 13 | ProbeRequest | 收到即回 14 |
| 14 | ProbeResponse | `u32 8 \| u32 14` |

### 3.5 命令与响应

**`TK.i0(op, params…)`** —— OperationRequest（REA: ev_5af6ca4e…）

```
u32 Length = 4*min(n,5) + 18
u32 Type   = 6
u32 DataPhaseInfo = 1          ← 固定 1（写属性时 j0 才用 2）
u16 OperationCode
u32 TransactionID              ← 每次 +1，从 0 开始（j 初值 -1）
u32 Param[0..4]
```
一次性 `write` + `flush`。

**`TK.c0()` / `TK.d0()`** —— 读响应（REA: ev_c57b361d… / ev_aec78860…）

- 循环读包，直到 type == 7（OperationResponse）：
  - type 10 / 12 → 把 `payload[4:]` 拼进数据缓冲（跳过 4 字节 TID）
  - type 13（ProbeRequest）→ 立刻回 `u32 8 | u32 14`
- `c0()` 返回 `u16 ResponseCode`；`d0()` 返回 `C2580wO(code, dataBytes)`。

**`TK.j0(data, params…)`** —— 带数据阶段的事务（REA: ev_d5fd62b9…）

```java
// 硬编码 op = 4118 (0x1016 SetDevicePropValue)
byteBuffer.putInt(4n+18); putInt(6); putInt(2);            // DataPhaseInfo = 2
   putShort(4118); putInt(tid); params...
putInt(20);  putInt(9);  putInt(tid); putLong(data.length);   // StartDataPacket
putInt(len+12); putInt(12); putInt(tid); put(data);           // EndDataPacket（载荷全塞这里）
```
> Z传 的写法是 **Start(9) + End(12)**，把全部数据放在 EndDataPacket 里，**不用** DataPacket(10)。这是它和影控台/标准 Three-Packet 写法的差异点。三个包一次性写出。

### 3.6 会话初始化 `TK.b()` —— 相机信息与能力的入口（REA: ev_356590b8…）

```
1) i0(37916) GetEventEx(0x941C)
     必须返回 0x2001，否则抛 "Nikon STA initialization failed: 0x…"
2) i0(4100)  GetStorageIDs(0x1004)   → tk.r = true；解析 u32 数组
3) 若 resp==0x2001 且 强制配对开关 且 本机未配对 → state=FORCED_PROFILE_PAIRING → TK.s()
4) 若 ZK.e(resp, ids)（存储可用）且 不需要全量相册 → result=FULL_ALBUM_BASELINE，直接返回
5) i0(4097)  GetDeviceInfo(0x1001)   → tk.m(bytes) 解析 14 字段 → tk.p0
     日志："GetDeviceInfo=0x2001 operations=N"
6) 若 operations 恰好 == {0x1001,0x1002,0x1003,0x952B,0x935A}
     → state=PAIRING_REQUIRED → TK.s()（配对）→ 抛 C2665xO 中断本次流程
7) 需要全量相册时：
     m0("baseline", ids)：GetObjectHandles(0x1007) → 抽样 GetObjectInfo(0x1008)
     失败则退到 GetThumb(0x100A) / 0x9421 / GetPartialObjectHiSpeed(0x9431) 直读判定
8) 仍不行 → i0(37941) ChangeApplicationMode(0x9435, 1)
     成功后重发 GetEventEx + GetStorageIDs 再试；失败则回写 ChangeApplicationMode(0)
9) 全部失败 → result=FULL_ALBUM_UNAVAILABLE / "STA album access unavailable"
```

这段代码里每一步都会往 `tk.p`（诊断日志列表）里追加一行，格式为
`identity=… / InitCommandAck=type… / GetEventEx(0x941C)=0x2001 / GetStorageIDs=0x2001 ids=2[…] / GetDeviceInfo=0x2001 operations=27 / result=…`
—— **这是抓真实相机行为最方便的落点**（App 内"诊断"入口大概率就是把 `tk.p` 打出来）。

### 3.7 配对流程 `TK.s()`（仅 Wi-Fi，REA: ev_cf6cc8a2…）

```
i0(38187)                     0x952B  尼康配对状态查询  → 必须 0x2001，否则 "Nikon pairing query failed: 0x…"
i0(37722, 8193)               0x935A  提交配对，参数 0x2001 → 必须 0x2001，否则 "Nikon pairing result failed: 0x…"
   成功后：SharedPreferences("ptpip_identity").putBoolean("sta_paired_<responderGuid>", true)
循环读事件 socket（最多 8 秒）：
   type==13 → 回 ProbeResponse，继续
   type==8 且 EventCode==16392(0x4008) → 配对完成，break
   type==8 其它 → break
i0(4099)                      0x1003  CloseSession
c0() 读响应，X=false
```

- 是否已配对：`TK.M()` = `ptpip_identity` 里 `sta_paired_<guid>` 是否为 true。
- 配对期间会动态调 `socket.setSoTimeout()` 逼近 8 秒 deadline（看门狗）。

### 3.8 事件线程（Wi-Fi 专属）

`TK.k()` 起一条 daemon 线程，名 **`PTP-EvtThread`**，`setSoTimeout(0)`（永久阻塞）：

```
while: KN kn = jH(eventIn).n()
   type == 8  →  eventCode = u16 @payload[0..2]；param = u32 @payload[6..10]
                 仅当 tk.q（相册基线已建立）时把 (eventCode, param) 投递给 tk.n.q()
   type == 13 →  回 ProbeResponse(u32 8 | u32 14)
```

---

## 4. 通道二：USB（PTP over USB，Bulk-Only）

### 4.1 设备与端点枚举（`f6.J` / `f6.p` / `f6.o`，REA: ev_ffb8cba9…）

```java
// f6.p：找接口
for (iface of device):
    if (iface.getInterfaceClass() == 6 && f6.o(iface) != null) return iface;
// 注意：Z传 只判 class==6 且"存在成对 bulk 端点"，
//       不校验 subclass==1 / protocol==1（影控台会校验 6/1/1）

// f6.o：挑端点（只认 Bulk）
type == 2 && direction == 128 → Bulk-IN
type == 2 && direction == 0   → Bulk-OUT
两者都找到才返回，否则 null

// f6.J：
openDevice()                      失败 → "Unable to open USB camera (permission missing)"
claimInterface(iface, true)       失败 → "Unable to claim PTP USB interface"
if (alternateSetting != 0) setInterface(...)
new UsbRequest × bulk IN / bulk OUT
再找 type==3 && dir==128 的 Interrupt-IN（可选）→ 第三个 UsbRequest
→ new Oj0(conn, iface, bulkIN, bulkOUT, reqIN, reqOUT, intIN, reqInt)
```

**USB 权限广播**：`com.dongzhang.zconsole.USB_PERMISSION` 是影控台的；Z传 侧由 `UsbManager.hasPermission` + 系统授权对话框处理。

### 4.2 USB 报文格式（`Oj0`，REA: ev_c3e61d88…）

**没有 PTP/IP 头**，直接 ISO 15740 容器：

```
命令（Oj0.e）:  u32 Length = 12 + 4*min(n,5)
                u16 Type = 1        (Command)
                u16 OperationCode
                u32 TransactionID
                u32 Param[0..4]
数据（Oj0.g）:  u32 Length | u16 Type = 2 | u16 OpCode | u32 TID | payload
响应（读）   :  u32 Length | u16 Type = 3 | u16 ResponseCode | u32 TID
事件（未解析）:  Interrupt-IN
```

**容器头解析 `Oj0.c()`**（REA: ev_e920702b…）：先读满 12 字节 → `u32 Length`(按 u64 读) + `u16 Type` + `u16 Code` + `u32 TID`；`Length < 12` 抛 `Invalid PTP/USB container length`。

**读写**：
- `Oj0.g()` bulk OUT：按 `min(剩余, m.length)` 分片（SDK ≥ 28 时 `m` = **256 KB**，否则 16 KB），每片 `queue` + `requestWait(10000ms)`；0 字节完成抛 `bulk OUT completed without data endpoint=0x…`。
- `Oj0.d()` bulk IN：`UsbRequest` 异步 queue + `requestWait(k)`（`k` 默认 60000，建链期被临时设为 **5000**）；内部缓冲 `n`（SDK ≥ 28 时 64 KB）做跨包拼接；两次读不到数据抛 `PTP/USB bulk read timed out or device disconnected`。
- `Oj0.b(len)`：丢弃指定长度（跳过 Data 阶段负载）。
- 单笔负载 > 268435456 → `PTP/USB payload too large`。

**响应读取 `TK.c0()` / `TK.d0()`（USB 分支）**：循环 `oj0.c()`，校验 `TID == 期望`（不符抛 `PTP/USB transaction mismatch: expected=… actual=…`），type==2 视为 Data 段（读进 `bArr`），type==3 为 Response。

### 4.3 USB 建链时序（`TK.v` → `C0877cK`，REA: ev_895680df… / ev_31ef3ca8…）

```
1) usbDevice.getSerialNumber() → tk.r0（trim 后非空才保留）
2) tk.j = -1
3) Oj0 oj0 = f6.J(usbManager, usbDevice)
4) oj0.k = 5000                       ← 建链期超时 5 秒
5) i0(4098, 1)   OpenSession(1)       接受 0x2001 或 0x201E
6) tk.X = true ; TK.j(tk)
7) i0(4097)      GetDeviceInfo(0x1001) → tk.m(bytes)（必须 0x2001）
8) oj0.k = 60000                      ← 恢复正常超时
9) 保存 usbManager / usbDevice
```

**对比 Wi-Fi，USB 少了**：握手（Init Command/Event）、配对、事件通道建立；**多了**：USB 权限与接口声明、序列号读取、超时切换。

### 4.4 USB 事件：开了但不用

`Oj0.f()` 里当 `requestWait` 返回的是**中断请求** `j` 时：

```java
this.s = false;
ByteBuffer r = this.r;                       // 中断端点缓冲
if (!closed && r != null && j != null) { r.clear(); this.s = j.queue(r); }
```

全类搜索确认：**`this.r` 在被 queue/clear 之外，从未被读取解析**。即 Z传 在 USB 下**只维持中断端点排队存活，不消费相机事件**。Wi-Fi 下的 `PTP-EvtThread` 在 USB 模式下也不会启动（`TK.k()` 要求 `tk.c != null`）。

### 4.5 两通道差异总表

| 项 | Wi-Fi (PTP/IP) | USB (PTP over USB) |
| --- | --- | --- |
| 传输 | 2 条 TCP，端口 **15740** | 1 个 `UsbDeviceConnection`，Bulk-IN + Bulk-OUT（+ 可选 Interrupt-IN） |
| 握手 | Init Command/Event Request+Ack，带 16 字节身份 | **无** |
| 配对 | `0x952B` / `0x935A` / 事件 `0x4008`，结果存 `ptpip_identity` | **无** |
| 容器头 | `u32 Length + u32 Type` + PTP 体 | 直接 ISO 15740 容器（无 Length/Type 外层） |
| 数据阶段 | Start(9) / Data(10) / End(12)，Z传 只用 9+12 | Type=2 容器，靠 `u32 Length` 自定界 |
| 事件 | 第二条 TCP，type 8，`PTP-EvtThread` | Interrupt-IN（**只排队不解析**） |
| 探活 | type 13/14 Probe | 无 |
| 超时 | 建链 5000 → 稳定 60000 ms；连接 3000 ms | 建链 5000 → 稳定 60000 ms；单次 IO 10000 ms |
| 缓冲 | RxBuffer 4 MB；分包缓冲 1 MB | bulk 分片 256 KB（旧 16 KB）；拼包 64 KB |
| 事务号 | 同一个 `tk.j`，两通道共用，从 0 递增 | 同左 |
| 业务命令 | 完全相同（同一套 opcode/propcode） | 完全相同 |

---

## 5. 相机信息：`0x1001 GetDeviceInfo` —— 全部 14 个字段

**解析器**：`TK.m(byte[])`（REA: ev_b0da764e…），模型类 `C2628wy`（`toString` 里自称 `LabDeviceInfo`）。

```java
C0111Eh r = new C0111Eh(d);
r.g();                       // 1  StandardVersion        u16
long jI = r.i();             // 2  VendorExtensionID       u32
int  iG = r.g();             // 3  VendorExtensionVersion  u16
String e  = r.e();           // 4  VendorExtensionDesc     PTP 字符串
r.g();                       // 5  FunctionalMode          u16
Set ops    = G0(r.h());      // 6  OperationsSupported     u32 计数 + u16[]
Set events = G0(r.h());      // 7  EventsSupported
Set props  = G0(r.h());      // 8  DevicePropertiesSupported
r.h();                       // 9  CaptureFormats   （丢弃）
r.h();                       // 10 ImageFormats     （丢弃）
String mfr  = r.e();         // 11 Manufacturer
String mdl  = r.e();         // 12 Model
String fw   = r.e();         // 13 DeviceVersion
String sn   = r.e();         // 14 SerialNumber
```

| # | 字段 | 类型 | Z传 用途 |
| --- | --- | --- | --- |
| 1 | StandardVersion | u16 | 仅解析，未用于分支 |
| 2 | VendorExtensionID | u32 | `LabDeviceInfo.vendorExtId` |
| 3 | VendorExtensionVersion | u16 | `vendorExtVersion` |
| 4 | VendorExtensionDesc | str | 例如 `Nikon PTP` |
| 5 | FunctionalMode | u16 | 仅解析 |
| 6 | **OperationsSupported** | u16[] | **能力总闸**：`0x941C` 有无、`0x9435` 有无、`0x9805` 有无都靠它；配对判定也看它 |
| 7 | EventsSupported | u16[] | 仅解析 |
| 8 | **DevicePropertiesSupported** | u16[] | **参数枚举入口**：决定 UI 显示哪些参数 |
| 9 | CaptureFormats | u16[] | 丢弃 |
| 10 | ImageFormats | u16[] | 丢弃 |
| 11 | Manufacturer | str | `tk.n0`（trim 后为空则置 null） |
| 12 | Model | str | `tk.o0` |
| 13 | DeviceVersion | str | 固件版本 |
| 14 | SerialNumber | str | 序列号 |

**PTP 字符串编码**（`C0111Eh.e()`）：`u8 字符数(含结尾 NUL)` + `n*2` 字节 UTF-16LE，Z传 **按 Latin-1 读入后裁掉尾部 NUL**。别当 C 字符串处理。

**相机身份缓存键** `TK.K()` / `TK.G()`：
```
trim(manufacturer) + "\0" + trim(model) + "\0" + (USB 序列号 或 Wi-Fi responder GUID 或 vendorExtId 文本)
若整体等于 "unknown-device"，再拼 "\0session:" + UUID（本次进程随机）
```

**调用点**：Wi-Fi 在 `TK.b` 第 5 步；USB 在 `C0877cK` 第 7 步。两者都是**建链必做**，失败即断开。

---

## 6. 相机参数 —— 全部内容

### 6.1 三条读取路径

| 目的 | 命令 | 封装 | 解析 |
| --- | --- | --- | --- |
| **能力**（这个参数能取什么） | `0x1014 GetDevicePropDesc` | `m80.u0(tk, prop, logger)` → `P(tk, 4116, {prop})` | `m80.b0(bytes)` → `C1569kW` |
| **当前值**（现在是多少） | `0x1015 GetDevicePropValue` | `m80.y0(tk, capability)` → `P(tk, 4117, {prop})` | `C0111Eh.f(dataType)` → `C2580wO(value, signed)` |
| **诊断/全量导出** | `0x1014` + `0x1015` 逐条 | `m80.g0(tk)` | `m80.a0(bytes)` → `FV`，输出 `type=/current=/writable=/form=/values=` |

> 直接读单值的旁路（不建 capability 对象）：
> `m80.e0(tk)` → `i0(4117, {53412})` 读 `MovRecProhibitCond` 的 u32 位图；
> `m80.t0(tk)` → `P(tk, 4117, {53670})` 读 `LiveViewSelector`（`data[0] != 0` 即取景开启）；
> `m80.r0(tk)` → `u0(tk, 53351)` 读 `AngleLevel`（`value/65536` 度）。

### 6.2 `0x1014 GetDevicePropDesc` —— 报文与解析（REA: ev_583313ae…）

**响应布局**（`m80.a0`）：

```
u16 DevicePropCode        ← 必须等于请求的码，否则抛
                            "descriptor echoed 0xXXXX, expected 0xYYYY"
u16 DataType
u8  GetSet                ← j()==1 表示可写
<DataType> FactoryDefaultValue
<DataType> CurrentValue
u8  FormFlag
   0x00  无
   0x01  Range: <DataType> min, <DataType> max, <DataType> step
   0x02  Enum : u16 count, count × <DataType>
```

`m80.b0` 是主路径用的解析器（`u0` 调它），与 `a0` 同构，额外带一条特判：
**当 `form==1` 且 `(min,max,step)==(0,1,1)` 时，把它当成布尔枚举 `[0,1]`** —— 尼康部分开关属性会这样上报。

`FV` / `C1569kW` 字段：
`dataType`、`writable`、`factoryDefault`、`current`、`form`、`min/max/step`、`enumValues[]`。

**DataType 宽度**（`C0111Eh.f` / `m80.A0` 共用）：

| DataType | 宽度 | DataType | 宽度 |
| --- | --- | --- | --- |
| 1 INT8 / 2 UINT8 | 1 | 5 INT32 / 6 UINT32 | 4 |
| 3 INT16 / 4 UINT16 | 2 | 7 INT64 / 8 UINT64 | 8 |
| 0xFFFF 字符串 | PTP 字符串 | 其它 | 按 8 字节 |

### 6.3 快门枚举合成（`u0` 内，REA: ev_47a54d51…）

尼康部分机型的快门 Desc **不带枚举表**。Z传 的做法：

```java
if (enumValues 为空 && (prop == 53504 /*0xD100*/ || prop == 20493 /*0x500D*/)
    && min != null && max != null && step > 0 && max >= min) {
        n = (max - min) / step + 1;
        stride = n > 256 ? ceil(n/256) : 1;      // 上限 256 档
        // 按 stride 抽稀生成枚举
}
```
日志标记 `shutter capability prop=…`。

### 6.4 完整属性码表（来自 `uy` 字典 + 调用点核对）

完整 CSV：`data/ptp_properties.csv`（列：`prop_hex, prop_dec, name, format, read_via, notes`）。

| 码 | 十进制 | 名称 | 编码 / 显示 |
| --- | --- | --- | --- |
| 0x5001 | 20481 | BatteryLevel | u8，0–100（`m80.k0` 要求 type==2 且值域合法） |
| 0x5005 | 20485 | WhiteBalance | 枚举（字典内，UI 未读） |
| 0x5007 | 20487 | FNumber | u16 → `f/%.1f`（v/100） |
| 0x500A | 20490 | FocusMode | 1=MF / 2=AF / 3=AF Macro / 0x8010=AF-S / 0x8011=AF-C / 0x8012=AF-A |
| 0x500D | 20493 | ExposureTime(std) | u32 → `%.4fs`（v/10000）；快门回退链第二位 |
| 0x500E | 20494 | ExposureProgram | 1=M / 2=P / 3=A / 4=S / 0x8010=AUTO |
| 0x500F | 20495 | ISO | u32 → `ISO`+n；回退链首位 |
| 0x5010 | 20496 | ExpCompensation | i16 → `%+.1fEV`（v/1000）；回退链首位 |
| 0x5016 | 20502 | DigitalZoom(std) | 字典（zoom 表） |
| 0xD054 | 53332 | AutoISO | 0=Off / 其它=On；照片模式 AutoISO 链首位 |
| 0xD058 | 53336 | NikonExpCompensation | i16；ExpComp 回退链第二位 |
| 0xD05D | 53341 | StillFocusMeteringMode | 枚举（JY/FY 链） |
| 0xD061 | 53345 | StillFocusMode | 0=AF-S / 1=AF-C / 2=AF-F / 3=MF(fixed) / 5=AF-A |
| 0xD067 | 53351 | AngleLevel | u32 → `%.1f°`（v/65536）水平仪 |
| 0xD0A4 | 53412 | MovRecProhibitCond | u32 位图，录制禁止条件 |
| 0xD0AD | 53421 | MovieISOAutoControl | 视频模式 AutoISO 链首位 |
| 0xD0B4 | 53428 | ISOEx | u32，ISO 回退链第二位 |
| 0xD0B5 | 53429 | ISOControlSensitivity | u32，AutoISO 上限 |
| 0xD100 | 53504 | NikonShutterSpeed | u32，见 §6.5 编码；枚举空时合成 |
| 0xD10B | 53515 | RecordingMedia | 字典 |
| 0xD161 | 53601 | NikonAutofocusMode | 0=AF-S / 1=AF-C / 2=AF-A；AF 链第三位 |
| 0xD16A | 53610 | AutoISOAlt | AutoISO 备用（两种模式都在链上） |
| 0xD1A2 | 53666 | LiveViewStatus | 字典 |
| 0xD1A3 | 53667 | NikonLiveViewImageZoomRatio | 字典（zoom 表） |
| 0xD1A4 | 53668 | LiveViewProhibit | u32 位图，取景失败时读它定位原因 |
| 0xD1A6 | 53670 | LiveViewSelector | u8，`data[0]!=0` 即取景开启 |
| 0xD1A8 | 53672 | MovieShutterSpeed | 编码同 0xD100 |
| 0xD1A9 | 53673 | MovieFNumber | `f/%.1f` |
| 0xD1AA | 53674 | MovieISO | `ISO`+n |
| 0xD1AB | 53675 | MovieExpComp | `%+.1fEV` |
| 0xD1AC | 53676 | LiveViewImageSize | **可写**，值 0/1/2/3/6（`d30.E0` / `D20` / `u20` 写入） |
| 0xD1BD | 53693 | NikonLiveViewZoomArea | 字典（zoom 表） |
| 0xD1F0 | 53744 | ApplicationMode | **可写** u8=1，切换远控应用模式（`OZ`） |
| 0x1D033 | 118835 | NikonHiResZoom(ext32) | 字典（zoom 表） |

### 6.5 关键链路与编码

**参数轮顺序**（`d30.a` / `d30.b`）：
```
照片： [0x5010 ExpComp] → [0x500F ISO] → [0x5007 FNumber] → [0xD100 NikonShutterSpeed]
视频： [0xD1AB MovieExpComp] → [0xD1AA MovieISO] → [0xD1A9 MovieFNumber] → [0xD1A8 MovieShutterSpeed]
```

**读取回退链**：
```
ISO      → 先 0x500F，失败用 0xD0B4 (ISOEx)
ExpComp  → 先 0x5010，失败用 0xD058
Shutter  → 先 0xD100，失败用 0x500D (ExposureTime std)
```

**AF 模式链** `JY.a = [0x500A, 0xD061, 0xD161]`：逐个试，取第一个能解析的；
判定"手动对焦"：`0x500A == 1` 或 `0xD061 ∈ [3,5)`。
AF 区域：`FY` 静态表 28 种（pinpoint / spot / single / normal / dynamic(S,M,L,9,21,25,51,72,153) / wide(S,L) / wide-people / wide-animals / wide-c1 / wide-c2 / group / auto / auto-people / auto-animals / face-priority / tracking / subject-tracking），字符串资源 `remote_af_*` ↔ 数值映射。

**快门速度编码**（0xD100 / 0xD1A8 共用，`m80.E`）：
```
0xFFFFFFFF → "Bulb"      0xFFFFFFFE → "x200"     0xFFFFFFFD → "Time"
否则 hi = v>>>16, lo = v & 0xFFFF
  hi==0 或 lo==0      → 原值
  hi==1               → "1/lo s"
  hi % lo == 0        → "(hi/lo) s"
  lo % hi == 0        → "1/(lo/hi) s"
  其它                → "%.1fs" (hi/lo)
0x500D：u32 / 10000 → "%.4fs"
```

**AutoISO 联动集**（`d30.j0`）：
```
照片模式： [0xD054 AutoISO, 0xD16A AutoISOAlt]
视频模式： [0xD0AD MovieISOAutoControl, 0xD16A AutoISOAlt, 0xD054 AutoISO]
```

**值格式化 `m80.E(v, code)`**（REA: ev_68310f52…）：见上表"编码/显示"列；未覆盖的码 → 直接输出数值；AF 类码走 `JY.a` 映射，未映射 → `0x…` 十六进制。

### 6.6 写入链路（`A0` → `S` → `FH` → `j0`）

```
UI 滚轮确认
  → m80.A0(tk, capability, newValue)     按 dataType 决定字节数，小端编码 byte[]
  → m80.S(tk, propCode, bytes)           日志标记 "LAB_SET_PROP"
  → FH（协程壳）→ pZ → TK.j0              三包数据阶段事务（op 固定 0x1016）
  → m80.B0：写后校验状态机
       响应 0x2019 DeviceBusy → 重试（最多 2 次，退避 120ms / 240ms）
       响应 0x2001 OK        → C0：延迟 [40, 90, 160] ms 后 y0 重读能力，
                               比对 capability.current == 写入值 才算成功
```

**会被写入的属性**（全量 grep 确认）：`0xD1AC LiveViewImageSize`（值 0/1/2/3/6）、`0xD1F0 ApplicationMode`（值 1）。

### 6.7 会话控制命令：`0x90C2 SetControlMode` 与 `0x90C8 DeviceReady`

> 补充修正：这两条在 v1.93 中**确实存在且有调用**（此前一度漏记）。

| 命令 | 十进制 | Z传 调用点 | 行为 |
| --- | --- | --- | --- |
| `0x90C2` SetControlMode（= 影控台 ChangeCameraMode） | 37058 | `m80.z0(tk, z)` | 写参数 `{z ? 1 : 0}`；先与 `tk.l0` 比较，相同则短路返回 `0x2001`；否则成功后置 `tk.m0`（`z==false` 时置 false）。`uy` 字典里命名为 `SetControlMode` |
| `0x90C8` DeviceReady | 37064 | `m80.T`（取景启动）、`m80.K0`（拍摄） | 轮询窗口 **4000 ms**；返回 `8217 (0x2019 DeviceBusy)` 时退避 **20 ms** 重试；超时/失败后读 `0xD1A4 LiveViewProhibit` 位图，日志 `!! LV prohibit condition = 0x%08X` |

```java
// m80.T —— 起取景前先等相机就绪
while (System.currentTimeMillis() - start < 4000) {
    C2580wO r = P(tk, 37064, new int[0], …);      // 0x90C8 DeviceReady
    int code = r.d;
    if (code != 8217) { … 继续判断 }
    AbstractC1101ey.p(20L, …);                     // 退避 20 ms
}
// 就绪失败 → 读 0xD1A4(53668) LiveViewProhibit，u32 位图格式化输出
```

**未使用**：`0xD406`(54278) SessionInitiatorVersionInfo 在 Z传 中**无任何匹配**（影控台会写入 `"ZControl Android"`）——这是两者在会话建立阶段的实质差异之一。

**远控会话入口 `OZ`**：
```
读 0xD0A4 MovRecProhibitCond 位图 → 判 bit14(0x4000) 可远控
  → i0(0x9435, 1) ChangeApplicationMode
  → 若返回 0x201E(OperationNotSupported) 则降级为 SetDevicePropValue(0xD1F0, [1])
  → 两者之一成功后再 StartMovieRec(0x920A)
```

---

## 7. PTP 响应码 → 文案（`qW`，Z传 内置完整表）

`qW.b` 是 Z传 唯一的响应码映射表（**19 条**），值取自反编译常量：

| 码 | 十进制 | Z传 文案资源 | 码 | 十进制 | Z传 文案资源 |
| --- | --- | --- | --- | --- | --- |
| 0x2003 | 8195 | `ptp_session_not_open` | 0x2015 | 8213 | `ptp_no_object` |
| 0x2005 | 8197 | `ptp_operation_not_supported` | **0x2019** | 8217 | **`ptp_device_busy`** |
| 0x2006 | 8198 | `ptp_invalid_parameter` | 0x201A | 8218 | `ptp_no_parent` |
| 0x2009 | 8201 | `ptp_object_not_exist` | 0x201D | 8221 | `ptp_invalid_parameter` |
| 0x200A | 8202 | `ptp_operation_not_supported` | **0x201E** | 8222 | **`ptp_session_already_open`** |
| 0x200B | 8203 | `ptp_incompatible_spec` | 0x201F | 8223 | `ptp_transfer_cancelled` |
| 0x200C | 8204 | `ptp_storage_full` | 0xA001 | 43009 | `ptp_firmware_error` |
| 0x200D | 8205 | `ptp_file_protected` | 0xA002 | 43010 | `ptp_storage_unavailable` |
| 0x200E | 8206 | `ptp_file_protected` | | | |
| 0x2013 | 8211 | `ptp_storage_unavailable` | | | |
| 0x2014 | 8212 | `ptp_incompatible_spec` | | | |

未在表中的码，`qW.a(context, code)` 按 `code & 0xFF00` 分类兜底：

| 高位 | 文案资源 |
| --- | --- |
| `0x2000` | `ptp_general_error`（带 `0xXXXX`） |
| `0xA000` | `ptp_device_error` |
| `0xA800` | `ptp_firmware_error_code` |
| 其它 | `ptp_unknown_error` |

代码里**显式判定**的码只有四个：`8193 (0x2001)` 成功、`8222 (0x201E)` SessionAlreadyOpen（OpenSession 时视为成功）、`8217 (0x2019)` DeviceBusy（触发重试）、`8197 (0x2005)`（取景回退分支）。

---

## 8. 与影控台（`com.dongzhang.zconsole.official` 2.2.1）逐项对照

| 维度 | Z传 1.93 | 影控台 2.2.1 |
| --- | --- | --- |
| 架构 | 纯 Kotlin，PTP 客户端直接在 dex | Flutter(Dart) + Kotlin 引擎，40 个 Pigeon 方法 |
| Wi-Fi 端口 | **15740（写死）** | 15740（可手动指定，默认 15740） |
| 握手 | 16 字节 ASCII 身份 + `ZTransfer\0\0` + u32 1.0；另有未用 `NikonPTP` 变体 | 标准变体（GUID 固定 + 主机名 `ZControl Android`）或 NikonMaster 变体（6 字节 masterId） |
| 配对 | `0x952B` 查询 + `0x935A` 提交 + 等事件 `0x4008` → `0x1003` 重开会话 | 同样用 `0x952B`（`rm.smali`：`0x952B parsed pairing code`）与 `0x935A`；结果存 `pairings`/`quick_connection_id` |
| 会话控制 | `0x90C2 SetControlMode`（`m80.z0`）+ `0x90C8 DeviceReady`（4 s 窗口/20 ms 退避，`m80.T`/`m80.K0`） | `0x90C2 ChangeCameraMode(PC)` + `0x90C8` 轮询 + `0x9435 ChangeApplicationMode` |
| 会话标识写入 | **无**（`0xD406` 在 dex 中零匹配） | 写 `0xD406 SessionInitiatorVersionInfo = "ZControl Android"` |
| 属性目录 | **无批量目录**，逐条 `0x1014` | `0x9439` → 回退 `0x90CA`；`0x943D` 注册后事件推送增量 |
| 属性名表 | **仅 ~34 条**（`uy` 字典），没有把"码↔名↔枚举含义"全量内置 | **339 条属性 + 115 张枚举表 / 512 个值**内置 |
| 参数读取 | `0x1014`(Desc) + `0x1015`(Value) | `0x1014`/`0x943A` + `0x1015`/`0x943B` + 批量目录 |
| 属性写入 | `0x1016`（三包 Start+End） | `0x1016`，失败回退 `0x943C` |
| 写后校验 | **必须读回比对**，`[40,90,160]ms` 三档 | 有 "did not retain…" 判断 |
| USB 接口匹配 | 只判 `class==6` + 有成对 bulk 端点 | `class==6 && subclass==1 && protocol==1` |
| USB 事件 | Interrupt-IN 打开但**不解析** | Interrupt-IN 由 `t5` 循环解码 |
| USB 旁路 | 无 | 有 `libuvc` / `libUSB` UVC 旁路（HDMI 采集卡） |
| 取景帧 | `0x9203` → 能力集含则用 `0x9428` | `0x9203`（称 Ex）→ 回退 `0x9428` |
| 数据阶段写法 | Start(9) + End(12)（载荷放 End） | Start(9)/Data(10)/End(12) |
| 客户端日志 | `tk.p` 诊断列表（`GetDeviceInfo=… operations=N`） | `PTP tx/rx …`、`PTP/IP event 0x…` |

**互补价值**：影控台有**全量属性名/枚举表**但批量目录 `0x9439` 的二进制打包格式未解；Z传 没有批量目录（所以帮不上这个忙），但它的**逐条 Desc 解析 + 写后校验状态机 + USB 端点容错**是完整可读的。两者合并 = "名字表（影控台）+ 交互时序与容错（Z传）"。

---

## 9. 对上一份《Z传-相机参数与控制完整分析》的修正

以下是本次用 REA 逐条核对后发现的**操作码映射错误**（旧表整体偏移了一位）：

| 旧报告 | 修正后 | 说明 |
| --- | --- | --- |
| `0x1003 GetStorageIDs` | **`0x1004`** GetStorageIDs | `0x1003` 是 CloseSession |
| `0x1004 GetObjectHandles` | **`0x1007`** | `0x1005` 是 GetStorageInfo |
| `0x1005 GetObjectInfo` | **`0x1008`** | |
| `0x1007 GetObject` | **`0x1009`** | |
| `0x1009 GetPartialObject` | **`0x101B`** | |
| `0x100A GetThumb` | `0x100A` ✅ | 巧合正确 |
| `0x101B GetDevicePropDesc` | **`0x1014`** | `0x101B` 是 GetPartialObject |
| `0x9815 (38917) GetObjectPropList` | **`0x9805`** | 38917 = 0x9805 |
| `0xD040 (53332) AutoISO` | **`0xD054`** | 53332 = 0xD054 |
| `0xD058 (53428) ISOEx` | **`0xD0B4`** | 53428 = 0xD0B4 |
| `0xD0B8 (53436)?→53336 ExpComp` | **`0xD058`** | 53336 = 0xD058 |
| `0xD057 (53351) AngleLevel` | **`0xD067`** | 53351 = 0xD067 |
| `0xD193 (53412) MovRecProhibitCond` | **`0xD0A4`** | 53412 = 0xD0A4 |
| `0xD105 (53421) MovieISOAutoControl` | **`0xD0AD`** | 53421 = 0xD0AD |
| `0xD1B2 (53682)?→53610 AutoISOAlt` | **`0xD16A`** | 53610 = 0xD16A |
| `0xD1DD (53725)?→53341 StillFocusMeteringMode` | **`0xD05D`** | 53341 = 0xD05D |
| `0xD1F0 (53744) ApplicationMode` | `0xD1F0` ✅ | |

另外：旧报告称"影控台风格"的 `0x9439`/`0x90CA` 批量属性目录在本版**不存在**；`GetDevicePropDesc` 走的是 `0x1014` 而非 `0x101B`。

---

## 10. 复现与验证

### 10.1 已交付的可运行客户端 `tools/ztransfer_dump.py`

按 Z传 的**真实字节格式**实现（`TK.e` 握手、`TK.i0` 命令、`TK.d0` 响应、`TK.m` DeviceInfo 解析、`m80.a0` Desc 解析、`m80.E` 格式化）。

```bash
# 相机 AP 模式（尼康默认网关 192.168.1.1）
python tools/ztransfer_dump.py --host 192.168.1.1 --out camera.json

# 只取 DeviceInfo（最快，验证连通性）
python tools/ztransfer_dump.py --host 192.168.1.1 --no-desc

# 用保留的 NikonPTP 握手变体（对照用）
python tools/ztransfer_dump.py --host 192.168.1.1 --nikon

# 固定 initiator_id（等价 App 的 ptpip_identity/initiator_id）
python tools/ztransfer_dump.py --host 192.168.1.1 --initiator-id 0123456789abcdef
```

输出 JSON 字段：`device`（14 字段 + 三张支持码表）、`properties`（每条的 `name/dataType/writable/factoryDefault/current/form/range/enum/currentText/enumText`）、`connectionNumber`、`responderGuid`。

### 10.2 自检（已跑通）

```bash
python tools/mock_ztransfer_camera.py 15742     # 终端 A：本地模拟相机
python tools/ztransfer_dump.py --host 127.0.0.1 --port 15742 --out mock_dump.json
```
实测输出：
```
InitCommandAck conn=0x00010001 responder=1011…1f
InitEventAck ok
OpenSession=0x2001
== Nikon Corporation Z 6III  fw=1.10  sn=1234567 ==
operations=15 events=3 props=8
  0x5001 BatteryLevel      type=2 writable=False current=73
  0x5007 FNumber           type=4 writable=True  current=f/4.0
  0x500F ISO               type=6 writable=True  current=ISO640
  0x5010 ExpCompensation   type=3 writable=True  current=-0.5EV
  0xD100 NikonShutterSpeed type=6 writable=True  current=1/244s
  0xD1A6 LiveViewSelector  type=2 writable=True  current=1
  0xD1AC LiveViewImageSize type=2 writable=True  current=2
  0xD1F0 ApplicationMode   type=2 writable=True  current=1
```

### 10.3 在真机上对照

1. **抓包**：手机装 PCAPdroid（`com.emanuelef.remote_capture`，已在设备上）→ 连相机 → 操作参数 → 导出 pcap，过滤 `tcp.port == 15740`。能看到完整握手、OperationRequest/Response、数据阶段与事件。
2. **App 自身诊断**：`tk.p` 列表里每一步都有日志，App 的"诊断/日志"入口大概率直接输出它（关键字 `GetDeviceInfo=`、`GetStorageIDs=`、`GetEventEx(0x941C)=`、`result=`）。
3. **logcat**：`adb logcat | grep -i -E "ztransfer|PTP|Nikon"`，能看到 `Nikon pairing query failed: 0x…`、`STA album access unavailable`、`PTP/USB bulk read timed out` 等。
4. **USB 端点实测**：`adb shell dumpsys usb` 看描述符；logcat 里能拿到实际 `bulkOut/bulkIn/interruptIn` 端点号与包大小。
5. **本机复现 USB**：手机是 USB Host；PC 上需把相机插 PC 并用 libusb + WinUSB（Zadig）绑驱动，或直接在手机端抓。

---

## 11. 产物清单

| 文件 | 内容 |
| --- | --- |
| `Z传-WiFi与USB双通道-相机信息与参数完整报告.md` | 本报告 |
| `data/ptp_operations.csv` | 37 个操作码：码值、名称、类型（标准/尼康/MTP）、v1.93 是否实际使用、证据位置 |
| `data/ptp_properties.csv` | 34 条设备属性：码值、名称、编码格式、读取命令、备注 |
| `tools/ztransfer_dump.py` | Z传 同款 PTP/IP 导出客户端（DeviceInfo + 全部属性描述） |
| `tools/mock_ztransfer_camera.py` | 本地模拟相机（自检用） |
| `mock_dump.json` | 自检输出样例 |
| `rea/*.json` | 31 份 REA Evidence（包/类/方法级，含 SHA-256 审计链） |
| `jadx/` | jadx 全量 Java（4553 文件），可复查每条结论 |
| `apk_x/` | 解压后的 APK（AndroidManifest / resources.arsc / lib） |
| `ztransfer-1.93.apk` | 从手机拉取的原始包（SHA-256 `34ed1fcd…97393`） |

---

## 12. 未确定项（诚实标注）

| 项 | 状态 |
| --- | --- |
| `TK.d()`（NikonPTP 握手变体）的用途 | v1.93 **无调用者**，判定为保留/死代码；可能用于后续版本或旧机型分支 |
| `0x9421`（37921）的官方名称 | 由 `m80.F` / `TK.m0` 行为推断为"读对象大小（返回 u64）"，未见官方命名 |
| `0x943B`（37947）的语义 | 旧报告记为"厂商扩展查询"；本版仅见 1 处 `i0(37947)`，参数未确认 |
| `0x9803`（38915）参数 `0xDC8A` | 推断为"对象属性支持查询"的属性码，未在公开资料中确认 |
| 各属性的**机型差异** | `m80.g0` 注释明言 "numeric mappings vary by model"；枚举含义以相机返回的 Desc + 客户端映射为准 |
| USB 中断事件为何不解析 | 代码事实如此（缓冲区从未读取），是否属于缺陷或刻意简化无法从静态分析断定 |
