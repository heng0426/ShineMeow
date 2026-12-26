package com.shinemeow.app

object GPhoto2Bridge {
    @Volatile private var libReady = false

    /** assets 解包版本号：每次更换 assets 里的 .so 时 +1，触发重新解包 */
    private const val EXTRACT_VERSION = "2"

    init { System.loadLibrary("gphoto2_jni") }

    /** 首次调用：把 assets/gphoto2 里的 camlib/iolib 解包到 filesDir，并设置路径 */
    @Synchronized
    fun setup(context: android.content.Context) {
        if (libReady) return
        val base = java.io.File(context.filesDir, "gphoto2")
        val marker = java.io.File(context.filesDir, "gphoto2.exver")
        val markerStale = try {
            !marker.exists() || marker.readText().trim() != EXTRACT_VERSION
        } catch (e: Exception) { true }
        if (markerStale) {
            // 版本变化：清空旧解包（曾出现过 0 字节/旧版本残留导致 dlopen 失败）
            base.deleteRecursively()
            marker.delete()
        }
        listOf("camlibs", "iolibs").forEach { sub ->
            val dir = java.io.File(base, sub).apply { mkdirs() }
            context.assets.list("gphoto2/$sub")?.forEach { so ->
                val f = java.io.File(dir, so)
                // 不能只判断 exists：解包中断留下的 0 字节/截断文件会被永久沿用，
                // 导致 libltdl dlopen 报 file not found。空文件必须重新解包。
                if (!f.exists() || f.length() == 0L) {
                    val tmp = java.io.File(dir, "$so.tmp")
                    context.assets.open("gphoto2/$sub/$so").use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (f.exists()) f.delete()
                    if (!tmp.renameTo(f)) {
                        tmp.delete()
                        throw java.io.IOException("解包失败：无法替换 ${f.name}")
                    }
                }
            }
        }
        nativeSetupLibPaths(
            java.io.File(base, "camlibs").absolutePath,
            java.io.File(base, "iolibs").absolutePath
        )
        marker.writeText(EXTRACT_VERSION)
        libReady = true
    }

    external fun nativeSetupLibPaths(camlibs: String, iolibs: String)
    external fun nativeConnect(path: String): Int          // "ptpip:192.168.1.66"
    external fun nativeListFiles(folder: String): String?  // "a.JPG|b.JPG|"
    external fun nativeListFolders(folder: String): String? // 子文件夹 "DCIM|xxx|"
    external fun nativeDownloadFile(folder: String, name: String): ByteArray?
    external fun nativeWaitEvent(timeoutMs: Int): Int   // 应答相机 Probe / 消费事件
    external fun nativePairingProbe(ip: String): Int    // Nikon 配对探针（抓包逆向握手序列）
    external fun nativeExit()

    // ---- 原生传输路径（配对模式，nativePairingProbe 成功后自动建立常驻会话）----
    external fun nativeListNative(): String?            // "句柄:YYYYMMDD-HHMMSS:JPG|..."
    external fun nativeDownloadNative(handle: Int): ByteArray?
    external fun nativePreviewNative(handle: Int, offset: Long, maxLen: Int): ByteArray?   // 对象局部数据（含内嵌缩略图，64 位偏移支持 >=4GB 视频）
    external fun nativeObjectSizeNative(handle: Int): Long                                // 对象总大小（0x9421，字节）
    external fun nativeEventPollNative(): Int           // 消费 0x941c 事件，维持会话健康
    external fun nativeTransferClose()
    external fun nativeProbeCameraInfo(ip: String): String?   // INIT 握手探测相机信息 "型号|序列号"

    // ---- 机内删除 + 存储容量（0x100B / 0x1008 / 0x1005；ZENCHE 未实现的增量功能）----
    external fun nativeDeleteNative(handle: Int): Int          // 0x100B：0x2001=已删除，0x200D=受保护/只读（Z6 II 实测），-1=未连接，-2=传输失败
    external fun nativeObjectProtectedNative(handle: Int): Int // 0x1008 预检：1=受保护，0=未保护，-1=未连接，-2=查询失败
    external fun nativeStorageInfoNative(): String?            // 0x1005："capacity|free|freeImages|label"，失败 NULL

