# Z传（com.ztransfer v1.93）相机参数读取与控制 —— 完整逆向分析

> 分析方法：baksmali 全量反汇编 classes.dex（4581 文件）+ jadx `--show-bad-code` 定点重导出 + 全 opcode/propcode 常量交叉扫描。  
> 本文覆盖：**所有** PTP 操作码、**所有** 设备属性码、参数读取/写入/验证全链路、实时取景、对焦、拍摄录像的完整协议实现。



---

## 1. 协议栈分层

| 混淆名                      | 原职责                  | 说明                                                                                                                                                                            |
| ------------------------ | -------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `TK`                     | PTP/IP + PTP/USB 传输层 | `i0(op, params...)`=发起事务（type 6 包）；`j0(data, params...)`=**硬编码 SetDevicePropValue(0x1016)** 带数据阶段事务；`d0()`=最近响应 `wO(respCode, dataBytes)`；`c0()`=响应码；`Oj0 g`=批量管道模式（USB bulk） |
| `m80` (AbstractC1714m80) | 命令业务层（2979 行）        | 所有读/写/验证/重试逻辑                                                                                                                                                                 |
| `uy` (AbstractC2458uy)   | 操作码+属性码字典            | 三张静态表（见 §2/§3）                                                                                                                                                                |
| `d30` (AbstractC0940d30) | UI 参数清单              | 照片/视频参数轮顺序、AutoISO 属性集                                                                                                                                                        |
| `FY` / `JY`              | AF 模式映射              | 28 种 AF 区域、对焦模式值→文本                                                                                                                                                           |
| `FH`→`kZ`/`pZ`/`EH`      | 协程壳                  | 三个分支：GetObjectInfo / SetProp(int[]) / SetProp(bytes)                                                                                                                          |

**数据流**：UI 滚轮 → `AY`(选中回调) → `C2845zY`(写协程) → `m80.B0`(写+验证) → `m80.A0`(编码) → `m80.S`(带日志 LAB_SET_PROP) → `FH` → `pZ` → `TK.j0` → 相机。

---

## 2. PTP 操作码 —— 全部（含实际调用位置）

### 2.1 标准操作（表2）

| 码      | 名称                 | 实际用途                                                               |
| ------ | ------------------ | ------------------------------------------------------------------ |
| 0x1001 | GetDeviceInfo      | 连接后能力探测（判配对状态：若 ops=={0x1001,0x1002,0x1003,0x952B,0x935A} 则触发配对流程） |
| 0x1002 | OpenSession        | session=1；成功码 0x2001 或 0x201E                                      |
| 0x1003 | GetStorageIDs      | 相册基线建立                                                             |
| 0x1004 | GetObjectHandles   | 照片列表（aK/rK/sK/uK 多处）                                               |
| 0x1005 | GetObjectInfo      | EH 类（26 字节布局：偏移6/14 为 u64 尺寸对）                                     |
| 0x1007 | GetObject          | 全量下载（nK）                                                           |
| 0x1009 | GetPartialObject   | 局部读取（gK）                                                           |
| 0x100A | GetThumb           | 缩略图（tK）                                                            |
| 0x1015 | GetDevicePropValue | **参数读取主命令**（m80/u0/y0/d30/f0 等）                                    |
| 0x1016 | SetDevicePropValue | **参数写入主命令**（TK.j0 专用封装）                                            |
| 0x101B | GetDevicePropDesc  | **能力查询**（CK/EK/fK/wK：可写性、枚举值、当前值）                                  |

### 2.2 尼康厂商操作（表1，0x90xx–0x94xx）

