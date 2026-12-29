import java.io.FileInputStream
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.internal.os.OperatingSystem
import org.gradle.work.DisableCachingByDefault

@DisableCachingByDefault(because = "Verifies packaged APK certificate fingerprint directly")
abstract class VerifyReleaseSigningFingerprintTask : DefaultTask() {

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val apkDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apksignerExecutable: RegularFileProperty

    @get:Input
    abstract val expectedSha256: Property<String>

    @get:Input
    abstract val allowEphemeralSigning: Property<Boolean>

    @TaskAction
    fun verify() {
        val dir = apkDir.get().asFile
        val apks = dir.listFiles { file -> file.isFile && file.extension == "apk" }
            ?.sortedBy { it.name }
            .orEmpty()
        if (apks.isEmpty()) {
            throw GradleException(
                "No release APKs found in ${dir.absolutePath}. Run :app:assembleRelease first."
            )
        }

        val expected = expectedSha256.get().lowercase().replace(":", "").trim()
        val apksigner = apksignerExecutable.get().asFile
        if (!apksigner.isFile) {
            throw GradleException("apksigner not found at ${apksigner.absolutePath}")
        }
        val shaRegex = Regex(
            """(?:V\d+(?:\.\d+)?\s+Signer|Signer\s+#\d+):?\s+certificate SHA-256 digest:\s*([0-9a-fA-F:]+)""",
            RegexOption.IGNORE_CASE,
        )

        for (apk in apks) {
            val process = ProcessBuilder(
                apksigner.absolutePath,
                "verify",
                "--print-certs",
                apk.absolutePath,
            )
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val exitCode = process.waitFor()
            if (exitCode != 0) {
                throw GradleException(
                    "apksigner verify failed for ${apk.name} (exit=$exitCode):\n$output"
                )
            }
            val digests = shaRegex.findAll(output)
                .map { it.groupValues[1].lowercase().replace(":", "").trim() }
                .distinct()
                .toList()
            if (digests.isEmpty()) {
                throw GradleException(
                    "Could not extract SHA-256 signer digest for ${apk.name}:\n$output"
                )
            }
            val mismatched = digests.filter { it != expected }
            if (mismatched.isNotEmpty()) {
                val actualSummary = digests.joinToString(", ")
                if (allowEphemeralSigning.get()) {
                    logger.warn(
                        "[EPHEMERAL_SIGNING] ${apk.name} cert SHA-256 ($actualSummary) differs from " +
                            "official fingerprint ($expected). DO NOT publish to official channels."
                    )
                } else {
                    throw GradleException(
                        "Release signing fingerprint mismatch for ${apk.name}!\n" +
                            "  expected: $expected\n" +
                            "  actual:   $actualSummary\n" +
                            "Provide official E:/DevTools/Signing/signing.properties " +
                            "(or pass -PallowEphemeralSigning=true for non-official local tests only)."
                    )
                }
            } else {
                logger.lifecycle("Verified release signing SHA-256 for ${apk.name}: ${digests.single()}")
            }
        }
    }
}

plugins {
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.room)
    alias(libs.plugins.ksp)
}

// Public certificate SHA-256 fingerprint of MixRead's permanent RSA-4096 release key.
// Safe to commit (public digest only; keystore & passwords live outside Git).
val expectedReleaseCertSha256 =
    "c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a"

val projectVersionName = "1.0.5"
val enableAbiSplits = providers.gradleProperty("enableAbiSplits")
    .map(String::toBoolean)
    .getOrElse(true)
val isEphemeralSigningAllowed = providers.gradleProperty("allowEphemeralSigning")
    .map(String::toBoolean)
    .getOrElse(false)

val defaultSigningPropsPath = "E:/DevTools/Signing/signing.properties"
val signingPropsPath = providers.gradleProperty("mixreadSigningProps")
    .getOrElse(defaultSigningPropsPath)
val signingPropsFile = file(signingPropsPath)

val releaseSigningProps = Properties().apply {
    if (signingPropsFile.isFile) {
        FileInputStream(signingPropsFile).use(::load)
    }
}

val releaseStoreFilePath = releaseSigningProps.getProperty("storeFile")?.trim().orEmpty()
val releaseStorePassword = releaseSigningProps.getProperty("storePassword")?.trim().orEmpty()
val releaseKeyAlias = releaseSigningProps.getProperty("keyAlias")?.trim().orEmpty()
val releaseKeyPassword = releaseSigningProps.getProperty("keyPassword")?.trim().orEmpty()
val releaseStoreFile = releaseStoreFilePath.takeIf { it.isNotEmpty() }?.let(::file)

val hasReleaseSigning = signingPropsFile.isFile &&
    releaseStoreFile != null &&
    releaseStoreFile.isFile &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

