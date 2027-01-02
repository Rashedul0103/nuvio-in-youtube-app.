import org.gradle.api.tasks.Copy
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val legacyAndroidSources = rootProject.file(
    "morphe-patch/extensions/stremio/src/main/java"
)
val generatedLegacySources = layout.buildDirectory.dir("generated/legacyAndroidSources")

val copyLegacyAndroidSources = tasks.register<Copy>("copyLegacyAndroidSources") {
    from(legacyAndroidSources)
    into(generatedLegacySources)
    // These classes are YouTube/Morphe adapters. Standalone replacements live in app/src/main/java.
    exclude(
        "**/HostUiBridge.java",
        "**/StremioExtension.java",
        "**/TubeStreamShortcutActivity.java"
    )
}

fun secretOrProp(name: String): String =
    (project.findProperty(name) as String?)?.takeIf { it.isNotBlank() }
        ?: System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: ""

fun escapeBuildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// CI passes its run number, so every build gets a higher version than the one before.
// Change versionBase by hand for a bigger release.
val versionBase = "1.0"
val buildNumber = secretOrProp("BUILD_NUMBER").toIntOrNull()
    ?: System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    ?: 0

android {
    namespace = "app.tubestream.nuvio"
    compileSdk = 36

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "app.tubestream.nuvio"
        minSdk = 26
        targetSdk = 35
        // 64-bit ARM only: the FFmpeg decoders are large, and 32-bit phones aren't supported
        ndk { abiFilters += "arm64-v8a" }
        versionCode = buildNumber.coerceAtLeast(1)
        versionName = "$versionBase.$buildNumber"

        buildConfigField("String", "TRAKT_CLIENT_ID", escapeBuildConfigString(secretOrProp("TRAKT_CLIENT_ID")))
        buildConfigField("String", "TRAKT_CLIENT_SECRET", escapeBuildConfigString(secretOrProp("TRAKT_CLIENT_SECRET")))
        buildConfigField("String", "SIMKL_CLIENT_ID", escapeBuildConfigString(secretOrProp("SIMKL_CLIENT_ID")))
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", escapeBuildConfigString(secretOrProp("GOOGLE_WEB_CLIENT_ID")))
        val shortSha = secretOrProp("GIT_SHORT_SHA")
            .ifBlank { System.getenv("GITHUB_SHA")?.take(7).orEmpty() }
            .take(12)
        val enablePencariMovie = secretOrProp("ENABLE_PENCARIMOVIE").equals("true", ignoreCase = true)
        buildConfigField("boolean", "ENABLE_PENCARIMOVIE", enablePencariMovie.toString())
        buildConfigField("int", "BUILD_NUMBER", buildNumber.toString())
        buildConfigField("String", "GIT_SHORT_SHA", escapeBuildConfigString(shortSha))
    }

    val keystorePath = secretOrProp("KEYSTORE_PATH")
    val keystorePassword = secretOrProp("KEYSTORE_PASSWORD")
    val keyAlias = secretOrProp("KEY_ALIAS")
    val keyPassword = secretOrProp("KEY_PASSWORD")
    val hasPersistentKeystore = keystorePath.isNotBlank() &&
        file(keystorePath).exists() &&
        keystorePassword.isNotBlank() &&
        keyAlias.isNotBlank() &&
        keyPassword.isNotBlank()

    signingConfigs {
        if (hasPersistentKeystore) {
            create("persistent") {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
            }
        }
    }

    sourceSets {
        getByName("main") {
            java.srcDir(generatedLegacySources.get().asFile)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            if (hasPersistentKeystore) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
        release {
            // Keep the first migration build easy to debug. Enable R8 only after
            // the standalone smoke tests cover all reflected and dynamically loaded code.
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasPersistentKeystore) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
    }

    packaging {
        // Extract bundled native executable into nativeLibraryDir so ProcessBuilder can run it when enabled.
        jniLibs {
            useLegacyPackaging = secretOrProp("ENABLE_PENCARIMOVIE").equals("true", ignoreCase = true)
        }
        resources {
            excludes += setOf(
                "META-INF/AL2.0",
                "META-INF/LGPL2.1"
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.named("preBuild").configure {
    dependsOn(copyLegacyAndroidSources)
}

dependencies {
    // Keep the same Media3 line as the working Morphe patch during the first port.
    // Upgrade independently after playback parity has been verified.
    val media3Version = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-datasource:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")
    // FFmpeg software decoders (DTS, TrueHD, E-AC-3...). The release must match media3Version.
    implementation("com.github.anilbeesetti.nextlib:nextlib-media3ext:v0.8.4")

    // CloudStream's public extension API. The .cs3 loader and adapter are TubeStream code.
    implementation("com.github.recloudstream.cloudstream:library:v4.8.0")
    implementation("com.github.Blatzar:NiceHttp:0.4.18")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")
    implementation("org.jsoup:jsoup:1.22.1")
    implementation("org.conscrypt:conscrypt-android:2.5.2")
    implementation("androidx.core:core-ktx:1.17.0")
    // Extensions reference AppCompat classes that the full CloudStream app ships.
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.preference:preference-ktx:1.2.1")
    // Extension settings screens are mostly Material bottom sheets and dialogs.
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Sandboxed ES2023 JavaScript engine for on-demand Nuvio local plugins.
    // Pinned to 1.0.5: last release targeting compileSdk 36 + coroutines 1.10.2 (1.0.16+ require compileSdk 37).
    implementation("io.github.dokar3:quickjs-kt:1.0.5")

    // Prebuilt TDLib (MTProto) Android AAR for zero-host in-app Telegram streaming.
    // arm64-v8a filter above keeps only the 64-bit native library; NextLib remains the sole FFmpeg audio fallback.
    implementation("io.github.tdlib-android:core:0.1.7")

    // Google Sign-In (Credential Manager) + hidden Drive appDataFolder authorization.
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Embedded libtorrent4j (arm64-v8a only, 16 KB page-size aligned, NDK r29).
    // Note: 2.1.0-39 targets API 28+; TorrentDevicePolicy runtime-guards P2P off on API 26–27
    // so minSdk remains 26 without risking UnsatisfiedLinkError on Android 8.0/8.1 devices.
    val libtorrent4jVersion = "2.1.0-39"
    implementation("org.libtorrent4j:libtorrent4j:$libtorrent4jVersion")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:$libtorrent4jVersion")
}
