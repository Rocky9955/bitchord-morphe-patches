package app.bitchord.telegram;

import com.sun.net.httpserver.HttpServer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.tools.ToolProvider;

/** Puts the playlist into several imaginary BitChord versions, each with its own class loader. */
public class PicksTest {
    static final String FLOW =
            "package kotlinx.coroutines.flow; public final class StateFlowImpl { private Object v = new java.util.ArrayList<Object>();"
                    + " public Object getValue() { return v; }"
                    + " public boolean compareAndSet(Object a, Object b) { if (!v.equals(a)) return false; v = b; return true; } }";
    static final String PLAYLIST =
            "package com.music.bitchord.data.spotify; import java.util.List; public final class LocalPlaylist {"
                    + " public final String id, title; public final List songs;"
                    + " public LocalPlaylist(String id, String title, List songs) { this.id = id; this.title = title; this.songs = songs; } }";
    static final String STORE =
            "package com.music.bitchord.data.spotify; public abstract class LocalPlaylistStore {"
                    + " public static final kotlinx.coroutines.flow.StateFlowImpl _playlists = new kotlinx.coroutines.flow.StateFlowImpl(); }";
    static final String KNOWN = "String videoId, String title, String artist, String thumbnailUrl, String durationText";

    public static int n;

    static void ok(boolean b, String s) {
        if (!b) throw new AssertionError(s);
        n++;
    }

    /** Song with these fields. As in Kotlin, the last constructor has bits for the fields to fill in. */
    static String song(String fields, boolean defaults, String marker) {
        String[] all = fields.split(", ");
        StringBuilder declared = new StringBuilder(), set = new StringBuilder(), filled = new StringBuilder(), pass = new StringBuilder();
        int masks = (all.length + 31) / 32;
        for (int i = 0; i < all.length; i++) {
            String type = all[i].split(" ")[0], name = all[i].split(" ")[1];
            String other = type.equals("List") ? "java.util.Collections.emptyList()" : type.equals("boolean") ? "false" : type.equals("int") ? "0" : "null";
            declared.append("public final ").append(all[i]).append("; ");
            // Like Kotlin's checks for fields that can't be null.
            String check = type.equals("List") ? "java.util.Objects.requireNonNull(" + name + ")" : name;
            set.append("this.").append(name).append(" = ").append(check).append("; ");
            filled.append("(m").append(i / 32).append(" & (1 << ").append(i % 32).append(")) != 0 ? ").append(other).append(" : ").append(name);
            if (i < all.length - 1) filled.append(", ");
        }
        for (int i = 0; i < masks; i++) pass.append(", int m").append(i);
        return "package com.music.bitchord.data.model; import java.util.List; public final class Song { "
                + declared + "public Song(" + fields + ") { " + set + "} "
                + (defaults ? "public Song(" + fields + pass + marker + ") { this(" + filled + "); } " : "") + "}";
    }

