import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        FileInputStream(file).use { load(it) }
    }
}

fun resolveSecret(key: String): String =
    (localProps.getProperty(key) ?: System.getenv(key) ?: "").trim()

fun escapeBuildConfigString(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

val excludeLocalQrDefaults =
    (project.findProperty("excludeLocalQrProxyDefaults") as String?)?.equals("true", ignoreCase = true) == true
val defaultQrProxyApiUrl = if (excludeLocalQrDefaults) "" else resolveSecret("QR_PROXY_DEFAULT_API_URL")
val defaultQrProxyLicenseKey = if (excludeLocalQrDefaults) "" else resolveSecret("QR_PROXY_DEFAULT_LICENSE_KEY")
val defaultQrProxyLicenseSecret = if (excludeLocalQrDefaults) "" else resolveSecret("QR_PROXY_DEFAULT_LICENSE_SECRET")
val defaultQrProxyClientId = if (excludeLocalQrDefaults) "" else resolveSecret("QR_PROXY_DEFAULT_CLIENT_ID")

val releaseStoreFilePath = resolveSecret("RELEASE_STORE_FILE")
val releaseStorePassword = resolveSecret("RELEASE_STORE_PASSWORD")
val releaseKeyAlias = resolveSecret("RELEASE_KEY_ALIAS")
val releaseKeyPassword = resolveSecret("RELEASE_KEY_PASSWORD")
val hasReleaseKeystore = releaseStoreFilePath.isNotEmpty() &&
    file(releaseStoreFilePath).exists() &&
    releaseStorePassword.isNotEmpty() &&
    releaseKeyAlias.isNotEmpty() &&
    releaseKeyPassword.isNotEmpty()

android {
    namespace = "dev.adbbridge.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.adbbridge.app"
        minSdk = 29
        targetSdk = 35
        versionCode = (project.findProperty("overrideVersionCode") as String?)?.toIntOrNull() ?: 20
        versionName = (project.findProperty("overrideVersionName") as String?) ?: "0.12.0"

        buildConfigField(
            "String",
            "UPDATE_MANIFEST_URL",
            "\"https://adbbridge.update.573105.xyz/adb-bridge/latest.json\""
        )
        buildConfigField("String", "DEFAULT_QR_PROXY_API_URL", "\"${escapeBuildConfigString(defaultQrProxyApiUrl)}\"")
        buildConfigField("String", "DEFAULT_QR_PROXY_LICENSE_KEY", "\"${escapeBuildConfigString(defaultQrProxyLicenseKey)}\"")
        buildConfigField("String", "DEFAULT_QR_PROXY_LICENSE_SECRET", "\"${escapeBuildConfigString(defaultQrProxyLicenseSecret)}\"")
        buildConfigField("String", "DEFAULT_QR_PROXY_CLIENT_ID", "\"${escapeBuildConfigString(defaultQrProxyClientId)}\"")

        ndk {
            abiFilters += "arm64-v8a"
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(releaseStoreFilePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseKeystore) {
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
            // Required so arm64-v8a/libadb.so is extracted to nativeLibraryDir and executable
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties",
                "META-INF/DEPENDENCIES"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.libsu.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    debugImplementation(libs.androidx.ui.tooling)
}
