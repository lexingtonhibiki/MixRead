import Foundation

// MARK: - Official Update Manifest Schema (docs/update/official.json)

/// Single downloadable release asset entry inside `docs/update/official.json`.
public struct UpdateManifestAsset: Equatable, Hashable, Codable, Sendable {
    public let abi: String
    public let fileName: String
    public let downloadUrl: String
    public let sizeBytes: Int64
    public let sha256: String

    public init(
        abi: String = "",
        fileName: String = "",
        downloadUrl: String = "",
        sizeBytes: Int64 = 0,
        sha256: String = ""
    ) {
        self.abi = abi
        self.fileName = fileName
        self.downloadUrl = downloadUrl
        self.sizeBytes = max(0, sizeBytes)
        self.sha256 = sha256
    }

    private enum CodingKeys: String, CodingKey {
        case abi, fileName, downloadUrl, sizeBytes, sha256
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        self.abi = try container.decodeIfPresent(String.self, forKey: .abi) ?? ""
        self.fileName = try container.decodeIfPresent(String.self, forKey: .fileName) ?? ""
        self.downloadUrl = try container.decodeIfPresent(String.self, forKey: .downloadUrl) ?? ""
        self.sizeBytes = max(0, try container.decodeIfPresent(Int64.self, forKey: .sizeBytes) ?? 0)
        self.sha256 = try container.decodeIfPresent(String.self, forKey: .sha256) ?? ""
    }
}

/// Official MixRead update manifest matching `docs/update/official.json` 1:1.
public struct UpdateManifest: Equatable, Hashable, Codable, Sendable {
    public let schemaVersion: Int
    public let channel: String
    public let tagName: String
    public let versionName: String
    public let versionCode: Int64
    public let publishedAt: String
    public let minAndroidSdk: Int
    public let signingCertSha256: [String]
    public let notes: String
    public let assets: [UpdateManifestAsset]

    public init(
        schemaVersion: Int = 1,
        channel: String = "official",
        tagName: String = "",
        versionName: String = "",
        versionCode: Int64 = 0,
        publishedAt: String = "",
        minAndroidSdk: Int = 26,
        signingCertSha256: [String] = [],
        notes: String = "",
        assets: [UpdateManifestAsset] = []
    ) {
        self.schemaVersion = schemaVersion
        self.channel = channel
        self.tagName = tagName
        self.versionName = versionName
        self.versionCode = versionCode
        self.publishedAt = publishedAt
        self.minAndroidSdk = minAndroidSdk
        self.signingCertSha256 = signingCertSha256
        self.notes = notes
        self.assets = assets
    }

    private enum CodingKeys: String, CodingKey {
        case schemaVersion
        case channel
        case tagName
        case versionName
        case versionCode
        case publishedAt
        case minAndroidSdk
        case signingCertSha256
        case notes
        case assets
    }

    public init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        self.schemaVersion = try container.decodeIfPresent(Int.self, forKey: .schemaVersion) ?? 1
        self.channel = try container.decodeIfPresent(String.self, forKey: .channel) ?? "official"
        self.tagName = try container.decodeIfPresent(String.self, forKey: .tagName) ?? ""
        self.versionName = try container.decodeIfPresent(String.self, forKey: .versionName) ?? ""
        self.versionCode = try container.decodeIfPresent(Int64.self, forKey: .versionCode) ?? 0
        self.publishedAt = try container.decodeIfPresent(String.self, forKey: .publishedAt) ?? ""
        self.minAndroidSdk = try container.decodeIfPresent(Int.self, forKey: .minAndroidSdk) ?? 26
        self.signingCertSha256 = try container.decodeIfPresent([String].self, forKey: .signingCertSha256) ?? []
        self.notes = try container.decodeIfPresent(String.self, forKey: .notes) ?? ""
        self.assets = try container.decodeIfPresent([UpdateManifestAsset].self, forKey: .assets) ?? []
    }

    /// Preferred user-facing version label (falls back to `tagName` when `versionName` is blank).
    public var displayVersionName: String {
        let trimmed = versionName.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? tagName : trimmed
    }
}

/// Outcome of a one-tap official feed update check.
public enum UpdateCheckStatus: Equatable, Sendable {
    case updateAvailable(UpdateManifest)
    case upToDate(currentVersionCode: Int64, latestManifest: UpdateManifest)
    case failed(String)
}

/// One-tap official release checker & release-notes helper matching `docs/update/official.json`
/// and `MixReadUpdater.kt` (zero manual URL entry box!).
public enum AppUpdateChecker {
    public static let officialManifestUrl: String =
        "https://raw.githubusercontent.com/lexingtonhibiki/MixRead/main/docs/update/official.json"

    public static let releasesPageUrl: String =
        "https://github.com/lexingtonhibiki/MixRead/releases"

    /// Decodes an `UpdateManifest` from JSON `Data` (ignoring unknown forward-compat fields).
    public static func decodeManifest(from data: Data) throws -> UpdateManifest {
        try JSONDecoder().decode(UpdateManifest.self, from: data)
    }

    /// Decodes an `UpdateManifest` from a UTF-8 JSON string.
    public static func decodeManifest(from jsonString: String) throws -> UpdateManifest {
        try decodeManifest(from: Data(jsonString.utf8))
    }

    /// Monotonic `versionCode` authority check (strictly rejects equal versions and downgrades).
    public static func isNewerVersion(
        candidateVersionCode: Int64,
        currentVersionCode: Int64
    ) -> Bool {
        candidateVersionCode > 0 && candidateVersionCode > currentVersionCode
    }

