import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(17)
    // Code both apps share that needs the JVM (storage, Leash sync), compiled against :shared's desktop build.
    sourceSets["main"].kotlin.srcDir("../appCommon/kotlin")
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":sync"))
    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.jna.platform)
    // Tor for Sync from anywhere: Briar's packaged tor.exe (BSD-3-clause), extracted by Leash's BundledTor.
    runtimeOnly(libs.tor.windows)
}

// MSI versions need MAJOR > 0 and BUILD <= 65535; CI passes the run number.
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

compose.desktop {
    application {
        mainClass = "io.github.barksandbytes.workdashboard.desktop.MainKt"
        jvmArgs += listOf("-Xmx512m")
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Work Dashboard"
            packageVersion = "1.0.$buildNumber"
            description = "Personal project dashboard"
            vendor = "Barks and Bytes"
            includeAllModules = true
            windows {
                iconFile.set(project.file("icons/icon.ico"))
                upgradeUuid = "3f1e9a52-6b7d-4c0e-8a2f-5d4c3b2a1e90"
                menuGroup = "Work Dashboard"
                shortcut = true
                menu = true
                perUserInstall = true
            }
        }
    }
}
