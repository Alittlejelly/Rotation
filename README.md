# 果冻横屏

Android 平板上用的极简「果冻横屏」工具：**没有桌面图标**，**没有常驻界面**，只有快捷设置里的一个磁贴。

点一下磁贴 → 整个平板固定在它**此刻实际所朝的方向**（正横 / 反横 / 正竖 / 反竖）；再点一下 → 恢复原来的自动旋转。

参考方案https://github.com/WuDi-ZhanShen/RotationControler

## 为什么需要无障碍服务

系统里那个「自动旋转 / 锁定」开关底层是 `Settings.System` 的旋转项。但不少定制系统
（MIUI、部分 ColorOS/OriginOS）会禁止第三方应用写这两项，`Settings.System.canWrite()`
永远拿不到 true。

绕过方式是：无障碍服务可以挂 `TYPE_ACCESSIBILITY_OVERLAY`（2032）类型的窗口，
而这类窗口的 `LayoutParams.screenOrientation` **直接作用到整个显示**上 —— 系统级生效，
不写系统设置、不需要 root、不需要 adb、不需要 `WRITE_SETTINGS`。

所以：

- 应用挂上去的只是一个 **0×0、不可见、不可点击** 的 View，作用仅限携带那个方向值；
- 不读屏幕内容（配置里 `canRetrieveWindowContent=false`，`onAccessibilityEvent` 空实现）；
- 这是唯一需要你手动授权的步骤，一次即可。

> 注意：系统重启后无障碍服务会被系统自动重启并重新挂窗口，不需要你再点一次磁贴。

## 安装

```bash
adb install -r "强横屏-debug.apk"
```

首次打开应用，三步：

1. **开启无障碍服务** — 点按钮，在系统页面里找到「果冻横屏」并打开。
2. **添加磁贴** — 点按钮；没弹面板就下拉状态栏 → 编辑 → 把「果冻横屏」拖进磁贴区。
3. **隐藏桌面图标** — 点按钮，桌面上就不再有它了。

> 想恢复桌面图标：`设置 → 应用 → 果冻横屏 → 启用`，或重装一次。

## 磁贴状态

| 副标题 | 含义 |
| --- | --- |
| 自动旋转 | 未锁定，点击锁到当前物理方向 |
| 已锁定 | 已锁定，点击解除 |
| 请先开启无障碍 | 无障碍服务没开，点了会跳到开关页 |
| 服务启动中，再点一次 | 已启用但服务还没连上，稍等再点 |
| 读不到方向 | 拿不到显示方向（极少见） |

## 行为细节

- **按物理方向锁定**：平板正横放但系统显示竖屏时，点磁贴会读一次重力传感器判断真实朝向，
  锁横屏而不是竖屏。传感器无响应则退回当前屏幕方向。
- **状态可持久**：锁定方向存 SharedPreferences，无障碍服务重启后会自动恢复。

## 构建

```bash
./gradlew assembleDebug      # 调试包，已用工程内 keystore 签名
./gradlew assembleRelease    # 发布包（未签名，需配自己的密钥）
```

- minSdk 24 / targetSdk 37，依赖只有 AndroidX core-ktx。
- 图标由 `python tools/make_icons.py` 生成。
- `keystore/debug.jks` 仅用于本地调试签名，密码 `android`；发布请换成自己的密钥。

## 目录

```
app/src/main/java/com/smalljelly/jellyrotation/
  RotationAccessibilityService.kt  # 核心：0×0 overlay + screenOrientation
  RotationController.kt            # 锁定状态存取、系统设置页入口
  RotationTileService.kt           # 磁贴：点击、状态、物理方向侦测
  MainActivity.kt                  # 一次性设置页：开无障碍 / 加磁贴 / 隐藏图标
```

## 已知限制

- 无障碍服务被系统停用（部分 ROM 会自动关闭后台无障碍）时磁贴失效，重新开启即可。
- 极个别 App 用全屏视频/游戏自己强制方向，无障碍 overlay 一般仍能压住，但不保证；
  遇到具体 App 可再针对性处理。

## 参考项目

方向窗口这套机制（`TYPE_ACCESSIBILITY_OVERLAY` + `LayoutParams.screenOrientation`）
参考了 [WuDi-ZhanShen/RotationControler](https://github.com/WuDi-ZhanShen/RotationControler)。
本工程在它基础上做的取舍：

- 只保留「锁定 / 解除」两态一键切换，不做按应用分别设定方向；
- 用代码构建界面，不依赖布局资源，也不依赖图表库；
- 磁贴图标由设计师提供的 SVG 重新转成 Android vector（描边转填充、圆角用真实 arc）。
