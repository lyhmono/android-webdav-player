# 安卓 WebDAV 音视频播放器

通过 WebDAV 协议连接网盘 / NAS，在安卓上直接流式播放音视频（不下载），并提供文件管理、离线缓存与播放列表。

## 功能

**连接与浏览**
- WebDAV 目录浏览（HTTP/HTTPS，Basic / Digest 认证）与 Room 缓存优先加载
- 自签名证书首次连接展示 SHA-256 指纹，用户确认后保存信任
- 上传、重命名、移动、删除；长按目录批量发现视频并加入播放列表
- 多 WebDAV 账户与加密凭据存储

**播放**
- AndroidX Media3（ExoPlayer）单一、真实可用的播放内核
- 音频、视频、图片播放；视频支持手势亮度/音量/进度调整
- 顺序、循环、随机播放模式，队列排序与当前项定位
- 播放倍速、缓冲策略（快速启动/均衡/抗抖）与解码器回退开关可在设置中调整
- Media3 字幕轨道发现与选择、音频播放页控制和迷你播放条
- 播放请求支持取消；切换播放配置时保留当前进度、播放意图和倍速

**离线与界面**
- 文件菜单下载到本地，下载页可播放或移除离线副本
- 深色/浅色动态 Material 3 媒体界面，手机底部导航、大屏导航栏
- 中文界面；不包含应用锁、投屏或虚构的 libVLC 内核

## 技术栈

Kotlin · Jetpack Compose · Material 3 · Hilt · Room · DataStore · Security-Crypto · AndroidX Media3 · OkHttp · sardine-android · Paging3

## 构建与运行

前置：Android SDK Platform 35、Build Tools 35.0.0、JDK 17。项目自带 Gradle 8.7 wrapper。

```bash
# 运行 JVM 单元测试
./gradlew :app:testDebugUnitTest

# Android 静态检查
./gradlew :app:lintDebug

# 构建 debug APK（Android 7.0 / API 24 及以上）
./gradlew :app:assembleDebug
```

如在无 Android Studio 的环境中构建，设置 `ANDROID_HOME`/`ANDROID_SDK_ROOT` 指向包含 `platforms;android-35` 和 `build-tools;35.0.0` 的 SDK。发布包需要在 `local.properties` 或环境变量中提供签名配置；未配置时只能生成未签名/调试包。

## 验证边界

连接层以绑定服务器的会话处理浏览、播放和下载，配置页单独验证连通性；错误提示按类型区分超时、DNS、拒连、认证、证书与路径问题。底部主页面使用淡入过渡，卡片与播放条增加交互动效。本轮测试、APK 校验值和设备待验收项目见[连接与界面验证记录](docs/connection-ui-validation-20261209.md)；上一轮结果保留在[重构验证记录](docs/refactor-validation.md)。

JVM 单元测试覆盖媒体类型、WebDAV 路径、播放列表、既有进度仓储、缓存键、偏好兼容与播放会话恢复。当前播放入口从头开始；设置调整时保留同一会话的进度，不提供跨重启断点续播。真机播放画面、字幕、网络认证、自签名证书和后台行为仍需在目标 Android 设备上单独验收。
