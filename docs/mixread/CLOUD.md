# MixRead 云端开发、构建与质量门禁指南

> **文档许可协议**：CC BY-SA 4.0（详见 [../LICENSE-DOCS](../LICENSE-DOCS)）  
> **源代码许可协议**：**Mozilla Public License 2.0（`MPL-2.0`）**（详见 [../../LICENSE](../../LICENSE)，MixRead v3 已由早期 v2 MIT 草案正式升级为 `MPL-2.0`；第三方依赖见 [THIRD-PARTY-NOTICES.md](../../THIRD-PARTY-NOTICES.md)）  
> **架构总览**：[V3-FORMAL-ARCHITECTURE.md](V3-FORMAL-ARCHITECTURE.md) · [FSRS-MEMORY-MODEL.md](FSRS-MEMORY-MODEL.md) · [UPDATE-API.md](UPDATE-API.md)

---

## 一、MixRead v3.3 多端构建与验证总览

MixRead v3.3（`1.1.4-v3` / `versionCode = 32674`）包含 4 个可独立验证的子系统，本地或云端 CI 均应按以下门禁执行：

### 1. 所需工具链

- **Lean 4.16.0**（`elan` + `leanprover/lean4:v4.16.0`，用于 `formal/MixReadSpec/`，零 Mathlib 依赖）
- **JDK 21**（推荐 Eclipse Temurin 21）
- **Android SDK**，需安装以下组件：
  - `platforms;android-37.1`（`compileSdk = 37`, `compileSdkMinor = 1`，Compose `1.13.0-beta01` AAR 元数据硬性要求，`android-37.0` 会被 `checkAarMetadata` 拒绝）
  - `build-tools;37.0.0`（含 `apksigner`、`aapt2`、`dexdump`）
  - `platform-tools`（`adb`）
- **Node.js 20+ / npm**（用于 `extensions/mixread-browser/` MV3 浏览器扩展的 `tsc` / `vitest` / `esbuild`）
- **Python 3**（用于词包确定性构建与校验 `tools/build-vertical-packs.py`）与 **GitHub CLI (`gh`)**（用于下载/发布 Release）
- **macOS 15+ & Xcode 16+ & XcodeGen**（仅 iOS `ios/MixReadApp/` 验证；Windows/Linux 宿主不支持 `swift test` / `xcodebuild`）

### 2. v3 统一验证命令

#### Lean 4.16.0 形式化证明（12 模块 · 47 条核心定理 · 零 `sorryAx`）

```bash
cd formal/MixReadSpec
lake clean
lake build
lake env lean MixReadSpec.lean
```

#### Android 4 模块（`:core-mixread` / `:core-source` / `:core-reader` / `:app`）

```powershell
# Windows PowerShell（Linux/macOS 请使用 ./gradlew）
.\gradlew.bat :core-mixread:test :core-source:testDebugUnitTest :core-reader:testDebugUnitTest :app:testDebugUnitTest

# 垂直词包质量、零冲突与确定性 GZIP 校验
python tools/build-vertical-packs.py --check-only

# 正式签名 Release APK（永久密钥库与 signing.properties 严禁入库）
.\gradlew.bat :app:assembleRelease :app:verifyReleaseSigningFingerprint `
  -PenableAbiSplits=true `
  "-PmixreadSigningProps=E:/DevTools/Signing/signing.properties"
```

#### MV3 浏览器扩展（`extensions/mixread-browser/`）

```bash
cd extensions/mixread-browser
npm ci
npm run typecheck
npm test
npm run build
```

#### iOS SwiftUI + SwiftPM（GitHub Actions `macos-15` CI 与 macOS 本机）

仓库已内置 [`.github/workflows/ios-ci.yml`](../../.github/workflows/ios-ci.yml)，在 `main` / `v3-formal` 分支的 `push`、`pull_request` 及手动 `workflow_dispatch` 时，自动于 **`macos-15`** 运行以下 SwiftPM 核心校验（超时 10 分钟，工作目录 `ios/MixReadApp`）：

```bash
swift --version
swift build
swift test --verbose
swift build -c release
```

