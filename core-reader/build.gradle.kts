plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.mixread.reader"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    lint {
        targetSdk = 37
    }

    testOptions {
        targetSdk = 37
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(project(":core-mixread"))

    implementation(libs.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.annotation)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