| 码              | 名称                        | 调用位置与行为                                                                        |
| -------------- | ------------------------- | ------------------------------------------------------------------------------ |
| 0x90C1 (37057) | AfDrive                   | m80.L0（点按对焦后驱动 AF，带 80ms 间歇）、m80.J0                                            |
| 0x90C2 (37058) | SetControlMode            | m80.z0（远控/传输模式切换）                                                              |
| 0x90C8 (37064) | DeviceReady               | m80.K0 拍摄流程轮询（20ms 间隔、4s 超时）+ L0 起录前检查                                         |
| 0x9201 (37377) | StartLiveView             | m80.T；8217(DeviceBusy) 重试 5 次×300ms；40964 特判；失败后回查 LiveViewProhibit(0xD1A4)    |
| 0x9202 (37378) | EndLiveView               | mZ、hm 判断                                                                       |
| 0x9203 (37379) | GetLiveViewImg            | m80.f0（legacy 帧读取，JPEG SOI 搜索 + 帧头解析：word[64]=帧尺寸、word[66]=第二字段、byte[68]=录制标志） |
| 0x9205 (37381) | ChangeAfArea              | m80.L0；参数 = 两个 u16（AF 区域 x,y 坐标）                                               |
| 0x9207 (37383) | InitiateCaptureRecInMedia | n20（拍到卡）                                                                       |
| 0x920A (37386) | StartMovieRec             | m80.D0（录像开始，经 OZ 应用模式切换后）                                                      |
| 0x920B (37387) | EndMovieRec               | B10 / D20 / d30.W（录像结束）                                                        |
| 0x941C (37916) | GetEventEx                | TK 连接初始化 + JK/LZ 事件轮询                                                          |
| 0x9424 (37924) | StartTracking             | m80.L0（被摄体跟踪启动）                                                                |
| 0x9425 (37925) | EndTracking               | m80.h（跟踪结束 + 超时看门狗 G0）                                                         |
| 0x9428 (37928) | GetLiveViewImgEx          | m80.T（能力集含 0x9428 时优先使用，替代 0x9203）                                             |
| 0x9431 (37937) | GetPartialObjectHiSpeed   | CK/EK/fK/wK（高速图片分块下载：handle + u64 offset + u32 block + 0）                      |
| 0x9435 (37941) | ChangeApplicationMode     | OZ（远控会话入口，写 1=进入；TK.b 相册全量时 1/0 切换）                                            |
| 0x943B (37947) | 厂商扩展查询                    | OZ 入口：查 MovRecProhibitCond(0xD064) 位图                                          |
| 0x9434 (37940) | 对象日期查询                    | TK.P（文件名→拍摄时间映射，16 字节/条目布局）                                                    |
| 0x9803 (38915) | 对象属性查询                    | zK（参数 0xDC8A/56458）                                                            |
| 0x9815 (38917) | GetObjectPropList         | TK.c（参数 0xDC27/56327=文件名，直读文件名列表，≤4096 条）                                      |

**未被 v1.93 实际使用**（仅在字典表中）：InitiateCaptureRecInSdram(0x90C0)、AfCaptureSDRAM(0x90CB)、PowerZoomByFocalLength(0x9416)、GetVendorPropCodes(0x90CA)、TerminateCapture/Bulb(0x920C)、GetVendorCodes Z8/Z9(0x9451)。

---

## 3. 设备属性码 —— 全部（表3 + 尼康扩展）

### 3.1 照片参数（UI 参数轮顺序 = d30.a）

```
[20496 ExpComp] → [20495 ISO] → [20487 FNumber] → [53504 NikonShutterSpeed]
```



| 码              | 名称                  | 值编码       | 显示格式（m80.E）                                                   |
| -------------- | ------------------- | --------- | ------------------------------------------------------------- |
| 0x5001 (20481) | BatteryLevel        | u8, 0–100 | k0：type==2 且 0≤v≤100                                          |
| 0x5007 (20487) | FNumber             | u16       | `f/%.1f`（v/100）                                               |
| 0x500A (20490) | FocusMode           | 枚举        | 1=MF, 2=AF, 3=AF Macro, 0x8010=AF-S, 0x8011=AF-C, 0x8012=AF-A |
| 0x500E (20494) | ExposureProgram     | 枚举        | 1=M, 2=P, 3=A, 4=S, 0x8010=AUTO                               |
| 0x500F (20495) | ISO (ExposureIndex) | u32       | `ISO`+n                                                       |
| 0x5010 (20496) | ExpCompensation     | i16       | `%+.1fEV`（v/1000）                                             |

### 3.2 尼康照片扩展

| 码                      | 名称                    | 说明                                      |
| ---------------------- | --------------------- | --------------------------------------- |
| 0xD040 (53332)         | AutoISO               | 0=Off/其他=On                             |
| 0xD058 (53428)         | ISOEx                 | ISO 高速扩展（ISO 读取回退链第二位）                  |
| 0xD059 (53429)         | ISOControlSensitivity | AutoISO 上限                              |
| 0xD0B8 (53436)？→ 53336 | NikonExpCompensation  | ExpComp 回退链第二位                          |
| 0xD061 (53345)         | StillFocusMode        | 0=AF-S,1=AF-C,2=AF-F,3=MF(fixed),5=AF-A |
| 0xD057 (53351)         | AngleLevel            | u32/65536 → `%.1f°`（水平仪）                |
| 0xD100 (53504)         | NikonShutterSpeed     | u32 高16位/低16位分数编码（见 §3.4）               |

### 3.3 视频/实时取景参数（UI 参数轮顺序 = d30.b）