如需在 macOS 15+ 本机验证完整 iOS App 工程（需安装 Xcode 16+ 与 XcodeGen）：

```bash
cd ios/MixReadApp
swift test --verbose
xcodegen generate
xcodebuild build \
  -project MixReadApp.xcodeproj \
  -scheme MixReadApp \
  -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO
```

### 3. Windows 跨盘构建约束

如果 `GRADLE_USER_HOME`（缓存目录）与 Android 仓库位于不同盘符（例如代码在 `E:` 而 Gradle 缓存在 `D:`），部分 KSP 处理器可能触发跨盘相对路径问题。接力机器上请尽量：

- 将仓库克隆和 `GRADLE_USER_HOME` 放在**同一盘符**（例如都放在 `<DevTools>` 所在盘符），或通过构建镜像同步到同盘目录。
- 设置环境变量 `JAVA_HOME`、`ANDROID_HOME`（及 `ANDROID_SDK_ROOT`）与 `GRADLE_USER_HOME` 指向对应目录。

---

## 二、CI 与打包门禁：数据与软件分离原则（Data vs. Software Separation Principle）

在编写或审查 MixRead 的单元测试、打包脚本及 CI 门禁时，必须严格遵守**数据与软件分离原则**：

1. **词库文件（`.json.gz`）属于语言数据，而非软件二进制膨胀**：
   - 当前内置 `10,082` 个离线词条 ID；严禁在 Gradle 单测、Python 构建脚本或 CI 门禁中对词库总压缩体积施加 **`<= 200 KB`**（或垂直词包 `<= 35 KB`）等人为字节数硬帽。
   - 体积优化门禁应当关注**软件代码层**（保持 4 模块零循环架构、零臃肿 UI/遥测 SDK、扩展零 React/Vue 运行时），而非牺牲词汇覆盖与释义品质。
2. **词库数据必须通过的 5 项刚性正确性与安全门禁**：
   - **真实阅读效果与信噪比**：高频实用，中文触发词避免误拆复合词或成语；
   - **释义与美式 IPA 准确度**：100% 有效非空 `source`/`target`/`meaning`/`pos`/`reading`（`/…/`）与合法 `tier ∈ 1..6`；
   - **全局零 ID 冲突**：跨 `CuratedWords` 与全部内置/垂直词包保持 `0` 冲突，严格守护 267 个历史核心 ID 不可变契约；
   - **确定性 GZIP 封装**：规范 GZIP 魔数头（`1f 8b`）与固定时间戳以保障可重现构建；
   - **有界防炸弹解压安全**：全部 `.json.gz` 资产必须通过 **`MixReadGzipUtils.decompressBounded`** 解压校验，从源头拦截 zip-bomb 内存耗尽攻击。

---

## 三、签名、`1.1.4-v3`（`32674`）发版流程与安全规范

### 1. 签名安全约束

- **切勿将任何 `.jks` / `.keystore`、`signing.properties` 或密码提交到 Git 仓库**。
- MixRead 正式版 Android APK 统一使用永久 RSA-4096 证书签名，其公开 SHA-256 指纹为：
  `c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a`
- 执行 `:app:verifyReleaseSigningFingerprint` 可自动调用 `apksigner` 校验产出 APK 证书指纹与永久指纹完全一致；若本地测试无正式密钥，仅可显式传入 `-PallowEphemeralSigning=true`（严禁外发官方渠道）。

### 2. `1.1.4-v3`（`versionCode = 32674`）正式发布与 `official.json` 单 ABI 发布流

1. **版本递增**：在 `app/build.gradle.kts` 更新 `projectVersionName = "1.1.4-v3"` 与单调递增 `versionCode = 32674`。
2. **全量门禁**：确认 `formal/MixReadSpec` 12 模块 47 定理零 `sorryAx`、Android 4 模块全部单元测试通过、词包零冲突校验通过。
3. **单 ABI `arm64-v8a` 签名打包与验签**：
   ```powershell
   .\gradlew.bat :app:assembleRelease :app:verifyReleaseSigningFingerprint `
     -PenableAbiSplits=true `
     "-PmixreadSigningProps=E:/DevTools/Signing/signing.properties"
   ```
   仅提取 **`arm64-v8a`** 正式签名 APK，计算精确 `sizeBytes` 与 64 位小写 `sha256`（并生成 `sha256.txt`）。
