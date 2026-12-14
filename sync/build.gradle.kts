// Round 19 point 3: home network sync between Resona on Android, iPad and the Linux desktop.
// Plain Kotlin/JVM (models, crypto, merge rules, pairing link, HTTP client/server helpers);
// used by :desktop (server) and :app (client). The iPad has a Swift twin (same JSON, same crypto).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
