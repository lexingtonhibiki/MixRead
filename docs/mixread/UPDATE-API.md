# MixRead Android 公开更新接口文档

MixRead Android 应用内更新器（`io.mixread.app.update.MixReadUpdater`）采用**单分支公开清单优先 + GitHub Releases API 回退**机制，不依赖任何额外的清单分支（如旧版 `update-manifests`）。

---

## 一、接口端点

### 1. 主端点（公开清单，优先）

- **正式版（`official`）**：
  `https://raw.githubusercontent.com/lexingtonhibiki/MixRead/main/docs/update/official.json`
- **路径常量**：`MixReadUpdater.DEFAULT_MANIFEST_BASE_PATH = "main/docs/update"`
- **说明**：
  - `manifestBaseUrl` 为 `https://raw.githubusercontent.com/lexingtonhibiki/MixRead/main/docs/update`。
  - 选择 `beta` / `all` 渠道时，更新器会依次尝试读取同目录下的 `beta.json`（不存在或失败时自动跳过并回退到 GitHub Releases API）。
  - 所有更新清单直接维护在 `main` 分支 `docs/update/` 下，**零额外分支**。

### 2. 回退端点（GitHub Releases API）

当主清单拉取失败、解析失败、或没有匹配当前设备 ABI 的产物时，自动回退至 GitHub Releases API：

- **正式版（`official`）**：
  `https://api.github.com/repos/lexingtonhibiki/MixRead/releases/latest`
- **内测版 / 全部版本（`beta` / `all`）**：
  `https://api.github.com/repos/lexingtonhibiki/MixRead/releases`
  - 请求头携带 `Accept: application/vnd.github+json` 与 `X-GitHub-Api-Version: 2022-11-28`。
  - 仅筛选 `state == "uploaded"` 的 APK 资源（按 `content_type` 或 `.apk` 后缀识别）。
  - 若 Release 附件中包含 `sha256.txt` 或 `*-sha256.txt`，下载后会自动按 `<64位十六进制>  <文件名>` 解析校验值（兼容 `*` 二进制标记）。

---

## 二、清单 JSON Schema

对应 `io.mixread.app.update.UpdateManifest` 与 `UpdateManifestAsset`（使用 `kotlinx.serialization.json`，开启 `ignoreUnknownKeys = true` 以便向后兼容扩展字段）：

```json
{
  "schemaVersion": 1,
  "channel": "official",
  "tagName": "v1.0.5-v2",
  "versionName": "1.0.5-v2",
  "versionCode": 32666,
  "publishedAt": "2026-12-29T12:00:00Z",
  "minAndroidSdk": 26,
  "signingCertSha256": [
    "c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a"
  ],
  "notes": "版本更新说明",
  "assets": [
    {
      "abi": "arm64-v8a",
      "fileName": "MixRead-Android-1.0.5-v2-arm64-v8a.apk",
      "downloadUrl": "https://github.com/lexingtonhibiki/MixRead/releases/download/v1.0.5-v2/MixRead-Android-1.0.5-v2-arm64-v8a.apk",
      "sizeBytes": 7500000,
      "sha256": "<64位小写SHA-256>"
    }
  ]
}
```

### `UpdateManifest` 字段说明

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `schemaVersion` | `Int` | `1` | 清单结构版本号，当前固定为 `1` |
| `channel` | `String` | `"official"` | 发布渠道标识：`official` / `beta` |
| `tagName` | `String` | `""` | 对应 Git / GitHub Release Tag（如 `v1.0.5-v2`） |
| `versionName` | `String` | `""` | 面向用户展示的版本名；为空时回退至 `tagName` |
| `versionCode` | `Long` | `0` | **单调递增版本号（更新判定最高权威）** |
| `publishedAt` | `String` | `""` | ISO-8601 UTC 发布时间（如 `2026-12-29T12:00:00Z`） |
| `minAndroidSdk` | `Int` | `26` | 最低支持的 Android API Level |
| `signingCertSha256` | `List<String>` | `[]` | 允许的签名证书 SHA-256 指纹列表（64 位十六进制，忽略大小写与冒号） |
| `notes` | `String` | `""` | 更新日志正文（应用内弹窗最多预览前 400 字符） |
| `assets` | `List<UpdateManifestAsset>` | `[]` | 可下载的 APK 产物列表 |

### `UpdateManifestAsset` 字段说明

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `abi` | `String` | `""` | 目标架构（如 `arm64-v8a`）；为空或 `universal` 表示通用包 |
| `fileName` | `String` | `""` | APK 文件名（同时用于 `cacheDir/updates/` 缓存与 `sha256.txt` 匹配） |
| `downloadUrl` | `String` | `""` | 原始 HTTPS 下载地址 |
| `sizeBytes` | `Long` | `0` | 精确文件字节数；`> 0` 时下载完成强制比对长度 |
| `sha256` | `String` | `""` | 64 位 SHA-256 校验值；非空且长度合法时下载完成强制校验 |

---

## 三、可选 HTTPS 镜像前缀（`updateMirrorUrl`）

用户可在「设置 → 检查更新」中填写可选镜像前缀（偏好键 `updateMirrorUrl`），默认留空直连 GitHub：

