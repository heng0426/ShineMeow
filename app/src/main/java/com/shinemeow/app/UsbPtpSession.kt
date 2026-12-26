package com.shinemeow.app

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * USB 直连相机（PTP over USB bulk）——自研实现（实现路线经同类 App 抓包实证）：
 * UsbManager 发现尼康 → claimInterface → bulkTransfer 读写 PTP 容器。
 * 与 Wi-Fi 侧（GPhoto2 native）互不相干；object id 语义与 gphoto2 的 handle 一致。
 *
 * 上层需要的四个原语：enumerate() / objectSize() / partialRead() / close()。
 * 枚举输出与 nativeListNative() 同格式："句柄:YYYYMMDD-HHMMSS:类型|..."。
 */
/**
 * 存储容量信息（0x1005 GetStorageInfo）：连接详情浮层展示，删除前可判断卡剩余空间。
 * label 部分固件回空串；freeImages 为 -1 表示相机未报（不明）。
 */
data class CamStorageInfo(
    val capacity: Long,
    val free: Long,
    val freeImages: Long,
    val label: String
)

class UsbPtpSession(
    private val usbManager: UsbManager,
    private val device: UsbDevice
) : java.io.Closeable {

    private var connection: UsbDeviceConnection? = null
    private var usbIf: UsbInterface? = null
    private var epIn: UsbEndpoint? = null       // bulk IN（数据/响应）
    private var epOut: UsbEndpoint? = null      // bulk OUT（命令）
    private var txid = 0
    private val objectSizes = HashMap<Int, Long>()
    /** 相机自报支持的操作码（GetDeviceInfo.OperationsSupported） */
    private val supportedOps = HashSet<Int>()
    /** 对象写保护缓存（GetObjectInfo.ProtectionStatus != 0 = 受保护，删除会被相机拒绝） */
    private val objectProtected = HashMap<Int, Boolean>()
    /** 偏移读通道：1=尼康 0x101B，2=MTP 0x95C1 (GetPartialObject64) */
    private var partialMode = 0
    /** R5 取景帧操作码锁存：null=按能力集即判；true=0x9428 优先（被 0x2005/0x2006 拒后锁回 0x9203） */
    @Volatile private var lvUseEx: Boolean? = null
    /** 0x101B 单次请求字节数：满块成功翻倍升档（1MB 封顶），0x2006 减半并封顶 */
    private var partialLimit = 0x8000
    private var partialLimitCapped = false

    lateinit var modelInfo: String              // "型号|序列号"（对齐 splitInfo 解析）
        private set
    var open: Boolean = false
        private set
    /** 最近一次枚举的诊断信息（失败/为空时 UI 直接展示，用户可念给助手） */
    var lastDiag: String = ""
        private set
    private val lastDiagLock = Object()

    companion object {
        const val VENDOR_NIKON = 0x04B0
        private const val BULK_CHUNK = 0x10000  // 单次 bulkTransfer 64KB（失败自动降 16KB）

        // PTP 标准操作码
        private const val OP_GET_DEVICE_INFO = 0x1001
        private const val OP_OPEN_SESSION = 0x1002
        private const val OP_CLOSE_SESSION = 0x1003
        private const val OP_GET_STORAGE_IDS = 0x1004
        private const val OP_GET_STORAGE_INFO = 0x1005
        private const val OP_GET_OBJECT_HANDLES = 0x1007
        private const val OP_GET_OBJECT_INFO = 0x1008
        private const val OP_GET_OBJECT = 0x1009
        private const val OP_GET_THUMB = 0x100A
        private const val OP_DELETE_OBJECT = 0x100B
        private const val OP_INITIATE_CAPTURE = 0x100E    // 标准 InitiateCapture：拍进存储卡（非 SDRAM）
        private const val OP_NIKON_CAPTURE_SDRAM = 0x9207 // 尼康 CaptureRecInSdram：[af, sdram]；af=0 不对焦直拍、sdram=0 拍进卡
        private const val OP_GET_PARTIAL_OBJECT = 0x1014  // ⚠️ 本项目实测当 GetPartialObject 用；ZENCHE 口径为 GetDevicePropDesc——属性族以 0x1015/0x1016 为准
        private const val OP_GET_DEVICE_PROP_VALUE = 0x1015
        private const val OP_SET_DEVICE_PROP_VALUE = 0x1016
        private const val OP_GET_PARTIAL_OBJECT64 = 0x95C1
        // 尼康 USB 的部分读取是专有 0x101B（操作码字典实证）；标准 0x1014 在尼康 USB 上
        // 被解释为 GetDevicePropDesc 之类，参数对不上必返 0x2006
        private const val OP_NIKON_GET_PARTIAL = 0x101B   // USB 固件：GetPartialObject；Wi-Fi 固件：GetDevicePropDesc（语义分裂，见 getDevicePropDesc 注释）
        private const val OP_NIKON_PROP_DESC = 0x101B     // GetDevicePropDesc 尼康口径（Wi-Fi 用；USB 上=GetPartialObject 冲突）
        private const val OP_GET_DEV_PROP_DESC_STD = 0x1014 // 标准 GetDevicePropDesc（USB 1 参；⚠️ Wi-Fi 固件 0x1014=GetObjectInfo，勿在 Wi-Fi 用）
        // 尼康专有：对象清单表（句柄+时间戳一次拿全，免逐对象 0x1008；PTP-IP/USB 均可用）
        private const val OP_NIKON_OBJ_TABLE = 0x9434
        private const val OP_GET_EVENT = 0x90C7           // 尼康：取事件（ObjectAdded 等）
        private const val OP_START_LIVE_VIEW = 0x9201     // 尼康：开启实时取景
        private const val OP_END_LIVE_VIEW = 0x9202       // 尼康：关闭实时取景
        private const val OP_GET_LIVE_VIEW_IMAGE = 0x9203 // 尼康：取一帧取景 JPEG
        private const val OP_GET_LIVE_VIEW_IMAGE_EX = 0x9428 // 尼康 GetLiveViewImgEx：取景帧（返回与 0x9203 同构 [元数据头][JPEG]；Z6 II Wi-Fi pcap 3048 帧实证；Z6 II USB 能力集探测决定是否启用）
        private const val OP_START_MOVIE = 0x920A         // 尼康：开始录像（文件存相机卡）
        private const val OP_END_MOVIE = 0x920B           // 尼康：结束录像
        private const val OP_MANUAL_FOCUS_DRIVE = 0x9204  // 尼康：手动对焦驱动（仅取景态）
        private const val OP_AF_DRIVE = 0x90C1            // 尼康：单次 AF 驱动（仅取景态）
        private const val OP_NIKON_CHANGE_AF_AREA = 0x9205 // 尼康：点按对焦-移动 AF 区域 [x,y]（取景帧像素坐标；两份 pcap 10 次全成功实证）
        private const val OP_NIKON_DEVICE_READY = 0x90C8  // 尼康：设备就绪查询；0x2001=就绪 / 0x2019=忙（对焦/拍摄进行中）
        // 尼康文件句柄位段：hi16 高 8 位 0x2a=JPG、0x0a=NEF，低 8 位是文件夹段
        // （Z7=0x1c，新款固件跨文件夹 0x1c/0x1d——硬编码低字节会丢整段照片）
        private const val HI_GROUP_JPG = 0x2a00
        private const val HI_GROUP_NEF = 0x0a00
        /** 视频（MOV/MP4）：2026-10-22 探针实测录像后句柄 0x621d6560 一类，落在 0x9434 表里 */
        private const val HI_GROUP_MOV = 0x6200
        private const val PARTIAL_LIMIT_MAX = 0x100000   // 单次部分读取上限 1MB

        private const val RESP_OK = 0x2001
        private const val RESP_SESSION_ALREADY_OPEN = 0x201E
        // 单次 bulk 超时：GetThumb/大对象在相机读卡+生成时可能明显 >8s
        private const val TIMEOUT = 15000

        private const val FORMAT_ASSOCIATION = 0x3001

        /** 找第一台尼康 PTP 相机（vendor 0x04b0 且含 bulk 接口） */
        fun findCamera(usbManager: UsbManager): UsbDevice? =
            usbManager.deviceList.values.firstOrNull {
                it.vendorId == VENDOR_NIKON
            }

        fun hasPermission(usbManager: UsbManager, device: UsbDevice): Boolean =
            usbManager.hasPermission(device)

        /** 请求 USB 设备权限（自定义广播回执由 MainViewModel 的 receiver 处理） */
        fun requestPermission(ctx: android.content.Context, usbManager: UsbManager, device: UsbDevice) {
            val pi = android.app.PendingIntent.getBroadcast(
                ctx, 0,
                android.content.Intent("com.shinemeow.app.USB_PERMISSION")
                    .setPackage(ctx.packageName),
                android.app.PendingIntent.FLAG_MUTABLE
            )
            usbManager.requestPermission(device, pi)
        }
    }

    /** 打开设备并建立 PTP 会话。失败抛异常，由调用方提示。 */
    fun openSession() {
        val conn = usbManager.openDevice(device)
            ?: throw IllegalStateException("openDevice 失败")
        val allIfaces = (0 until device.interfaceCount).map { device.getInterface(it) }
        fun endpointsOf(iface: UsbInterface): Pair<UsbEndpoint, UsbEndpoint>? {
            val eps = (0 until iface.endpointCount).map { iface.getEndpoint(it) }
            val out = eps.firstOrNull {
                it.direction == UsbConstants.USB_DIR_OUT && it.type == UsbConstants.USB_ENDPOINT_XFER_BULK
            } ?: return null
            val din = eps.firstOrNull {
                it.direction == UsbConstants.USB_DIR_IN && it.type == UsbConstants.USB_ENDPOINT_XFER_BULK
            } ?: return null
            return out to din
        }
        val picked = allIfaces
            .filter { it.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }
            .firstNotNullOfOrNull { iface -> endpointsOf(iface)?.let { iface to it } }
            ?: allIfaces.firstNotNullOfOrNull { iface -> endpointsOf(iface)?.let { iface to it } }
            ?: throw IllegalStateException("未找到含 bulk IN/OUT 端点的 PTP 接口").also { conn.close() }
        val iface = picked.first
        val (out, din) = picked.second

        if (!conn.claimInterface(iface, true)) {
            conn.close()
            throw IllegalStateException("claimInterface 失败")
        }
        connection = conn
        usbIf = iface
        epOut = out
        epIn = din
        txid = 0
        partialMode = 0
        partialLimit = 0x8000
        partialLimitCapped = false
        lvUseEx = null
        infoFailDetail = ""

        fun cleanupFailedOpen() {
            try { conn.releaseInterface(iface) } catch (_: Throwable) {}
            try { conn.close() } catch (_: Throwable) {}
            connection = null
            usbIf = null
            epOut = null
            epIn = null
            open = false
        }

        // 机型显示名：PID 档案命中 → 档案名（比 productName "NIKON DSC Z 6_2" 干净）；
        // 未收录尼康 → 「未知尼康 (0xXXXX)」标注（宽容连接，见 NikonRegistry）
        val model = NikonRegistry.modelLabel(device.productId, device.productName)
        val serial = try { device.serialNumber ?: "" } catch (_: Throwable) { "" }
        modelInfo = if (serial.isBlank()) model else "$model|$serial"
        // 设备识别台账（跨机型适配第一现场）：一眼看出是哪台机、PID 是否在档案里
        AppLog.event(
            "DEV", "usb.identified",
            "vid" to "0x%04x".format(device.vendorId),
            "pid" to "0x%04x".format(device.productId),
            "product" to (device.productName ?: "(空)"),
            "manufacturer" to (device.manufacturerName ?: "(空)"),
            "serial" to serial.ifBlank { "(相机未上报)" },
            "label" to model,
            "knownPid" to (NikonRegistry.profileFor(device.productId) != null)
        )

        fun openAttempt(): Resp? = try {
            transaction(OP_OPEN_SESSION, intArrayOf(1))
        } catch (t: Throwable) {
            AppLog.w("UsbPtp", "OpenSession 传输异常: $t")
            null
        }
        var resp: Resp? = openAttempt()
        if (resp?.code == RESP_SESSION_ALREADY_OPEN) {
            try { transaction(OP_CLOSE_SESSION) } catch (t: Throwable) {
                AppLog.w("UsbPtp", "CloseSession 异常（将走 USB Reset）: $t")
            }
            resp = openAttempt()
        }
        if (resp?.code != RESP_OK) {
            AppLog.w("UsbPtp", "OpenSession 未就绪(${resp?.code?.let { "0x${(it and 0xFFFF).toString(16)}" } ?: "传输异常"})——USB 级 Reset 后重试")
            usbReset(conn)
            SystemClock.sleep(600)
            resp = openAttempt()
        }
        if (resp == null || resp.code != RESP_OK) {
            cleanupFailedOpen()
            throw IllegalStateException(
                "OpenSession 失败: " + (resp?.let { "0x${(it.code and 0xFFFF).toString(16)}" } ?: "传输超时")
            )
        }
        // GetDeviceInfo：解析相机自报的操作码表（决定取景/偏移读走哪条通道）
        // ⚠️ 2026-10-20 修正：这是 **MTP 结构**，比标准 PTP 前面多一个 u16 StandardVersion。
        //   实测 hex：64 00 | ff ff ff ff | 6e 00 | 22 "Microsoft.com/DeviceServices: 1.0" | 00 00 | 5f 00 00 00 | 01 10 …
        //   u16 stdVer | u32 vendorExtId | u16 ver | PTPString desc | u16 funcMode | AUINT16 ops(u32 count)
        // 旧实现把前 2 字节（StandardVersion=100）当成 count，集合一直是垃圾——
        // 日志里"共 83 个操作"实际是 0xFFFF 的低位，导致 0x9428/0x1014 的能力判断全部基于错误数据。
        try {
            val di = transaction(OP_GET_DEVICE_INFO)
            if (di.code == RESP_OK && di.data.size > 16) {
                val b = di.data
                var p = 0
                fun u8(): Int = if (p < b.size) (b[p++].toInt() and 0xFF) else 0
                fun u16(): Int = u8() or (u8() shl 8)
                fun u32(): Long = (u16().toLong() or (u16().toLong() shl 16)) and 0xFFFFFFFFL
                p = 2                                   // StandardVersion
                u32()                                   // VendorExtensionID
                u16()                                   // VendorExtensionVersion
                val descN = u8(); p += descN * 2         // VendorExtensionDesc（PTPString）
                u16()                                   // FunctionalMode
                var cnt = u32()
                if (cnt > 4096) { p -= 4; cnt = u16().toLong() }   // 偏移异常时按 u16 兜底
                supportedOps.clear()                    // 重连时重建，避免跨会话累积
                repeat(cnt.toInt().coerceAtMost(512)) { if (p + 2 <= b.size) supportedOps.add(u16()) }
                AppLog.i("UsbPtp", "操作码表 ${supportedOps.size} 个：0x9428=${supportedOps.contains(0x9428)} " +
                    "0x1014=${supportedOps.contains(0x1014)} 0x95C1=${supportedOps.contains(0x95C1)} " +
                    "0x9434=${supportedOps.contains(0x9434)}")
            }
        } catch (t: Throwable) {
            AppLog.w("UsbPtp", "GetDeviceInfo 失败: $t")
        }
        open = true
        AppLog.i("UsbPtp", "会话建立: $modelInfo")
    }

    /** PTP class 级设备复位（USB control transfer requestType=0x21 / request=0x66）：
     *  强制相机清会话与端点状态。场景 = 上个进程被划掉未 CloseSession、bulk 端点卡死。
     *  失败仅记日志（Reset 本身不保证成功，后续 OpenSession 重试会给出最终结论）。 */
    private fun usbReset(conn: UsbDeviceConnection) {
        try {
            val r = conn.controlTransfer(0x21, 0x66, 0, 0, null, 0, 500)
            AppLog.i("UsbPtp", "USB Reset(0x66)=$r")
        } catch (t: Throwable) {
            AppLog.w("UsbPtp", "USB Reset 失败: $t")
        }
    }

    /* ---------- 上层原语 ---------- */

    /** 全量枚举（快路径优先）：
     *  快：0x9434 表一次拿全量句柄+时间戳，配合句柄位段判断类型——免逐对象
     *      GetObjectInfo（886 张从十几秒降到 ~1s，实证 PTPIP/USB 同款专有接口）。
     *  慢：0x9434 不可用时回退逐对象 GetObjectInfo（旧逻辑，正确性兜底）。
     *  输出与 nativeListNative 同格式 "句柄:YYYYMMDD-HHMMSS:类型|..."；
     *  失败/为空时 lastDiag 携带完整诊断。 */
    fun enumerate(): String? {
        infoFailDetail = ""
        val diag = StringBuilder()
        try {
            // ① GetStorageIDs：相机暴露了几个存储
            val stor = transaction(OP_GET_STORAGE_IDS)
            val storIds = parseUint32Array(stor.data) ?: intArrayOf()
            diag.append("存储=[${storIds.joinToString(",") { it.toString() }}](code=0x${(stor.code and 0xFFFF).toString(16)}) ")
            // ② 0x9434 时间戳表：[长度][数量][句柄+0+时间+日期]×N（每条 16 字节，上限 65536 受包长约束）
            val stampTable = HashMap<Int, String>()
            for (sid in storIds) {
                val r = transaction(OP_NIKON_OBJ_TABLE, intArrayOf(sid, 0, 0))
                if (r.code != RESP_OK || r.data.size < 8) continue
                val bb = ByteBuffer.wrap(r.data).order(ByteOrder.LITTLE_ENDIAN)
                bb.int                                           // 长度
                val rawCnt = bb.int
                val maxByLen = (r.data.size - 8) / 16
                val cnt = if (rawCnt < 0) 0 else minOf(rawCnt, minOf(65536, maxByLen))
                repeat(cnt) {
                    if (bb.position() + 16 > r.data.size) return@repeat
                    val h = bb.int; bb.int                       // 句柄 + 保留字段
                    val t1 = bb.int; val t2 = bb.int
                    val sec = (t1 ushr 8) and 0xff; val min = (t1 ushr 16) and 0xff; val hour = (t1 ushr 24) and 0xff
                    val day = t2 and 0xff; val mon = (t2 ushr 8) and 0xff; val year = (t2 ushr 16) and 0xffff
                    if (year in 2000..2100 && mon in 1..12 && day in 1..31) {
                        stampTable[h] = String.format(
                            java.util.Locale.US, "%04d%02d%02d-%02d%02d%02d",
                            year, mon, day, hour, min, sec
                        )
                    }
                }
            }
            diag.append("0x9434表=${stampTable.size} ")
            // ③ 根层句柄 + 位段分类（JPG/NEF=文件，其余=文件夹/标记）
            val root = transaction(OP_GET_OBJECT_HANDLES, intArrayOf(-1, 0, 0))
            val rootIds = parseUint32Array(root.data) ?: intArrayOf()
            diag.append("根层=${rootIds.size}(code=0x${(root.code and 0xFFFF).toString(16)}) ")
            if (root.code != RESP_OK) {
                lastDiag = diag.toString()
                return null
            }
            val seen = HashSet<Int>()
            val files = ArrayList<Pair<Int, String>>()           // handle → "JPG"/"NEF"/"VID"
            val assoc = ArrayList<Int>()
            fun classify(h: Int) {
                if (!seen.add(h)) return
                val hi = (h ushr 16) and 0xffff
                when (hi and 0xff00) {
                    HI_GROUP_JPG -> files.add(h to "JPG")
                    HI_GROUP_NEF -> files.add(h to "NEF")
                    // 0x62 是实测的视频段。**其他段**的对象只要出现在 0x9434 表里也算文件
                    // （表里只有文件、没有文件夹）——视频格式切 MOV 后句柄落到 0x5a 段，
                    // 只认 0x62 会把新视频漏掉（2026-10-22 用户实测）。容器类型交给上层读文件头。
                    HI_GROUP_MOV -> files.add(h to "VID")
                    else -> if (stampTable.containsKey(h)) files.add(h to "VID") else assoc.add(h)
                }
            }
            rootIds.forEach { classify(it) }
            // ④ 文件夹下钻（BFS ≤3 层；部分固件 parent=0 会回跨层对象，seen 兜重复）
            var scan = 0
            var layerEnd = assoc.size
            var depth = 0
            while (scan < assoc.size && depth < 3) {
                val parent = assoc[scan++]
                val r = transaction(OP_GET_OBJECT_HANDLES, intArrayOf(-1, 0, parent))
                if (r.code == RESP_OK) parseUint32Array(r.data)?.forEach { classify(it) }
                if (scan == layerEnd) { layerEnd = assoc.size; depth++ }
            }
            diag.append("文件=${files.size} ")
            // ⑤ 快路径：表+位段直接出列表
            if (stampTable.isNotEmpty() && files.isNotEmpty()) {
                lastDiag = diag.toString()
                return files.joinToString("|") { (h, type) ->
                    "$h:${stampTable[h] ?: "00000000-000000"}:$type"
                }
            }
            // ⑥ 慢路径回退：逐对象 GetObjectInfo（0x9434 不支持时；尼康部分固件的
            //    parent=0 会返回跨层级对象，递归后按句柄去重防 LazyGrid 崩溃）
            val objs = mutableListOf<ObjInfo>()
            val seen2 = HashSet<Int>()
            var infoFail = 0
            fun walk2(parent: Int) {
                val resp = transaction(OP_GET_OBJECT_HANDLES, intArrayOf(-1, 0, parent))
                if (resp.code != RESP_OK) {
                    diag.append("子层$parent code=0x${(resp.code and 0xFFFF).toString(16)} ")
                    return
                }
                val ids = parseUint32Array(resp.data) ?: return
                for (id in ids) {
                    if (!seen2.add(id)) continue
                    val info = fetchObjectInfo(id)
                    if (info == null) {
                        infoFail++
                        continue
                    }
                    if (info.isAssociation) walk2(id) else objs += info
                }
            }
            for (rid in rootIds) {
                if (!seen2.add(rid)) continue
                val info = fetchObjectInfo(rid)
                if (info == null) {
                    infoFail++
                    continue
                }
                if (info.isAssociation) walk2(rid) else objs += info
            }
            diag.append("info失败=$infoFail 去重后=${objs.size} ")
            if (infoFailDetail.isNotEmpty()) diag.append("首例: $infoFailDetail ")
            if (objs.isEmpty()) {
                lastDiag = diag.toString()
                return ""
            }
            lastDiag = diag.toString()
            return objs.joinToString("|") { it.row }
        } catch (t: Throwable) {
            lastDiag = "${diag}异常=${t.message}"
            AppLog.w("UsbPtp", "enumerate 异常: $t")
            return null
        }
    }

    fun objectSize(handle: Int): Long = objectSizes[handle] ?: run {
        try {
            val info = fetchObjectInfo(handle)
            info?.size ?: -1L
        } catch (_: Throwable) {
            -1L
        }
    }

    /** 视频专用取大小：`0x1014` 对视频返 0x200A（Access Denied），改走 raw `0x9421`
     *  （与 Wi-Fi 侧 nativeObjectSizeNative 同一路径，返回 8 字节 u64）。 */
    fun objectSizeByRaw(handle: Int): Long = try {
        val r = transaction(0x9421, intArrayOf(handle))
        if (r.code != RESP_OK || r.data.size < 8) -1L
        else java.nio.ByteBuffer.wrap(r.data).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
    } catch (_: Throwable) {
        -1L
    }

    /** 带管道自愈的操作包装：仅当 USB 底层传输异常抛出 IllegalStateException 时重建会话并重试一次；
     *  相机正常返回非 0x2001 拒绝码（op 正常返回 null）绝不拆会话，避免触发会话重建风暴。 */
    private val recoveryLock = Object()

    private fun <T> withRecovery(op: () -> T?): T? {
        try {
            return op()
        } catch (t: IllegalStateException) {
            AppLog.w("UsbPtp", "操作异常（将尝试重建会话）: ${t.message}")
        }
        if (!open) return null
        synchronized(recoveryLock) {
            // 双检：别的线程可能刚重建完并恢复了管道
            if (!open) return null
            try {
                return op()
            } catch (_: IllegalStateException) {
            }
            return try {
                close()                    // 旧管道丢弃
                openSession()              // 重建（txid 重置、端点重取）
                op()
            } catch (t: Throwable) {
                AppLog.w("UsbPtp", "重建后仍失败: $t")
                null
            }
        }
    }

    /** 整对象下载（0x1009）：Z6 II USB 无任何部分读取能力（0x1014/0x95C1 均不支持），
     *  下载/高清预览统一走整对象。数据阶段预分配零拷贝（50MB NEF 峰值仅 1×）。 */
    fun getObject(handle: Int): ByteArray? = getObject(handle) {}

    /** 整对象一次事务读取（0x1009 GetObject）：onProgress 在每个 bulk 轮后回调已填字节数，
     *  供整文件传输模式显示真实进度（单 PTP 事务，比 1MB 分段的 0x101B 往返更快）。 */
    fun getObject(handle: Int, onProgress: (Long) -> Unit): ByteArray? = withRecovery {
        getObjectInner(handle, onProgress)
    }

    private fun getObjectInner(handle: Int, onProgress: (Long) -> Unit = {}): ByteArray? {
        val resp = transaction(OP_GET_OBJECT, intArrayOf(handle), onProgress)
        return if (resp.code != RESP_OK) {
            val msg = "整读($handle)=0x${(resp.code and 0xFFFF).toString(16)}"
            AppLog.w("UsbPtp", msg)
            synchronized(lastDiagLock) { lastDiag = (msg + " | " + lastDiag).take(300) }
            null
        } else resp.data
    }

    /** 相机内嵌缩略图（0x100A GetThumb）：返回 JPEG 字节 */
    fun getThumb(handle: Int): ByteArray? = withRecovery {
        val resp = transaction(OP_GET_THUMB, intArrayOf(handle))
        if (resp.code != RESP_OK) {
            AppLog.w("UsbPtp", "GetThumb($handle)=0x${(resp.code and 0xFFFF).toString(16)}")
            null
        } else resp.data
    }

    /** 机内删除（0x100B DeleteObject，参数 = 对象句柄；ZENCHE 未实现，本机增量功能）。
     *  返回 PTP 响应码：0x2001=已删除；0x200D=对象只读/受保护（相机端二次拒绝，
     *  Z6 II 实测）；0x2009=句柄无效（跨会话旧句柄）；其他见 PTP 响应码表；
     *  -1=传输失败（withRecovery 已尝试重建会话）。
     *  上层据此分别计入「已删除 / 受保护跳过 / 失败」三态。 */
    fun deleteObject(handle: Int): Int = withRecovery {
        val resp = transaction(OP_DELETE_OBJECT, intArrayOf(handle))
        if (resp.code != RESP_OK) {
            AppLog.w("UsbPtp", "DeleteObject($handle)=0x${(resp.code and 0xFFFF).toString(16)}")
        }
        resp.code
    } ?: -1

    /** 标准快门（0x100E InitiateCapture，参数 [0,0]）：照片进存储卡。
     *  任务 5 决策：USB 不走 ZENCHE 的 0x9207 SDRAM 路径（拍进卡与"传输工具"
     *  心智一致——网格刷新即见新照片，可立即下载/删除，省掉 SDRAM 下载恢复链）。
     *  返回 PTP 响应码：0x2001=已触发；其他=相机拒绝（如 0x2005 不支持/
     *  0x2019 DeviceBusy）；-1=传输失败。实测行为：相机先 AF 合焦后才释放快门。 */
    fun initiateCapture(): Int = try {
        val resp = transaction(OP_INITIATE_CAPTURE, intArrayOf(0, 0))
        if (resp.code != RESP_OK) {
            AppLog.w("UsbPtp", "InitiateCapture=0x${(resp.code and 0xFFFF).toString(16)}")
        }
        resp.code
    } catch (t: Throwable) {
        AppLog.w("UsbPtp", "InitiateCapture 传输失败: ${t.message}")
        -1
    }

    /** 直接快门（0x9207 尼康 CaptureRecInSdram）：照片进存储卡（第二参数 sdram=0）。
     *  第一参数 0xFFFFFFFF（ZENCHE PtpCamera.java:607 实证取值，拍 SDRAM 用 [0xFFFFFFFF,1]）；
     *  ⚠️ [0,0] 会被 Z6 II 拒 0x201D InvalidParameter——第一参数 0 不在合法值域。
     *  AF 后拍摄仍走 0x100E。返回 PTP 响应码，口径同 initiateCapture。 */
    fun captureDirect(): Int = try {
        val resp = transaction(OP_NIKON_CAPTURE_SDRAM, intArrayOf(-1, 0))
        if (resp.code != RESP_OK) {
            AppLog.w("UsbPtp", "CaptureRecInSdram=0x${(resp.code and 0xFFFF).toString(16)}")
        }
        resp.code
    } catch (t: Throwable) {
        AppLog.w("UsbPtp", "CaptureRecInSdram 传输失败: ${t.message}")
        -1
    }

    /** 取事件（0x90c7 GetEvent，尼康扩展；ZENCHE USB 同款）：
     *  dataset = u16 count + N×(u16 code + u32 param)。
     *  拍摄后轮询 0x4002 ObjectAdded 判断照片写卡完成。
     *  null = 通道拒绝/传输失败（上层退化为固定延时）。 */
    fun getEvents(): List<Pair<Int, Int>>? = try {
        val r = transaction(OP_GET_EVENT)
        if (r.code != RESP_OK || r.data.size < 2) {
            AppLog.w("UsbPtp", "GetEvent=0x${(r.code and 0xFFFF).toString(16)}")
            null
        } else {
            val bb = java.nio.ByteBuffer.wrap(r.data).order(ByteOrder.LITTLE_ENDIAN)
            val n = bb.short.toInt() and 0xFFFF
            val out = ArrayList<Pair<Int, Int>>(n)
            repeat(n) {
                if (bb.remaining() < 6) return@repeat
                val code = bb.short.toInt() and 0xFFFF
                val param = bb.int
                out.add(code to param)
            }
            out
        }
    } catch (t: Throwable) {
        AppLog.w("UsbPtp", "GetEvent 传输失败: ${t.message}")
        null
    }

    /* ---------- 实时取景 / 录像 / 对焦（任务 6；ZENCHE §5.3/§5.4 蓝本）---------- */

    /** 开启取景（0x9201）。返回 0x2001=已开启；其他=拒绝（Wi-Fi 会话可能不支持）。 */
    fun startLiveView(): Int = try { transaction(OP_START_LIVE_VIEW).code } catch (t: Throwable) {
        AppLog.w("UsbPtp", "StartLiveView 传输失败: ${t.message}"); -1
    }

    /** 关闭取景（0x9202；ZENCHE 口径：失败吞掉只置状态）。 */
    fun endLiveView(): Int = try { transaction(OP_END_LIVE_VIEW).code } catch (t: Throwable) {
        AppLog.w("UsbPtp", "EndLiveView 传输失败: ${t.message}"); -1
    }

    /** 取一帧取景原始数据（R5：0x9428 能力集优先，0x9203 兜底）：[元数据头][JPEG]。
     *  两码返回布局同构（parseLvHeader 兼容），头内含 AF 坐标空间尺寸与 AF 框列表
     *  （u16@0x14/0x16=空间宽高，框@0x30 起 8B=(w,h,x,y)，Z 传 nZ.2 同款结构）——
     *  点按对焦坐标系以此为准，与取景 JPEG 像素无关；
     *  JPEG 截取（SOI…EOI）移至 VM 统一处理。null = 失败/忙。 */
    fun getLiveViewFrame(): ByteArray? = try {
        if (lvUseEx == null) lvUseEx = supportedOps.contains(OP_GET_LIVE_VIEW_IMAGE_EX)
        val r = if (lvUseEx == true) {
            val ex = transaction(OP_GET_LIVE_VIEW_IMAGE_EX)
            if (ex.code == RESP_OK) ex
            else {
                // 明确不支持（OperationNotSupported/ParameterNotSupported）→ 锁回 0x9203；
                // 忙类瞬拒（0x2019 等）只做本帧兜底，下次仍先试 0x9428
                if (ex.code == 0x2005 || ex.code == 0x2006) {
                    lvUseEx = false
                    AppLog.w("UsbPtp", "0x9428 被拒 0x${(ex.code and 0xFFFF).toString(16)} → 锁定 0x9203 兜底")
                }
                transaction(OP_GET_LIVE_VIEW_IMAGE)
            }
        } else transaction(OP_GET_LIVE_VIEW_IMAGE)
        if (r.code == RESP_OK) r.data else null
    } catch (t: Throwable) { null }

    /** 开始录像（0x920a）。未在取景态需先 0x9201（上层保证）。文件保存在相机卡内。 */
    fun startMovie(): Int = try { transaction(OP_START_MOVIE).code } catch (t: Throwable) {
        AppLog.w("UsbPtp", "StartMovie 传输失败: ${t.message}"); -1
    }

    /** 结束录像（0x920b）。 */
    fun endMovie(): Int = try { transaction(OP_END_MOVIE).code } catch (t: Throwable) {
        AppLog.w("UsbPtp", "EndMovie 传输失败: ${t.message}"); -1
    }

    /** 手动对焦驱动（0x9204，仅取景态可用）。dir: 1=近 / 2=远；stepSize 1..3 → 128/512/1024。 */
    fun manualFocusDrive(dir: Int, stepSize: Int): Int = try {
        val drive = intArrayOf(128, 512, 1024)[stepSize.coerceIn(1, 3) - 1]
        transaction(OP_MANUAL_FOCUS_DRIVE, intArrayOf(dir, drive)).code
    } catch (t: Throwable) {
        AppLog.w("UsbPtp", "ManualFocusDrive 传输失败: ${t.message}"); -1
    }

    /** 诊断专用：任意 opcode + 参数走完整事务，返回 (rc, Data 阶段字节)。
     *  与 GPhoto2Bridge.nativeRawOpNative 同口径（USB/Wi-Fi 两侧探针结果才能对比）。
     *  ⚠️ 业务代码不要调用；一次只发一条命令。 */
    fun rawOpWithData(code: Int, params: IntArray = intArrayOf()): Pair<Int, ByteArray> = try {
        val r = transaction(code, params)
        r.code to r.data
    } catch (t: Throwable) {
        AppLog.w("UsbPtp", "rawOp 0x%04x 失败: %s".format(code, t.message)); -1 to ByteArray(0)
    }

    /** 单次 AF（0x90c1，仅取景态可用；ZENCHE 建议先切单次 AF 模式，此处直发）。 */
    fun autoFocusDrive(): Int = try { transaction(OP_AF_DRIVE).code } catch (t: Throwable) {
        AppLog.w("UsbPtp", "AfDrive 传输失败: ${t.message}"); -1
    }


    /** 点按对焦第一步：移动 AF 区域（0x9205 [x,y]，取景帧像素坐标，仅取景态）。
     *  pcap 实证三连 0x9205→0x90C1→0x90C8；M 档/MF 下由上层拦截不发。 */
    fun changeAfArea(x: Int, y: Int): Int = try {
        transaction(OP_NIKON_CHANGE_AF_AREA, intArrayOf(x, y)).code
    } catch (t: Throwable) {
        AppLog.w("UsbPtp", "ChangeAfArea 传输失败: ${t.message}"); -1
    }

    /** 设备就绪查询（0x90c8）：0x2001=就绪，0x2019=忙（对焦/拍摄进行中），其他=拒绝码。 */
    fun deviceReady(): Int = try { transaction(OP_NIKON_DEVICE_READY).code } catch (t: Throwable) {
        AppLog.w("UsbPtp", "DeviceReady 传输失败: ${t.message}"); -1
    }

    /** JPEG 流截取（ZENCHE extractJpeg 同款）：向前找首个 FFD8（SOI），
     *  从尾向前找最后一个 FFD9（EOI，避免误中缩略图内嵌标记）。 */
    private fun extractJpeg(d: ByteArray): ByteArray? {
        var start = -1
        val n = d.size
        for (i in 0 until n - 1) {
            if (d[i] == 0xFF.toByte() && d[i + 1] == 0xD8.toByte()) { start = i; break }
        }
        if (start < 0) return null
        for (i in n - 2 downTo start + 1) {
            if (d[i] == 0xFF.toByte() && d[i + 1] == 0xD9.toByte()) {
                return d.copyOfRange(start, i + 2)
            }
        }
        return null
    }

    /** 读设备属性（0x1015 GetDevicePropValue，ZENCHE 实测口径）。
     *  返回原始 LE 字节（u16 属性 2 字节 / u32 属性 4 字节）；null=查询失败。 */
    fun getDeviceProp(prop: Int): ByteArray? = withRecovery {
        val r = transaction(OP_GET_DEVICE_PROP_VALUE, intArrayOf(prop))
        if (r.code != RESP_OK) {
            AppLog.w("UsbPtp", "GetDeviceProp(0x%04x)=0x%04x".format(prop, r.code and 0xFFFF))
            null
        } else r.data
    }

    /** 读属性（单次事务，无 withRecovery 自愈）：供"可选属性"探测/低频轮询用。
     *  ⚠️ R7 教训（Z6 II USB 0xD057 实测回 0x200A DevicePropNotSupported）：
     *  属性不支持的正常拒绝若走 withRecovery 会被误判为管道死亡 → 会话重建风暴，
     *  取景帧被反复冲掉。null=被拒/失败，由调用方自行判定是否重试。 */
    fun getDevicePropOnce(prop: Int): ByteArray? = try {
        val r = transaction(OP_GET_DEVICE_PROP_VALUE, intArrayOf(prop))
        if (r.code == RESP_OK) r.data else null
    } catch (t: Throwable) { null }

    /** 写设备属性（0x1016 SetDevicePropValue，data-out 相位；ZENCHE 实测口径）。
     *  返回 PTP 响应码；-1=传输失败。 */
    fun setDeviceProp(prop: Int, value: ByteArray): Int = try {
        val r = transactionDataOut(OP_SET_DEVICE_PROP_VALUE, intArrayOf(prop), value)
        if (r.code != RESP_OK) {
            AppLog.w("UsbPtp", "SetDeviceProp(0x%04x)=0x%04x".format(prop, r.code and 0xFFFF))
        }
        r.code
    } catch (t: Throwable) {
        AppLog.w("UsbPtp", "SetDeviceProp 传输失败: ${t.message}")
        -1
    }

    /** T2 能力查询（GetDevicePropDesc）：返回 DevicePropDesc 原始字节。
     *  ⚠️ opcode 通道分裂（实证）：USB 属性族走标准 PTP 口径（0x1015/0x1016 实证）
     *  → 标准 0x1014 GetDevicePropDesc **1 参**调用（此前 0x2006 是误带 3 参
     *  GetPartialObject 签名所致）；失败再试尼康专有 0x101B。null = 查询失败。 */
    fun getDevicePropDesc(prop: Int): ByteArray? = withRecovery {
        val r1 = transaction(OP_GET_DEV_PROP_DESC_STD, intArrayOf(prop))
        if (r1.code == RESP_OK) return@withRecovery r1.data
        val r2 = transaction(OP_NIKON_PROP_DESC, intArrayOf(prop))
        if (r2.code == RESP_OK) r2.data else null
    }

    /** 存储容量（0x1004 GetStorageIDs → 0x1005 GetStorageInfo）。
     *  ZENCHE 的连接详情无容量展示；导入后让用户删前可判断卡剩余空间。
     *  ⚠️ Z6 II 双卡槽：0x1004 返回 2 个 sid（0x00010000=槽1/0x00020000=槽2），
     *  **空槽查询 0x1005 返回 0x2013 StoreNotAvailable**（实测）——必须遍历全部 sid，
     *  聚合所有可用存储（空槽自动跳过）；全部不可用才返回 null。
     *  dataset 布局（PTP 标准）：StorageType u16@0 / FilesystemType u16@2 /
     *  AccessCapability u16@4 / MaxCapacity u64@6 / FreeSpaceInBytes u64@14 /
     *  FreeSpaceInImages u32@22 / StorageDescription PSTR@26。 */
    fun storageInfo(): CamStorageInfo? = withRecovery {
        val stor = transaction(OP_GET_STORAGE_IDS)
        val ids = parseUint32Array(stor.data)
        if (stor.code != RESP_OK || ids == null || ids.isEmpty()) {
            AppLog.w("UsbPtp", "GetStorageIDs 失败 code=0x${(stor.code and 0xFFFF).toString(16)}")
            return@withRecovery null
        }
        AppLog.i("UsbPtp", "StorageIDs: " + ids.joinToString(" ") { "0x%08x".format(it) })
        var cap = 0L; var free = 0L; var img = 0L; var hasValidImg = false; var label = ""; var hit = 0
        for (sid in ids) {
            val r = transaction(OP_GET_STORAGE_INFO, intArrayOf(sid))
            if (r.code != RESP_OK || r.data.size < 26) {
                AppLog.w(
                    "UsbPtp",
                    "GetStorageInfo(sid=0x%08x) 失败 code=0x%04x dlen=%d".format(
                        sid, r.code and 0xFFFF, r.data.size
                    )
                )
                continue
            }
            val si = parseStorageInfo(r.data) ?: continue
            cap += si.capacity; free += si.free
            if (si.freeImages >= 0L) {
                img += si.freeImages
                hasValidImg = true
            }
            if (label.isEmpty()) label = si.label
            hit++
            AppLog.i("UsbPtp", "GetStorageInfo(sid=0x%08x) ok cap=%d free=%d".format(sid, si.capacity, si.free))
        }
        if (hit == 0) return@withRecovery null
        CamStorageInfo(cap, free, if (hasValidImg) img else -1L, label)
    }

    /** 对象写保护预检（GetObjectInfo.ProtectionStatus）：删除前弹窗标注受保护张数。
     *  null = 查询失败（不阻塞删除流程，交由相机端拒绝码兜底）。 */
    fun objectProtected(handle: Int): Boolean? = withRecovery {
        objectProtected[handle]?.let { return@withRecovery it }
        val info = fetchObjectInfo(handle) ?: return@withRecovery null
        objectProtected[handle] = info.protected
        info.protected
    }

    private fun parseStorageInfo(d: ByteArray): CamStorageInfo? {
        if (d.size < 26) return null
        val bb = java.nio.ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(6)
        val capacity = bb.long
        val free = bb.long
        val rawImages = bb.int.toLong() and 0xFFFFFFFFL
        val freeImages = if (rawImages == 0xFFFFFFFFL) -1L else rawImages
        val label = pstr(bb) ?: ""
        return CamStorageInfo(capacity, free, freeImages, label)
    }

    /** GetPartialObject 偏移读：与 nativePreviewNative(handle, offset, maxLen) 等价。
     *  双通道自适应：0x101B（32 位偏移）在 >=4GB 时自动跳至 0x95C1 GetPartialObject64。 */
    fun partialRead(handle: Int, offset: Long, maxLen: Int): ByteArray? = withRecovery { partialReadInner(handle, offset, maxLen) }

    private fun partialReadInner(handle: Int, offset: Long, maxLen: Int): ByteArray? {
        if (offset < 0L || maxLen <= 0) return null
        // ① 已锁定 0x95C1（MTP 64 位）或偏移超过 32 位上限
        if (partialMode == 2 || offset > 0xFFFFFFFFL) return partialRead64(handle, offset, maxLen)
        // ② 尼康专有 0x101B GetPartialObject（传输异常向上冒泡由单层 withRecovery 恢复）
        var n = minOf(maxLen, partialLimit)
        var attempts = 0
        while (true) {
            attempts++
            val resp = transaction(OP_NIKON_GET_PARTIAL, intArrayOf(handle, offset.toInt(), n))
            if (resp.code == RESP_OK) {
                partialMode = 1
                if (n >= partialLimit && !partialLimitCapped && partialLimit < PARTIAL_LIMIT_MAX) {
                    partialLimit = minOf(PARTIAL_LIMIT_MAX, partialLimit * 2)   // 升档试探
                }
                return resp.data
            }
            val code = resp.code
            if (code == 0x2006 && attempts <= 4 && partialLimit > 0x4000) {
                // 参数无效 → 单次上限减半（16KB 封底），并封顶不再升档
                partialLimit = maxOf(0x4000, partialLimit / 2)
                partialLimitCapped = true
                n = minOf(maxLen, partialLimit)
                continue
            }
            AppLog.w("UsbPtp", "0x101B 失败 code=0x${(code and 0xFFFF).toString(16)} n=$n")
            break
        }
        // ③ MTP 扩展 GetPartialObject64
        val r64 = partialRead64(handle, offset, maxLen)
        if (r64 != null) {
            partialMode = 2
            return r64
        }
        // ④ 终极兜底：整对象下载 + 内存截取（走 getObjectInner 避免嵌套 withRecovery）
        val full = getObjectInner(handle) ?: return null
        val startL = offset.coerceIn(0L, full.size.toLong())
        val endL = minOf(offset + maxLen.toLong(), full.size.toLong())
        if (startL >= endL) return ByteArray(0)
        return full.copyOfRange(startL.toInt(), endL.toInt())
    }

    /** MTP 扩展：GetPartialObject64（0x95C1），params = [handle, offLo, offHi, lenLo, lenHi] */
    private fun partialRead64(handle: Int, offset: Long, maxLen: Int): ByteArray? {
        val resp = transaction(
            OP_GET_PARTIAL_OBJECT64,
            intArrayOf(handle, offset.toInt(), (offset ushr 32).toInt(), maxLen, 0)
        )
        return if (resp.code != RESP_OK) {
            val msg = "偏移读64($handle,$offset,$maxLen)=0x${(resp.code and 0xFFFF).toString(16)}"
            AppLog.w("UsbPtp", msg)
            synchronized(lastDiagLock) { lastDiag = (msg + " | " + lastDiag).take(300) }
            null
        } else resp.data
    }

    override fun close() {
        val conn = connection
        val iface = usbIf
        val wasOpen = open
        open = false
        if (wasOpen) {
            try { transaction(OP_CLOSE_SESSION) } catch (_: Throwable) {}
        }
        if (conn != null && iface != null) {
            try { conn.releaseInterface(iface) } catch (_: Throwable) {}
        }
        try { conn?.close() } catch (_: Throwable) {}
        connection = null
        usbIf = null
        epIn = null
        epOut = null
        txid = 0
        partialMode = 0
        partialLimit = 0x8000
        partialLimitCapped = false
        lvUseEx = null
        infoFailDetail = ""
        objectSizes.clear()
        objectProtected.clear()
        if (wasOpen) AppLog.i("UsbPtp", "会话关闭")
    }

    /* ---------- PTP 协议 ---------- */

    private class ObjInfo(
        val handle: Int,
        val name: String,
        val stamp: String,      // "YYYYMMDD-HHMMSS"
        val size: Long,
        val isAssociation: Boolean,
        val protected: Boolean = false
    ) {
        // 第 4 段 = 真实文件名：RAW+JPG 合并配对需要文件编号（同张 JPG/NEF 同名），
        // 秒级时间戳在连拍时会撞车。解析处 split(':', limit = 4) 兼容无文件名的 Wi-Fi 行。
        val row: String get() = "$handle:$stamp:${if (name.endsWith(".NEF", true)) "NEF" else "JPG"}:$name"
    }

    private class Resp(val code: Int, val data: ByteArray, val params: IntArray)

    private fun transaction(opcode: Int, params: IntArray = intArrayOf(), onProgress: (Long) -> Unit = {}): Resp {
        val conn = connection ?: throw IllegalStateException("会话未打开")
        txid++
        // ① Command 容器 → bulk OUT
        val cmdLen = 12 + params.size * 4
        val cmd = ByteBuffer.allocate(cmdLen).order(ByteOrder.LITTLE_ENDIAN)
        cmd.putInt(cmdLen).putShort(1.toShort()).putShort(opcode.toShort()).putInt(txid)
        for (p in params) cmd.putInt(p)
        var w = conn.bulkTransfer(epOut, cmd.array(), cmdLen, TIMEOUT)
        if (w != cmdLen) throw IllegalStateException("命令写入失败 w=$w")

        // ② Data 阶段：先读一包判断是否有数据容器（type=2），否则直接是 Response（type=3）
        val head = ByteArray(0x0400)
        var n = bulkIn(head)
        // 数据长度恰为 512 整数倍时设备会先发 ZLP 标记数据结束 —— 吸收之
        var zlp = 0
        while (n == 0 && zlp++ < 3) n = bulkIn(head)
        if (n < 12) throw IllegalStateException("响应过短 n=$n")
        val hb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val total = hb.int
        val type = hb.short
        val headCode = hb.short.toInt() and 0xFFFF
        val headTxid = hb.int
        if (headTxid != txid) throw IllegalStateException("容器 txid 错位 got=$headTxid want=$txid")
        val data = ByteArray(0)
        when (type.toInt()) {
            2 -> {
                // 数据容器：校验上限防脏帧头 OOM，原地 bulkTransfer 直填消除每 64KB 临时分配
                val payload = total - 12
                if (payload < 0 || payload > 512 * 1024 * 1024) {
                    throw IllegalStateException("容器长度异常 total=$total")
                }
                val dataBuf = ByteArray(payload)
                var filled = minOf(n - 12, payload)
                System.arraycopy(head, 12, dataBuf, 0, filled)
                if (payload > 0) onProgress(filled.toLong())
                while (filled < payload) {
                    val want = minOf(BULK_CHUNK, payload - filled)
                    val r = bulkInSlice(dataBuf, filled, want)
                    if (r <= 0) throw IllegalStateException("数据中断 @$filled/$payload")
                    filled += minOf(r, payload - filled)
                    onProgress(filled.toLong())
                }
                // ③ Response（数据恰为 512 倍数时设备先发 ZLP → 吸收；读到非响应容器/错 txid = 错位）
                n = bulkIn(head)
                zlp = 0
                while (n == 0 && zlp++ < 3) n = bulkIn(head)
                if (n < 12) throw IllegalStateException("响应缺失 n=$n")
                val rb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
                rb.int; val rt = rb.short
                if (rt.toInt() != 3) throw IllegalStateException("响应错位 type=$rt")
                val code = rb.short.toInt() and 0xFFFF
                val rTxid = rb.int
                if (rTxid != txid) throw IllegalStateException("响应 txid 错位 got=$rTxid want=$txid")
                return Resp(code, dataBuf, readParams(rb, n))
            }
            3 -> {
                return Resp(headCode, data, readParams(hb, n))
            }
            else -> throw IllegalStateException("异常容器 type=$type")
        }
    }

    /** data-out 事务（cmd → Data 容器 → Response），0x1016 SetDevicePropValue 专用：
     *  与 transaction 相同的容器格式；值很小（2~4 字节），单容器发完直接读响应。 */
    private fun transactionDataOut(opcode: Int, params: IntArray, payload: ByteArray): Resp {
        val conn = connection ?: throw IllegalStateException("会话未打开")
        txid++
        // ① Command 容器 → bulk OUT
        val cmdLen = 12 + params.size * 4
        val cmd = ByteBuffer.allocate(cmdLen).order(ByteOrder.LITTLE_ENDIAN)
        cmd.putInt(cmdLen).putShort(1.toShort()).putShort(opcode.toShort()).putInt(txid)
        for (p in params) cmd.putInt(p)
        val w = conn.bulkTransfer(epOut, cmd.array(), cmdLen, TIMEOUT)
        if (w != cmdLen) throw IllegalStateException("命令写入失败 w=$w")
        // ② Data 容器（type=2）→ bulk OUT
        val dLen = 12 + payload.size
        val dat = ByteBuffer.allocate(dLen).order(ByteOrder.LITTLE_ENDIAN)
        dat.putInt(dLen).putShort(2.toShort()).putShort(opcode.toShort()).putInt(txid)
        dat.put(payload)
        val w2 = conn.bulkTransfer(epOut, dat.array(), dLen, TIMEOUT)
        if (w2 != dLen) throw IllegalStateException("数据写入失败 w=$w2")
        // ③ Response 容器
        val head = ByteArray(0x0400)
        var n = bulkIn(head)
        var zlp = 0
        while (n == 0 && zlp++ < 3) n = bulkIn(head)
        if (n < 12) throw IllegalStateException("响应缺失 n=$n")
        val rb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        rb.int; val rt = rb.short
        if (rt.toInt() != 3) throw IllegalStateException("响应错位 type=$rt")
        val code = rb.short.toInt() and 0xFFFF
        rb.position(12)
        return Resp(code, ByteArray(0), readParams(rb, n))
    }

    private fun readParams(bb: ByteBuffer, recLen: Int): IntArray {
        val pCount = (recLen - 12) / 4
        return IntArray(pCount.coerceAtLeast(0)) { bb.int }
    }

    /** bulk IN 读取；64KB 失败降 16KB 重试一次（个别机型大 transfer 不支持） */
    private fun bulkIn(buf: ByteArray): Int = bulkInSlice(buf, 0, buf.size)

    /** bulk IN 原地切片直填（minSdk 28 >= API 18，消除每 64KB 临时数组与拷贝） */
    private fun bulkInSlice(buf: ByteArray, offset: Int, len: Int): Int {
        val conn = connection ?: throw IllegalStateException("会话未打开")
        var r = conn.bulkTransfer(epIn, buf, offset, len, TIMEOUT)
        if (r < 0 && len > 16384) {
            r = conn.bulkTransfer(epIn, buf, offset, 16384, TIMEOUT)
        }
        return r
    }

    /* ---------- 枚举 ---------- */

    private fun walk(parent: Int, out: MutableList<ObjInfo>) {
        val resp = transaction(OP_GET_OBJECT_HANDLES, intArrayOf(-1, 0, parent))
        if (resp.code != RESP_OK) return
        val ids = parseUint32Array(resp.data) ?: return
        for (id in ids) {
            val info = fetchObjectInfo(id) ?: continue
            if (info.isAssociation) walk(id, out) else out += info
        }
    }

    private fun fetchObjectInfo(handle: Int): ObjInfo? {
        val resp = try {
            transaction(OP_GET_OBJECT_INFO, intArrayOf(handle))
        } catch (t: Throwable) {
            if (infoFailDetail.isEmpty()) infoFailDetail = "info($handle)异常=${t.message} "
            return null
        }
        if (resp.code != RESP_OK) {
            if (infoFailDetail.isEmpty()) infoFailDetail = "info($handle)code=0x${(resp.code and 0xFFFF).toString(16)} "
            return null
        }
        val d = resp.data
        if (d.size < 52) {
            if (infoFailDetail.isEmpty()) infoFailDetail = "info($handle)数据过短=${d.size}B "
            return null
        }
        val bb = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        bb.int                       // StorageID
        val format = bb.short.toInt() and 0xFFFF
        val protection = bb.short.toInt() and 0xFFFF   // ProtectionStatus：0=无保护，非0=受保护
        val size = bb.int.toLong() and 0xFFFFFFFFL
        repeat(7) { bb.int }         // Thumb 尺寸×3 + 图像尺寸×2 + 位深 + Parent
        bb.short                     // AssociationType
        bb.int                       // AssociationDesc
        bb.int                       // SequenceNumber
        // 标准位置（52）读文件名；尼康各固件的头部偶有 ±字节差异，失败时在
        // 44..64 窗口内自适应搜索"像文件名"的 PSTR（.JPG/.NEF 结尾或文件夹名）
        var name = pstr(bb)
        var captured = ""
        var usedOff = 52
        val looksLikeFile = { s: String ->
            s.isNotEmpty() && (s.endsWith(".JPG", true) || s.endsWith(".NEF", true) ||
                (format == FORMAT_ASSOCIATION && s.all { it.isLetterOrDigit() || it == '_' || it == ' ' }))
        }
        if (name == null || !looksLikeFile(name)) {
            var found = false
            for (p in 44..minOf(80, d.size - 2)) {
                val pb = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
                pb.position(p)
                val cand = pstr(pb) ?: continue
                if (!looksLikeFile(cand)) continue
                name = cand
                usedOff = p
                captured = pstr(pb) ?: ""
                found = true
                break
            }
            if (!found) {
                if (infoFailDetail.isEmpty()) {
                    val hex = d.take(64).joinToString("") { "%02x".format(it) }
                    infoFailDetail = "info($handle)未找到文件名 size=${d.size}B hex=$hex "
                }
                return null
            }
        } else {
            captured = pstr(bb) ?: ""
        }
        if (infoFailDetail.isEmpty()) infoFailDetail = "首对象name=$name 偏移=$usedOff "
        val fname = name ?: return null
        if (format == FORMAT_ASSOCIATION) {
            return ObjInfo(handle, fname, "", size, isAssociation = true)
        }
        // "20241004T121530" → "20241004-121530"
        val stamp = captured.takeIf { it.length >= 15 && it[8] == 'T' }
            ?.replaceRange(8, 9, "-") ?: ""
        objectSizes[handle] = size
        return ObjInfo(handle, fname, stamp, size, isAssociation = false, protected = protection != 0)
    }
    private var infoFailDetail = ""

    /** 单对象信息行 "handle:stamp:type:fname"（拍摄后增量刷新用），
     *  与 enumerate() 行格式兼容（第 4 段文件名，解析处 limit=4 兼容）。
     *  null = 拉取失败/非文件对象（上层回退全量枚举）。 */
    fun objectInfoLine(handle: Int): String? {
        val info = fetchObjectInfo(handle) ?: return null
        if (info.isAssociation) return null
        val type = if (info.name.endsWith(".NEF", true)) "NEF" else "JPG"
        val stamp = info.stamp.ifEmpty { "00000000-000000" }
        return "$handle:$stamp:$type:${info.name}"
    }

    /** PTP 字符串：u1 字符数 N（含 NUL）+ N×2 字节 UTF-16LE */
    private fun pstr(bb: ByteBuffer): String? = try {
        val n = bb.get().toInt() and 0xFF
        if (n <= 0) "" else {
            val bytes = ByteArray(n * 2)
            bb.get(bytes)
            String(bytes, Charsets.UTF_16LE).trimEnd('\u0000')
        }
    } catch (_: Throwable) {
        null
    }

    private fun parseUint32Array(d: ByteArray): IntArray? {
        if (d.size < 4) return null
        val bb = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val cnt = bb.int
        if (cnt < 0 || cnt > (d.size - 4) / 4) return null
        return IntArray(cnt) { bb.int }
    }
}
