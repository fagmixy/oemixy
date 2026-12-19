import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

plugins {
    id("com.android.application")
}

val appVersionCode = 12
val appVersionName = "11.1"

fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

fun encryptTokenHex(plainText: String, aesKey: ByteArray): String {
    val clean = plainText.trim()
    if (clean.isEmpty() || aesKey.size != 32) return ""
    val magic = byteArrayOf(0x4F, 0x45, 0x4D, 0x58, 0x45, 0x4E, 0x43, 0x31)
    val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(128, iv))
    val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
    val out = ByteArray(magic.size + iv.size + encrypted.size)
    System.arraycopy(magic, 0, out, 0, magic.size)
    System.arraycopy(iv, 0, out, magic.size, iv.size)
    System.arraycopy(encrypted, 0, out, magic.size + iv.size, encrypted.size)
    return toHex(out)
}

val rawOeKey = providers.environmentVariable("OE_KEY").orElse("").get().trim()
val indexAssetFile = file("src/main/assets/index.html")
val hasEncryptedIndexAsset = indexAssetFile.exists() && runCatching {
    indexAssetFile.inputStream().use { ins ->
        val header = ByteArray(8)
        ins.read(header) == 8 && String(header, Charsets.US_ASCII) == "OEMXENC1"
    }
}.getOrDefault(false)
val isReleaseBuildRequested = gradle.startParameter.taskNames.any {
    it.contains("release", ignoreCase = true)
}
if (hasEncryptedIndexAsset && isReleaseBuildRequested && rawOeKey.isEmpty()) {
    throw GradleException("Encrypted assets (OEMXENC1) detected in app/src/main/assets/, but OE_KEY environment variable is empty.")
}

val vaultAesKey: ByteArray = if (rawOeKey.isNotEmpty()) {
    MessageDigest.getInstance("SHA-256").digest(rawOeKey.toByteArray(Charsets.UTF_8))
} else {
    ByteArray(0)
}
val vaultPadBytes: ByteArray = if (vaultAesKey.size == 32) {
    ByteArray(32).also { SecureRandom().nextBytes(it) }
} else {
    ByteArray(0)
}
val vaultMaskedHex = if (vaultAesKey.size == 32) {
    toHex(ByteArray(32) { i -> (vaultAesKey[i].toInt() xor vaultPadBytes[i].toInt()).toByte() })
} else {
    ""
}
val vaultPadHex = if (vaultPadBytes.size == 32) toHex(vaultPadBytes) else ""

val rawFebboxToken = providers.environmentVariable("FEBBOX_UI_TOKEN").orElse("").get().trim()
val rawTeleboxToken = providers.environmentVariable("TELEBOX_TOKEN").orElse("").get().trim()
val febboxTokenEncHex = encryptTokenHex(rawFebboxToken, vaultAesKey)
val teleboxTokenEncHex = encryptTokenHex(rawTeleboxToken, vaultAesKey)
val updateRepo = providers.environmentVariable("UPDATE_REPO").orElse("").get().trim().ifEmpty { "fagmixy/oemixy" }
val updateBranch = providers.environmentVariable("UPDATE_BRANCH").orElse("").get().trim().ifEmpty { "main" }

android {
    namespace = "com.oemixy.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.oemixy.app"
        minSdk = 23
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        buildConfigField("String", "VAULT_KEY_HEX", "\"$vaultMaskedHex\"")
        buildConfigField("String", "VAULT_PAD_HEX", "\"$vaultPadHex\"")
        buildConfigField("String", "FEBBOX_TOKEN_ENC", "\"$febboxTokenEncHex\"")
        buildConfigField("String", "TELEBOX_TOKEN_ENC", "\"$teleboxTokenEncHex\"")
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        buildConfigField("String", "UPDATE_BRANCH", "\"$updateBranch\"")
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
            isMinifyEnabled = true
            isShrinkResources = true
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
