# Android WebDAV 播放器重构与验证记录

验证日期：2026-11-30（Asia/Shanghai）。接续会话：`session-19d389df-5075-4e15-9629-88e9772b600c`。源码基线：`3869b640b293a9bedef5f4d57871f4e1d36d5d88`；交付包含该基线之上的工作区改动。

## 已完成的实现

- 统一 Material 3 界面、青绿配色、明暗主题、卡片与字体层级；窄屏底部导航，600dp 及以上使用导航栏侧轨。服务器、文件浏览、播放列表、下载和设置页保留原有主要入口。
- 播放页增加真实状态驱动的迷你播放器、进度拖动、播放队列、重试与字幕入口；全屏按视频方向适配，画面按比例放入可用区域，并保留无障碍操作入口。
- 播放内核统一为实际可用的 Media3。历史内核偏好归一化为 MEDIA3；提供快速起播、均衡、弱网缓冲三档配置、设备解码器回退开关及默认倍速。回退依赖设备实际注册的解码器。
- [PlaybackSession](../app/src/main/java/com/example/webdavplayer/data/player/PlaybackSession.kt) 统一持有引擎与媒体状态。配置重建延续会话位置、播放意图及适用的倍速；旧引擎回调失效，失败保留 ERROR，清理异常不覆盖原始失败。
- 修复准备过程取消后仍可能启播、连接失败状态不一致、空队列后仍出声、上传输入流所有权、移动目标目录契约和远端图片连接顺序。
- 本地音视频不再读取未初始化的 WebDAV 客户端。远端媒体保存连接成功后的客户端快照，重配置使用该快照。
- 下载入口通过 [ReplacePlaybackQueueUseCase](../app/src/main/java/com/example/webdavplayer/domain/usecase/ReplacePlaybackQueueUseCase.kt) 先替换目标服务器队列，再切换当前服务器；[PlayerViewModel](../app/src/main/java/com/example/webdavplayer/ui/player/PlayerViewModel.kt) 等目标队列可见后统一启播并导航，避免两个入口分别 prepare。
- [调试构建工作流](../.github/workflows/build-debug-apk.yml) 和 [标签发布工作流](../.github/workflows/release-apk.yml) 加入测试与 Lint 门槛，调试工作流保存验证报告。本次没有远端 CI 运行结果。

## 本机验收

最终执行任务：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

本机使用工作区内隔离的 JDK 17、Android SDK 35 / Build Tools 35.0.0、Gradle 8.7 和 ARM64 原生 AAPT2。实际调用额外包含 `--offline --no-daemon --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process`、本地 AAPT2 路径覆盖及显式 Java 信任库。项目使用 AGP 8.3.2；该版本对 compileSdk 35 给出兼容性警告。

最终 Gradle 任务退出码为 0，耗时 6 分 30 秒，63 项任务中 24 项执行、39 项复用。两个只读审查 agent 的结果也已整合。

| 检查 | 结果 | 范围 |
| --- | --- | --- |
| JVM 单元测试 | 21 个测试类，134 项通过，失败/错误/跳过均为 0 | 包括会话重建、错误与清理、状态映射、偏好兼容、取消边界及跨服务器队列选择 |
| 调试 APK | 构建成功 | 包名 `com.example.webdavplayer`，版本 1.1 / versionCode 2 |
| APK 签名 | `apksigner verify` 通过 | Android Debug 证书，APK Signature Scheme v2 |
| APK 元信息 | `aapt2 dump badging` 核对通过 | minSdk 24，targetSdk 35，包含 arm64-v8a、armeabi-v7a、x86、x86_64 |
| Android Lint | 任务通过，0 错误、94 个警告、3 项提示 | 未添加忽略基线；兼容性限制见下文 |
| 差异格式 | `git diff --check` 通过 | 当前工作区差异 |
| 源码一致性 | 141 个源码/构建文件指纹复核一致 | 最终构建期间未修改这些文件；清单随报告归档 |

Lint 报告包含 `ObsoleteLintCustomCheck`：当前 Compose UI 检查库引用了本机 Lint 缺少的 API，导致 10 项 Compose 自定义检查跳过。因而 Lint 成功仅表示实际加载的检查通过错误门槛，不能视为全部 Compose 检查均已执行。完整消息保存在归档的 Lint 报告中。

新增回归覆盖外部失败状态持久化、旧回调隔离、原始异常与清理异常的关系、解析/准备取消后不启播，以及当前服务器为 A 或为空时选择 B 的下载项。测试使用真实队列仓库和假 DAO；未模拟 Android 系统解码器或实际 WebDAV 服务。

## 安装包与证据

- [调试安装包](../../deliverables/android-webdav-player-1.1-20261130/webdav-player-1.1-debug.apk)：23,519,855 字节，约 22.43 MiB，Android 7.0 及以上。
- [完整验证报告归档](../../deliverables/android-webdav-player-1.1-20261130/verification-reports.zip)：含 21 份 JUnit XML、测试 HTML、Lint 报告、结构化回执和源码指纹，共 64 个不重复条目。
- [结构化验证回执](../../deliverables/android-webdav-player-1.1-20261130/verification.json) 与 [APK 校验和](../../deliverables/android-webdav-player-1.1-20261130/SHA256SUMS.txt)。

APK SHA-256：

```text
b6b66980ced94a1a120913610fc416e587a43fe3cc54da7a58e4a3af470b8e2a
```

源码指纹清单 SHA-256：

```text
ff25d62b2136ce9a03a2ae6ad140677d0bdcbbb7536ccc091ca42128c35e2c21
```

## 设备验证边界

本机没有配置 Android 模拟器或 ADB，尚未安装运行或采集真实界面截图。以下需要在设备与真实服务上确认：

1. 实际 WebDAV 的 Basic/Digest 鉴权、HTTP/HTTPS、自签证书选项、上传和移动操作。
2. 已有缓存后结束进程、断网、直接从下载页播放本地音视频；覆盖当前服务器为空及跨服务器选择。
3. 播放中切换缓冲、回退与倍速设置后的位置和状态；浏览其他服务器后再次调整设置。
4. 手机/平板布局、系统大字体、无障碍、全屏旋转、手势、字幕与图片显示效果。
5. 真实媒体兼容性、长时间播放、网络中断恢复及系统后台限制。

当前正常选片从头播放；仅本次会话内的配置重建保留位置，未接回跨进程断点续播。源码与本机测试不能替代上述设备体验或后台持续播放验收。
