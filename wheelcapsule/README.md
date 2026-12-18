# WheelCapsule · 胶囊滚轮选择器

一个可以直接搬走的 Jetpack Compose 滚轮组件。收起时只显示当前值，按住原地展开为 3 项，
上下滑动跟手换挡，松手吸附并回调。为「塞进可滚动面板里调参」这个场景专门打磨过：
**按住 130ms 才进入调值**，在此之前划走会把整段手势让给父级滚动，不会出现「想滚面板却改了参数」。

抽离自 [ShineMeow](../README.md) 的摄影参数胶囊滚轮，生产环境验证过的行为全部保留：

- 收起 / 展开高度恒定，不推挤调用方布局
- 相邻项渐隐，胶囊圆角裁切不越界
- 每越过一挡触发一次触感反馈
- 长文案按实测宽度自动降字号，单行不换行、不溢出
- 外部值变化（网络回读 / 重置）自动动画跟随
- 写值失败可用 `resetKey` 强制归位
- 禁用态整体压淡且不响应手势
- 读屏收敛为单节点：朗读当前值，提供「上一项 / 下一项」动作
- 空列表显示占位「—」，不会因 `coerceIn(0, -1)` 崩溃

无第三方依赖、无资源文件、无业务代码，只需要 Compose。

---

## 接入方式

### 方式 A：复制单文件（最快，推荐）

把下面这一个文件复制到目标工程，改掉 `package` 行即可：

```
wheelcapsule/src/main/java/com/shinemeow/wheelcapsule/WheelCapsule.kt
```

要求：`androidx.compose.ui`、`androidx.compose.foundation`、`androidx.compose.material3`。
文件内的 `@Preview` 需要 `ui-tooling-preview`（只影响预览，不影响运行）。

### 方式 B：作为源码模块引入

1. 把 `wheelcapsule/` 整个目录复制到目标工程根目录。
2. `settings.gradle.kts` 增加：

```kotlin
include(":wheelcapsule")
```

3. 目标模块的 `build.gradle.kts` 增加：

```kotlin
dependencies {
    implementation(project(":wheelcapsule"))
}
```

4. 按目标工程调整 `wheelcapsule/build.gradle.kts` 里的 `compileSdk` / `minSdk` / 依赖版本
   （默认 `compileSdk 37`、`minSdk 24`、Compose 1.7 基线）。

> 模块的 `build.gradle.kts` 用的是版本目录别名 `libs.plugins.android.library` 与
> `libs.plugins.kotlin.compose`。目标工程若没有这两个别名（或没有 `libs.versions.toml`），
> 把 `plugins {}` 换成工程里已有的写法即可，例如：
>
> ```kotlin
> plugins {
>     id("com.android.library")
>     id("org.jetbrains.kotlin.plugin.compose")
> }
> ```
>
> 依赖是显式版本、不依赖 BOM，目标工程的 Compose 版本更高时会自动升级。

### 方式 C：AAR（本地 / 私有仓库 / JitPack）

本工程已配置 `maven-publish`，发布到本地 Maven：

```bash
./gradlew :wheelcapsule:publishToMavenLocal
```

目标工程：

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenLocal()
        google()
        mavenCentral()
    }
}

// build.gradle.kts
dependencies {
    implementation("com.shinemeow:wheelcapsule:1.0.0")
}
```

要发布到私有 Nexus / Artifactory，在 `wheelcapsule/build.gradle.kts` 的
`publishing { repositories { ... } }` 里补仓库地址即可；JitPack 则直接按 Git tag 构建。

---

## 最简示例

```kotlin
import com.shinemeow.wheelcapsule.WheelCapsule

