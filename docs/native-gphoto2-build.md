# 交叉编译 16KB 页对齐 `libgphoto2`（WSL2 指南）

> 仅在需要**升级 `libgphoto2` 版本**、**新增 ABI（如 `armeabi-v7a`）**或**重新编译预编译 `.so`** 时才需执行本文档。日常构建 Android App 直接使用仓库内置的 `app/libs/gphoto2/arm64-v8a/` 与 `app/src/main/assets/gphoto2/`，无需 WSL2。

---

## 1. 为什么必须 16KB 页对齐

Android 15+ 的 16KB 内存页设备与模拟器要求所有 `.so` 的 ELF `LOAD` 段对齐 ≥ `0x4000`（16384）。未携带 `-Wl,-z,max-page-size=16384` 编译出的旧库为 `0x1000`（4096）对齐，运行时 `dlopen` 会直接抛 `UnsatisfiedLinkError` 闪退。

需要对齐的 4 个预编译产物（App 工程 CMake 编译的 `libgphoto2_jni.so` 已由 NDK 自动 16K 对齐）：
- `libgphoto2.so`
- `libgphoto2_port.so`
- `ptp2.so`（camlib，随 assets 解包后 `dlopen`）
- `ptpip.so`（iolib，随 assets 解包后 `dlopen`）

---

## 2. 准备 WSL2 环境与 Linux 版 NDK

在 WSL2（Ubuntu 24.04）中执行：

```bash
sudo apt update
sudo apt install -y build-essential cmake autoconf automake libtool \
                    pkg-config curl unzip xz-utils file git
```

下载 **Linux 版 NDK**（Windows 版 NDK 内是 `.exe`，WSL 中不可用）：

```bash
mkdir -p ~/android && cd ~/android
curl -LO https://dl.google.com/android/repository/android-ndk-r29-linux.zip
unzip -q android-ndk-r29-linux.zip
```

下载并解压 3 个源码包（GitHub / GNU 若较慢可换国内镜像或 Windows 浏览器下载后从 `/mnt/...` 拷入）：

```bash
cd ~/android
curl -LO https://download.gnome.org/sources/libxml2/2.13/libxml2-2.13.6.tar.xz
curl -LO https://ftp.gnu.org/gnu/libtool/libtool-2.4.7.tar.xz
# 备用 TUNA 镜像: https://mirrors.tuna.tsinghua.edu.cn/gnu/libtool/libtool-2.4.7.tar.xz
curl -LO https://github.com/gphoto/libgphoto2/releases/download/v2.5.34/libgphoto2-2.5.34.tar.gz

tar xf libxml2-2.13.6.tar.xz
tar xf libtool-2.4.7.tar.xz
tar xf libgphoto2-2.5.34.tar.gz
```

写入环境变量脚本：

```bash
cat > ~/android/env.sh <<'EOF'
export NDK=~/android/android-ndk-r29
export TOOLCHAIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64
export CC=$TOOLCHAIN/bin/aarch64-linux-android28-clang
export AR=$TOOLCHAIN/bin/llvm-ar
export RANLIB=$TOOLCHAIN/bin/llvm-ranlib
export HOST=aarch64-linux-android
export PREFIX=~/android/gp-arm64
EOF
source ~/android/env.sh
mkdir -p "$PREFIX"
```

> 必须使用 `android-28` 及以上：Android bionic 从 API 28 起才内置 `iconv`，低于 28 会在 `libxml2` / `libgphoto2` 配置阶段报 `Could NOT find Iconv`。

---

## 3. 编译静态依赖（`libxml2` + `libltdl`）

