// JVM code shared by the Android and Windows apps (it must not depend on :shared, whose
// Android and desktop variants differ): Leash pairing and sync, and the encrypted
// file format. Plain Kotlin/JVM (Java 17 bytecode), so the same jar runs on both.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-library`
}

kotlin { jvmToolchain(17) }

dependencies {
    api(libs.leash.core)
    api(libs.leash.lan)
    api(libs.leash.tor)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.zxing.core)
    implementation(libs.bouncycastle)
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }
