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
    implementation(project(":sources"))
    implementation(project(":lyrics:kugou"))
    implementation(project(":lyrics:lrclib"))
    implementation(project(":lyrics:simpmusic"))
    implementation(project(":lyrics:paxsenix"))
    implementation(project(":lyrics:betterlyrics"))
    implementation(project(":lyrics:unison"))
    implementation(project(":lyrics:youlyplus"))
    implementation(project(":lyrics:lrcred"))
    implementation(project(":lyrics:binimum"))
    implementation(project(":lyrics:megalobiz"))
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
    implementation("org.json:json:20250517")
    implementation("com.microsoft.onnxruntime:onnxruntime:1.31.1")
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

// Shared pure-Kotlin logic of the Android app (no Android imports), compiled into the desktop
// unchanged so both behave the same: AutoEq maths, word timing, lyrics tempo, AI-sync aligner,
// file layout for downloads/PS5 stick, MP4 tags, radio repeat rules.
val sharedFromApp =
    listOf(
        "resona/autoeq/AutoEq.kt",
        "resona/WordTimingEstimator.kt",
        "resona/LyricsTempo.kt",
        "resona/aisync/CtcAligner.kt",
        "resona/aisync/LyricsAligner.kt",
        "resona/aisync/AISyncWindows.kt",
        "resona/files/ResonaFileLayout.kt",
        "resona/files/Mp4Tags.kt",
        "resona/files/M4aWriter.kt",
        "resona/radio/RadioNoRepeat.kt",
        "resona/MostReplayed.kt",
    )
val syncShared by tasks.registering(Sync::class) {
    from(rootProject.file("app/src/main/kotlin/moe/rukamori/archivetune")) { sharedFromApp.forEach { include(it) } }
    into(layout.buildDirectory.dir("generated/shared/moe/rukamori/archivetune"))
}
kotlin.sourceSets["main"].kotlin.srcDir(syncShared.map { layout.buildDirectory.dir("generated/shared").get() })

// Selectable app icons: the same SVG set as Android/iPad (ResonaIcons/), served as resources.
val syncIcons by tasks.registering(Sync::class) {
    from(rootProject.file("ResonaIcons")) {
        include("metadata.json", "svg/*.svg")
        into("icons")
    }
    // AutoEq bundle of the Android app (same profiles, same matcher).
    from(rootProject.file("app/src/main/assets/autoeq")) {
        include("profiles.txt", "LICENSE-AutoEq.txt")
        into("autoeq")
    }
    into(layout.buildDirectory.dir("generated/icons"))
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
        // add-opens: lets Main.setWmClass() set WM_CLASS "resona" (Hyprland window rules, StartupWMClass).
        jvmArgs += listOf("-Dsun.java2d.uiScale.enabled=true", "-Xmx512m", "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED")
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