    static String more(int count) {
        StringBuilder s = new StringBuilder(KNOWN + ", String artistId, List artists, String albumId, String albumName, boolean isVideo");
        for (int i = 10; i < count; i++) s.append(i % 5 == 0 ? ", List" : i % 5 == 1 ? ", boolean" : ", String").append(" f").append(i);
        return s.toString();
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            run(args[0].equals("shown"), args[1].equals("stored"));
            return;
        }
        String marker = "package kotlin.jvm.internal; public final class DefaultConstructorMarker {}";
        try (var files = Files.walk(Files.createTempDirectory("picks"))) {
            Path root = files.findFirst().get();
            version(root, "1.12", "shown", "stored", song(more(29), true, ""), PLAYLIST, STORE);
            version(root, "two more fields", "shown", "stored", song(more(31), true, ""), PLAYLIST, STORE);
            version(root, "exactly 32", "shown", "stored", song(more(32), true, ""), PLAYLIST, STORE);
            version(root, "two numbers for the defaults", "shown", "stored", song(more(33), true, ""), PLAYLIST, STORE);
            version(root, "70 fields", "shown", "stored", song(more(70), true, ""), PLAYLIST, STORE);
            version(root, "a number as last field", "shown", "stored", song(more(30) + ", int plays", true, ""), PLAYLIST, STORE);
            version(root, "not shrunk", "shown", "stored", song(more(29), true, ", kotlin.jvm.internal.DefaultConstructorMarker x"), PLAYLIST, STORE, marker);
            version(root, "a number last and no defaults", "later", "stored", song(more(30) + ", int plays", false, ""), PLAYLIST, STORE);
            version(root, "another order", "later", "stored", song(more(29).replace("String title, String artist", "String artist, String title"), true, ""), PLAYLIST, STORE);
            version(root, "renamed field", "later", "stored", song(more(29).replace("durationText", "length"), true, ""), PLAYLIST, STORE);
            version(root, "no default values", "later", "stored", song(more(29), false, ""), PLAYLIST, STORE);
            version(root, "other playlist class", "later", "stored", song(more(29), true, ""), PLAYLIST.replace("String id, String title", "String title, String id"), STORE);
            version(root, "playlist with a new field", "later", "stored", song(more(29), true, ""), PLAYLIST.replace("List songs)", "List songs, int kind)"), STORE);
            version(root, "store without the list", "later", "stored", song(more(29), true, ""), PLAYLIST, STORE.replace("_playlists", "_all"));
            version(root, "store moved", "later", "nowhere", song(more(29), true, ""), PLAYLIST);
        }
        text();
        System.out.println("PicksTest: " + n + " checks ok");
    }

    static void version(Path root, String name, String shown, String stored, String... sources) throws Exception {
        Path at = Files.createDirectory(root.resolve(name.replace(' ', '-')));
        List<String> compile = new ArrayList<>(List.of("-nowarn", "-Xlint:none", "-d", at.toString()));
        List<String> all = new ArrayList<>(List.of(sources));
        all.add(FLOW);
        for (String source : all) {
            String type = source.replaceAll("(?s).*?\\bclass (\\w+).*", "$1"), pack = source.replaceAll("(?s)package ([\\w.]+);.*", "$1");
            Path file = at.resolve("src/" + pack.replace('.', '/') + "/" + type + ".java");
            Files.createDirectories(file.getParent());
            Files.writeString(file, source);
            compile.add(file.toString());
        }
        ok(ToolProvider.getSystemJavaCompiler().run(null, null, null, compile.toArray(new String[0])) == 0, name + " compiles");
        // The version's classes go before the build's own stand-ins.
        List<URL> path = new ArrayList<>(List.of(at.toUri().toURL()));
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) path.add(new File(entry).toURI().toURL());
        try (URLClassLoader loader = new URLClassLoader(path.toArray(new URL[0]), ClassLoader.getPlatformClassLoader())) {
            Class<?> test = loader.loadClass(PicksTest.class.getName());
            test.getMethod("main", String[].class).invoke(null, (Object) new String[] {shown, stored});
            n += (int) test.getDeclaredField("n").get(null);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new AssertionError(name + ": " + e.getCause(), e.getCause());
        }
    }

    // ── One version ──────────────────────────────────────────────────────────

    static JSONObject answer = new JSONObject();
    static int status = 200;
    static final List<String> asked = new ArrayList<>();

    static JSONObject today(String day, int first, int count) {
        JSONArray songs = new JSONArray();
        for (int i = first; i < first + count; i++)
            songs.put(new JSONObject().put("media_id", "v" + i).put("title", "Töne " + i).put("artists", "A & B").put("duration", 185 + i)
                    .put("chat_id", -1001).put("msg_id", i).put("tdlib_msg_id", (long) i << 20).put("updated_at", "2027")
                    .put("cover", i % 2 == 0 ? "https://img/" + i : "").put("album", "Album " + i));
        return new JSONObject().put("status", "ok").put("title", "Picked for you").put("day", day).put("songs", songs);
    }

    static List<?> playlists() throws Exception {
        Object flow = field(Class.forName(Picks.STORE), null, "_playlists");
        return (List<?>) flow.getClass().getMethod("getValue").invoke(flow);
    }

    static Object field(Class<?> type, Object of, String name) throws Exception {
        return type.getField(name).get(of);
    }

    static JSONArray saved(TelegramBridge b) {
        return new JSONArray(b.context.saved.getOrDefault(Picks.PREFERENCES + "/" + Picks.KEY, "[]"));
    }

    @SuppressWarnings("unchecked")
    static void run(boolean shown, boolean stored) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            asked.add(x.getRequestURI() + " " + x.getRequestHeaders().getFirst("X-Webhook-Token"));
            byte[] body = answer.toString().getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
        try {
            TelegramBridge b = new TelegramBridge();
            Files.createDirectories(b.home.toPath());
            Files.deleteIfExists(b.home.toPath().resolve("picks.json"));
            Picks.update(b); // no archiver
            ok(asked.isEmpty(), "asked nobody");
            b.missingWebhook.url = "http://127.0.0.1:" + server.getAddress().getPort() + "/missing";
            b.missingWebhook.token = "secret";
            JSONObject mine = new JSONObject().put("id", "sp_local_1").put("title", "Mine").put("songs", new JSONArray()).put("new key", 5);
            String key = Picks.PREFERENCES + "/" + Picks.KEY;
            if (stored) b.context.saved.put(key, new JSONArray().put(mine).toString());

            answer = today("2027-01-05", 1, 120);
            Picks.update(b);
            ok(asked.get(0).equals("/missing/mappings?day= secret".replace("mappings", "picks")), asked.get(0));
            ok(b.archiveMappings.put.size() == 120 && b.archiveMappings.put.get(0).trackId().equals("v1"), "links");
            if (!stored) {
                ok(saved(b).length() == 0, "nothing is written where BitChord doesn't look");
                return;
            }
            JSONObject ours = saved(b).getJSONObject(0);
            ok(saved(b).length() == 2 && saved(b).getJSONObject(1).similar(mine), "the other playlist is untouched");
            ok(ours.getString("id").equals(Picks.ID) && ours.getString("title").equals("Picked for you"), "ours");
            JSONObject song = ours.getJSONArray("songs").getJSONObject(1);
            ok(song.similar(new JSONObject().put("videoId", "v2").put("title", "Töne 2").put("artist", "A & B").put("isVideo", false)
                    .put("durationText", "3:07").put("thumbnailUrl", "https://img/2").put("albumName", "Album 2")), song.toString());
            ok(!ours.getJSONArray("songs").getJSONObject(0).has("thumbnailUrl"), "no cover");

            if (shown) {
                ok(!playlists().isEmpty(), "not shown: " + HostLog.last);
                Object playlist = playlists().get(0);
                List<Object> songs = (List<Object>) field(playlist.getClass(), playlist, "songs");
                Object second = songs.get(1);
                ok(songs.size() == 120 && field(second.getClass(), second, "videoId").equals("v2"), "shown at once");
                ok(field(second.getClass(), second, "albumName").equals("Album 2"), "album");
                ok(field(second.getClass(), second, "thumbnailUrl").equals("https://img/2"), "cover");
                ok(((List<?>) field(second.getClass(), second, "artists")).isEmpty(), "a field with a default value");
                for (var f : second.getClass().getFields())
                    ok(f.getType() != List.class || f.get(second) != null, f + " may not be null");
            } else {
                ok(!HostLog.last.isEmpty(), "says why");
                // BitChord saves its playlists without ours. The next question puts it back.
                b.context.saved.put(key, new JSONArray().put(mine).toString());
                answer = new JSONObject().put("day", "2027-01-05");
                Picks.update(b);
                ok(saved(b).getJSONObject(0).getString("id").equals(Picks.ID), "back for the next start");
            }

            // The same day: nothing changes, not even when the owner has deleted the playlist.
            int links = b.archiveMappings.put.size();
            answer = new JSONObject().put("day", "2027-01-05");
            if (shown) b.context.saved.put(key, new JSONArray().put(mine).toString());
            Picks.update(b);
            ok(asked.get(asked.size() - 1).startsWith("/missing/picks?day=2027-01-05 "), "has that day");
            ok(b.archiveMappings.put.size() == links && (!shown || saved(b).length() == 1), "deleted for today");

            // The next day: one playlist, new songs, at the place where the owner sees it.
            b.context.saved.put(key, new JSONArray().put(mine).put(ours).put(new JSONObject(mine.toString()).put("id", "x")).toString());
            answer = today("2027-01-06", 500, 100);
            Picks.update(b);
            ok(saved(b).length() == 3 && saved(b).getJSONObject(1).getJSONArray("songs").length() == 100, "replaced in its place");
            if (shown) {
                ok(!playlists().isEmpty(), "not shown: " + HostLog.last);
                ok(playlists().size() == 1, "one playlist");
                Object playlist = playlists().get(0);
                ok(((List<?>) field(playlist.getClass(), playlist, "songs")).size() == 100, "with the new songs");
            }

            // Troubles leave everything as it is.
            String before = b.context.saved.get(key);
            for (int code : new int[] {401, 500, 404}) {
                status = code;
                answer = today("2027-01-07", 1, 100);
                try {
                    Picks.update(b);
                    ok(code == 404, "an error is reported");
                } catch (java.io.IOException e) {
                    ok(code != 404 && e.getMessage().contains("" + code), "" + e);
                }
            }
            status = 200;
            answer = today("2027-01-07", 1, 0);
            Picks.update(b);
            ok(before.equals(b.context.saved.get(key)), "nothing changed");
            b.context.saved.put(key, "not readable");
            answer = today("2027-01-08", 1, 100);
            try {
                Picks.update(b);
                ok(false, "unreadable playlists are an error");
            } catch (org.json.JSONException e) {
                ok(b.context.saved.get(key).equals("not readable"), "and stay as they are");
            }
        } finally {
            server.stop(0);
        }
    }

    static void text() {
        ok(Picks.length(5).equals("0:05") && Picks.length(65).equals("1:05") && Picks.length(600).equals("10:00"), "minutes");
        ok(Picks.length(3600).equals("1:00:00") && Picks.length(3905).equals("1:05:05") && Picks.length(7384).equals("2:03:04"), "hours");
    }
}
