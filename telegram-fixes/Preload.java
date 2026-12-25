package app.bitchord.telegram;

import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Loads the opening of the song after the current one, if it is archived. BitChord opens the next
 * song only near the end of the current one, too late for a listener who presses Next.
 */
final class Preload {
    /** How long a song plays before the one after it is loaded, so the two don't compete. */
    static long SETTLED_MS = 4000;

    static final Pattern GUESTS =
            Pattern.compile("(?i)\\s*[(\\[](?:feat|ft|featuring|with)\\b[^)\\]]*[)\\]]");

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService worker =
            Executors.newSingleThreadExecutor(
                    task -> {
                        Thread thread = new Thread(task, "Telegram preload");
                        thread.setDaemon(true);
                        thread.setPriority(Thread.MIN_PRIORITY);
                        return thread;
                    });

    private static String last;
    private static Runnable waiting;
    private static Thread loading;
    private static int loadingFile;

    private Preload() {}

    /** Something plays: once it has settled, get the song after it. Runs on the player's thread. */
    static synchronized void next(Player player) {
        if (waiting != null) main.removeCallbacks(waiting);
        main.postDelayed(waiting = () -> loadNext(player), SETTLED_MS);
    }

    private static void loadNext(Player player) {
        try {
            int index = player.getNextMediaItemIndex();
            if (index < 0 || !player.isPlaying()) return;
            MediaItem item = player.getMediaItemAt(index);
            String id = item.mediaId;
            if (id == null || id.equals(last) || item.mediaMetadata == null) return;
            last = id;
            String title = PlaybackPolicy.text(item.mediaMetadata.title);
            String artist = PlaybackPolicy.text(item.mediaMetadata.artist);
            if (!title.isEmpty()) worker.execute(() -> load(id, title, artist));
        } catch (Throwable ignored) {
            // The song is then loaded when it starts.
        }
    }

    /** Another song is being asked for, so whatever else is loading can wait. */
    static synchronized void giveWay(int file) {
        if (loading != null && loadingFile != file) loading.interrupt();
    }

    private static synchronized void loading(Thread thread, int file) {
        loading = thread;
        loadingFile = file;
    }

    /** The file that the archiver saved for this song, whatever its title is. */
    private static JSONObject linked(TelegramBridge bridge, String id) {
        ArchiveMappings.Entry entry = bridge.archiveMappings.get(id);
        try {
            return entry == null ? null : bridge.resolveTrack(entry.trackId());
        } catch (Exception gone) {
            return null;
        }
    }

    private static JSONObject search(TelegramBridge bridge, String title, String artist)
            throws Exception {
        // Guests are named in one catalogue and not in another; BitChord leaves them out too.
        String plain = GUESTS.matcher(title).replaceAll(" ").trim();
        for (String words : new String[] {plain + " " + TrackNames.primaryArtist(artist), plain}) {
            JSONObject found = LegendMatch.match(plain, artist, "", bridge.searchTracks(words, true));
            if (found != null) return bridge.resolveTrack(found.getString("id"));
        }
        return null;
    }

    private static void load(String id, String title, String artist) {
        TelegramBridge bridge = TelegramBridge.instance;
        if (bridge == null || !bridge.ready()) return;
        try {
            for (int i = 0; HeadStart.busy(); i++) {
                if (i >= 40) return;
                Thread.sleep(250);
            }
            JSONObject row = linked(bridge, id);
            if (row == null) row = search(bridge, title, artist);
            if (row == null || row.optInt("file") <= 0) return;
            int file = row.optInt("file");
            long size = row.optLong("size"), began = System.nanoTime(), bytes = 0;
            loading(Thread.currentThread(), file);
            for (long need = Math.min(size, HeadStart.HEAD); need > bytes; ) {
                bridge.streams.download(
                        new TdApi.DownloadFile(file, 2, 0, bytes = need, false),
                        TelegramStreamCoordinator.Consumer.DOWNLOAD,
                        20000);
                need = Math.min(size, HeadStart.musicStarts(bridge, file, bytes) + HeadStart.FIRST);
            }
            HostLog.d(
                    "Unofficial Telegram has the start of the next song, '"
                            + title
                            + "' ("
                            + bytes / 1024
                            + " kB in "
                            + (System.nanoTime() - began) / 1000000
                            + "ms)");
        } catch (Throwable ignored) {
            // Then the song is loaded when it is chosen.
        } finally {
            loading(null, 0);
            Thread.interrupted();
        }
    }
}
