plugins {
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}

tasks.register("verifyReleaseSigningFingerprint") {
    group = "verification"
    description = "Delegates release APK SHA-256 certificate verification to :app:verifyReleaseSigningFingerprint"
    dependsOn(":app:verifyReleaseSigningFingerprint")
}
