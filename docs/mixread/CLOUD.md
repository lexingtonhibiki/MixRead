# MixRead Android 云端开发与构建指南

> **历史文档说明**：以下内容记录的是早期 `0.6.0-r14` 预览检查点的构建指南。当前公开开源的 MixRead v2（MIT 协议、4 模块净室架构、永久 RSA-4096 签名与公开更新清单）请参见 [V2-REWRITE-CHECKPOINT.md](V2-REWRITE-CHECKPOINT.md)、[UPDATE-API.md](UPDATE-API.md) 与 [THIRD-PARTY-NOTICES.md](../../THIRD-PARTY-NOTICES.md)。

当前（历史）检查点为 **`0.6.0-r14`**（`versionCode = 32649`，Tag: `r14-preview`，`applicationId = io.mixread.reader`）。Android 工程、Gradle Wrapper 与单元测试位于仓库根目录；当前仓库采用 **MIT 许可证**（见 [LICENSE](../../LICENSE) 与 [THIRD-PARTY-NOTICES.md](../../THIRD-PARTY-NOTICES.md)）。

> 详细架构根因、真机前后实测数据（OPD2407 与 OnePlus PMS110）、数据兼容契约与避坑清单见 **[R14-CHECKPOINT.md](R14-CHECKPOINT.md)**。

## 所需工具链

- **JDK 21**（推荐 Eclipse Temurin 21）
- **Android SDK**，需安装以下组件：
  - `platforms;android-37.1`（`compileSdk = 37`, `compileSdkMinor = 1`，Compose 1.13.0-beta01 AAR 元数据硬性要求，`android-37.0` 会被 `checkAarMetadata` 拒绝）
  - `build-tools;37.0.0`（含 `apksigner`、`aapt2`、`dexdump`）
  - `platform-tools`（`adb`）
- **Python 3**（用于打包校验脚本）与 **GitHub CLI (`gh`)**（用于下载 Release 或推送检查点）

### Windows 跨盘构建约束

如果 `GRADLE_USER_HOME`（缓存目录）与 Android 仓库位于不同盘符（例如代码在 `E:` 而 Gradle 缓存在 `D:`），Glide 的 KSP 处理器会触发跨盘相对路径失败。接力机器上请尽量：

- 将仓库克隆和 `GRADLE_USER_HOME` 放在**同一盘符**（例如都放在 `<DevTools>` 所在盘符），或通过构建镜像同步到同盘目录。
- 设置环境变量 `JAVA_HOME`、`ANDROID_HOME`（及 `ANDROID_SDK_ROOT`）与 `GRADLE_USER_HOME` 指向对应目录。

## 构建、测试与校验命令

### Linux / macOS

```bash
# 架构护栏 + 全量单元测试
./gradlew :app:verifyConfigArchitecture :app:testAppDebugUnitTest

# Debug APK（关闭 ABI 拆分生成通用包）
./gradlew :app:assembleAppDebug -PenableAbiSplits=false

# 签名 R8 Release APK（推荐：30.41 MB / 4 DEX，启用 minify & shrinkResources）
./gradlew :app:assembleAppRelease -PenableAbiSplits=false \
  -PRELEASE_STORE_FILE=/path/to/your.keystore \
  -PRELEASE_STORE_PASSWORD=*** \
  -PRELEASE_KEY_ALIAS=*** \
  -PRELEASE_KEY_PASSWORD=***
```

### Windows PowerShell

```powershell
# 架构护栏 + 全量单元测试
.\gradlew.bat :app:verifyConfigArchitecture :app:testAppDebugUnitTest

# Debug APK
.\gradlew.bat :app:assembleAppDebug -PenableAbiSplits=false

# 签名 R8 Release APK
.\gradlew.bat :app:assembleAppRelease -PenableAbiSplits=false `
  "-PRELEASE_STORE_FILE=C:\path\to\your.keystore" `
  "-PRELEASE_STORE_PASSWORD=***" `
  "-PRELEASE_KEY_ALIAS=***" `
  "-PRELEASE_KEY_PASSWORD=***"
```

- **版本号说明**：不传 `COMMIT_NUMBER` / `APP_VERSION_NAME` 时，默认 `versionCode = 32649`、`versionName = 0.6.0-r14`。若通过 CI 覆盖版本号，请保持 `app/build.gradle.kts` 中 `projectVersionName` 为严格 `X.Y.Z` 格式（兼容 `package-android.py` 校验）。
- **单测隔离**：`app/build.gradle.kts` 配置了 `forkEvery = 1` / `maxParallelForks = 1`（隔离 Robolectric Compose Looper）；日常迭代可用 `--tests <PackageOrClassFilter>` 精准跑相关测试，合流/发版前跑全量 `:app:testAppDebugUnitTest`。
- **Release 端到端启动埋点**：`ReaderFirstFrame` 默认仅在 Debug 输出日志，避免干扰正式体验。真机压测 R8 Release 时可按需开启：

```bash
adb shell setprop log.tag.ReaderFirstFrame INFO
adb shell cmd package compile -m verify -f io.mixread.reader        # 对照未编译态
adb shell cmd package compile -m speed-profile -f io.mixread.reader # 对照安装后常用态
```

## 签名与外发内测说明

- **切勿将任何 `.jks` / `.keystore` 或密码提交到 Git 仓库**。
- R13（`r13-preview`）与 R14（`r14-preview`）预览包共用的公开证书 SHA-256 指纹为：`3a74a0a37c2c97d6e06d31ee6e1b9d15dfd897edec038104a65bd727383c03a7`（`CN=Android Debug`）。
- **对外内测建议**：面向外部内测用户发包前，建议在仓库外单独生成并妥善备份**正式/内测专用 Keystore**（不同签名的包覆盖旧预览包时需先本地备份后重装；一旦确定内测签名请长期沿用以便后续无损覆盖升级）。
- 本仓库不内置 CI 工作流；若需 CI，请在 GitHub Settings 中按需配置与保管签名 Secret。

## 检查点与参考资料

- [R14 重构检查点、真机数据与接力清单](R14-CHECKPOINT.md)
- [Android 使用说明](ANDROID-USE.md)
- [词包结构与扩展说明](ANDROID-WORDPACKS.md)
- [MixRead v2 重构检查点与永久签名](V2-REWRITE-CHECKPOINT.md)
- [公开更新 API 规范](UPDATE-API.md)
- [第三方许可与资产声明](../../THIRD-PARTY-NOTICES.md)
