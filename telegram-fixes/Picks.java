package app.bitchord.telegram;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the archiver's "Picked for you" list as a playlist in BitChord's Library. The archiver makes a
 * new one every morning; its songs are ordinary BitChord songs whose files are all archived.
 *
 * <p>There are two ways in, so that a new BitChord version doesn't end this:
 *
 * <ul>
 *   <li>{@link #show} adds the playlist to those BitChord has loaded, and it is there at once. It needs
 *       BitChord's own classes. When they have changed, it notices and leaves everything alone.
 *   <li>{@link #store} writes it where BitChord saves its playlists. BitChord has to go on reading what
 *       its earlier versions saved there, so this keeps working; the playlist appears at the next start.
 * </ul>
 */
final class Picks {
    /** BitChord's own playlists begin like this too. As it never changes, a pinned playlist stays pinned. */
    static final String ID = "sp_local_picked_for_you";

    static final String STORE = "com.music.bitchord.data.spotify.LocalPlaylistStore";
    static final String PREFERENCES = "bitchord_local_playlists", KEY = "playlists_json";

    static long DELAY_MS = 3000, PAUSE_MS = 15 * 60_000, RETRY_MS = 60_000;

    private static final int MAX_BYTES = 2 << 20;
    private static final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(
                    task -> {
                        Thread thread = new Thread(task, "Picked for you");
                        thread.setDaemon(true);
                        thread.setPriority(Thread.MIN_PRIORITY);
                        return thread;
                    });

    private static long next;

    private Picks() {}

    /** Asks for a new list, but not all the time. Called when BitChord is opened or the archiver connects. */
    static synchronized void check() {
        TelegramBridge bridge = TelegramBridge.instance;
        long now = SystemClock.elapsedRealtime();
        if (bridge == null || next != 0 && now < next) return;
        next = now + PAUSE_MS;
        worker.schedule(
                () -> {
                    try {
                        update(bridge);
                    } catch (Throwable e) {
                        HostLog.d("Picked for you: " + e);
                        synchronized (Picks.class) {
                            next = SystemClock.elapsedRealtime() + RETRY_MS;
                        }
                    }
                },
                DELAY_MS,
                TimeUnit.MILLISECONDS);
    }

    static void update(TelegramBridge bridge) throws Exception {
        MissingWebhook server = bridge.missingWebhook;
        if (!server.enabled()) return;
        File file = new File(bridge.home, "picks.json");
        JSONObject saved = read(file);
        JSONObject answer = ask(server.url(), server.token(), saved.optString("day"));
        JSONArray songs = answer.optJSONArray("songs");
        if (songs != null && songs.length() > 0) {
            List<ArchiveMappings.Entry> links = new ArrayList<>();
            JSONArray list = new JSONArray();
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.getJSONObject(i);
                ArchiveEventStream.ArchiveEvent event = ArchiveEventStream.ArchiveEvent.fromJson(song);
                ArchiveMappings.Entry link = event == null ? null : event.toMappingEntry();
                if (link == null) continue;
                links.add(link);
                list.put(forBitChord(song));
            }
            bridge.archiveMappings.putAll(links);
            saved =
                    new JSONObject()
                            .put("day", answer.optString("day"))
                            .put("title", answer.optString("title", "Picked for you"))
                            .put("songs", list);
            boolean shown = put(bridge.context, saved.getString("title"), list);
            Files.write(file.toPath(), saved.put("shown", shown).toString().getBytes(StandardCharsets.UTF_8));
            HostLog.d(
                    "Picked for you: "
                            + list.length()
                            + " songs of "
                            + saved.getString("day")
                            + (shown ? "" : ", from BitChord's next start"));
        } else if (saved.has("songs") && !saved.optBoolean("shown", true)) {
            // It waits for a start. BitChord may have saved its playlists in the meantime, without it.
            store(bridge.context, saved.getString("title"), saved.getJSONArray("songs"));
        }
    }

    private static JSONObject read(File file) {
        try {
            return new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            return new JSONObject();
        }
    }

    /** The current list, or just its day if that is the one we have. */
    private static JSONObject ask(String url, String token, String day) throws Exception {
        String address = MissingWebhook.mappingsUrl(url).replaceFirst("mappings(?=$|\\?)", "picks");
        address += (address.contains("?") ? "&" : "?") + "day=" + URLEncoder.encode(day, "UTF-8");
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        try {
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            if (!token.isEmpty()) connection.setRequestProperty("X-Webhook-Token", token);
            int code = connection.getResponseCode();
            if (code == 404) return new JSONObject(); // an archiver without this feature
            if (code != 200) throw new IOException("the archiver answered " + code);
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] part = new byte[16384];
                for (int n; (n = in.read(part)) > 0; all.write(part, 0, n))
                    if (all.size() > MAX_BYTES) throw new IOException("the list is too long");
            }
            return new JSONObject(new String(all.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            connection.disconnect();
        }
    }

    /** A song in the form in which BitChord saves the songs of its playlists. */
    static JSONObject forBitChord(JSONObject song) throws JSONException {
        JSONObject out =
                new JSONObject()
                        .put("videoId", song.getString("media_id"))
                        .put("title", song.optString("title"))
                        .put("artist", song.optString("artists"))
                        .put("isVideo", false);
        int seconds = song.optInt("duration");
        if (seconds > 0) out.put("durationText", length(seconds));
        if (!song.optString("cover").isEmpty()) out.put("thumbnailUrl", song.getString("cover"));
        if (!song.optString("album").isEmpty()) out.put("albumName", song.getString("album"));
        return out;
    }

    static String length(int seconds) {
        String text = seconds / 60 % 60 + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
        return seconds < 3600 ? text : seconds / 3600 + ":" + (seconds / 60 % 60 < 10 ? "0" : "") + text;
    }

    /** Whether the playlist is there now. Otherwise it is there from BitChord's next start. */
    static boolean put(Context context, String title, JSONArray songs) throws Exception {
        boolean shown = false;
        try {
            shown = show(title, songs);
        } catch (ReflectiveOperationException | RuntimeException e) {
            HostLog.d("Picked for you: this BitChord can't take a playlist while it runs: " + e);
        }
        store(context, title, songs);
        return shown;
    }

    // ── While BitChord runs ──────────────────────────────────────────────────

    static boolean show(String title, JSONArray from) throws ReflectiveOperationException {
        Object flow = read(Class.forName(STORE), null, "_playlists");
        List<Object> songs = new ArrayList<>();
        Constructor<?> make = songMaker(Class.forName("com.music.bitchord.data.model.Song"));
        for (int i = 0; i < from.length(); i++) songs.add(song(make, from.optJSONObject(i)));
        Class<?> type = Class.forName("com.music.bitchord.data.spotify.LocalPlaylist");
        Object ours =
                type.getConstructor(String.class, String.class, List.class).newInstance(ID, title, songs);
        if (!ID.equals(read(type, ours, "id")) || !title.equals(read(type, ours, "title")))
            throw new NoSuchMethodException("LocalPlaylist is a different one");
        Method value = flow.getClass().getMethod("getValue");
        Method swap = flow.getClass().getMethod("compareAndSet", Object.class, Object.class);
        for (int attempt = 0; attempt < 10; attempt++) {
            List<?> before = (List<?>) value.invoke(flow);
            List<Object> all = new ArrayList<>(before);
            int at = -1;
            for (int i = 0; i < all.size() && at < 0; i++)
                if (ID.equals(read(type, all.get(i), "id"))) at = i;
            if (at < 0) all.add(0, ours);
            else all.set(at, ours);
            if ((Boolean) swap.invoke(flow, before, all)) return true;
        }
        return false;
    }

    /**
     * The constructor that Kotlin's default values go through: all fields, then an int for every 32 of
     * them, whose bits say which ones to fill in. Fields that a later version adds get their defaults.
     */
    static Constructor<?> songMaker(Class<?> song) throws NoSuchMethodException {
        Constructor<?> longest = null; // the one that takes the fields alone is shorter
        for (Constructor<?> c : song.getDeclaredConstructors())
            if (longest == null || c.getParameterCount() > longest.getParameterCount()) longest = c;
        Class<?>[] types = longest == null ? new Class<?>[0] : longest.getParameterTypes();
        boolean fits = fields(types) >= 5;
        for (int i = 0; i < 5 && fits; i++) fits = types[i] == String.class;
        if (!fits) throw new NoSuchMethodException("Song has no constructor with default values");
        longest.setAccessible(true);
        return longest;
    }

    /** How many of these parameters are fields, or 0 if this isn't a constructor with default values. */
    private static int fields(Class<?>[] types) {
        int end = types.length;
        if (end > 0 && types[end - 1].getName().endsWith("DefaultConstructorMarker")) end--;
        for (int masks = 1; masks < end; masks++) {
            if (types[end - masks] != int.class) return 0;
            if ((end - masks + 31) / 32 == masks) return end - masks;
        }
        return 0;
    }

    static Object song(Constructor<?> make, JSONObject from) throws ReflectiveOperationException {
        String[] names = {"videoId", "title", "artist", "thumbnailUrl", "durationText"};
        Class<?>[] types = make.getParameterTypes();
        int fields = fields(types);
        Object[] values = new Object[types.length];
        for (int i = 0; i < types.length; i++) values[i] = nothing(types[i]);
        for (int i = 0; i < names.length; i++) values[i] = from.has(names[i]) ? from.optString(names[i]) : null;
        for (int i = 0; i * 32 < fields; i++) values[fields + i] = i == 0 ? -1 << names.length : -1;
        Object song = make.newInstance(values);
        for (int i = 0; i < names.length; i++)
            if (!Objects.equals(values[i], read(make.getDeclaringClass(), song, names[i])))
                throw new NoSuchFieldException("Song has its fields in another order");
        try {
            Field album = make.getDeclaringClass().getDeclaredField("albumName");
            album.setAccessible(true);
            if (from.has("albumName")) album.set(song, from.optString("albumName"));
        } catch (ReflectiveOperationException e) {
            // A song without its album's name plays just as well.
        }
        return song;
    }

    private static Object nothing(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }

    private static Object read(Class<?> type, Object from, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(from);
    }

    // ── Where BitChord saves its playlists ───────────────────────────────────

    static void store(Context context, String title, JSONArray songs) throws JSONException {
        SharedPreferences saved = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        String old = saved.getString(KEY, null);
        if (old == null && !exists(STORE)) {
            HostLog.d("Picked for you: this BitChord keeps its playlists in another place");
            return;
        }
        saved.edit().putString(KEY, with(old, title, songs)).apply();
    }

    /** The saved playlists with ours in its old place, or in front. The others stay as they are. */
    static String with(String old, String title, JSONArray songs) throws JSONException {
        JSONObject ours = new JSONObject().put("id", ID).put("title", title).put("songs", songs);
        JSONArray before = old == null ? new JSONArray() : new JSONArray(old);
        List<Object> all = new ArrayList<>();
        int at = -1;
        for (int i = 0; i < before.length(); i++) {
            JSONObject other = before.optJSONObject(i);
            if (other != null && ID.equals(other.optString("id"))) {
                if (at < 0) at = all.size();
            } else {
                all.add(before.get(i));
            }
        }
        all.add(Math.max(at, 0), ours);
        return new JSONArray(all).toString();
    }

    private static boolean exists(String type) {
        try {
            Class.forName(type);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
