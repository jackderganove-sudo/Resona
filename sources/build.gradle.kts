// Round 17: music sources besides YouTube Music (Mixcloud, SoundCloud).
// Plain Kotlin/JVM without Android dependencies, so a desktop build can use it later.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.coroutines.core)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.core)
}