android {
    // Compose 1.13.0-beta01 AAR metadata requires compileSdk >= 37.1.
    compileSdk = 37
    compileSdkMinor = 1
    namespace = "io.mixread.app"

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    defaultConfig {
        applicationId = "io.mixread.reader"
        minSdk = 26
        targetSdk = 37
        versionCode = 32666
        versionName = "$projectVersionName-v2"

        buildConfigField("String", "RELEASE_CERT_SHA256", "\"$expectedReleaseCertSha256\"")
        buildConfigField("boolean", "EPHEMERAL_SIGNING_ALLOWED", "$isEphemeralSigningAllowed")
        buildConfigField("String", "GITHUB_REPO", "\"lexingtonhibiki/MixRead\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        getByName("release") {
            signingConfig = when {
                hasReleaseSigning -> signingConfigs.getByName("release")
                isEphemeralSigningAllowed -> signingConfigs.getByName("debug")
                else -> null
            }
            manifestPlaceholders["app_name"] = "MixRead"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        getByName("debug") {
            manifestPlaceholders["app_name"] = "MixRead"
            versionNameSuffix = "-dev"
            isMinifyEnabled = false
        }
    }

    splits {
        abi {
            isEnable = enableAbiSplits
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = false
        }
    }

    androidResources {
        localeFilters.addAll(listOf("zh", "zh-rCN", "zh-rTW", "zh-rHK", "b+zh+Hant", "en"))
        noCompress += listOf("gz", "mp3")
        ignoreAssetsPatterns.addAll(listOf("!provenance.json", "!updateLog.md", "!README.md"))
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources.excludes.addAll(
            listOf(
                "META-INF/**/LICENSE*",
                "META-INF/**/*.kotlin_module",
                "META-INF/native-image/**",
                "META-INF/**/verification.properties",
                "META-INF/INDEX.LIST",
                "DebugProbesKt.bin",
            )
        )
        // Do NOT exclude META-INF/services/** (required by coroutines/serialization/etc.).
        jniLibs.excludes.addAll(listOf("lib/x86/**", "lib/x86_64/**"))
    }

    lint {
        checkDependencies = false
        abortOnError = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    jvmToolchain(21)
}

room {
    schemaDirectory("$projectDir/schemas")
}

ksp {
    arg("room.incremental", "true")
    arg("room.expandProjection", "true")
    arg("room.generateKotlin", "true")
}

val verifyReleaseSigningConfigured = tasks.register("verifyReleaseSigningConfigured") {
    group = "verification"
    description = "Fails release packaging when permanent signing.properties is missing unless -PallowEphemeralSigning=true"
    val configured = hasReleaseSigning
    val ephemeralAllowed = isEphemeralSigningAllowed
    val propsLocation = signingPropsFile.absolutePath
    doLast {
        if (!configured) {
            if (ephemeralAllowed) {
                logger.warn(
                    "[EPHEMERAL_SIGNING] Missing $propsLocation; falling back to debug signing. " +
                        "This build MUST NOT be published to official channels."
                )
            } else {
                throw GradleException(
                    "Release signing config not found or incomplete at $propsLocation. " +
                        "Provide permanent signing.properties (outside Git) or pass " +
                        "-PallowEphemeralSigning=true for non-official local tests only."
                )
            }
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    dependsOn(verifyReleaseSigningConfigured)
}

tasks.register<VerifyReleaseSigningFingerprintTask>("verifyReleaseSigningFingerprint") {
    group = "verification"
    description = "Verifies packaged release APK certificate SHA-256 matches MixRead's permanent release fingerprint"
    val apksignerBinaryName = if (OperatingSystem.current().isWindows) "apksigner.bat" else "apksigner"
    val apksignerFileProvider = androidComponents.sdkComponents.sdkDirectory.map { sdkDir ->
        val buildToolsRoot = sdkDir.asFile.resolve("build-tools")
        val resolved = buildToolsRoot.listFiles()
            ?.filter { it.isDirectory && it.resolve(apksignerBinaryName).isFile }
            ?.maxByOrNull { dir ->
                val parts = dir.name.split('.').map { it.toIntOrNull() ?: 0 }
                parts.getOrElse(0) { 0 } * 1_000_000L +
                    parts.getOrElse(1) { 0 } * 1_000L +
                    parts.getOrElse(2) { 0 }
            }
            ?.resolve(apksignerBinaryName)
            ?: buildToolsRoot.resolve("37.0.0").resolve(apksignerBinaryName)
        sdkDir.file(resolved.relativeTo(sdkDir.asFile).invariantSeparatorsPath)
    }
    apkDir.set(layout.buildDirectory.dir("outputs/apk/release"))
    apksignerExecutable.set(apksignerFileProvider)
    expectedSha256.set(expectedReleaseCertSha256)
    allowEphemeralSigning.set(isEphemeralSigningAllowed)
    mustRunAfter("assembleRelease")
}

dependencies {
    implementation(project(":core-mixread"))
    implementation(project(":core-source"))
    implementation(project(":core-reader"))

    implementation(libs.core.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.foundation.layout)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.ui.text)
    implementation(libs.androidx.compose.ui.util)
    implementation(libs.androidx.compose.material.ripple)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
