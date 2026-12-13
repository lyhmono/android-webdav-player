# 发布签名与证书连续性

标签发布使用维护者已经保管的 release 密钥。工作流不生成或轮换密钥，不允许缺失配置时回退到 debug APK。每次构建前核对所选证书，上传前再用 Android build-tools 的 `apksigner verify --print-certs` 核对 APK 实际签名；不匹配即终止。

## GitHub Actions 配置

在仓库 Actions secrets 中配置以下字段；不要把值写入仓库、日志或 issue。

| Secret | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 维护者现有 keystore 文件的 Base64 内容 |
| `KEYSTORE_STORE_PASSWORD` | keystore 密码 |
| `KEYSTORE_KEY_ALIAS` | 既有签名私钥条目的 alias，必须明确填写 |
| `KEYSTORE_KEY_PASSWORD` | 该条目的密码，必须明确填写，即使与 keystore 密码相同 |
| `KEYSTORE_EXPECTED_SHA256` | 由可信来源确认的签名证书 SHA-256，64 位十六进制，可带冒号 |

预期指纹应从可信的既有分发 APK 或离线签名记录核实，不能在每次构建时从本次输入密钥自动计算后当作“预期值”。上传到 Actions 的现有 keystore 与锁定指纹必须由维护者事先核对。工作流将导入材料写到 runner 的独占临时目录，权限受 `umask 077` 限制；临时材料不上传为 artifact。

配置缺失、Base64 无法解码、alias/密码无效、证书不匹配、最终 APK 签名验证失败或 APK 数量不为 1，都会在创建 Release 前失败。工作流仅上传 `app/build/outputs/apk/release/*.apk`，执行单元测试及 release lint，不上传 debug APK。

现有旧版可能使用 debug 证书；新的受控 release 证书如果与用户已经安装的 APK 不同，Android 不允许原位更新。受控签名不能修复已分发的证书不连续问题。维护者必须先核对历史 APK 的签名，再决定是否能使用同一既有密钥继续发布；本次优化不生成替代密钥，也不执行发布或设备升级。

## 本地构建配置

可以在仓库根的 `local.properties` 配置以下键（文件不提交）：

```properties
# 路径相对于仓库根目录，不是 app 子目录。
keystore.file=keystore/release.keystore
keystore.storePassword=<existing-store-password>
keystore.keyAlias=<existing-key-alias>
keystore.keyPassword=<existing-key-password>
keystore.expectedSha256=<trusted-certificate-sha256>
```

也可使用 `KEYSTORE_FILE`、`KEYSTORE_STORE_PASSWORD`、`KEYSTORE_KEY_ALIAS`、`KEYSTORE_KEY_PASSWORD` 和 `KEYSTORE_EXPECTED_SHA256` 环境变量。对应的本地属性存在时优先使用本地属性。请通过受控环境注入密码，避免在命令行参数或 shell 历史中放入密码。

Debug 构建不要求 release 密钥。任何普通 release 构建在 `preReleaseBuild` 前执行 `validateReleaseSigning`：要求四项签名配置完整、文件存在、alias 为密钥条目、证书指纹等于可信预期；任务失败不会自动替换密钥或改用 debug 签名。未授权读取真实密钥时，只做源码核查，不执行此任务。

## 验收边界

此变更提供签名连续性门禁，不代表本次已读取、验证或使用真实维护者密钥。尚需由维护者在受控 CI 中验证：完整配置可以生成受预期证书签名的 APK；逐项缺失 secret、错误密码、错误指纹均失败；使用同证书历史 APK 完成设备升级且保留数据。发布和设备操作应单独执行并保留证据。

POSIX wrapper 保留原始参数边界，JVM 选项的引号解析沿用 Gradle 8.7 官方模板；`JAVA_OPTS`/`GRADLE_OPTS` 不是 shell 代码，不支持内嵌换行或不配对引号。Windows wrapper 沿用同版官方模板：设置 `JAVA_HOME` 时校验其路径，未设置时尝试 PATH 中的 `java.exe`，缺失时明确失败。Windows 实际执行仍需 Windows runner 验收。
