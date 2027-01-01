package moe.rukamori.archivetune.resona.artistmap

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import moe.rukamori.archivetune.innertube.pages.ArtistSection
import moe.rukamori.archivetune.innertube.pages.ArtistSectionLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ArtistMapSourceTest {
    private fun item(id: String) = ArtistItem(id = id, title = "Artist $id", thumbnail = null, shuffleEndpoint = null, radioEndpoint = null)

    private fun page(vararg similar: String) =
        ArtistPage(
            artist = item("a"),
            sections = listOf(ArtistSection("Fans might also like", similar.map(::item), null, ArtistSectionLayout.GRID)),
            description = null,
        )

    @Test
    fun aListOnTheFirstPageNeedsNoFurtherRequest() =
        runBlocking {
            val (artist, similar) = ArtistMapSource.read("a", { page("b", "c") }, { error("asked again") })
            assertEquals("Artist a", artist.name)
            assertEquals(listOf("b", "c"), similar.map { it.id })
        }

    @Test
    fun aMissingListIsAskedForOverNewConnections() =
        runBlocking {
            var asked = 0
            val (_, similar) = ArtistMapSource.read("a", { page() }, { if (++asked < 3) emptyList() else listOf(item("b")) })
            assertEquals(3, asked)
            assertEquals(listOf("b"), similar.map { it.id })
        }

    @Test
    fun itGivesUpWhenNobodyIsNamedOrARequestFails() =
        runBlocking {
            var asked = 0
            val nobody =
                ArtistMapSource.read("a", { page() }, {
                    asked++
                    emptyList()
                })
            assertEquals(8, asked)
            assertTrue(nobody.second.isEmpty())
            val failed = ArtistMapSource.read("a", { page() }, { throw IOException("offline") })
            assertEquals("Artist a", failed.first.name)
            assertTrue(failed.second.isEmpty())
        }
}