4. **更新单一公开清单 `docs/update/official.json`（仅 `main` 分支，零额外分支）**：
   - 将 `tagName`（`v1.1.4-v3`）、`versionName`（`1.1.4-v3`）、`versionCode`（`32674`）、`publishedAt`、`notes` 及单条 **`arm64-v8a`** `assets[0]`（`fileName`、`downloadUrl`、`sizeBytes`、`sha256`）写入 `docs/update/official.json`，保留永久证书指纹 `c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a`。
   - 运行 `:app:testDebugUnitTest` 确认 `MixReadUpdaterTest` 对真实 `docs/update/official.json` 的反序列化与单调 `versionCode` 校验通过后再提交推送。
5. **轻量标签铁律（配合 `pre-push` 钩子，严禁 `git tag -a`）**：
   - 发版打标**必须使用轻量标签（lightweight tag）**，**严禁使用附注标签 `git tag -a`**（附注标签创建独立 tag 对象，与仓库 `pre-push` 安全校验钩子存在冲突，会触发推送拦截或校验异常）：
     ```bash
     git tag v1.1.4-v3
     git push origin main v1.1.4-v3
     ```
   - 推送后使用 `gh release create v1.1.4-v3` 上传单 ABI `arm64-v8a` APK 与 `sha256.txt`，并在 Release 正文显式保留 `versionCode = 32674` 供回退 API 解析。
6. **云端 iOS CI 复核**：推送 `main` / `v3-formal` 后确认 GitHub Actions **iOS SwiftPM CI**（`.github/workflows/ios-ci.yml`，`macos-15`）绿灯通过。

公开更新清单字段规范与发版校验清单详见 [UPDATE-API.md](UPDATE-API.md)。

---

## 四、历史检查点归档说明（已由 v3 取代）

> 以下记录仅供查阅早期历史演进轨迹：
> - **v2 净室重构基线**（曾使用早期 MIT 草案，现已在 v3 正式由 **`MPL-2.0`** 取代）：参见 [V2-REWRITE-CHECKPOINT.md](V2-REWRITE-CHECKPOINT.md)。
> - **早期 `0.6.0-r14` 预览检查点**（`versionCode = 32649`，Tag: `r14-preview`，预览调试签名 SHA-256 `3a74a0a37c2c97d6e06d31ee6e1b9d15dfd897edec038104a65bd727383c03a7`，旧单模块 `:app:assembleAppRelease` 命令已随 v2 净室四模块重构废弃）：参见 [R14-CHECKPOINT.md](R14-CHECKPOINT.md) 与 [R15-CHECKPOINT.md](R15-CHECKPOINT.md)。

### 真机启动性能对比埋点（按需调试）

`ReaderFirstFrame` 默认仅在 Debug 输出日志，避免干扰正式体验。真机压测 R8 Release 时可按需开启：

```bash
adb shell setprop log.tag.ReaderFirstFrame INFO
adb shell cmd package compile -m verify -f io.mixread.reader        # 对照未编译态
adb shell cmd package compile -m speed-profile -f io.mixread.reader # 对照安装后常用态
```

## 参考资料

- [v3.3 形式化架构规范与 47 定理追踪表](V3-FORMAL-ARCHITECTURE.md)
- [FSRS-5 记忆调度与有限休眠模型](FSRS-MEMORY-MODEL.md)
- [Android 使用说明](ANDROID-USE.md)
- [词包结构与扩展说明](ANDROID-WORDPACKS.md)
- [公开更新 API 规范](UPDATE-API.md)
- [v2 重构检查点（历史归档）](V2-REWRITE-CHECKPOINT.md)
- [R14 重构检查点（历史归档）](R14-CHECKPOINT.md)
- [第三方许可与资产声明](../../THIRD-PARTY-NOTICES.md)