    /// Compares a decoded `UpdateManifest` against the currently installed version.
    ///
    /// Rules aligned with `MixReadUpdater.isNewerRelease`:
    /// - When `candidate.versionCode > 0`, `versionCode` is the sole authority
    ///   (`candidate.versionCode > currentVersionCode`), strictly preventing downgrades.
    /// - Only when `candidate.versionCode <= 0` does it fall back to numeric segment comparison
    ///   between `candidate.displayVersionName` and `currentVersionName`.
    public static func isNewerVersion(
        candidate: UpdateManifest,
        currentVersionCode: Int64,
        currentVersionName: String = ""
    ) -> Bool {
        if candidate.versionCode > 0 {
            return candidate.versionCode > currentVersionCode
        }
        let remoteLabel = candidate.displayVersionName.trimmingCharacters(in: .whitespacesAndNewlines)
        let localLabel = currentVersionName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !remoteLabel.isEmpty, !localLabel.isEmpty else { return false }
        return compareVersionStrings(remoteLabel, localLabel) > 0
    }

    /// Numeric segment comparison for fallback version strings (e.g. `"v1.1.4-v3"` vs `"1.0.5-v2"`).
    public static func compareVersionStrings(_ remote: String, _ local: String) -> Int {
        let remoteNums = extractNumericSegments(remote)
        let localNums = extractNumericSegments(local)
        let count = max(remoteNums.count, localNums.count)
        for idx in 0..<count {
            let r = idx < remoteNums.count ? remoteNums[idx] : 0
            let l = idx < localNums.count ? localNums[idx] : 0
            if r != l {
                return r > l ? 1 : -1
            }
        }
        return 0
    }

    /// Deterministic POSIX-formatted human-readable byte size (e.g., `"6.51 MB"`).
    public static func formatByteSize(_ bytes: Int64) -> String {
        guard bytes > 0 else { return "0 B" }
        let posix = Locale(identifier: "en_US_POSIX")
        let kb: Double = 1024.0
        let mb: Double = 1024.0 * 1024.0
        let gb: Double = 1024.0 * 1024.0 * 1024.0
        let value = Double(bytes)

        if bytes < 1024 {
            return "\(bytes) B"
        }
        if value < mb {
            return String(format: "%.1f KB", locale: posix, value / kb)
        }
        if value < gb {
            return String(format: "%.2f MB", locale: posix, value / mb)
        }
        return String(format: "%.2f GB", locale: posix, value / gb)
    }

    /// Produces a clean bounded release-notes summary (default max 400 characters).
    public static func summarizeReleaseNotes(_ notes: String, maxChars: Int = 400) -> String {
        let normalized = notes
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !normalized.isEmpty else {
            return "暂无更新说明。"
        }
        let safeMax = max(16, maxChars)
        if normalized.count <= safeMax {
            return normalized
        }
        return String(normalized.prefix(safeMax - 1)).trimmingCharacters(in: .whitespacesAndNewlines) + "…"
    }

    /// Splits release notes into concise bullet highlights for the in-app update sheet.
    public static func releaseNotesBullets(_ notes: String, maxItems: Int = 6) -> [String] {
        let normalized = notes
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !normalized.isEmpty, maxItems > 0 else { return [] }

        let rawLines = normalized.components(separatedBy: "\n")
        var segments: [String] = []
        for rawLine in rawLines {
            let trimmed = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { continue }
            let stripped = stripLeadingBullet(trimmed)
            if rawLines.count == 1 && stripped.contains("；") {
                let parts = stripped
                    .components(separatedBy: "；")
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty }
                segments.append(contentsOf: parts)
            } else if !stripped.isEmpty {
                segments.append(stripped)
            }
        }
        return Array(segments.prefix(maxItems))
    }

    /// Performs a one-tap check strictly against MixRead's official manifest endpoint
    /// (`officialManifestUrl`), never requiring any manual URL box and never throwing.
    public static func checkOfficialFeed(
        currentVersionCode: Int64,
        currentVersionName: String = "",
        transport: any AiHttpTransport = URLSessionAiHttpTransport()
    ) async -> UpdateCheckStatus {
        guard let url = URL(string: officialManifestUrl) else {
            return .failed("官方更新地址无效。")
        }
        let request = AiHttpRequest(
            url: url,
            method: "GET",
            headers: [
                "Accept": "application/json",
                "User-Agent": "MixRead/3.3 (iOS UpdateChecker)",
            ],
            timeoutSeconds: 15.0
        )

        let response: AiHttpResponse
        do {
            response = try await transport.execute(request)
        } catch {
            return .failed("无法连接官方更新清单，请检查网络后重试。")
        }

        guard (200...299).contains(response.statusCode) else {
            return .failed("官方更新清单返回 HTTP \(response.statusCode)。")
        }

        let manifest: UpdateManifest
        do {
            manifest = try decodeManifest(from: response.body)
        } catch {
            return .failed("官方更新清单解析失败。")
        }

        if isNewerVersion(
            candidate: manifest,
            currentVersionCode: currentVersionCode,
            currentVersionName: currentVersionName
        ) {
            return .updateAvailable(manifest)
        }
        return .upToDate(currentVersionCode: currentVersionCode, latestManifest: manifest)
    }

    private static func extractNumericSegments(_ text: String) -> [Int] {
        guard let regex = try? NSRegularExpression(pattern: #"\d+"#, options: []) else {
            return []
        }
        let nsText = text as NSString
        let matches = regex.matches(
            in: text,
            options: [],
            range: NSRange(location: 0, length: nsText.length)
        )
        return matches.compactMap { Int(nsText.substring(with: $0.range)) }
    }

    private static func stripLeadingBullet(_ line: String) -> String {
        var working = line
        for prefix in ["- ", "* ", "• ", "· "] {
            if working.hasPrefix(prefix) {
                working = String(working.dropFirst(prefix.count))
                break
            }
        }
        return working.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
