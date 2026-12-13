// Round 18: listening history rules, offline mixes from the history and history import
// parsers. Plain Kotlin/JVM without Android dependencies (desktop build later, fast tests).
// Same rules and test cases as the iPad (Resona/Trop/Resona/History).
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
