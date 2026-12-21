import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun readProp(name: String): String {
    val raw = localProps.getProperty(name) ?: System.getenv(name) ?: ""
    return raw.trim().replace("\\", "\\\\").replace("\"", "\\\"")
}

android {
    namespace = "com.ferrox.studio"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.ferrox.studio"
        minSdk = 24
        targetSdk = 28
        versionCode = 4
        versionName = "0.1.0-beta"
        buildConfigField("String", "GEMINI_API_KEY", "\"${readProp("GEMINI_API_KEY")}\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${readProp("GOOGLE_WEB_CLIENT_ID")}\"")
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            val ksFile = file("ferrox-release.jks")
            val ksPass = readProp("KEYSTORE_PASSWORD")
            val kAlias = readProp("KEY_ALIAS")
            val kPass = readProp("KEY_PASSWORD")
            if (ksFile.exists() && ksPass.isNotEmpty() && kAlias.isNotEmpty() && kPass.isNotEmpty()) {
                storeFile = ksFile
                storePassword = ksPass
                keyAlias = kAlias
                keyPassword = kPass
            }
        }
        create("termuxShared") {
            val ksFile = file("termux-shared.jks")
            if (ksFile.exists()) {
                storeFile = ksFile
                storePassword = "xrj45yWGLbsO7W0v"
                keyAlias = "alias"
                keyPassword = "xrj45yWGLbsO7W0v"
            }
        }
    }

    flavorDimensions += "channel"
    productFlavors {
        create("github") {
            dimension = "channel"
            val termuxKs = file("termux-shared.jks")
            signingConfig = if (termuxKs.exists()) {
                signingConfigs.getByName("termuxShared")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        create("fdroid") {
            dimension = "channel"
            val relKs = file("ferrox-release.jks")
            signingConfig = if (relKs.exists() && readProp("KEYSTORE_PASSWORD").isNotEmpty()) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            ndk {
                debugSymbolLevel = "NONE"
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
        isCoreLibraryDesugaringEnabled = true
    }

    lint {
        disable += "ExpiredTargetSdkVersion"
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
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.kotlin_module",
                "/META-INF/versions/*/previous-compilation-data.bin"
            )
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.browser:browser:1.8.0")
    // ART Baseline Profile installer for faster cold start and less JIT overhead
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Embedded Termux PTY Terminal (vendored from termux/termux-app v0.118.3)
    implementation(project(":terminal-view"))

    // Native Code Editor: Rosemoe/sora-editor (0.24.4)
    implementation(platform("io.github.rosemoe:editor-bom:0.24.4"))
    implementation("io.github.rosemoe:editor")

    // Native Markdown Viewer: noties/markwon
    implementation("io.noties.markwon:core:4.6.2")
    implementation("io.noties.markwon:ext-strikethrough:4.6.2")
    implementation("io.noties.markwon:ext-tables:4.6.2")
    implementation("io.noties.markwon:ext-tasklist:4.6.2")

    // Google Credential Manager (free GMS login, no billing account required)
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

kotlin {
    jvmToolchain(17)
}
