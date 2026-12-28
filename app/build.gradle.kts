import org.gradle.api.tasks.Copy

plugins {
    id("com.android.application")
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
}
