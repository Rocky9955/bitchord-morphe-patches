package app.bitchord.patches

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class PinnedPatchesTest {
    /** The main download, which v2.1 refused, and the one for arm64. */
    @ParameterizedTest
    @ValueSource(strings = ["1.12", "1.12_arm64-v8a", "1.11.1"])
    fun `all pinned patches apply together`(version: String) {
        val patched = patch(apk(version), SONG_INFO, TELEGRAM, CLONE)
        assertEquals(emptyMap(), patched.failures)
        assertEquals(emptyList(), patched.warnings)
        patched.assertSongInfoInstalled(BRIDGELESS_SONG_INFO)
        patched.assertTelegramInstalled()
        assertEquals(App(apk(version)).unresolved, patched.app.unresolved)
        assertContains(patched.manifest, "com.music.bitchord.telegramtest")
        Art.verify("pinned-$version", patched.code)
    }

    @Test
    fun `on 1_11_1 the result is the one of v2_1`() {
        val old = patch(apk("1.11.1_arm64-v8a"), SONG_INFO, TELEGRAM, CLONE, bundle = oldBundle)
        val new = patch(apk("1.11.1_arm64-v8a"), SONG_INFO, TELEGRAM, CLONE)
        assertEquals(emptyMap(), old.failures)
        assertEquals(old.app.code, new.app.code)
        assertEquals(old.manifest, new.manifest)
        assertEquals(old.newEntries, new.newEntries)
    }

    @Test
    fun `v2_1 fails on 1_12, which is what this version fixes`() {
        assertEquals(setOf(SONG_INFO, TELEGRAM), patch(apk("1.12"), SONG_INFO, TELEGRAM, bundle = oldBundle).failures.keys)
    }
}