    // ---- 拍照控制（0x100E 快门 / 0x1015 读参 / 0x1016 写参；任务 5）----
    external fun nativeCaptureNative(): Int                    // 0x100E InitiateCapture [0,0]：0x2001=已触发，其他=相机拒绝码，-1=未连接，-2=传输失败
    external fun nativeCapture2Native(af: Int, sdram: Int): Int // 0x9207 尼康 CaptureRecInSdram [af,sdram]：af=0 不对焦直拍、sdram=0 拍进卡；返回码同上
    external fun nativeObjectInfoNative(handle: Int): String?   // 单对象行 "h:stamp:type"（0x1014→0x9434 兜底）；null=失败（上层回退全量枚举）
    external fun nativeStampTableNative(): String?              // 0x9434 时间戳全表 "h:stamp|..."（拍后差集刷新）；null=失败
    external fun nativePollObjectAddedNative(): IntArray?       // 0x90c7 事件轮询 → ObjectAdded(0x4002)/0xC101 句柄数组；null=通道不可用
    external fun nativeGetPropNative(prop: Int): ByteArray?    // 0x1015 GetDevicePropValue：原始 LE 字节（u16=2B / u32=4B），失败 NULL
    external fun nativeSetPropNative(prop: Int, value: ByteArray): Int  // 0x1016 SetDevicePropValue（data-out）：0x2001=OK，其他=相机拒绝码，-1/-2=未连接/传输失败
    external fun nativePropDescNative(prop: Int): ByteArray?            // 0x101B GetDevicePropDesc 原始字节（T2 能力查询）；null=失败

    // ---- 实时取景 / 录像 / 对焦（0x9201/02/03、0x920a/b、0x9204/0x90c1；任务 6）----
    external fun nativeStartLiveViewNative(): Int              // 0x2001=已开启，其他=拒绝码，-1/-2=未连接/传输失败
    external fun nativeEndLiveViewNative(): Int
    external fun nativeLiveViewFrameNative(): ByteArray?       // 0x9203 一帧原始字节（JPEG 截取在 Kotlin 侧）
    external fun nativeLiveViewFrameExNative(): ByteArray?     // 0x9428 GetLiveViewImgEx（R5 优先路径；返回与 0x9203 同构，失败 NULL 由上层回退）
    external fun nativeStartMovieNative(): Int                 // 录像文件保存在相机卡内
    external fun nativeEndMovieNative(): Int
    external fun nativeFocusDriveNative(dir: Int, drive: Int): Int  // 0x9204：dir 1=近/2=远，drive 128/512/1024
    external fun nativeAfDriveNative(): Int                    // 0x90c1 单次 AF
    external fun nativeChangeAfAreaNative(x: Int, y: Int): Int // 0x9205 点按对焦-移动 AF 区域（取景帧像素坐标，仅取景态）
    external fun nativeDeviceReadyNative(): Int                // 0x90c8 设备就绪：0x2001=就绪 / 0x2019=忙

    /** 诊断专用：任意 opcode + 参数走一次完整事务（含 Data-in 阶段）。
     *  返回 `[rc:le16][r:le16][len:le32][data...]`，r 是底层传输返回（0=正常/-3=无 Data 阶段/-6=设备回非 0x2001）。
     *  ⚠️ 业务代码不要调用——只服务于 R8 这类"参数布局未知、必须真机试探"的场景。 */
    external fun nativeRawOpNative(op: Int, params: IntArray): ByteArray?

    /** 诊断专用：任意 opcode + 参数 + **data-out 负载**（如 0x952A UpdateClockData 10 字节）。
     *  返回 `[rc:le32]`；null = 通道不可用。⚠️ 仅 Wi-Fi（C 层 pp_data_out）；
     *  USB 侧暂无 data-out 通用通道，调用方需先判通道。 */
    external fun nativeRawDataOutNative(op: Int, params: IntArray, data: ByteArray): ByteArray?

    /** 诊断专用：取走事件台账（**全部**事件码，不只是 ObjectAdded）。
     *  返回 `[code,param, code,param, …]`（int 成对），取完即清空；null = 通道不可用。
     *  只服务于 `--ez eventprobe`（P2 事件驱动可行性调查）。 */
    external fun nativeEventLogNative(): IntArray?

    /** P2 事件驱动：取走 `0x4006 DevicePropChanged` 收集到的**属性码**（已去重），取完清空。
     *  null = 通道不可用。是否回读由 `MainViewModel.EVENT_PROPS` 白名单决定。 */
    external fun nativePropChangesNative(): IntArray?
}