package app.bitchord.patches

import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HOOKS = "Lapp/bitchord/songinfo/ComposeHooks;"
private const val COPY = "Lapp/bitchord/songinfo/SongInfoCopy;"

/** What the app calls when the pinned patch was applied, and when the universal one was. */
val BRIDGELESS_SONG_INFO = COPY to setOf("headerAction", "albumAction", "releaseAlbumAction", "nowPlayingSongAction", "openPageClickAction")
val UNIVERSAL_SONG_INFO = HOOKS to setOf(
    "header", "headerModifier", "row", "rowModifier", "release", "releaseTitleModifier", "releaseArtist",
    "nowPlaying", "nowPlayingColumn", "nowPlayingTitle"
)

fun Patched.assertSongInfoInstalled(expected: Pair<String, Set<String>>) =
    assertEquals(expected.second, app.callsInto(expected.first).values.flatten().toSet())

/** Calls from the app into the Telegram extension, by class. All of them are in v2.1 on 1.11.1. */
private val TELEGRAM_CALLS = mapOf(
    "InternalAddon" to setOf("bodyOrNull", "reserved"),
    "TelegramBridge" to setOf("init"),
    "TelegramDataSource" to setOf("wrap"),
    "TelegramUi" to setOf("accountSection"),
    "SourceEditorRoute" to setOf("wrap"),
    "Downmix" to setOf("configure", "format", "off", "flush", "handleBuffer"),
)

fun Patched.assertTelegramInstalled() {
    TELEGRAM_CALLS.forEach { (owner, methods) ->
        val called = app.callsInto("Lapp/bitchord/telegram/$owner;").values.flatten().toSet()
        assertTrue(called.containsAll(methods), "$owner: $called")
    }
    listOf("PlaybackPolicy", "PlaybackStats", "SmoothUpgrade", "VersionAlign", "FormatLegend", "TelegramMatch").forEach { owner ->
        assertTrue(app.callsInto("Lapp/bitchord/telegram/$owner;").isNotEmpty(), "$owner is not called")
    }
    assertTrue("app.bitchord.telegram.TelegramActivity" in manifest)
    assertTrue(newEntries.any { it.endsWith("lib/arm64-v8a/libtdjni.so") }, "$newEntries")
}
