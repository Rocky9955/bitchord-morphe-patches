package app.bitchord.telegram;

import org.json.JSONObject;

import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Runs inside a patched BitChord's code on a phone, see title_test.py. Reads one case a line, fields
 * split by tabs, and answers with its number and true or false:
 * A wanted, title of the file, seconds, seconds: TelegramMatch.accepts()
 * S wanted, title of the file: Titles.same()
 * F title, artist, seconds, then those of the file, then those of the archiver's link or nothing:
 *   the whole way, from BitChord's search words to its choice
 */
public class TitleTest {
    static final long CHAT = -100123, MESSAGE = 77L << 20;

    static Constructor<?> song, target;
    static Method best, queries;

    public static void main(String[] args) throws Exception {
        String data = "com.music.bitchord.data.";
        song = largest(Class.forName(data + "model.Song"));
        for (Constructor<?> c : Class.forName(data + "sources.TrackMatcher$Target").getDeclaredConstructors())
            if (c.getParameterCount() == 6) target = c;
        target.setAccessible(true);
        for (Method m : Class.forName(data + "sources.TrackMatcher").getDeclaredMethods()) {
            m.setAccessible(true);
            if (m.getName().equals("best")) best = m;
            if (m.getName().equals("queries")) queries = m;
        }
        PrintStream out = new PrintStream(System.out, false, "UTF-8");
        int n = 0;
        for (String line : new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8).split("\n")) {
            String[] c = line.split("\t", -1);
            Object answer;
            try {
                switch (c[0]) {
                    case "A":
                        answer = TelegramMatch.accepts(c[1], Integer.valueOf(c[3]), c[2], Integer.parseInt(c[4]));
                        break;
                    case "S":
                        answer = Titles.same(c[1], c[2]);
                        break;
                    default:
                        answer = chosen(c);
                }
            } catch (Throwable e) {
                answer = e.getCause() == null ? e : e.getCause();
            }
            out.println(n++ + "\t" + answer);
        }
        out.flush();
        System.exit(0);
    }

    static boolean chosen(String[] c) throws Exception {
        Object wanted = target.newInstance(c[1], c[2], Integer.valueOf(c[3]), null, null, false);
        ArchiveMappings links = new ArchiveMappings(null);
        if (c.length > 7) links.put("video", CHAT, MESSAGE, c[7], c[8], Integer.parseInt(c[9]), "");
        for (Object query : (List<?>) queries.invoke(null, wanted)) {
            JSONObject file =
                    new JSONObject()
                            .put("id", CHAT + "_" + MESSAGE)
                            .put("title", c[4])
                            .put("artist", c[5])
                            .put("duration", Integer.parseInt(c[6]));
            List<ArchiveMappings.Entry> linked = links.matchingQuery((String) query, Collections.singleton(CHAT));
            if (!linked.isEmpty()) file = ArchiveMappings.apply(file, linked.get(0));
            else if (!IndexStore.matches(IndexStore.text(file), TrackNames.words((String) query))) continue;
            List<Object> found = new ArrayList<>(Collections.singletonList(asSong(file)));
            if (best.invoke(null, found, wanted) != null) return true;
        }
        return false;
    }

    static Constructor<?> largest(Class<?> type) {
        Constructor<?> largest = type.getDeclaredConstructors()[0];
        for (Constructor<?> c : type.getDeclaredConstructors())
            if (c.getParameterCount() > largest.getParameterCount()) largest = c;
        largest.setAccessible(true);
        return largest;
    }

    /** BitChord's own class. Its last parameter says which of the others take their default: all. */
    static Object asSong(JSONObject file) throws Exception {
        Class<?>[] types = song.getParameterTypes();
        Object[] values = new Object[types.length];
        for (int i = 0; i < types.length; i++)
            values[i] =
                    types[i] == String.class ? ""
                    : types[i] == boolean.class ? (Object) false
                    : types[i] == int.class ? (Object) (-1)
                    : types[i] == List.class ? Collections.emptyList()
                    : null;
        Object made = song.newInstance(values);
        int seconds = file.getInt("duration");
        set(made, "videoId", "src:telegram-native::" + file.getString("id"));
        set(made, "title", file.getString("title"));
        set(made, "artist", file.getString("artist"));
        set(made, "durationText", String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60));
        return made;
    }

    static void set(Object of, String name, Object value) throws Exception {
        Field field = of.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(of, value);
    }
}
