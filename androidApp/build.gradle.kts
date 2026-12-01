plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources { excludes += setOf("META-INF/versions/**", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/LICENSE*", "META-INF/NOTICE*") }
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":shared"))
    implementation(project(":sync"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
}
