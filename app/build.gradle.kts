plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.streamixy.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.streamixy.app"
        minSdk = 21
        targetSdk = 35
        versionCode = 6
        versionName = "6.0"
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("RELEASE_KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank() && file(keystorePath).exists()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("RELEASE_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD") ?: ""
            } else {
                val debugSigning = signingConfigs.getByName("debug")
                val fallbackStore = debugSigning.storeFile
                    ?: file("${layout.buildDirectory.get().asFile}/streamixy-release.jks")
                if (!fallbackStore.exists()) {
                    fallbackStore.parentFile?.mkdirs()
                    val keytoolExe = listOfNotNull(
                        System.getenv("JAVA_HOME")?.let { "$it/bin/keytool" },
                        "keytool"
                    ).firstOrNull { path ->
                        path == "keytool" || file(path).exists()
                    } ?: "keytool"
                    val proc = ProcessBuilder(
                        keytoolExe,
                        "-genkeypair",
                        "-v",
                        "-keystore", fallbackStore.absolutePath,
                        "-storepass", "android",
                        "-keypass", "android",
                        "-alias", "androiddebugkey",
                        "-keyalg", "RSA",
                        "-keysize", "2048",
                        "-validity", "10000",
                        "-dname", "CN=Streamixy,O=Streamixy,C=MA"
                    ).redirectErrorStream(true).start()
                    proc.waitFor()
                }
                storeFile = fallbackStore
                storePassword = debugSigning.storePassword ?: "android"
                keyAlias = debugSigning.keyAlias ?: "androiddebugkey"
                keyPassword = debugSigning.keyPassword ?: "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Media3 ExoPlayer with HLS & OkHttp DataSource for resilient CDN streaming
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
