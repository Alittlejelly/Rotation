# 果冻横屏

Android 平板上用的工具：**让所有 App 都服从系统当前的方向**。日常只用快捷设置里的一个磁贴。

- 开关关着：什么都不做。
- 开关开着 + 系统**锁了方向**：不管上层 App 在 manifest 里写了什么，全部压到那个方向（横屏锁定 → 所有 App 都是横的）。
- 开关开着 + 系统**没锁方向**（自动旋转）：屏幕自由旋转，写死竖屏的 App 也跟着转。

方向本身始终由系统决定 —— 本应用从不写 `Settings.System` 的旋转项，也不改你的锁定状态。

## 两套执行方式

| 方案 | 做法 | 前提 | 特点 |
| --- | --- | --- | --- |
| Root（推荐） | `wm fixed-to-user-rotation enabled/disabled` + `wm set-ignore-orientation-request` | root，授权一次 su | 彻底，能压住写死竖屏的 App |
| 无障碍 | 挂全屏透明的 `TYPE_ACCESSIBILITY_OVERLAY` 窗口，`screenOrientation` 取系统锁定值 | 开一次无障碍 | 免 root |

设置页的「执行方式」可以选**自动 / Root / 无障碍**：自动 = 有 root 就用 root，没有就退回无障碍。
Root 在锁定途中失败（su 被拒、命令不生效）时自动退回无障碍，不会出现「点了没反应」。

### Root 方案到底做了什么

只在两个状态之间切换，两条都是 WindowManager 的**运行时标志**，不落盘、不写设置：

| 系统状态 | 下发的命令 |
| --- | --- |
| 锁了方向（`accelerometer_rotation = 0`） | `wm fixed-to-user-rotation enabled` + `wm set-ignore-orientation-request true` |
| 自动旋转（`accelerometer_rotation = 1`） | `wm fixed-to-user-rotation disabled` + `wm set-ignore-orientation-request reset` |

要点：

- **`fixed-to-user-rotation` 才是压住写死竖屏 App 的那条**；只开 `set-ignore-orientation-request`
  时 App 只会被 letterbox，画面还是竖的（实测 Android 17 / HyperOS）。
- 但 `fixed-to-user-rotation` 一旦启用，传感器就失效，所以系统放开锁定时必须切回 `disabled`。
- 切回用的是 `disabled` 而不是 `default`：这台 ROM 上 `default` 会落回配置默认值，撤不掉硬锁。
- **绝不下发 `wm user-rotation lock/free`**：那条会反过来写 `Settings.System`，
  和在系统里按的旋转锁定开关抢同一份设置，表现就是「按了没反应」。

因为两条标志是静态的，需要一个监听器在系统锁定状态变化时重新下发 ——
`RotationWatchService`（前台服务，`ContentObserver` 盯 `accelerometer_rotation` / `user_rotation`）。
代价是一条常驻通知（通道为最低重要级别，不响不亮不弹）。开机后由 `BootReceiver` 补一次同步。

> 无障碍方案自带同样的 `ContentObserver`，所以切到无障碍时这个前台服务会被停掉。

### 无障碍方案

定制系统（MIUI / HyperOS 等）禁止第三方应用写旋转设置，`Settings.System.canWrite()` 永远拿不到 true。
绕法是无障碍服务可以挂 `TYPE_ACCESSIBILITY_OVERLAY`（2032）窗口，这类窗口的
`LayoutParams.screenOrientation` 直接作用到整个显示上 —— 系统级生效，不写设置、不需要 root。

- 窗口必须**全屏**：现代 WindowManager 做方向裁决时只采纳全屏窗口的 `screenOrientation`，0×0 窗口会被忽略；
- 窗口透明、不可点、不可聚焦，唯一作用是携带方向值；
- 不读屏幕内容（`canRetrieveWindowContent=false`），`onAccessibilityEvent` 只用于窗口自愈。

## 安装与首次使用

```bash
adb install -r app-release.apk
```

1. 打开应用，选**执行方式**（默认自动）。
2. 有 root 的机器点一下「Root 权限」授权一次（首次会弹 Magisk 授权框，探测最多等 20 秒）；
   没有 root 就开启无障碍服务。
3. 「添加磁贴」把磁贴拖进快捷设置。
4. 可选：「隐藏桌面图标」。想恢复就去 `设置 → 应用 → 果冻横屏 → 启用`，或重装一次。
5. 建议允许后台运行，否则 HyperOS 可能杀掉监听服务。

## 磁贴状态

| 副标题 | 含义 |
| --- | --- |
| 强制横屏中 / 强制竖屏中 | 开关开着，系统锁了方向，正在压下所有 App |
| 跟随自动旋转 | 开关开着，系统没锁方向，屏幕自由旋转 |
| 已关闭 | 总开关关着 |
| 当前 App 仍是竖屏 | 开关开着、系统也锁了方向，但当前 App 没压住 |
| 请先开启无障碍 / 请先开启无障碍或 Root | 没有可用的执行方式 |
| Root 授权失败 | su 被拒 |

## 界面

