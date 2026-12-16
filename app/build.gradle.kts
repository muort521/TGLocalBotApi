import java.io.FileInputStream
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        FileInputStream(keystorePropertiesFile).use { load(it) }
    }
}

// 调 git 取版本信息；本地和 CI 都能用，取不到再回退
fun gitOutput(vararg args: String): String? = try {
    val process = ProcessBuilder(listOf("git") + args)
        .directory(rootDir)
        .redirectErrorStream(true)
        .start()
    val out = process.inputStream.bufferedReader().readText().trim()
    if (process.waitFor() == 0 && out.isNotEmpty()) out else null
} catch (_: Exception) {
    null
}

// TDLib 版本不写死：由 tdlib-version.txt 提供，CI 同步 so 时一起更新
val tdlibVersion: String = rootProject.file("tdlib-version.txt")
    .takeIf { it.exists() }
    ?.readText()?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "unknown"

// 版本号 = 中国日期 + 提交号，如 2026.12.15-8987dee。
// 提交号、提交数（versionCode）和日期由 CI 通过 -PappVersion / -PappVersionCode / -PbuildDate 传入，
// 保证 tag、APK 资产名和应用内 versionName/versionCode 完全一致；本地自动取 HEAD 和当前日期，
// 日期始终按 Asia/Shanghai 算，免得 CI 的 UTC 时间和国内差一天。
val buildDate: String = (findProperty("buildDate") as String?)
    ?.trim()?.takeIf { it.isNotEmpty() }
    ?: ZonedDateTime
        .now(ZoneId.of("Asia/Shanghai"))
        .format(DateTimeFormatter.ofPattern("yyyy.MM.dd"))

val appCommit: String = (findProperty("appVersion") as String?)
    ?.trim()?.takeIf { it.isNotEmpty() }
    ?: gitOutput("rev-parse", "--short=7", "HEAD")
    ?: "dev"

val appVersionName: String = "$buildDate-$appCommit"

// versionCode 用提交数，保证每次构建单调递增
val appVersionCode: Int = (findProperty("appVersionCode") as String?)?.toIntOrNull()
    ?: gitOutput("rev-list", "--count", "HEAD")?.toIntOrNull()
    ?: 1

android {
    namespace = "com.muort.localbotapi"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.muort.localbotapi"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "TD_VERSION", "\"$tdlibVersion\"")
    }

    // 每种 ABI 出一个独立 APK（不打通用包），产物名形如 app-arm64-v8a-release.apk
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = false
        }
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (keystorePropertiesFile.exists()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
