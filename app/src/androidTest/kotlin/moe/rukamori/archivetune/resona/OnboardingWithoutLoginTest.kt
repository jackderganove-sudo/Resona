/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import moe.rukamori.archivetune.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Fresh install, no Google account: walks the whole onboarding with "skip"
 * at the login step, then opens the main tabs. Needs cleared app data
 * (`pm clear`, see .github/scripts/resona-onboarding-test.sh). Regression
 * test for the crash on the last onboarding page (v1.0.1–v1.0.7).
 */
@RunWith(AndroidJUnit4::class)
class OnboardingWithoutLoginTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val context = instrumentation.targetContext

    private fun find(id: Int, timeout: Long = TIMEOUT): UiObject2? {
        val text = context.getString(id)
        return device.wait(Until.findObject(By.text(text)), timeout)
    }

    private fun tap(id: Int) {
        // The node can be recomposed between finding and clicking it (pages animate in):
        // then it is stale, so look it up again instead of failing.
        repeat(3) { attempt ->
            val target = find(id)
            assertNotNull("\"${context.resources.getResourceEntryName(id)}\" not on screen", target)
            try {
                target!!.click()
                device.waitForIdle()
                return
            } catch (e: StaleObjectException) {
                if (attempt == 2) throw e
                device.waitForIdle()
            }
        }
    }

    private fun assertAppAlive(step: String) {
        assertEquals("Resona left the foreground after: $step", context.packageName, device.currentPackageName)
        val activities = device.executeShellCommand("dumpsys activity activities")
        assertFalse("Crash screen after: $step", activities.lines().any { "ResumedActivity" in it && "DebugActivity" in it })
    }

    @Test
    fun onboardingWithoutLoginReachesTheApp() {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(launch)

        tap(R.string.onboarding_get_started)
        tap(R.string.onboarding_continue)
        tap(R.string.onboarding_login_skip)
        assertAppAlive("skipping the login")
        // The last page: this is where it crashed.
        tap(R.string.onboarding_finish)
        assertAppAlive("finishing the onboarding")

        // An older build lands on the optional update screen first; it must offer "Later".
        find(R.string.later, 15_000)?.click()
        val home = find(R.string.home, 45_000)
        if (home == null) fail("Home tab missing after the onboarding; on screen: ${visibleTexts()}")
        for (tab in listOf(R.string.search, R.string.filter_library, R.string.home)) {
            tap(tab)
            device.waitForIdle()
            Thread.sleep(2_000)
            assertAppAlive("opening tab ${context.getString(tab)}")
        }

        // TalkBack (and UiAutomator, which reads the same accessibility tree) must see the
        // pages, not only the navigation bar and mini player. Until 1.0.42 the player sheet
        // claimed the whole screen in the tree and hid everything behind it.
        assertInAccessibilityTree("top bar on Home", By.desc(context.getString(R.string.more_options)))
        tap(R.string.filter_library)
        Thread.sleep(2_000)
        assertInAccessibilityTree("top bar on Library", By.desc(context.getString(R.string.more_options)))
        assertInAccessibilityTree("Playlists filter on Library", By.text(context.getString(R.string.playlists)))
        assertInAccessibilityTree("Liked songs on Library", By.text(context.getString(R.string.liked_songs)))
    }

    private fun assertInAccessibilityTree(what: String, selector: BySelector) {
        val found = device.wait(Until.findObject(selector), 10_000)
        if (found == null) fail("$what missing from the accessibility tree; TalkBack sees: ${visibleTexts()}")
    }

    // Only for failure messages. Nodes go stale while a page is still loading (the home feed),
    // so a node that disappears between listing and reading is skipped instead of failing.
    private fun visibleTexts(): List<String> =
        device.findObjects(By.pkg(context.packageName))
            .mapNotNull { node -> runCatching { node.text ?: node.contentDescription }.getOrNull() }
            .distinct()
            .take(30)

    private companion object {
        const val TIMEOUT = 30_000L
    }
}
