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

android {
    namespace = "app.tubestream.nuvio"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.tubestream.nuvio"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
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
        }
        release {
            // Keep the first migration build easy to debug. Enable R8 only after
            // the standalone smoke tests cover all reflected and dynamically loaded code.
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    packaging {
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

    // CloudStream's public extension API. The .cs3 loader and adapter are TubeStream code.
    implementation("com.github.recloudstream.cloudstream:library:v4.9.1")
    implementation("com.github.Blatzar:NiceHttp:0.4.18")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")
    implementation("org.jsoup:jsoup:1.22.1")
    implementation("org.conscrypt:conscrypt-android:2.5.2")
    implementation("androidx.core:core-ktx:1.17.0")
    // Extensions reference AppCompat classes that the full CloudStream app ships.
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
