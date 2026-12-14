// Round 19: Resona for the Linux desktop. Compose Multiplatform (desktop/JVM) in the Android
// repo, reusing the plain-JVM modules :core (YouTube Music), :sources (SoundCloud, Mixcloud)
// and :history (listening rules, offline mixes). Playback through the system libmpv (JNA),
// YouTube streams resolved by mpv's yt-dlp hook.
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    jvmToolchain(21)
}

val desktopVersion: String = (findProperty("resona.desktop.version") as String?) ?: "0.1.0"

dependencies {
    implementation(project(":core"))
    implementation(project(":history"))
    implementation(project(":sync"))
    implementation(libs.jmdns)
    implementation(libs.zxing.core)
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.coroutines.core)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:${libs.versions.coroutines.get()}")
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil)
    implementation(libs.coil.network.okhttp)
    implementation(libs.jna)
    implementation(libs.sqlite.jdbc)
    implementation(libs.dbus.java.core)
    implementation(libs.dbus.java.transport.native.unixsocket)
    testImplementation(libs.junit)
}

val generateVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version")
    outputs.dir(out)
    inputs.property("version", desktopVersion)
    doLast {
        val f = out.get().file("dev/jackderganove/resona/desktop/BuildInfo.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package dev.jackderganove.resona.desktop\n\nobject BuildInfo {\n    const val VERSION = \"$desktopVersion\"\n}\n")
    }
}
kotlin.sourceSets["main"].kotlin.srcDir(generateVersion)

// Selectable app icons: the same SVG set as Android/iPad (ResonaIcons/), served as resources.
val syncIcons by tasks.registering(Sync::class) {
    from(rootProject.file("ResonaIcons")) { include("metadata.json", "svg/*.svg") }
    into(layout.buildDirectory.dir("generated/icons/icons"))
}
sourceSets["main"].resources.srcDir(layout.buildDirectory.dir("generated/icons")).also { tasks.named("processResources") { dependsOn(syncIcons) } }

// hicolor icon tree (16…512 px) + resona.png for the packages (deb/rpm/AppImage/Arch).
val exportIcons by tasks.registering(JavaExec::class) {
    dependsOn("classes")
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dev.jackderganove.resona.desktop.system.AppIcons")
    val out = layout.buildDirectory.dir("packaging/icons")
    args(out.get().asFile.path, (findProperty("resona.desktop.icon") as String?) ?: "resona-violet")
    outputs.dir(out)
}

compose.desktop {
    application {
        mainClass = "dev.jackderganove.resona.desktop.MainKt"
        jvmArgs += listOf("-Dsun.java2d.uiScale.enabled=true", "-Xmx512m")
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "resona"
            packageVersion = desktopVersion
            description = "Resona – YouTube Music, SoundCloud and Mixcloud player"
            vendor = "Resona"
            modules("java.instrument", "java.management", "java.naming", "java.net.http", "java.sql", "jdk.dynalink", "jdk.httpserver", "jdk.security.auth", "jdk.unsupported")
            linux {
                shortcut = true
                menuGroup = "AudioVideo"
                appCategory = "Audio"
                iconFile.set(project.file("src/main/resources/resona.png"))
            }
        }
        buildTypes.release.proguard { isEnabled.set(false) }
    }
}