1. **严格校验（`normalizeHttpsMirror`）**：
   - 自动去除首尾空白及末尾 `/`；
   - 仅接受 `scheme` 为 `https`（忽略大小写）且 `host` 非空的 URI；
   - 留空、`http://`、无主机名或非法 URL 一律返回 `null` 并自动忽略（设置页同步提示“仅支持 https:// 前缀，无效值检查时将自动忽略”）。
2. **前缀拼接（`applyMirror`）**：
   - 当镜像前缀有效且目标 URL 尚未以该前缀开头时，拼接为 `<mirrorPrefix>/<originalUrl>`；
   - 同时作用于主清单 URL（`official.json` / `beta.json`）、APK `downloadUrl` 及回退的 `sha256.txt` 校验文件 URL。

---

## 四、ABI 匹配与版本判定规则

### 1. ABI 匹配（以 `arm64-v8a` 为主）

- **主清单匹配（`pickAssetForAbi`）**：按设备 `Build.SUPPORTED_ABIS` 顺序遍历，优先匹配 `asset.abi`（忽略大小写）或 `asset.fileName` 包含对应 ABI（如 `arm64-v8a`）的产物；若均未命中，则回退至 `abi` 为空或 `universal` 的通用包。
- **GitHub Releases 回退匹配**：同样按 `supportedAbis` 顺序在附件文件名中匹配 `arm64-v8a` / `armeabi-v7a`，未命中时选择不含已知 ABI 标识的通用 `.apk`。
- 自 `1.0.5-v2` 开源版起，官方清单仅发布 `arm64-v8a` 产物。

### 2. `versionCode` 单调递增权威（拒绝脆弱字符串比较）

- `isNewerRelease(candidate, currentVersionCode, currentVersionName)` 判定规则：
  - 当 `candidate.versionCode > 0` 时，**仅**以 `candidate.versionCode > currentVersionCode` 作为升级依据，不受 `tagName` / `versionName` 文本格式影响。
  - 仅在回退 GitHub API 且 Release 正文未提供 `versionCode`（`parseVersionCodeHint` 返回 `0`）时，才按数字分段对比 `tagName` 与 `currentVersionName`。
- Release 正文提示格式：支持 `versionCode = 32666` 或 `versionCode: 32666`（忽略大小写），因此发版说明建议始终显式写入当前 `versionCode`。

---

## 五、下载缓存与三重安全校验

下载流式写入应用私有目录 `cacheDir/updates/<safeName>.part`，支持 HTTP `Range: bytes=<len>-` 断点续传与进度回调（超过 7 天的旧 APK 会自动清理）。若最终目标 APK 已缓存且校验通过则直接复用。

在调起 `FileProvider` 系统安装器之前，**强制执行三重校验**：

1. **字节长度校验（`sizeBytes`）**：若清单或 API 给出了 `sizeBytes > 0`，实际文件长度必须与其完全一致，否则删除并报错。
2. **哈希完整性校验（`SHA-256`）**：若存在 64 位 `expectedSha256`（或通过 `sha256.txt` / `*-sha256.txt` 获取），流式计算本地 APK 的 SHA-256，不匹配立即删除并拦截。
3. **包信息与签名校验（`GET_SIGNING_CERTIFICATES`）**：
   - 包名必须等于 `io.mixread.reader`；
   - APK `longVersionCode` 必须严格大于当前已安装 `BuildConfig.VERSION_CODE`，阻止降级覆盖；
   - 若清单 `signingCertSha256` 非空，APK 证书指纹集合必须与清单有交集；
   - 通过 `AppSigningInspector` 使用 API 28+ `GET_SIGNING_CERTIFICATES`（含轮换历史 `signingCertificateHistory`；API 26–27 回退 `GET_SIGNATURES`）核验 APK 证书与当前已安装证书一致，官方永久 RSA-4096 证书公钥 SHA-256 指纹固定为：
     ```text
     c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a
     ```
   - 若证书不一致，返回 `SignatureMismatch` 并明确提示用户原因；同签名覆盖升级**绝不**弹窗要求导出备份 ZIP。

---

## 六、发布清单维护清单（零额外分支）

每次发布新版本时按以下顺序操作，仅提交到 `main` 分支：

1. 在 `app/build.gradle.kts` 递增 `projectVersionName` 与 `versionCode`（保持单调递增）。
2. 构建并校验永久 RSA-4096 签名的 `arm64-v8a` Release APK（`:app:verifyReleaseSigningFingerprint` 必须通过）。
3. 计算并记录产物精确指标：
   - 文件字节数（`sizeBytes`）
   - 64 位小写 SHA-256（`sha256`）
   - UTC 发布时间（`publishedAt`）
4. 创建对应 GitHub Release（Tag 如 `v1.0.5-v2`），上传 APK 与 `sha256.txt`，并在正文保留 `versionCode = <N>` 供回退 API 解析。
5. 直接在 `main` 分支更新 `docs/update/official.json` 中的 `tagName`、`versionName`、`versionCode`、`publishedAt`、`notes` 与 `assets[0]` 的 `fileName`、`downloadUrl`、`sizeBytes`、`sha256`（确认 `signingCertSha256` 仍包含 `c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a`）。
6. 运行 `:app:testDebugUnitTest` 验证 `MixReadUpdaterTest` 对真实 `docs/update/official.json` 的反序列化与规则断言通过后推送 `main`。
