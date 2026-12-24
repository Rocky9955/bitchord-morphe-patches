package app.bitchord.patches

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The next version of the app does not exist yet. Versions the patches were not written for and
 * rewritten builds of 1.12 are what comes closest.
 */
class UniversalPatchesTest {
    private fun assertEverythingInstalled(label: String, apk: File) {
        val patched = patch(apk, SONG_INFO + UNIVERSAL, TELEGRAM + UNIVERSAL)
        assertEquals(emptyMap(), patched.failures)
        assertEquals(emptyList(), patched.warnings)
        patched.assertSongInfoInstalled(UNIVERSAL_SONG_INFO)
        patched.assertTelegramInstalled()
        assertEquals(App(apk).unresolved, patched.app.unresolved)
        Art.verify("universal-$label", patched.code)
    }

    @ParameterizedTest
    @ValueSource(strings = ["1.12", "1.11.1", "1.11", "1.10.1"])
    fun `everything is installed`(version: String) = assertEverythingInstalled(version, apk(version))

    @Test
    fun `everything is installed in a build with other compiler names`() =
        assertEverythingInstalled("recompiled", OtherBuild.recompiled(apk("1.12")))

    /** From before several of the features existed. */
    @ParameterizedTest
    @ValueSource(strings = ["1.9.1", "1.8.1"])
    fun `missing features are skipped`(version: String) {
        val patched = patch(apk(version), SONG_INFO + UNIVERSAL, TELEGRAM + UNIVERSAL)
        assertEquals(emptyMap(), patched.failures)
        assertTrue(patched.warnings.any { "Song Info dialog header" in it }, "${patched.warnings}")
        assertEquals(App(apk(version)).unresolved, patched.app.unresolved)
        Art.verify("universal-$version", patched.code)
    }

    @Test
    fun `telegram does the same as the pinned patch on 1_12`() {
        val pinned = patch(apk("1.12"), TELEGRAM)
        val universal = patch(apk("1.12"), TELEGRAM + UNIVERSAL)
        assertEquals(pinned.app.code, universal.app.code)
    }

    @Test
    fun `selecting both variants is the same as the pinned ones alone`() {
        val options = mapOf("telegramApplicationId" to 12345, "telegramApplicationHash" to "0123456789abcdef0123456789abcdef")
        val both = patch(apk("1.12"), SONG_INFO, TELEGRAM, SONG_INFO + UNIVERSAL, TELEGRAM + UNIVERSAL)
        val pinned = patch(apk("1.12"), SONG_INFO, TELEGRAM, options = options)
        assertEquals(emptyMap(), both.failures)
        fun App.appCode() = code.filterKeys { !it.startsWith("Lapp/bitchord/") }
        assertEquals(pinned.app.appCode(), both.app.appCode())
        assertEquals(pinned.manifest, both.manifest)
    }

    @Test
    fun `a hook that fails half way leaves nothing behind`() {
        // The downmix changes configure() before it looks for reset().
        val app = OtherBuild.without(apk("1.12"), "reset")
        val patched = patch(app, TELEGRAM + UNIVERSAL)
        assertEquals(emptyMap(), patched.failures)
        assertTrue(patched.warnings.single { "Surround downmix" in it }.contains("skipped"))
        val sink = "Lcom/music/bitchord/playback/audio/PrecisionAudioSink;"
        val original = App(app)
        // Another hook, which succeeds, changes getCurrentPositionUs().
        val methods = (original.code.keys + patched.app.code.keys).filter { it.startsWith(sink) && "getCurrentPositionUs" !in it }
        methods.forEach { assertEquals(original.code[it]?.joinToString("\n"), patched.app.code[it]?.joinToString("\n"), it) }
        assertEquals(original.classes.getValue(sink).interfaces.toList(), patched.app.classes.getValue(sink).interfaces.toList())
        Art.verify("rollback", patched.code)
    }

    @Test
    fun `telegram stays reachable without the settings row`() {
        val patched = patch(OtherBuild.without(apk("1.12"), "SettingsRow"), TELEGRAM + UNIVERSAL)
        assertEquals(emptyMap(), patched.failures)
        assertContains(patched.manifest, "app.bitchord.telegram.TelegramLauncher")
        assertFalse("TelegramLauncher" in patch(apk("1.12"), TELEGRAM + UNIVERSAL).manifest)
    }

    @Test
    fun `song info works with what is left of the screens`() {
        val app = OtherBuild.without(apk("1.12"), "headerLines", "opensPage")
        val patched = patch(app, SONG_INFO + UNIVERSAL)
        assertEquals(emptyMap(), patched.failures)
        assertEquals(2, patched.warnings.size, "${patched.warnings}")
        patched.assertSongInfoInstalled(UNIVERSAL_SONG_INFO.first to setOf("header", "headerModifier", "row", "rowModifier"))
    }

    @Test
    fun `an app that lost what telegram needs is refused with the reason`() {
        val failure = patch(OtherBuild.without(apk("1.12"), "getMediaItemCount"), TELEGRAM + UNIVERSAL).failures.getValue(TELEGRAM + UNIVERSAL)
        assertContains(failure, "getMediaItemCount")
        assertContains(failure, "The patch needs an update")
    }
}
