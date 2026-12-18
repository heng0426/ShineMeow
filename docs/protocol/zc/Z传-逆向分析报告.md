# Z传（com.ztransfer）逆向分析报告

> 分析时间：2026-10-18 · 工具：REA 6.5.0 + jadx-headless-mcp 0.7.1（SHA-256 校验通过）+ jadx CLI 1.5.4 交叉验证
> APK SHA-256：`34ed1fcd246859f6da007603ee4146c0ee56cc5c48c8b652a2bb5afb60197393`

---

## 1. 应用概况

| 项目 | 值 |
|---|---|
| 包名 | `com.ztransfer` |
| 版本 | 1.93 (versionCode 66) |
| 目标平台 | Android 8.0+ (minSdk 26)，targetSdk 35 |
| 体积 | ~3 MB（单 base.apk，无 split、无加固壳） |
| 技术栈 | Kotlin + Jetpack Compose，R8 深度混淆（保留名仅 7 个类） |
| 类规模 | 4554 个类（其中绝大多数为 Compose/androidx 依赖） |

**功能定位**：尼康相机照片传输助手。通过 Wi-Fi（PTP/IP）或 USB（PTP/USB bulk）连接尼康相机，浏览/传输照片，并提供 GPS 注入功能。同设备上还安装有同开发者的 `com.geekmanlab.zrelay` 和 `com.zdrop.z6ii`，属于同一工具家族。

## 2. 组件架构（来自 AndroidManifest，REA inspect-android-package）

| 组件 | 作用 | 证据 |
|---|---|---|
| `MainActivity` | 唯一 Activity（Compose UI，singleTop） | launcher 入口 |
| `TransferService` | 前台服务 (dataSync)：传输期间持有 **WakeLock + WifiLock** 防止休眠断连 | 字段 d/e 类型 |
| `CameraSessionService` | 前台服务 (connectedDevice)：维持相机连接会话 | stopWithTask=false |
| `NikonGpsService` | 前台服务 (connectedDevice\|location)：向相机注入 GPS 坐标 | 偏好文件 `nikon_gps` |
| `FileProvider` (`com.ztransfer.update-files`) | 应用内自更新安装包共享 | REQUEST_INSTALL_PACKAGES |

**权限特征**：`CHANGE_WIFI_MULTICAST_STATE`（mDNS 发现）、`BLUETOOTH_SCAN/CONNECT`、`ACCESS_FINE_LOCATION`、`RECORD_AUDIO`（相机遥控场景）、`REQUEST_INSTALL_PACKAGES`（自更新）。

## 3. 相机连接机制（核心逆向发现）

### 3.1 发现层：mDNS / NSD
```java
// defpackage/FW.java
public static final List b = Y("_ptp._tcp.", "_nikon._tcp.");
```
使用系统 `NsdManager`（DiscoveryListener/ResolveListener）在局域网发现相机（`MulticastLock` 配合），后续 Socket 直连（`Network.getSocketFactory().createSocket()` 绑定到相机所在网络）。

### 3.2 传输层：PTP/IP + PTP/USB 双通道
- **PTP/IP**（`defpackage/TK.java`，~1500+ 行）：
  - 握手 GUID 字符串 `"NikonPTP"`（尼康 PTP/IP 私有握手）
  - 配对状态持久化于偏好 `ptpip_identity`（键 `sta_paired_<id>`）
  - 独立事件线程 `PTP-EvtThread` 接收相机事件
  - 会话标识格式 `str + "\0session:" + id`
- **PTP/USB**（`defpackage/Oj0.java`）：USB bulk 读写，超时报错 `"PTP/USB bulk read timed out or device disconnected"`，校验 PTP 容器类型与负载上限
- 错误码表完整覆盖 PTP 标准错误（R.string: ptp_device_busy / ptp_session_already_open / ptp_storage_full 等）

### 3.3 图像处理
- `com.ztransfer.crop.LosslessJpeg`：JPEG 无损裁剪（不重编码，直接操作熵编码段）
- `com.ztransfer.filter.NativePhotoLut`：原生层照片 LUT 调色

## 4. 授权与付费系统（defpackage/FC.java）

