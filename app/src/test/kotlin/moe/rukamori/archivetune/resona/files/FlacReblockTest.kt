/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.files

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Small test tones, written by ffmpeg with blocks of 882 and 960 samples. */
class FlacReblockTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun sample(name: String): File =
        folder.newFile().apply { writeBytes(FlacReblockTest::class.java.getResourceAsStream("/flac/$name")!!.readBytes()) }

    private fun info(file: File) = FlacReblock.StreamInfo(file.readBytes().copyOfRange(8, 42))

    private fun check(name: String) {
        val source = sample(name)
        val target = folder.newFile()
        assertEquals(true, FlacReblock.hasSmallBlocks(source.inputStream()))
        FlacReblock.convert(source, target)
        assertEquals(false, FlacReblock.hasSmallBlocks(target.inputStream()))
        assertEquals(4096, info(target).maxBlock)
        assertEquals(info(source).samples, info(target).samples)
        assertArrayEquals(info(source).md5, info(target).md5)
        // Decodes the new file and compares its audio with the MD5.
        FlacReblock.convert(target, folder.newFile())
    }

    @Test
    fun sixteenBit() = check("blocks-882-16.flac")

    @Test
    fun twentyFourBit() = check("blocks-960-24.flac")

    @Test
    fun keepsTags() {
        val target = folder.newFile()
        FlacReblock.convert(sample("blocks-882-16.flac"), target)
        assertTrue(target.readBytes().decodeToString().contains("Erfundener Titel"))
    }

    @Test
    fun refusesDamagedFiles() {
        val whole = sample("blocks-882-16.flac").readBytes()
        val cut = folder.newFile().apply { writeBytes(whole.copyOf(whole.size / 2)) }
        assertThrows(IOException::class.java) { FlacReblock.convert(cut, folder.newFile()) }
    }

    @Test
    fun otherFilesAreNoFlac() = assertNull(FlacReblock.hasSmallBlocks("no music at all".byteInputStream()))
}
