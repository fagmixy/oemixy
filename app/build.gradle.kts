import java.io.File

plugins {
    id("com.android.application")
}

val appVersionCode = 10
val appVersionName = "10.0"

android {
    namespace = "com.streamixy.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.streamixy.app"
        minSdk = 23
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        create("release") {
            val envPath = System.getenv("RELEASE_KEYSTORE_PATH")
            val localKeystore = file("${project.projectDir}/oemixy-release.jks")
            val resolvedKeystore = if (!envPath.isNullOrBlank()) file(envPath) else localKeystore

            if (!resolvedKeystore.exists()) {
                resolvedKeystore.parentFile?.mkdirs()
                val keytoolBin = File(System.getProperty("java.home"), "bin/keytool").let {
                    if (it.exists()) it.absolutePath else "keytool"
                }
                val proc = ProcessBuilder(
                    keytoolBin,
                    "-genkeypair",
                    "-v",
                    "-keystore", resolvedKeystore.absolutePath,
                    "-storepass", System.getenv("RELEASE_KEYSTORE_PASS") ?: "oemixy2026",
                    "-alias", System.getenv("RELEASE_KEY_ALIAS") ?: "oemixy",
                    "-keypass", System.getenv("RELEASE_KEY_PASS") ?: "oemixy2026",
                    "-keyalg", "RSA",
                    "-keysize", "2048",
                    "-validity", "10000",
                    "-dname", "CN=OEMixy, OU=TV, O=OEMixy, L=Casablanca, C=MA"
                ).redirectErrorStream(true).start()
                proc.waitFor()
            }

            storeFile = resolvedKeystore
            storePassword = System.getenv("RELEASE_KEYSTORE_PASS") ?: "oemixy2026"
            keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: "oemixy"
            keyPassword = System.getenv("RELEASE_KEY_PASS") ?: "oemixy2026"
        }
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            applicationIdSuffix = ""
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    buildFeatures {
        viewBinding = false
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Media3 ExoPlayer (HLS + OkHttp Cookie/SSL support)
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")

    constraints {
        implementation("androidx.activity:activity:1.10.1")
        implementation("androidx.activity:activity-ktx:1.10.1")
        implementation("androidx.fragment:fragment:1.5.7")
        implementation("androidx.exifinterface:exifinterface:1.3.7")
        implementation("com.google.guava:guava:33.6.0-android")
        implementation("com.squareup.okio:okio:3.12.0")
    }
}
