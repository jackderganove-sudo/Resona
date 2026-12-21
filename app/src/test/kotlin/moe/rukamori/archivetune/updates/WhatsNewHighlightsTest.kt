/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.updates

import org.junit.Assert.assertEquals
import org.junit.Test

/** Resona's release notes are plain German bullets; "Neu in Resona" showed "Keine Highlights". */
class WhatsNewHighlightsTest {
    @Test
    fun germanBulletsWithoutHeadingAreNews() {
        val sections =
            WhatsNewUseCase.extractHighlights(
                "- Einstellungskarten wieder ohne Glas; Glas-Kopfleiste blurrt den Bildschirmhintergrund mit\n",
            )
        assertEquals(1, sections.size)
        assertEquals(WhatsNewCategory.FEATURES, sections[0].category)
        assertEquals(
            listOf("Einstellungskarten wieder ohne Glas; Glas-Kopfleiste blurrt den Bildschirmhintergrund mit"),
            sections[0].entries.toList(),
        )
    }

    @Test
    fun excludedSectionsStayHidden() {
        val sections = WhatsNewUseCase.extractHighlights("## Contributors\n- @someone\n")
        assertEquals(0, sections.size)
    }

    @Test
    fun englishHeadingsStillSorted() {
        val sections = WhatsNewUseCase.extractHighlights("## Bug fixes\n- Fixed a crash\n## Features\n- Added lyrics\n")
        assertEquals(listOf(WhatsNewCategory.FEATURES, WhatsNewCategory.FIXES), sections.map { it.category })
    }
}