```
[53675 MovieExpComp] → [53674 MovieISO] → [53673 MovieFNumber] → [53672 MovieShutterSpeed]
```

| 码                      | 名称                     | 说明                                           |
| ---------------------- | ---------------------- | -------------------------------------------- |
| 0xD196 (53666)         | LiveViewStatus         | 取景状态                                         |
| 0xD197 (53667)         | LiveViewZoomRatio      | 变焦倍率                                         |
| 0xD1A4 (53668)         | LiveViewProhibit       | 位图：`v & 0x4000` 判定远控不可用；起取景失败时读它定位原因         |
| 0xD1A6 (53670)         | LiveViewSelector       | u8≠0 → 取景开启（t0 读布尔）                          |
| 0xD1AC (53676)         | LiveViewImageSize      | **可写**：d30.E0/D20/u20 写入（值 0/1/2/3/6）        |
| 0xD1AA (53674)         | MovieISO               | 视频拍摄 ISO                                     |
| 0xD1A8 (53672)         | MovieShutterSpeed      | 视频快门（快门编码同 53504）                            |
| 0xD1A9 (53673)         | MovieFNumber           | 视频光圈                                         |
| 0xD1AB (53675)         | MovieExpComp           | 视频曝光补偿                                       |
| 0xD193 (53412)         | MovRecProhibitCond     | 录制禁止条件位图（e0 读 u32 位图；OZ 入口判 `bit14(0x4000)`） |
| 0xD105 (53421)         | MovieISOAutoControl    | 视频 AutoISO（视频模式 AutoISO 链首位）                 |
| 0xD1B2 (53682)？→ 53610 | AutoISOAlt             | AutoISO 回退备用                                 |
| 0xD1F0 (53744)         | ApplicationMode        | **可写 u8=1**：切换远控应用模式（OZ / d30.t0）            |
| 0xD1DD (53725)？→ 53341 | StillFocusMeteringMode | 测焦模式（JY.a 链之一）                               |
| 0x1D033 (118835)       | NikonHiResZoom(ext32)  | 高分辨率变焦（仅字典，未调用）                              |

### 3.4 快门速度编码（53504/53672/20493 共用）

```
0xFFFFFFFF → "Bulb"   0xFFFFFFFE → "x200"   0xFFFFFFFD → "Time"
其他：hi = v>>>16, lo = v&0xFFFF
  hi==1        → "1/lo s"
  hi%lo==0     → "(hi/lo) s"
  lo%hi==0     → "1/(lo/hi) s"
  其他         → "%.1fs"（hi/lo）
20493(ExposureTime std)：u32/10000 → "%.4fs"
```

### 3.5 属性读取回退链（F0/u0 实现）

```
ISO      → 先查 20495，失败用 53428 (ISOEx)
ExpComp  → 先查 20496，失败用 53336
Shutter  → 先查 53504，失败用 20493 (ExposureTime)
其它     → 单码
```

---

## 4. 参数读取全链路

### 4.1 能力查询（写前必做）：`m80.u0(tk, propCode, logger)`

1. 发 `GetDevicePropDesc(0x101B, propCode)`（P 封装）
2. 解析响应 `FV`：`a`=数据类型, `b`=可写, `c`=当前值, `d`=枚举值列表, `e`/`f`/`g`=min/max/step
3. **快门特殊处理**（53504/20493/53672）：若枚举为空，用 min/max/step 合成枚举（`(max-min)/step+1`，上限 256 档）
4. 返回 `nX(propCode, dataType, writable, current, values[])`
5. 日志格式：`capability prop=… writable=… type=… current=… values=N first=… last=…`，快门另加 `shutter capability … valuesRaw=…(截断300)`
6. 失败回退：`F0`（B0 的前置）对回退链逐个尝试；选「可写且枚举非空」的优先，其次可写，再次任意

### 4.2 当前值读取

- `GetDevicePropValue(0x1015, propCode)`，响应 data 按类型解析（1/2/4/8 字节 LE）
- AF 模式读取（`nZ`）：按 `JY.a = [20490, 53345, 53601]` 顺序逐个试，取第一个成功解析的；长度限 1/2/4/8 字节；`20490==1` 或 `53345∈[3,5)` 判为手动对焦
- 水平仪：`m80.r0` → `u0(53351)` → value/65536 度
- LiveViewSelector：`m80.t0` → `GetDevicePropValue(0xD1A6)` → `data[0]!=0`
- 电池：`m80.k0` 校验 type=2(u8)、值域 [0,100]

### 4.3 值格式化

