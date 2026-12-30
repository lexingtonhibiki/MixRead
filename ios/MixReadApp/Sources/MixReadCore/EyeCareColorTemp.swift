import Foundation

/// Pure blackbody color-temperature model (`6500K` neutral D65 -> `2700K` warm amber)
/// aligned 1:1 with Android `EyeCareColorTemp.kt`.
///
/// Design invariants:
/// - `6500K` yields exact identity gains `(1.0, 1.0, 1.0)`.
/// - Multiplicative channel scaling guarantees OLED true black `(0, 0, 0)` remains `(0, 0, 0)`
///   at EVERY Kelvin value without washing out contrast or touching system brightness.
/// - Effective Kelvin `<= 3500K` engages late-night quiet mode (auto-TTS muted, explicit tap plays).
public enum EyeCareColorTemp {
    public static let minKelvin: Int = 2700
    public static let maxKelvin: Int = 6500
    public static let nightQuietThresholdKelvin: Int = 3500

    public enum Preset: Int, CaseIterable, Identifiable, Codable, Sendable {
        case standard = 6500
        case soft = 5000
        case warmPaper = 4000
        case night = 3000

        public var id: Int { rawValue }
        public var kelvin: Int { rawValue }

        public var label: String {
            switch self {
            case .standard: return "标准"
            case .soft: return "柔和"
            case .warmPaper: return "暖纸"
            case .night: return "夜读"
            }
        }
    }

    public struct RgbGains: Equatable, Sendable {
        public let r: Double
        public let g: Double
        public let b: Double

        public init(r: Double, g: Double, b: Double) {
            self.r = r
            self.g = g
            self.b = b
        }

        public static let identity = RgbGains(r: 1.0, g: 1.0, b: 1.0)
    }

    private static let d65Reference: (r: Double, g: Double, b: Double) = rawTannerHellandRgb(Double(maxKelvin))

    public static func clampKelvin(_ kelvin: Int) -> Int {
        min(maxKelvin, max(minKelvin, kelvin))
    }

    public static func isIdentityKelvin(_ kelvin: Int) -> Bool {
        clampKelvin(kelvin) >= maxKelvin
    }

    public static func isNightQuiet(kelvin: Int) -> Bool {
        clampKelvin(kelvin) <= nightQuietThresholdKelvin
    }

    /// Normalized sRGB multiplicative gains `(1.0, g(K), b(K))` anchored to D65 = `6500K`.
    /// Strictly monotonically decreasing in `g` and `b` from `6500K` down to `2700K`.
    public static func rgbGains(forKelvin kelvin: Int) -> RgbGains {
        let clamped = clampKelvin(kelvin)
        if clamped >= maxKelvin {
            return .identity
        }
        let raw = rawTannerHellandRgb(Double(clamped))
        let g = min(1.0, max(0.0, raw.g / d65Reference.g))
        let b = min(1.0, max(0.0, raw.b / d65Reference.b))
        return RgbGains(r: 1.0, g: g, b: b)
    }

    /// Pure multiplicative pixel simulation proving `#000000` stays `#000000` at every Kelvin.
    public static func applyMultiply(
        rgb: (r: Double, g: Double, b: Double),
        kelvin: Int
    ) -> (r: Double, g: Double, b: Double) {
        let gains = rgbGains(forKelvin: kelvin)
        return (
            r: min(1.0, max(0.0, rgb.r * gains.r)),
            g: min(1.0, max(0.0, rgb.g * gains.g)),
            b: min(1.0, max(0.0, rgb.b * gains.b))
        )
    }

    private static func rawTannerHellandRgb(_ kelvin: Double) -> (r: Double, g: Double, b: Double) {
        let t = kelvin / 100.0
        let r: Double
        if t <= 66.0 {
            r = 255.0
        } else {
            r = min(255.0, max(0.0, 329.698727446 * pow(t - 60.0, -0.1332047592)))
        }

        let g: Double
        if t <= 66.0 {
            g = min(255.0, max(0.0, 99.4708025861 * log(t) - 161.1195681661))
        } else {
            g = min(255.0, max(0.0, 288.1221695283 * pow(t - 60.0, -0.0755148492)))
        }

        let b: Double
        if t >= 66.0 {
            b = 255.0
        } else if t <= 19.0 {
            b = 0.0
        } else {
            b = min(255.0, max(0.0, 138.5177312231 * log(t - 10.0) - 305.0447927307))
        }

        return (r, g, b)
    }
}

/// Luminance-aware direct alpha policy for understated inline ruby hints
/// matching Android `MixReadHintStylePolicy.kt` (no double-multiplication!).
public struct HintStyle: Equatable, Sendable {
    public let stage: Int
    public let isDarkBackground: Bool
    public let showHint: Bool
    public let hintAlpha: Double
    public let underlineAlpha: Double
}

public enum HintStylePolicy {
    public static let lightStage0Alpha: Double = 0.62
    public static let lightStage1Alpha: Double = 0.42
    public static let lightUnderlineAlpha: Double = 0.30

    public static let darkStage0Alpha: Double = 0.76
    public static let darkStage1Alpha: Double = 0.55
    public static let darkUnderlineAlpha: Double = 0.42

    /// Resolves direct foreground alphas per familiarity stage (`0 = 初见`, `1 = 眼熟`, `2+ = 裸读`).
    public static func resolve(stage: Int, isDarkBackground: Bool, hintsEnabled: Bool = true) -> HintStyle {
        let safeStage = max(0, stage)
        if safeStage >= 2 || !hintsEnabled {
            return HintStyle(
                stage: safeStage,
                isDarkBackground: isDarkBackground,
                showHint: false,
                hintAlpha: 0.0,
                underlineAlpha: 0.0
            )
        }
        let hintAlpha: Double
        if safeStage == 0 {
            hintAlpha = isDarkBackground ? darkStage0Alpha : lightStage0Alpha
        } else {
            hintAlpha = isDarkBackground ? darkStage1Alpha : lightStage1Alpha
        }
        let underlineAlpha = isDarkBackground ? darkUnderlineAlpha : lightUnderlineAlpha
        return HintStyle(
            stage: safeStage,
            isDarkBackground: isDarkBackground,
            showHint: true,
            hintAlpha: hintAlpha,
            underlineAlpha: underlineAlpha
        )
    }
}