```bash
# 1) libxml2（静态库）
cd ~/android/libxml2-2.13.6
cmake -B build -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 \
  -DCMAKE_INSTALL_PREFIX="$PREFIX" \
  -DBUILD_SHARED_LIBS=OFF \
  -DLIBXML2_WITH_PYTHON=OFF -DLIBXML2_WITH_ZLIB=OFF \
  -DLIBXML2_WITH_LZMA=OFF -DLIBXML2_WITH_HTTP=OFF \
  -DLIBXML2_WITH_TESTS=OFF -DLIBXML2_WITH_PROGRAMS=OFF
cmake --build build -j8 && cmake --install build

# 2) libltdl（静态库，libgphoto2 动态加载 camlib 依赖它）
cd ~/android/libtool-2.4.7
./configure --host="$HOST" --prefix="$PREFIX" --enable-static --disable-shared
make -j8 && make install
```

---

## 4. 编译 `libgphoto2`（关键：16K 对齐链接参数）

```bash
cd ~/android/libgphoto2-2.5.34
PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig" \
CPPFLAGS="-I$PREFIX/include" \
LDFLAGS="-L$PREFIX/lib -Wl,-z,max-page-size=16384" \
./configure \
  --host="$HOST" --prefix="$PREFIX" \
  --with-camlibs=ptp2 \
  --with-ports=ptpip \
  --without-libusb \
  --disable-nls --disable-internal-docs --disable-examples \
  LTDLINCL="-I$PREFIX/include" \
  LIBLTDL="$PREFIX/lib/libltdl.a"

make clean 2>/dev/null || true
make -j8 && make install
```

---

## 5. 验证对齐并拷回仓库

校验 4 个 `.so` 的所有 `LOAD` 段对齐均为 `0x4000`：

```bash
for so in \
  "$PREFIX/lib/libgphoto2.so" \
  "$PREFIX/lib/libgphoto2_port.so" \
  "$PREFIX/lib/libgphoto2/2.5.34/ptp2.so" \
  "$PREFIX/lib/libgphoto2_port/0.12.2/ptpip.so"; do
  echo "=== $so ==="
  "$TOOLCHAIN/bin/llvm-readelf" -l "$so" | grep LOAD
done
```

验证通过后拷入 `ShineMeow` 工程（同时按需更新头文件）：

```bash
REPO=/mnt/e/Code/GitHub/ShineMeow

# JNI 链接主库与头文件
cp "$PREFIX/lib/libgphoto2.so"      "$REPO/app/libs/gphoto2/arm64-v8a/"
cp "$PREFIX/lib/libgphoto2_port.so" "$REPO/app/libs/gphoto2/arm64-v8a/"
cp -r "$PREFIX/include/gphoto2"     "$REPO/app/libs/gphoto2/arm64-v8a/include/"

# 运行时解包 dlopen 的 camlib / iolib
cp "$PREFIX/lib/libgphoto2/2.5.34/ptp2.so"       "$REPO/app/src/main/assets/gphoto2/camlibs/"
cp "$PREFIX/lib/libgphoto2_port/0.12.2/ptpip.so" "$REPO/app/src/main/assets/gphoto2/iolibs/"
```

回到 Windows 侧重新运行 `.\gradlew.bat assembleDebug` 即可打包生效。

---

## 6. 常见问题

| 现象 | 原因与处理 |
| --- | --- |
| `Could NOT find Iconv` | `ANDROID_PLATFORM` 低于 28，或改完平台后未删 `libxml2/build` 缓存目录 |
| `libgphoto2 requires libltdl` | 未完成 `libltdl` 编译，或 `configure` 漏传 `LTDLINCL` / `LIBLTDL` / `CPPFLAGS` / `LDFLAGS`（宿主机 `apt install libltdl-dev` 无效） |
| `llvm-readelf` 仍显示 `0x1000` | `LDFLAGS` 漏了 `-Wl,-z,max-page-size=16384`，或未先执行 `make clean` |
| 运行时 `dlopen` 找不到 camlib | 必须在调用任何 `gp_*` 之前将环境变量 `CAMLIBS` / `IOLIBS` 指向解包目录，且 `app/build.gradle.kts` 保持 `jniLibs.useLegacyPackaging = true` |