- `m80.q0(v, code)`：ISO 类 → 纯数字；ExpComp 类 → `%+.1f`（v/1000）；其余走 `E`
- `m80.E(v, code)`：见 §3 表格；未知码 → 十六进制 `0x…`
- `JY.a(v, code)`：对焦模式→"AF-S/AF-C/AF-A/MF/MF (fixed)/AF/AF Macro"，未映射 → hex

---

## 5. 参数写入全链路（B0 状态机）

```
UI 滚轮确认(AY) → C2845zY 协程 → m80.B0(tk, capability nX, 新值J)
│
├─ A0 写入：
│   值编码：按 nX.b (PTP数据类型) 决定字节数
│     type 1/2 → 1字节(i8/u8)   type 3/4 → 2字节(i16/u16)
│     type 5/6 → 4字节(i32/u32) type 7/8 → 8字节(i64/u64)
│   小端序 byte[] → m80.S(tk, propCode, bytes)   [日志标记 LAB_SET_PROP]
│   → FH case2 → pZ → TK.j0：数据阶段事务
│     phase1: len|type=6|type=2|op=0x1016|txn|params(≤5)
│     data:   20|type=9|txn|len(8字节)|…实际为 len+12|type=12|txn|payload
│   管道模式(Oj0)：oj0.e(0x1016, txn, params) + oj0.g(数据包)
│
├─ 响应 8217 DeviceBusy → 重试（最多2次，退避 120ms/240ms）
├─ 响应 8193 OK → 进入验证：
│   C0：循环（延迟 [40,90,160]ms）→ y0 重新 u0 读能力 →
│        比对 capability.current == 写入值 → 全等返回 TRUE
├─ 响应其它 → 返回 C1910oX(respCode, null, false)
└─ 结果对象 C1910oX(code, 最新capability, verified:Boolean)
```

**特殊写入路径**：

- `ApplicationMode(0xD1F0)`：OZ 流程——先 `0x943B` 查录像禁止位图 → bit14 可远控 → `ChangeApplicationMode(0x9435,1)`；若 0x201E(OperationNotSupported) 则改走 `SetDevicePropValue(0xD1F0, [1])`；两者都成功后再发 `StartMovieRec(0x920A)`
- `LiveViewImageSize(0xD1AC)`：d30.E0（连接配置阶段）/ D20 / u20（设置变更）写入，含 0x2001 检查与 S() 重试
- `SetControlMode(0x90C2)`：m80.z0(tk, boolean) 模式切换

---

## 6. 实时取景（Live View）控制

`m80.T(tk, onResult)`（含 m80.1:6167/6358）：

1. **操作能力选择**：`DeviceInfo.operations` 含 `0x9428` → 用 `GetLiveViewImgEx`；否则 legacy `0x9203`；帧读数日志 `LiveView frames: GetLiveViewImgEx(0x9428)`
2. **启动**：`StartLiveView(0x9201)`；`8217` → 最多 5 次×300ms 重试；`40964` 特判；仍失败 → 读 `LiveViewProhibit(0xD1A4)` 位图输出原因（`LV prohibit condition = 0x%08X`）
3. **就绪**：`DeviceReady(0x90C8)` 轮询（20ms、4s 上限），日志 `DeviceReady resp=… after …ms`
4. **帧头诊断**（f0，legacy 0x9203）：搜索 JPEG SOI（FF D8 FF），输出 `remaining words[64,66]=…, recording[68]=…`（帧尺寸/第二字段/录制标志——**用画面帧参数与相机时间比对**）
5. **能力导出诊断**（g0）：对每个厂商属性 `GetDevicePropDesc(0x101B)` + `GetDevicePropValue(0x1015)`，输出 type/current/writable/form/values —— 取景帧参数未知时的自动探测通道（注释明言 "numeric mappings vary by model"）
6. 录像前检查：`LiveViewSelector` + `MovRecProhibitCond` 位图

---

## 7. 对焦控制

### 7.1 模式读取/显示

- 三属性链 `[0x500A FocusMode, 0xD061 StillFocusMode, 0xD161 NikonAutofocusMode]`
- JY.a 值映射：
  - 0x500A：1=MF, 2=AF, 3=AF Macro, 0x8010=AF-S, 0x8011=AF-C, 0x8012=AF-A
  - 0xD061：0=AF-S, 1=AF-C, 2=AF-F, 3=MF (fixed), 5=AF-A
  - 0xD161：0=AF-S, 1=AF-C, 2=AF-A
- `JY.d`：把能力值映射为 UI 枚举 `pX`（`FY.b` 用 `pX∈{d,e}` 判定 "MF 显示态"）