### 4.1 Token 机制（非标准 JWT，2 段式）
```java
// token = Base64(payload) + "." + Base64(ECDSA签名)
KeyFactory "EC" + X509EncodedKeySpec，签名算法 SHA256withECDSA
内置 P-256 公钥（Base64 硬编码）："MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEqiQGFyGSVfCF2d96gr9wEQcjhOzQ1Iyxbeml+4uEYLiWDSEmf0AstKOnvg2YNIKPg25bLaY+xg5hrvLPhBks3w=="
payload JSON 字段：v=1, plan("pro"), fp(设备指纹), iat, sub(订阅到期), exp
```
- 设备指纹 `device_fingerprint_v1`：32 位小写 hex，存储于 `license` SharedPreferences，首次启动生成（来源链：硬件标识 → token.fp → 本地生成）
- token 校验 = 验签（本地公钥） + `fp` 与本机指纹比对 + `exp` 过期检查 —— **全部在客户端完成**

### 4.2 免费版配额（FC.java 常量）
| 限制 | 值 | 存储 |
|---|---|---|
| 每日传输次数 | **25 次/天**（t(): `u() >= 25`） | `q_date` / `q_used` |
| 单文件大小上限 | **400 MB**（`j2 > 419430400` 拦截） | 硬编码 |
| 中继会话时长 | **3 分钟/天**（`180000 - r_used`） | `r_date` / `r_used` |
| 付费 | 订单以"分"计价，`e(int)` 格式化为 ¥，支持 pending_order 待支付恢复 | |

### 4.3 后端 API（唯一服务器，写死在代码里）
```
基址：https://106.15.239.203:8443   （阿里云 IP，自签证书，HostnameVerifier 全部放行）
端点：
  POST /v1/activate            激活码兑换 → {ok, token}（附带 fp、model、app_ver）
  POST /v1/order/status        订单状态查询（可选 want_url）
  POST /v1/app/download-url    获取自更新 APK 下载地址（readTimeout 20s）
  POST /v1/app/install-trigger 上报版本触发安装引导（sourceVersionCode=66）
传输：HttpsURLConnection + 自定义 SSLSocketFactory（信任自签证书）+ JSON
```

## 5. 安全观察（客观记录）

1. **客户端校验**：订阅有效性完全依赖本地验签+配额计数（SharedPreferences 可被同 app 沙盒外 root 修改），无服务器侧会话校验。
2. **TLS 配置弱**：接受自签证书 + HostnameVerifier 放行任意主机名 → 存在同网段中间人风险。
3. **服务器为裸 IP**：无域名、无 CDN，8443 端口直连。
4. **无加固/无反调试**：未检测到壳保护，Dex 全量可反编译（混淆仅增加阅读成本）。

## 6. 逆向过程证据链（REA 产出）

| 步骤 | REA 命令 | 结果 |
|---|---|---|
| 包结构 | `inspect-android-package` | evidence `ev_518190d6…`，4554 类/92 资源 |
| 类检索 | `search-android-classes` | evidence `ev_3514344a…`，7 个保留名类 |
| 成员清单 | `inspect-android-class` ×3 | TransferService/CameraSessionService/MainActivity |
| 方法反编译 | `inspect-android-method` | onCreate / onStartCommand / FC.n（smali 回退） |
| 引用追踪 | `trace-android-references` | evidence `ev_df37cd2d…` |

本地文件（工作区 `zchuan/` 目录）：
- `ztransfer-1.93.apk` — 从手机拉取的原始 APK
- `src-MainActivity-onCreate.java`、`src-TransferService-*.java`、`src-FC-n.java` — REA 反编译输出
- `src/` — jadx 全量源码（4553 个 java 文件）
- `class-*.json`、`m-*.json` — REA Evidence JSON（含 SHA-256 审计信息）

## 7. 结论

Z传是一个轻量的**尼康相机照片传输工具**：通过 mDNS（`_ptp._tcp`/`_nikon._tcp`）发现相机，以尼康私有握手（`NikonPTP`）建立 PTP/IP 会话（另有 USB bulk 通道），支持照片无损处理与 GPS 注入。商业化采用**激活码/订阅制**，token 由服务器 ECDSA 签名、客户端本地验签并绑定设备指纹，免费版有 25 次/天、400MB/文件、3 分钟中继的限制；全部许可请求指向开发者自建的 `https://106.15.239.203:8443`。
