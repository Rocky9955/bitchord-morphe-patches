package app.bitchord.telegram;

import android.os.SystemClock;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Holds the answer to "where is this song?" until its opening bytes are on the phone.
 *
 * <p>BitChord asks YouTube and Telegram at the same time and plays whichever answers first; the
 * other answer is used to swap the better copy in under the music. Answering before anything is
 * downloaded wins that race every time and then leaves the listener waiting for the download.
 *
 * <p>On a good connection the opening bytes are here before YouTube answers. On a slow one, loading
 * them would only hold YouTube up, so it gets the connection to itself until the song plays.
 */
final class HeadStart {
    /** The first of the pieces BitChord reads a stream in; it starts playing once it has it. */
    static final long HEAD = 2L * 1024 * 1024;

    /** Longer than this and YouTube starts the song sooner. */
    static long QUICK_MS = 2500;

    /** How long YouTube has the connection to itself; it may have nothing to play. */
    static long REST_MS = 3000;

    /** BitChord drops a lookup after 20 seconds, search included. */
    static long WAIT_MS = 14000;

    /** A wait this young may belong to the song that was just chosen. */
    static long YOUNG_MS = 400;

    private static final class Wait {
        final Thread thread = Thread.currentThread();
        final long began = SystemClock.elapsedRealtime();
        boolean skipped;

        long left() {
            return Math.max(1, WAIT_MS - (SystemClock.elapsedRealtime() - began));
        }
    }

    private static final List<Wait> waits = new ArrayList<>();

    /** One song's opening at a time: BitChord also looks up the songs that come next. */
    private static final ReentrantLock line = new ReentrantLock(true);

    private static String current;
    private static boolean playing;

    private HeadStart() {}

    /** Waits for the opening bytes, then returns the file's header if it is known by then. */
    static JSONObject ready(TelegramBridge bridge, JSONObject row, JSONObject header)
            throws Exception {
        int file = row.optInt("file");
        long size = row.optLong("size");
        if (file <= 0 || size <= 0) {
            bridge.warmTrack(row);
            return header;
        }
        long head = Math.min(size, HEAD);
        boolean arrived = false;
        Wait wait = new Wait();
        synchronized (waits) {
            waits.add(wait);
        }
        try {
            if (line.tryLock(wait.left(), TimeUnit.MILLISECONDS))
                try {
                    boolean started = playing();
                    arrived = load(bridge, file, head, started ? wait.left() : QUICK_MS);
                    if (!arrived && !started) {
                        // With half of it here, the rest comes sooner than YouTube would.
                        if (have(bridge, file) < head / 2) rest();
                        arrived = load(bridge, file, head, wait.left());
                    }
                } finally {
                    line.unlock();
                }
        } catch (CancellationException | InterruptedException stopped) {
            // A cancellation would be taken for one of BitChord's own; to it this is a failed look.
            throw new IOException(
                    wait.skipped ? "Another song was chosen" : "Telegram read cancelled", stopped);
        } finally {
            synchronized (waits) {
                waits.remove(wait);
                // The thread goes back to BitChord's pool; don't hand it over interrupted.
                if (wait.skipped) Thread.interrupted();
            }
        }
        long took = SystemClock.elapsedRealtime() - wait.began;
        if (took >= 100)
            HostLog.d(
                    "Unofficial Telegram "
                            + (arrived ? "had the start of '" : "is still loading '")
                            + row.optString("title")
                            + "' after "
                            + took
                            + "ms");
        return header != null ? header : bridge.formats.get(row.optString("id"));
    }

    /** Whether the opening bytes arrived in time; what did arrive stays on the phone. */
    private static boolean load(TelegramBridge bridge, int file, long head, long millis)
            throws Exception {
        try {
            bridge.streams.download(
                    new TdApi.DownloadFile(file, 30, 0, head, false),
                    TelegramStreamCoordinator.Consumer.PREVIEW,
                    millis);
            return true;
        } catch (SocketTimeoutException slow) {
            return false;
        }
    }

    private static long have(TelegramBridge bridge, int file) {
        TelegramStreamCoordinator.State state = bridge.streams.coordinator.state(file);
        return state == null ? 0 : state.prefixAt(0);
    }

    private static boolean playing() {
        synchronized (waits) {
            return playing;
        }
    }

    /** Leaves the connection to YouTube until the song plays. */
    private static void rest() throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + REST_MS;
        synchronized (waits) {
            for (long left = REST_MS;
                    !playing && left > 0;
                    left = end - SystemClock.elapsedRealtime()) waits.wait(left);
        }
    }

    /** The player started, stopped or moved to another song. Runs on the player's thread. */
    static void state(Player player, boolean isPlaying) {
        MediaItem item = player == null ? null : player.getCurrentMediaItem();
        String id = item == null ? null : item.mediaId;
        long now = SystemClock.elapsedRealtime();
        synchronized (waits) {
            playing = isPlaying;
            if (isPlaying) waits.notifyAll();
            // Swapping a better copy in is a move too, to the same song.
            if (id == null || id.equals(current)) return;
            current = id;
            // Another song was chosen: stop loading the start of the ones asked for before it.
            for (Wait wait : waits)
                if (!wait.skipped && now - wait.began > YOUNG_MS) {
                    wait.skipped = true;
                    wait.thread.interrupt();
                }
        }
    }
}
