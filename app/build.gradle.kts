import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    ndkVersion = "26.1.10909125"
    namespace = "com.huijui.sunext.edition"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.huijui.sunext.edition"
        minSdk = 26
        targetSdk = 36
        ndk { abiFilters += "arm64-v8a" }
        versionCode = 2
        versionName = "v2"
        
        // 🚀 核心改动：定义编译出来的 APK 基础文件名
        setProperty("archivesBaseName", "Hypriv-$versionName")

        // App 自己有整套语言系统（HuiStrings），系统资源只用于 AndroidX 组件，
        // 因此不需要把 AndroidX 里几十种语言的字符串全打进包。
        // 只保留简中 / 繁中 / 英文，能省掉一部分体积。
        resourceConfigurations += listOf("zh", "zh-rTW", "en")
    }

    // Release signing is supplied by CI secrets or explicit Gradle injected properties.
    // Never silently fall back to an empty password or an unrelated local keystore.
    val injectedStoreFile = providers.gradleProperty("android.injected.signing.store.file").orNull
    val injectedStorePassword = providers.gradleProperty("android.injected.signing.store.password").orNull
    val injectedKeyAlias = providers.gradleProperty("android.injected.signing.key.alias").orNull
    val injectedKeyPassword = providers.gradleProperty("android.injected.signing.key.password").orNull
    val signingStorePath = System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotBlank() } ?: injectedStoreFile
    val signingStorePassword = System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() } ?: injectedStorePassword
    val signingKeyAlias = System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: injectedKeyAlias
    val signingKeyPassword = System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: injectedKeyPassword
    val releaseBuildRequested = gradle.startParameter.taskNames.any { it.substringAfterLast(':').contains("Release", ignoreCase = true) }
    val missingSigningInputs = buildList {
        if (signingStorePath.isNullOrBlank() || !rootProject.file(signingStorePath).isFile) add("KEYSTORE_FILE / android.injected.signing.store.file")
        if (signingStorePassword.isNullOrBlank()) add("KEYSTORE_PASSWORD / android.injected.signing.store.password")
        if (signingKeyAlias.isNullOrBlank()) add("KEY_ALIAS / android.injected.signing.key.alias")
        if (signingKeyPassword.isNullOrBlank()) add("KEY_PASSWORD / android.injected.signing.key.password")
    }
    if (releaseBuildRequested && missingSigningInputs.isNotEmpty()) {
        throw GradleException("Release signing is not configured. Missing: " + missingSigningInputs.joinToString(", "))
    }

    signingConfigs {
        create("release") {
            signingStorePath?.let { storeFile = rootProject.file(it) }
            storePassword = signingStorePassword
            keyAlias = signingKeyAlias
            keyPassword = signingKeyPassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources {
        noCompress.add("huijuiinit")
        noCompress.add("ko")
        noCompress += "mp4"
    }
    externalNativeBuild {
        cmake {
            path = file("../core/root/native/CMakeLists.txt")
        }
    }
    // The helper must exist as an executable in nativeLibraryDir on Android 10+.
    packaging { jniLibs.useLegacyPackaging = true }
    buildFeatures {
        buildConfig = true
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.00")
    implementation(composeBom)
    testImplementation("junit:junit:4.13.2")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.navigation:navigation-compose:2.8.4")


    implementation("io.coil-kt:coil-compose:2.6.0")

    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")

    // 折叠屏适配
    implementation("androidx.compose.material3:material3-window-size-class:1.3.1")
    implementation("androidx.compose.material3.adaptive:adaptive:1.2.0")
    implementation("androidx.window:window:1.3.0")
}



// Audit the full advertised Android 12–17 matrix before publishing kernel bundles.
// Debug manager builds remain available when some kernel targets are unavailable.
tasks.register<Exec>("verifyHuiKernelAssets") {
    group = "verification"
    description = "Validate HUI ELF metadata, ABI provenance and duplicate kernel assets"
    workingDir(rootProject.projectDir)
    commandLine("python3", "kernel/tools/verify_modules.py", "--assets", "app/src/main/assets/exploit")
}

// Native executables are synchronized by CMake POST_BUILD into assets/exploit.
// The asset merger must observe those fresh outputs in the same invocation.
tasks.configureEach {
    val variant = when (name) {
        "mergeDebugAssets" -> "Debug"
        "mergeReleaseAssets" -> "Release"
        "mergeDebugJniLibFolders" -> "Debug"
        "mergeReleaseJniLibFolders" -> "Release"
        else -> null
    }
    if (variant != null) dependsOn("externalNativeBuild$variant")
}
