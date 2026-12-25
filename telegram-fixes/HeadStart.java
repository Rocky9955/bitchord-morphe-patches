package app.bitchord.telegram;

import android.os.Looper;
import android.os.SystemClock;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import kotlinx.coroutines.Job;

/**
 * Holds the answer to "where is this song?" until its opening bytes are on the phone.
 *
 * <p>BitChord asks YouTube and Telegram at the same time and plays whichever answers first; the
 * other answer is used to swap the better copy in under the music. Answering before anything is
 * downloaded wins that race every time and then leaves the listener waiting for the download.
 *
 * <p>On a good connection the opening bytes are here before YouTube answers. On a slow one, loading
 * them would only hold YouTube up, so it gets the connection to itself until the song plays.
 *
 * <p>For a song that is only next in line there is no hurry, so BitChord waits for Telegram's answer
 * ({@link #hold}) and the song is lossless from its first sound. {@link Preload} has the opening of
 * the next song ready for a listener who doesn't let the current one finish.
 */
public final class HeadStart {
    /** The first of the pieces BitChord reads a stream in; with this much any song can start. */
    static final long HEAD = 2L * 1024 * 1024;

    /** This much will do when the rest arrives much faster than it is played. */
    static final long FIRST = 512L * 1024;

    /** Covers inside a file come before its music; a file with more than this is taken as it is. */
    static final long MOST_COVER = 8L * 1024 * 1024;

    /** Longer than this and YouTube starts the song sooner. */
    static long QUICK_MS = 2500;

    /** How long YouTube has the connection to itself; it may have nothing to play. */
    static long REST_MS = 3000;

    /** BitChord drops a lookup after 20 seconds, search included. */
    static long WAIT_MS = 14000;

    /** A wait this young may belong to the song that was just chosen. */
    static long YOUNG_MS = 400;

    /** How long to wait for the lookup of a song that is only next in line. */
    static long HOLD_MS = 12000;

    /** The same while nothing plays: it may be the song that was just chosen. */
    static long UNSURE_MS = 1500;

    /** And for the song that was chosen: a moment less than YouTube usually takes. */
    static long CHOSEN_MS = 900;

    /** Bytes per second; below this YouTube is not kept waiting. */
    static final double FAST = 400_000;

    private static final class Wait {
        final Thread thread = Thread.currentThread();
        final long began = SystemClock.elapsedRealtime();
        final String title, track;
        boolean skipped;

        Wait(JSONObject row) {
            title = row.optString("title");
            track = row.optString("id");
        }

        long left() {
            return Math.max(1, WAIT_MS - (SystemClock.elapsedRealtime() - began));
        }
    }

    private static final List<Wait> waits = new ArrayList<>();

    /** One song's opening at a time: BitChord also looks up the songs that come next. */
    private static final ReentrantLock line = new ReentrantLock(true);

    private static final ExecutorService loaders =
            Executors.newCachedThreadPool(
                    task -> {
                        Thread thread = new Thread(task, "Telegram opening");
                        thread.setDaemon(true);
                        return thread;
                    });

    private static volatile String current;
    private static volatile String currentTitle = "";
    private static boolean playing;
    private static long stopped;

