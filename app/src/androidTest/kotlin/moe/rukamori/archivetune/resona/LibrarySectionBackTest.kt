/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import android.content.Intent
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import dagger.hilt.android.EntryPointAccessors
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/**
 * Opens a page from a library section and goes back: the library must still show that
 * section, not its start section. Runs after [OnboardingWithoutLoginTest], which leaves
 * an app that starts on Home (see .github/scripts/resona-onboarding-test.sh).
 */
@RunWith(AndroidJUnit4::class)
class LibrarySectionBackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext

    @Test
    fun backReturnsToTheOpenedSection() {
        val database = EntryPointAccessors.fromApplication(context.applicationContext, SmartDownloadsEntryPoint::class.java).database()
        with(database) {
            insert(PlaylistEntity(id = "LPbacktest", name = PLAYLIST, bookmarkedAt = LocalDateTime.now(), isLocal = true))
            insert(ArtistEntity(id = "LAbacktest", name = ARTIST, bookmarkedAt = LocalDateTime.now(), isLocal = true))
        }

        openLibrary()
        expectSection(R.string.filter_library, "opening the library")

        openAndReturn(R.string.playlists, PLAYLIST)
        openAndReturn(R.string.artists, ARTIST)

        // Another tab and back keeps the section, a new start begins with the start section.
        tap("Home tab") { device.findObject(By.text(context.getString(R.string.home))) }
        settle()
        tap("Library tab") { libraryTab() }
        settle()
        expectSection(R.string.artists, "visiting Home")
        openLibrary()
        expectSection(R.string.filter_library, "a new start")
    }

    private fun openAndReturn(section: Int, item: String) {
        // Two swipes reach the last chip. After a swipe against its end the chips can be missing from
        // the accessibility tree although they are on the screen; moving the row a little back
        // brings them in again.
        var tries = 0
        tap("section ${context.getString(section)}") {
            sectionChip(section) ?: run {
                when (tries++) {
                    0, 1 -> swipeChips()
                    in 2..5 -> nudgeChipsBack()
                }
                null
            }
        }
        settle()
        expectSection(section, "tapping it")
        // Below the hero of the section and maybe behind the navigation bar: scroll it up,
        // or take it where it is once the short list has reached its end.
        var swipes = 0
        tap(item) {
            if (swipes < 3) {
                visibleItem(item) ?: run { swipes++; swipeUp(); null }
            } else {
                device.findObject(By.pkg(context.packageName).text(item))
            }
        }
        settle()
        // A slow emulator may still be on its way to the page.
        waitFor("$item did not open") { if (checkedChip(section) == null) item else null }
        device.pressBack()
        settle()
        expectSection(section, "going back from $item")
    }

    private fun openLibrary() {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(launch)
        settle()
        tap("Library tab") { libraryTab() }
        settle()
    }

    private fun byText(id: Int) = device.findObjects(By.pkg(context.packageName).text(context.getString(id)))

    /** The same word is on the section chip further up. */
    private fun libraryTab(): UiObject2? =
        byText(R.string.filter_library).maxByOrNull { it.visibleBounds.centerY() }?.takeIf { it.visibleBounds.centerY() > device.displayHeight * 3 / 4 }

    private fun chips(): UiObject2? = device.findObject(By.desc(context.getString(R.string.library_tab_sections)))

    private fun sectionChip(section: Int): UiObject2? {
        val row = chips()?.visibleBounds ?: return null
        return byText(section).firstOrNull { row.contains(it.visibleCenter.x, it.visibleCenter.y) }
    }

    private fun checkedChip(section: Int): UiObject2? {
        val chip = sectionChip(section) ?: return null
        return generateSequence(chip) { it.parent }.take(3).firstOrNull { it.isChecked || it.isSelected }
    }

    private fun visibleItem(name: String): UiObject2? =
        device.findObject(By.pkg(context.packageName).text(name))?.takeIf { it.visibleCenter.y < device.displayHeight * 3 / 4 }

    private fun swipeUp() {
        val x = device.displayWidth / 2
        device.swipe(x, device.displayHeight * 70 / 100, x, device.displayHeight * 30 / 100, 30)
        settle()
    }

    private fun swipeChips() {
        val row = chips()?.visibleBounds ?: return
        device.swipe(row.right - row.width() / 5, row.centerY(), row.left + row.width() / 5, row.centerY(), 30)
        settle()
    }

    private fun nudgeChipsBack() {
        val row = chips()?.visibleBounds ?: return
        device.swipe(row.centerX(), row.centerY(), row.centerX() + row.width() / 8, row.centerY(), 30)
        settle()
    }

    private fun settle() {
        device.waitForIdle()
        Thread.sleep(2_500)
    }

    private fun expectSection(section: Int, step: String) =
        waitFor("section ${context.getString(section)} is not open after $step") { checkedChip(section) }

    private fun tap(what: String, find: () -> UiObject2?) = waitFor("$what not on screen") { find()?.also { it.click() } }

    private fun waitFor(message: String, find: () -> Any?) {
        val end = System.currentTimeMillis() + TIMEOUT
        while (System.currentTimeMillis() < end) {
            // Nodes go stale while a page is still loading: look again.
            try {
                if (find() != null) return
            } catch (_: StaleObjectException) {
            }
            Thread.sleep(500)
            // Android 14 may keep an old copy of the row without its chips: ask the app itself next time.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
            }
        }
        // The app closes with the test, so keep what it showed.
        device.executeShellCommand("screencap -p $FAILURE_PICTURE")
        fail("$message; on screen: ${visibleTexts()}")
    }

    private fun visibleTexts(): List<String> =
        device.findObjects(By.pkg(context.packageName))
            .mapNotNull { node ->
                runCatching { (node.text ?: node.contentDescription)?.let { if (node.isChecked || node.isSelected) "[$it]" else it } }.getOrNull()
            }.distinct()
            .take(40)

    private companion object {
        const val TIMEOUT = 30_000L
        const val FAILURE_PICTURE = "/data/local/tmp/library-end.png"
        const val PLAYLIST = "Back test playlist"
        const val ARTIST = "Back test artist"
    }
}
