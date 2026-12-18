# 运行日志规范与导出说明（`AppLog`）

> 目标：**没有 adb 也能把现场带回来**。相机连接时 USB 口被占用、Wi-Fi 与热点互斥，机型适配与偶发连接问题往往只能在真机复现，本规范定义 `AppLog` 的级别、记录项、导出格式与检索方式。

---

## 一、方案定位

| 方案 | 问题 |
| --- | --- |
| 现场 `adb logcat` | 相机直连时手机无 adb 通道 |
| App 内执行 `logcat` | Android 10+ 权限受限且各厂商行为不一致 |
| 在线崩溃平台 | 仅捕获崩溃，缺少“连不上 / 参数写不进 / 机型不支持”等非崩溃上下文 |
| **自建 `AppLog`（本方案）** | 全量可控、零外部依赖、可离线导出、同时覆盖崩溃与卡顿 |

---

## 二、级别划分（5 档）

| 级别 | 名称 | 记录内容 | 写文件 | 典型示例 |
| --- | --- | --- | --- | --- |
| `V` | 详细 | 帧级 / 循环内明细 | 由「详细日志」开关控制 | `LV帧 fetch=32ms decode=18ms ov=5ms`、`块 got=...` |
| `D` | 调试 | 开发期细节、缓存命中、阶段推进 | ✅ | `取景比例: 1620x1080 → 1.500` |
| `I` | 信息 | 状态机推进、连接阶段、参数读写结果 | ✅ | `OpenSession rc=0x2001`、`能力查询[usb] …` |
| `W` | 警告 | 可恢复失败：重试、降级、属性被拒 | ✅ | `0x9435 被拒 0x200F，改走 Wi-Fi` |
| `E` | 错误 | 功能最终失败、未捕获异常 | ✅ | `savePhoto 失败`、`E/CRASH` |

- **分级口诀**：能解释正常流程 → `I`；能解释异常/降级 → `W`；整体失败 → `E`。
- **总开关「记录日志」**（`set_log_enabled`，默认开）：关闭后立即短路，不写文件、不进缓冲、不发 logcat；**崩溃留档（`crashes/crash-*.txt`）不受关闭影响**，保证闪退仍有证据。
- **详细日志开关**（`set_verbose_log`，默认关，adb `--ez verblog true|false`）：开启后 `V` 级明细也落盘。
- 特殊标记：`CRASH`（未捕获异常，按 `E` 记并另存崩溃文件）、`ANR`（主线程 >2.5s 无心跳，按 `W` 记并附主线程 20 帧栈）。

---

## 三、核心记录项清单

| 分类 | 编号与记录项 | 关键字段与排查用途 |
| --- | --- | --- |
| **SESSION** | 会话启停与导出瞬间现场 | App 版本/包名、设备型号/Android API/ABI/内存、当前连接状态/通道/相机型号/设置项（`device.txt` / `session.txt` / `settings.txt`） |
| **DEV / CONN** | USB 识别、权限、三段自愈、Wi-Fi 发现、网络策略、握手、断线重连、FGS 保活 | `DEV usb.identified`（`vid`/`pid`/`product`/`knownPid`）、`CONN wifi.*`（发现方式/IP/绑定策略/返回码）、断线原因与退避次数 |
| **PTP / PARAM** | 能力表汇总与逐项、枚举全量、写值结果、通道差异、降级路径、照片/视频档差异 | `PARAM caps.summary`（`channel`/`requested`/`ok`/`rw`/`missing` 列表）、写值目标/实际/读回/`rc`（十六进制 `0x%04x`） |
| **GRID** | 枚举路径与耗时、异常对象、缩略图、拍摄/删除结果 | `0x9434` vs 递归、句柄段与 `ftyp` 探测、删除 `0x200D`/`0x2009` 统计 |
| **DL** | 入队、传输分块、断联冻结与续传、落盘校验 | 期望/实际字节数、MediaStore/SAF 结果与重试原因 |
| **UI / PERF** | 页面切换、取景帧率、网格重算、ANR 卡顿 | `fps` / `fetch` / `decode` / `ov` 耗时、掉帧率、主线程栈 |
| **CRASH / ANR** | 未捕获异常、主线程看门狗 | 线程名、异常栈、设备头与**崩溃前最后 80 行日志** |

---

## 四、导出包结构与行格式

**导出文件名**：`shinemeow-log-<yyyyMMdd-HHmmss>.zip`

```text
README.txt                  包内说明与检索指引
device.txt                  设备 / 系统 / 应用版本 / 内存 / 屏幕信息
session.txt                 导出瞬间的连接与运行现场
settings.txt                全部 SharedPreferences 设置键值
logs/app-<会话时间>.log      最近 2 个会话完整日志（单文件 2MB 滚动，保留最近 4 会话）
logs/app-recent-5000.txt    内存环形缓冲最近 5000 行
crashes/crash-<时间>.txt     最近 5 次未捕获异常现场
```

**单行日志格式**：

```text
2026-10-23 21:52:27.913 I/PARAM   [GPhoto2-worker] caps.summary channel=usb requested=43 ok=41 rw=30 enumProps=18 missing=0xd013,0xd014
```

- 多行文本换行替换为 `⏎`，异常栈以 `    | ` 缩进，便于直接 `grep`。
- **异步性能**：调用线程仅做级别判断、整数时间拼装、写环形缓冲与入队（约 4~8µs/条）；文件写入与 logcat 镜像均在 `applog-writer` 后台线程批量 flush（单批 ≤512 条，队列 4096 满则丢弃不阻塞 UI）。

---

## 五、导出与检索方式

- **App 内入口**：设置 → 关于 → 连点版本号 6 次展开「性能/诊断」→「分享日志包」或「存到下载」（保存至 `下载/ShineMeow日志/`）。
- **ADB 入口**：
  - 导出日志：`adb shell am start -n com.shinemeow.app/.MainActivity --ez exportlog true`
  - 日志开关：`--ez logrec true|false` / `--ez verblog true|false`
  - 性能与崩溃链路自检：`--ez logbench true` / `--ez crashlog true`

**常用检索关键字**：
- 连接排查：`CONN|发现:|OpenSession|握手`
- 机型缺项：`caps.summary`
- 参数写失败：`0x5004|写值`
- 降级与拒绝码：`降级|兜底|回退|0x2005|0x200A|0x200F|0x201B`
- 闪退 / 卡死：查看 `crashes/` 最新文件，或在日志中搜索 `W/ANR`

**刻意不记录**：照片/NEF 原始字节与缩略图数据、默认状态下逐帧明细、全量用户照片名以及无必要的个人凭据（仅保留排查必需的 `camera_ip`）。