### 7.2 AF 区域（FY 静态表，28 种）

pinpoint / spot / single / normal / dynamic(S,M,L,9,21,25,51,72,153) / wide(S,L) / wide-people / wide-animals / wide-c1 / wide-c2 / group / auto / auto-people / auto-animals / face-priority / tracking / subject-tracking  
→ 字符串资源 `remote_af_*` ↔ 数值映射（`FY.f`）；`FY.c` 生成显示文本（0xD061==3 → "手动对焦(固定)"；未知 → "相机选项 N"）

### 7.3 对焦动作（m80.L0 点按对焦 + 跟踪）

```
ChangeAfArea(0x9205, x, y)   ← 两个 u16 坐标（预检查含 0x2005 特判）
StartTracking(0x9424)        ← 可选启动主体跟踪
AfDrive(0x90C1)              ← 驱动对焦马达（间隔 0x50=80ms）
EndTracking(0x9425)          ← h()：结束跟踪；响应 8193/8197/0xA024 时清 h0 标志
```

跟踪看门狗：`G0(tk, deadline)` —— 动态调整 socket SoTimeout 至 deadline，超时强制复位。

---

## 8. 拍摄与录像

### 8.1 拍照（m80.K0 / p0）

```
前置：ChangeApplicationMode / ApplicationMode=1（OZ 流程，见 §5）
DeviceReady(0x90C8) 轮询：20ms 间隔，8217→delay(20ms)，4s 超时
InitiateCaptureRecInMedia(0x9207)  ← 拍到卡（n20）
GetEventEx(0x941C) / GetEvent(0x90C7) ← 事件收片（LZ：0x941C 每 N ms 轮询 + 0x90C7 兜底）
```


```

### 8.2 录像
```

OZ 远控会话建立：0x943B 查 0xD064 位图 → bit14 → 0x9435(1) 或 SetProp(0xD1F0,1) → StartMovieRec(0x920A)  
D0：StartMovieRec(0x920A)（y 封装，带 Wr 日志回调）  
W（d30）：EndMovieRec(0x920B)；B10/D20 各自的结束路径

```

---

## 9. AutoISO 联动属性集（d30.j0）

```

照片模式(false)：[0xD040 AutoISO, 0xD1B2 AutoISOAlt]  
视频模式(true) ：[0xD105 MovieISOAutoControl, 0xD1B2 AutoISOAlt, 0xD040 AutoISO]

```

---

## 10. 与复刻相关的关键工程要点

1. **SetDevicePropValue 必须走三包数据阶段事务**（Request/Data/Response），Z传在无管道模式时把三包一次性写出。
2. **写后必须读回验证**（40/90/160ms 三档重试），且写入值必须落在 `GetDevicePropDesc` 的枚举/范围内——Z传 用这个机制消除"UI 显示已改、机身实际没改"的假成功。
3. **快门枚举可由 min/max/step 合成**，尼康部分机型 Desc 不带枚举表。
4. **回退链**保证老机型兼容（ISO→ISOEx、ExpComp→D0B8、SS→0x500E）。
5. **所有写操作都要处理 0x2019(DeviceBusy)**：写重试 2 次（120/240ms），StartLiveView 重试 5 次（300ms）。
6. **应用模式切换有两条路**：`0x9435` 专用操作或 `SetProp(0xD1F0)`——Z8/Z9 走前者，老机型走后者（0x201E 时自动降级）。
7. 取景帧操作按能力集动态选择（0x9428 优先于 0x9203），legacy 帧布局靠 SOI 搜索 + 固定偏移启发式解析。

---

## 附录：核心类索引（反混淆对照）

| 混淆名 | 职责 |
|---|---|
| `TK` | 传输层（i0/j0/d0/c0/事件） |
| `uy` | 操作码+属性码字典 |
| `m80` | 参数读/写/验证、取景、对焦、拍摄 |
| `d30` | 参数轮清单、LiveViewImageSize 写入、模式切换 |
| `FH`/`kZ`/`pZ`/`EH` | 事务协程壳（GetObjectInfo / SetProp×2） |
| `AY`→`C2845zY`→`xY` | 滚轮改参数 UI 链 |
| `JY`/`FY`/`nZ` | AF 模式链 |
| `OZ` | 远控会话入口（ApplicationMode + StartMovieRec） |
| `LZ`/`JK` | 事件轮询（GetEventEx/GetEvent） |
| `CK`/`EK`/`fK`/`wK` | GetPartialObjectHiSpeed 下载 |
| `aK`/`cK`/`YJ` | 会话建立/事件 socket/OpenSession |
```
