package moe.rukamori.archivetune.resona.sources

import dev.jackderganove.resona.desktop.data.Paths
import moe.rukamori.archivetune.sources.KeyValueStore
import moe.rukamori.archivetune.sources.MusicSource
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem
import moe.rukamori.archivetune.sources.mixcloud.MixcloudSource
import moe.rukamori.archivetune.sources.soundcloud.SoundCloudSource
import java.io.File
import java.util.Properties

/**
 * Desktop counterpart of the Android app's ResonaSources (same package and the same media id
 * rules, so shared files like MostReplayed.kt compile unchanged): YouTube ids stay plain,
 * other sources use "<source>:<key>", e.g. "mixcloud:/dj/mix-slug/".
 */
object ResonaSources {
    const val MIXCLOUD_PREFIX = "mixcloud:"
    const val SOUNDCLOUD_PREFIX = "soundcloud:"

    val mixcloud: MixcloudSource by lazy { MixcloudSource() }

    /** SoundCloud keeps the web app's client_id between starts (~/.config/resona/sources.properties). */
    val soundcloud: SoundCloudSource by lazy { SoundCloudSource(store = FileStore) }

    private object FileStore : KeyValueStore {
        private val file get() = File(Paths.configDir, "sources.properties")
        private val props by lazy { Properties().apply { runCatching { file.inputStream().use { load(it) } } } }

        @Synchronized override fun get(key: String): String? = props.getProperty(key)

        @Synchronized override fun put(key: String, value: String?) {
            if (value == null) props.remove(key) else props.setProperty(key, value)
            runCatching { file.outputStream().use { props.store(it, "Resona sources") } }
        }
    }

    fun sourceFor(id: SourceId): MusicSource =
        when (id) {
            SourceId.SOUNDCLOUD -> soundcloud
            else -> mixcloud
        }

    fun mediaIdFor(item: SourceItem): String =
        when (item.source) {
            SourceId.YOUTUBE -> item.key
            else -> item.source.key + ":" + item.key
        }

    fun keyOf(mediaId: String): String = mediaId.substringAfter(':')
}

fun String?.mediaSource(): SourceId =
    when {
        this == null -> SourceId.YOUTUBE
        startsWith(ResonaSources.MIXCLOUD_PREFIX) -> SourceId.MIXCLOUD
        startsWith(ResonaSources.SOUNDCLOUD_PREFIX) -> SourceId.SOUNDCLOUD
        else -> SourceId.YOUTUBE
    }

fun String?.isMixcloudMediaId(): Boolean = this?.startsWith(ResonaSources.MIXCLOUD_PREFIX) == true

fun String?.isSoundCloudMediaId(): Boolean = this?.startsWith(ResonaSources.SOUNDCLOUD_PREFIX) == true

fun String?.isOtherSourceMediaId(): Boolean = mediaSource() != SourceId.YOUTUBE