@Composable
fun IsoPicker() {
    val items = listOf("100", "200", "400", "800", "1600", "3200")
    var selected by remember { mutableIntStateOf(2) }

    WheelCapsule(
        items = items,
        selected = selected,
        onSelect = { selected = it },
        modifier = Modifier.fillMaxWidth(),
    )
}
```

组件是**受控**的：显示以 `selected` 为准，用户确认新挡位时回调 `onSelect`。
`onSelect` 只在新值与当前值不同时触发。

---

## 参数

| 参数 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `items` | `List<String>` | — | 候选文案；为空时显示「—」 |
| `selected` | `Int` | — | 当前下标，越界自动收拢 |
| `onSelect` | `(Int) -> Unit` | — | 确认新挡位回调 |
| `modifier` | `Modifier` | `Modifier` | 作用于最外层 |
| `enabled` | `Boolean` | `true` | `false` = 灰置且不响应手势 |
| `colors` | `WheelCapsuleColors` | Material 主题 | 文字色 / 胶囊底色 |
| `itemHeight` | `Dp` | `20.dp` | 单挡高度 = 相邻项间距 |
| `collapsedHeight` | `Dp` | `46.dp` | 收起时胶囊高度（应 ≤ `itemHeight * 3`） |
| `textHorizontalPadding` | `Dp` | `6.dp` | 自动缩字号的左右安全边距 |
| `centerTextSize` | `TextUnit` | `16.sp` | 中心项字号 |
| `neighborTextSize` | `TextUnit` | `13.sp` | 相邻项字号 |
| `minTextSize` | `TextUnit` | `8.sp` | 自动缩字号下限 |
| `hapticsEnabled` | `Boolean` | `true` | 过挡是否震动 |
| `resetKey` | `Int` | `0` | 递增可强制归位到 `selected` |
| `engageTimeoutMillis` | `Long` | `130` | 按住多久进入调值 |
| `snapAnimationMillis` | `Int` | `150` | 吸附 / 展开动画时长 |
| `a11yPreviousLabel` | `String` | `"上一项"` | 读屏「上一项」动作文案 |
| `a11yNextLabel` | `String` | `"下一项"` | 读屏「下一项」动作文案 |
| `contentDescription` | `String?` | `null` | 读屏焦点名称；`null` 只读当前值 |

`WheelCapsuleDefaults` 里集中放着所有默认值，全局改风格只需改它，或在调用点单独覆盖。

---

## 常用配方

### 自定义配色 / 跟随深色主题

```kotlin
WheelCapsule(
    items = items,
    selected = selected,
    onSelect = { selected = it },
    colors = WheelCapsuleColors(
        contentColor = Color.White,
        containerColor = Color.White.copy(alpha = 0.08f),
    ),
)
```

### 紧凑布局（更小的挡高与字号）

```kotlin
WheelCapsule(
    items = items,
    selected = selected,
    onSelect = { selected = it },
    itemHeight = 18.dp,
    collapsedHeight = 40.dp,
    centerTextSize = 14.sp,
    neighborTextSize = 12.sp,
)
```

### 只读 / 灰置

```kotlin
WheelCapsule(
    items = items,
    selected = selected,
    onSelect = { /* 不会被调用 */ },
    enabled = false,
)
```

### 服务端回读 + 写值失败归位

```kotlin
var selected by remember { mutableIntStateOf(0) }
var failedTick by remember { mutableIntStateOf(0) }

WheelCapsule(
    items = items,
    selected = selected,          // 回读值变化时自动动画跟随
    onSelect = { target ->
        if (!writeToDevice(target)) {
            failedTick++          // 写失败：真值没变，强制把滚轮拉回去
        } else {
            selected = target
        }
    },
    resetKey = failedTick,
)
```

> 不要自己加「松手后回弹到真值」的兜底：写值通常是异步的，松手瞬间真值还没回来，
> 回弹会表现为「先滚回去、写值回来再滚回来」的不跟手。失败请走 `resetKey`。

### 放进竖向滚动容器

组件默认就会处理：按下后 130ms 内累计位移超过 touchSlop 时，整段手势交给父级滚动，
自身完全不消费。若你的父容器需要更长的按住时间，调大 `engageTimeoutMillis` 即可。

---

## 交互与布局约定

- **方向**：上滑 = 序号增大（`position` 增）。若业务语义相反，在 `onSelect` 里做映射即可。
- **高度**：组件自身恒为 `itemHeight * 3`，胶囊在壳内上下对称展开，不会改变外部占位。
- **点击**：轻点不会改值（避免误触），只有按住超过 `engageTimeoutMillis` 后的拖动/松手才写值。
- **触感**：使用 `HapticFeedbackType.TextHandleMove`，跟随系统触感设置。
- **读屏**：自绘的 5 个可见项会被收敛成一个语义节点，朗读 `contentDescription`（可选）+ 当前值，
  并提供 `a11yPreviousLabel` / `a11yNextLabel` 两个自定义动作。
- **性能**：`items` 建议在调用方 `remember`（或来自稳定数据源）。`List` 在 Compose 里是不稳定类型，
  每次重组新建列表会让组件多做一次无效重组；列表实例稳定时组件只在值变化时重组。

## 兼容性

- Android `minSdk 24`（源码复制无此限制，只取决于你工程的 minSdk）
- 宿主 `compileSdk ≥ 35`（AAR 已把 `minCompileSdk` 降到 35；源码模块默认用 37，可自行改小）
- Jetpack Compose 1.7+ / Material 3
- 无资源、无第三方库、无 JNI、无反射，consumer ProGuard 规则为空