设置页全部使用 [NexioUI](https://github.com/HaoZai000/NexioUI) + [SoftGlass](https://github.com/HaoZai000/SoftGlass)：

- 顶部是 `ProgressiveBlurTopBar` + `CollapsibleTopAppBar`（渐进模糊 + 大标题折叠），
  内容层 `layerBackdrop` 供玻璃采样；
- 页面底色用灰（`background` 覆盖成 `#F1F2F4`，卡片走 `surfaceContainer` 的白），
  否则 NexioUI 默认 `background` 是纯白、看不出卡片边界；
- 「执行方式」是一个玻璃下拉（`OptionDropdownMenu` + `menuDropdownColors()`），
  与 NexioSchedule 的 `OverlayDropdownMenu` 同一套处理：BasicComponent 行 + 触发区实测尺寸原位长开，
  展开期间触发区整体置透明、收起态文案画在面板里，所以不会出现重影；支持按住上下滑动连续切换，
  预见式返回也能跟手回缩；
- 窗口主题必须 `NoActionBar`，否则 `Theme.DeviceDefault` 自带的 ActionBar 会和顶栏叠成两条。
- 页脚是「检测更新」按钮（`FlatTextButton`）+ 一行版本说明：点一次请求 GitHub 的
  `releases/latest`，比 `versionName`；查到新版本时按钮就地变成「打开下载页」，
  直接落到 Release 页面，不额外弹一层。`/latest` 会跳过 draft 与 prerelease，预发布版不会误报。

## 构建

```bash
./gradlew assembleDebug      # 调试包
./gradlew assembleRelease    # 发布包（用 keystore/debug.jks 签名，可直接安装）
```

版本与约束：

- AGP 9.4.1 / Gradle 9.6.0，**minSdk 33**（SoftGlass / NexioUI 的渐进模糊依赖 RuntimeShader，Android 13 起才有）
  / targetSdk 37 / compileSdk 37。
- UI 库跟着上游走：**NexioUI 0.1.5**（源码，`third_party/NexioUI`）/ **SoftGlass 0.1.6**（JitPack）。
  两者要成对升：0.1.5 的 NexioUI 就是按 SoftGlass 0.1.6 的实时采样接口写的。
- **Kotlin 2.5.0**：NexioUI 是拿更新的 Kotlin 编的，类元数据比 AGP 9 内置的 2.2.10 新。
  根工程 `build.gradle.kts` 里 `buildscript { classpath(libs.kotlin.gradle.plugin) }` 把 KGP 顶到 2.5.0；
  app 里因此**不能**再写 `id("org.jetbrains.kotlin.android")`（AGP 9 会直接报错）。
- **release 不要设 `optimization.packageScope`**：会出过 `java.lang.IllegalAccessError: Class rb extended by class ... is inaccessible`
  （R8 把 `kotlin.**` 当独立作用域，父类被裁成包内可见，跨作用域继承直接崩）。发布前跑一遍检查脚本：

  ```bash
  powershell -NoProfile -ExecutionPolicy Bypass -File tools\check_r8_access.ps1 ^
      -Apk app\build\outputs\apk\release\app-release.apk
  ```

  输出 `RESULT: OK` 且退出码 0 才发。
- 签名密钥在 `keystore/`，**整个目录不入库**（见 `.gitignore`）。口令与别名写在
  `keystore/keystore.properties`，**不写进 `build.gradle.kts`**（那个会提交）：

  ```properties
  storeFile=keystore/jellyRotation
  storePassword=……
  keyAlias=jellyrotaion
  keyPassword=……
  ```

  debug 与 release 用同一把密钥，两者可以互相覆盖安装。`keystore.properties` 不存在时
  debug 回退到 AGP 默认调试签名、release 产出未签名包（构建照样跑通）。
  换签名后旧包不能覆盖安装，需要先 `adb uninstall`。

## 目录

```
app/src/main/java/com/smalljelly/jellyrotation/
  RotationController.kt            # 状态机：执行方式选择、开关、同步、wm 下发
  RootShell.kt                     # su 执行层：探测、命令、读写 settings（带轮询超时）
  RotationWatchService.kt          # root 方案的监听前台服务（系统旋转锁定变化 → 重新下发）
  BootReceiver.kt                  # 开机后补一次同步
  RotationAccessibilityService.kt  # 无障碍方案：全屏透明方向窗口 + ContentObserver
  RotationTileService.kt           # 磁贴：点击、状态、副标题
  MainActivity.kt                  # 设置页宿主：状态刷新、动作分发、主题
  SettingsScreen.kt                # NexioUI 写的设置页界面
  NexioTopBar.kt                   # 折叠顶栏 + 渐进模糊 + 内容让位（抄自 batterydata）
  MenuDropdownColors.kt            # 玻璃下拉的配色
  ResMappings.kt                   # 方向/执行方式 → 字符串资源
  UpdateChecker.kt                 # 「检测更新」：GitHub Releases 比对（HttpURLConnection + org.json）
```

## 已知限制

- Root 方案依赖常驻前台服务，HyperOS 可能在不允许后台运行时把它杀掉；
  回不到前台时状态会停在旧值，重新打开应用会自动补一次同步。
- 无障碍服务被系统停用（部分 ROM 会自动关闭后台无障碍）时，无障碍方案失效。
- 极个别 App 用全屏视频/游戏自己强制方向，无障碍 overlay 一般仍能压住，但不保证。

## 参考项目

- 方向窗口这套机制（`TYPE_ACCESSIBILITY_OVERLAY` + `LayoutParams.screenOrientation`）
  参考 [WuDi-ZhanShen/RotationControler](https://github.com/WuDi-ZhanShen/RotationControler)。
- 折叠顶栏 / 玻璃下拉的写法参考 [HaoZai000/batterydata](https://github.com/HaoZai000)。
