# 连接错误与界面动效修复验证记录

日期：2026-12-09（Asia/Shanghai）。源码基线：`2eaf831`；本记录描述该基线之上的连接与界面修改。[重构验证记录](refactor-validation.md) 保留上一轮结果，本轮以当前源码重新执行完整测试与构建。

## 已确认的源码问题与修改

旧客户端在配置或证书信任集合变化、客户端缓存未命中时，会先执行 `PROPFIND Depth:0`，随后目录浏览等操作再发送真正的请求。配置与信任集合相同且缓存命中时，原来已经会跳过探测。因此，重复探测发生于这些未命中场景，不能概括为每次操作都请求两次。现在 `connect(config)` 返回绑定配置的 `WebDavSession`，只建立或复用本地客户端；设置页通过独立的 `verify(config)` 发起真实连通性检查。

旧探测在捕获异常后，只要 `lastSeenCert` 非空就将失败改写为证书异常。成功的 TLS 握手同样会记录证书，因此握手后的 HTTP 错误或读取超时也可能被误报。现在按异常类型和 HTTP 状态码分类，区分超时、DNS 失败、拒连、认证/权限、证书、路径不存在与服务器协议错误。超时阶段仅在底层异常消息可辨认时细分，无法辨认时按读取超时处理。

浏览、下载、音视频和图片请求持有各自服务器会话，减少旧全局客户端/配置被并发切换而串用的风险。普通连接/读取/写入限额仍为 30/60/60 秒；媒体客户端读取限额为 180 秒。普通请求限额并非本轮提高，不对长媒体请求添加短的整体超时。

自签信任只匹配当前握手的叶证书指纹，并检查有效期。并发握手的信任依据必须是调用内局部证书信息，不能使用共享的“最近一次证书”；新增定序并发测试覆盖该边界。下载输入流使用 `use` 关闭，在复制循环检查取消，并先写临时文件后替换；上传使用临时文件，避免整文件常驻 ByteArray。

## 界面修改

- 底栏四个主页面之间使用原地淡入/微缩放；详情进入与返回保留滑动，并统一减速曲线。
- 迷你播放条增加显隐、按压与阴影动画；播放进度读取下沉到状态文字和进度组件，避免高频进度更新使整条容器重新组合。
- 列表卡片增加按压缩放、阴影及选中颜色过渡；列表与空态淡入，播放控制栏增加显隐动画。沿用项目现有 `animateItemPlacement()`，本轮未升级 Compose 依赖。
- 保留青绿主色与品牌中性色；Android 12 及以上的辅助色从壁纸动态方案获取，保证动态取色实际生效。
- 浏览页与服务器表单使用可重试/关闭的内联错误卡片；服务器表单支持滚动。

<!-- FINAL_VERIFICATION -->

## 本轮最终验证

最终构建于 2026-12-09 在本仓库执行（源码基线 `2eaf831` 之上，Java 17、Android SDK 35，任务 `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug`，offline、no-daemon）。Gradle 退出码 0 且输出 `BUILD SUCCESSFUL`；构建前后 147 个输入文件哈希一致，产物对应当前工作区源码。

- JVM 单元测试：**23 个测试类、160 项、0 失败、0 错误、0 跳过**。包含 16 项错误映射测试与 8 项自签信任回归测试；后者在修复前有 3 项失败（并发握手可能借用其他叶证书指纹、空链复用旧证书），修复后全部通过，失败现场保留在 `reviews/android-webdav-player-20261209/tls-regression-before-fix.*`。
- Lint：**0 Error、94 Warning、3 Information**。10 项 Compose 自定义检查因 lint 库 API 不兼容被跳过（`ObsoleteLintCustomCheck`），因此不能表述为完整静态覆盖。
- APK：`webdav-player-1.1-debug.apk`，24006706 字节，SHA-256 `74729d00abc9e22ff1c9f0059fcdaf4c1925f0ec729f808c31eac3b06a89099b`；包名 `com.example.webdavplayer`，versionName 1.1 / versionCode 2，minSdk 24，targetSdk 35；debug 签名校验通过，签名证书 SHA-256 `8dba24bb8a2b37b21bc858e5ab08c7e2d1a7cfdf56ab2c3bfb72e9b954b9e23e`。
- 构建证据：`reviews/android-webdav-player-20261209/navigation-final/`（build-inputs.json、build-result.json、final-build.log、artifact-details.json、apk-signature.txt、apk-badging.txt）。导航细节修正之前的同源成功构建另存于 `reviews/android-webdav-player-20261209/successful-build-before-navigation-adjustment.zip`。

## 验证边界与待实测项目

尚未获取用户服务器信息、实际故障日志或 Android 设备运行证据，无法证明用户遇到的真实超时由哪项原因触发，也不能据此宣称该服务器连接已经恢复。当前结论是代码缺陷及候选修复有本机验证支持。

设备与服务器验收仍需覆盖：实际 Basic/Digest 认证、HTTP/HTTPS、自签证书确认、错误地址/密码/路径、断网与弱网、跨服务器浏览后继续播放、长时间流媒体及下载、手机/平板布局、大字体和无障碍。动画自然度、实际帧率与卡顿改善尚未实测。

保留的基线限制：自签模式的 hostname verifier 较宽松；凭据存储初始化/降级及证书确认重试流程仍需单独修复；同一文件的并发下载与文件替换失败场景未完成验收。下载的 rename 失败回退为复制，因此不能保证所有路径均为原子替换。上述限制未计作本轮已经修复的结果。

本轮本地源码提交 `5a794e3` 已通过 PR #17 合并到远端 `main`（合并提交 `2b626eb`），远端已包含全部修改。CI 工作流中的 Android SDK 安装步骤同步修复（`854565d`）：原 `android-actions/setup-android@v3` 在 runner 上执行已下线的 `sdkmanager tools` 导致失败，现改为直接使用 runner 预装 SDK。远端 `main` 的 push CI 已通过，本地 `main` 与远端一致。
