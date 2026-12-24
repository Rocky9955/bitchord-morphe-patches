package app.bitchord.songinfo;

import android.content.Context;
import androidx.compose.runtime.ComposerImpl;
import androidx.compose.ui.Modifier;
import com.music.bitchord.data.model.DetailPage;
import com.music.bitchord.data.model.Song;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;

/**
 * What the version-independent song info patch calls from the app.
 *
 * Each place in the app calls twice: first to note what is being shown, then to change the modifier
 * of the text that shows it. Nothing has to be kept in a register in between, which is what tied the
 * patch to the exact code of one release. Both calls happen in one run of the same composable, on
 * the main thread, so the values cannot be mixed up.
 *
 * Nothing thrown here may reach the app: a hook that does not work leaves the app as it was.
 */
public final class ComposeHooks {
    private static Function0<Unit> headerAction;
    private static Function0<Unit> rowAction;
    private static Function0<Unit> releaseAction;
    private static Song nowPlayingSong;
    private static Function0<Unit> nowPlayingAction;

    private ComposeHooks() {
    }

    // The patch replaces the bodies of these with calls into the app, whose names differ by release.

    private static Context hostContext(ComposerImpl composer) {
        throw new IllegalStateException("Not linked");
    }

    private static Modifier hostClickable(Modifier modifier, Function0<Unit> onLongClick, Function0<Unit> onClick) {
        throw new IllegalStateException("Not linked");
    }

    private static Modifier hostEmptyModifier() {
        throw new IllegalStateException("Not linked");
    }

    // Song info dialog, header

    public static void header(Object composer, Song song) {
        headerAction = null;
        try {
            // Unrelated lambdas share the hooked method, which also run without a composer or song.
            if (song != null && composer instanceof ComposerImpl) {
                headerAction = SongInfoCopy.headerAction(hostContext((ComposerImpl) composer), song);
            }
        } catch (Throwable ignored) {
        }
    }

    public static Modifier headerModifier(Modifier modifier) {
        return withLongClick(modifier, headerAction);
    }

    // Song info dialog, album row

    public static void row(String label, String value, ComposerImpl composer) {
        rowAction = null;
        try {
            if (value != null) rowAction = SongInfoCopy.albumAction(hostContext(composer), label, value);
        } catch (Throwable ignored) {
        }
    }

    public static Modifier rowModifier(Modifier modifier) {
        return withLongClick(modifier, rowAction);
    }

    // Album page, title and artist

    public static void release(ComposerImpl composer, DetailPage page, Object artistLine) {
        releaseAction = null;
        try {
            String artist = artistLine instanceof String ? (String) artistLine : null;
            releaseAction = SongInfoCopy.releaseAlbumAction(hostContext(composer), page, artist, null);
        } catch (Throwable ignored) {
        }
    }

    public static Modifier releaseTitleModifier(Modifier modifier) {
        return withLongClick(modifier, releaseAction);
    }

    /** Null if the app's own clickable modifier should be used. */
    public static Modifier releaseArtistModifier(Modifier modifier, Function0<Unit> onClick) {
        try {
            return releaseAction == null || onClick == null ? null : hostClickable(modifier, releaseAction, onClick);
        } catch (Throwable ignored) {
            return null;
        }
    }

    // Now Playing, title and artist

    public static void nowPlaying(Song song) {
        nowPlayingSong = song;
        nowPlayingAction = null;
    }

    public static Modifier nowPlayingModifier(ComposerImpl composer, Modifier modifier) {
        try {
            Song song = nowPlayingSong;
            nowPlayingSong = null;
            if (song != null) nowPlayingAction = SongInfoCopy.nowPlayingSongAction(hostContext(composer), song);
            else return modifier;
        } catch (Throwable ignored) {
            return modifier;
        }
        return withLongClick(modifier, nowPlayingAction);
    }

    /** Null if the app's own modifier should be used. */
    public static Modifier nowPlayingTitleModifier(String pageId, Function1<String, Unit> onOpen) {
        try {
            Function0<Unit> action = nowPlayingAction;
            return action == null ? null
                : hostClickable(hostEmptyModifier(), action, SongInfoCopy.openPageClickAction(pageId, onOpen));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Modifier withLongClick(Modifier modifier, Function0<Unit> action) {
        try {
            return action == null ? modifier : hostClickable(modifier, action, SongInfoCopy.NO_OP);
        } catch (Throwable ignored) {
            return modifier;
        }
    }
}