    /** Bytes per second that the last opening came in at. */
    static volatile double speed;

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
        Wait wait = new Wait(row);
        synchronized (waits) {
            waits.add(wait);
        }
        Preload.giveWay(file);
        try {
            if (line.tryLock(wait.left(), TimeUnit.MILLISECONDS))
                try {
                    boolean started = playing();
                    arrived = load(bridge, row, wait, started ? wait.left() : QUICK_MS);
                    if (!arrived && !started) {
                        // With half of it here, the rest comes sooner than YouTube would.
                        if (have(bridge, file) < head / 2) rest();
                        arrived = load(bridge, row, wait, wait.left());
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
        HostLog.d(
                "Unofficial Telegram "
                        + (arrived ? "had the start of '" : "is still loading '")
                        + wait.title
                        + "' after "
                        + took
                        + "ms ("
                        + have(bridge, file) / 1024
                        + " kB)");
        return header != null ? header : bridge.formats.get(row.optString("id"));
    }

    /** Whether the opening bytes arrived in time; what did arrive stays on the phone. */
    private static boolean load(TelegramBridge bridge, JSONObject row, Wait wait, long millis)
            throws Exception {
        int file = row.optInt("file"), seconds = row.optInt("duration");
        long size = row.optLong("size"), began = SystemClock.elapsedRealtime();
        long need = Math.min(size, HEAD);
        // The song that plays comes first; BitChord waits for that of the next one.
        TelegramStreamCoordinator.Consumer how =
                isCurrent(wait) || !playing()
                        ? TelegramStreamCoordinator.Consumer.PREVIEW
                        : TelegramStreamCoordinator.Consumer.DOWNLOAD;
        Future<?> loading = start(bridge, file, need, how);
        try {
            while (true) {
                boolean done = loading.isDone();
                long here = have(bridge, file);
                long took = SystemClock.elapsedRealtime() - began;
                long music = musicStarts(bridge, file, here);
                if (enough(here - music, took, size, seconds)) {
                    if (took > 100) speed = here * 1000.0 / took;
                    return true;
                }
                if (done || here >= need) {
                    if (done) loading.get();
                    if (took > 100) speed = here * 1000.0 / took;
                    long more = Math.min(size, music + FIRST);
                    if (more <= need) return true;
                    // A large cover filled what is here.
                    loading.cancel(true);
                    loading = start(bridge, file, need = more, how);
                }
                if (took >= millis) return false;
                Thread.sleep(Math.min(25, millis - took));
            }
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof SocketTimeoutException) return false;
            if (cause instanceof Exception) throw (Exception) cause;
            throw failed;
        } finally {
            loading.cancel(true);
        }
    }

    private static Future<?> start(
            TelegramBridge bridge, int file, long bytes, TelegramStreamCoordinator.Consumer how) {
        return loaders.submit(
                () -> {
                    bridge.streams.download(
                            new TdApi.DownloadFile(file, 30, 0, bytes, false),
                            how,
                            WAIT_MS * 2);
                    return null;
                });
    }

    /** With this much music here after this long, does the download stay ahead of the player? */
    static boolean enough(long music, long took, long size, int seconds) {
        if (music < FIRST || seconds <= 0) return false;
        // What was here from the start says nothing about the connection; the last song does.
        double rate = took < 50 ? speed : music * 1000.0 / took;
        return rate >= Math.max(3.0 * size / seconds, FAST);
    }

    static long musicStarts(TelegramBridge bridge, int file, long here) {
        TelegramStreamCoordinator.State state = bridge.streams.coordinator.state(file);
        if (here < 64 * 1024 || state == null || state.path == null || state.path.isEmpty()) return 0;
        try (RandomAccessFile bytes = new RandomAccessFile(state.path, "r")) {
            return musicStarts(bytes, Math.min(here, bytes.length()));
        } catch (IOException unreadable) {
            return 0;
        }
    }

    /**
     * Where the music starts in a FLAC or MP4 file, as far as its first bytes tell: a cover that
     * isn't completely here yet still says how long it is. 0 when there is nothing to tell.
     */
    static long musicStarts(RandomAccessFile bytes, long here) throws IOException {
        bytes.seek(0);
        long at = 0;
        if (here >= 8 && bytes.readInt() == 0x664c6143) { // "fLaC", then blocks: last?, type, length
            at = 4;
            while (at + 4 <= here) {
                bytes.seek(at);
                int block = bytes.readInt();
                at += 4 + (block & 0xffffff);
                if (block < 0) break;
            }
        } else {
            while (at + 8 <= here) {
                bytes.seek(at);
                long length = bytes.readInt() & 0xffffffffL;
                int type = bytes.readInt();
                if (at == 0 && type != 0x66747970) return 0; // "ftyp"
                if (type == 0x6d646174 || length < 8) break; // "mdat"
                at += length;
            }
        }
        return at > MOST_COVER ? 0 : at;
    }

    static long have(TelegramBridge bridge, int file) {
        TelegramStreamCoordinator.State state = bridge.streams.coordinator.state(file);
        return state == null ? 0 : state.prefixAt(0);
    }

    private static boolean playing() {
        synchronized (waits) {
            return playing;
        }
    }

    static boolean busy() {
        synchronized (waits) {
            return !waits.isEmpty();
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

    /**
     * BitChord has asked YouTube and Telegram for this song and is about to take the first answer.
     * Waits for Telegram's while there is no hurry: long if the song is only next in line, a moment if
     * it was chosen. The wait ends at once when the lookup finds nothing.
     */
    public static void hold(String videoId, Object lookup) {
        try {
            if (videoId == null
                    || !(lookup instanceof Job)
                    || Looper.myLooper() == Looper.getMainLooper()) return;
            Job telegram = (Job) lookup;
            long began = SystemClock.elapsedRealtime(), held;
            synchronized (waits) {
                while (telegram.isActive()) {
                    long left = patience(videoId, began) - SystemClock.elapsedRealtime();
                    if (left <= 0) break;
                    waits.wait(Math.min(left, 20));
                }
                held = SystemClock.elapsedRealtime() - began;
            }
            if (held >= 20)
                HostLog.d("Unofficial Telegram was waited for " + held + "ms (" + videoId + ")");
        } catch (InterruptedException stopped) {
            // The player gave up this load and starts another. Going on would settle for YouTube.
            Thread.currentThread().interrupt();
            HeadStart.<RuntimeException>rethrow(new InterruptedIOException("No longer wanted"));
        }
    }

    /** BitChord's method declares no exceptions, as Kotlin has none to declare; its caller expects this one. */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void rethrow(Throwable failure) throws T {
        throw (T) failure;
    }

    /** Until when a lookup that began then is waited for. */
    private static long patience(String videoId, long began) {
        if (current == null) return 0;
        if (!videoId.equals(current)) {
            long end = began + HOLD_MS;
            return playing ? end : Math.min(end, Math.max(began, stopped) + UNSURE_MS);
        }
        return speed == 0 || speed >= FAST ? began + CHOSEN_MS : 0;
    }

    /** The player started, stopped or moved to another song. Runs on the player's thread. */
    static void state(Player player, boolean isPlaying) {
        MediaItem item = player == null ? null : player.getCurrentMediaItem();
        String id = item == null ? null : item.mediaId;
        long now = SystemClock.elapsedRealtime();
        synchronized (waits) {
            if (playing && !isPlaying) stopped = now;
            playing = isPlaying;
            waits.notifyAll();
            // Swapping a better copy in is a move too, to the same song.
            if (id != null && !id.equals(current)) {
                current = id;
                CharSequence title = item.mediaMetadata == null ? null : item.mediaMetadata.title;
                currentTitle = title == null ? "" : title.toString();
                // Another song was chosen: stop loading the start of the ones asked for before it.
                for (Wait wait : waits)
                    if (!wait.skipped
                            && now - wait.began > YOUNG_MS
                            && !isCurrent(wait)) {
                        wait.skipped = true;
                        wait.thread.interrupt();
                    }
            }
        }
        if (isPlaying) Preload.next(player);
    }

    /**
     * Whether this lookup is for the song that was chosen. The archiver's link between the two says so
     * for certain, and is all there is when a file is named in romaji or in English.
     */
    private static boolean isCurrent(Wait wait) {
        TelegramBridge bridge = TelegramBridge.instance;
        String id = current;
        ArchiveMappings.Entry linked =
                bridge == null || id == null ? null : bridge.archiveMappings.get(id);
        return linked != null && linked.trackId().equals(wait.track)
                || Titles.same(currentTitle, wait.title);
    }
}
