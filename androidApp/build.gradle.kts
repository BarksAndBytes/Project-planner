plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

// Tor for Sync from anywhere: Briar's tor-android build ships tor as <abi>/libtor.so (BSD-3-clause) in a
// plain JAR. It is unpacked into a generated jniLibs folder so Android installs it next to the app.
val torNative: Configuration by configurations.creating
torNative.isTransitive = false
val torJniDir = layout.buildDirectory.dir("generated/torJniLibs").get().asFile
val extractTorLibs by tasks.registering(Copy::class) {
    from({ torNative.files.map { zipTree(it) } }) { include("*/libtor.so") }
    into(torJniDir)
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(extractTorLibs) }

// CI passes the run number so every build installs over the previous one.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "io.github.barksandbytes.workdashboard"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.barksandbytes.workdashboard"
        minSdk = 26
        targetSdk = 35
        versionCode = 10_000 + buildNumber
        versionName = "0.4.$buildNumber"
    }

    buildTypes {
        release {
            // Kotlin preview: a separate app ID, so it installs next to the current app instead of over
            // it. Drop the suffix once the preview reads the current app's data.
            applicationIdSuffix = ".preview"
            isMinifyEnabled = false
        }
        debug { applicationIdSuffix = ".preview.debug" }
    }

    buildFeatures { compose = true }

    // Code both apps share that needs the JVM (storage, Leash sync), compiled against this app's :shared.
    sourceSets["main"].java.srcDir("../appCommon/kotlin")
    sourceSets["main"].jniLibs.srcDir(torJniDir)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // Tor (libtor.so) runs as a program, so native libraries must be extracted on install.
        jniLibs { useLegacyPackaging = true }
        resources { excludes += setOf("META-INF/versions/**", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/LICENSE*", "META-INF/NOTICE*") }
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":shared"))
    implementation(project(":sync"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.zxing.android)
    torNative("org.briarproject:tor-android:0.4.9.12")
}
