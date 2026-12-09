import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVersionCode = 9
val appVersionName = "9.0"

android {
    namespace = "com.streamixy.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.streamixy.app"
        minSdk = 21
        targetSdk = 35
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
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    applicationVariants.all {
        val variant = this
        variant.outputs.all {
            val out = this as BaseVariantOutputImpl
            out.outputFileName = if (variant.buildType.name == "release") {
                "OEMixy-v${variant.versionName}.apk"
            } else {
                "OEMixy-v${variant.versionName}-debug.apk"
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Media3 ExoPlayer (HLS + OkHttp Cookie/SSL support)
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
}
