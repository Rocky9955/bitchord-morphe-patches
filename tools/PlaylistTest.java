package app.bitchord.telegram;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Adds the "Picked for you" playlist to the playlist store of the real app. See playlist_test.py. */
public class PlaylistTest {
    public static void main(String[] args) throws Exception {
        JSONArray songs = new JSONArray();
        for (int i = 0; i < 120; i++)
            songs.put(Picks.forBitChord(new JSONObject().put("media_id", "video" + i).put("title", "Töne " + i)
                    .put("artists", "A & B").put("duration", 185).put("cover", "https://img/" + i).put("album", "Album")));
        String id = (String) Class.forName("app.bitchord.telegram.Picks").getDeclaredField("ID").get(null);
        for (int day = 0; day < 3; day++) {
            boolean shown = Picks.show("Picked for you", songs);
            Object flow = field(Class.forName("com.music.bitchord.data.spotify.LocalPlaylistStore"), null, "_playlists");
            List<?> all = new ArrayList<>((List<?>) flow.getClass().getMethod("getValue").invoke(flow));
            Object ours = all.get(0);
            List<?> list = (List<?>) field(ours.getClass(), ours, "songs");
            say(shown && all.size() == 1 && list.size() == 120, "day " + day + ": one playlist with " + list.size() + " songs");
            say(id.equals(field(ours.getClass(), ours, "id")), "its ID is " + id);
        }
        Object flow = field(Class.forName("com.music.bitchord.data.spotify.LocalPlaylistStore"), null, "_playlists");
        Object ours = ((List<?>) flow.getClass().getMethod("getValue").invoke(flow)).get(0);
        Object song = ((List<?>) field(ours.getClass(), ours, "songs")).get(7);
        StringBuilder filled = new StringBuilder();
        for (Field f : song.getClass().getDeclaredFields()) {
            f.setAccessible(true);
            Object value = f.get(song);
            if (value != null) filled.append(' ').append(f.getName()).append('=').append(value);
        }
        System.out.println("song:" + filled);
        for (String[] want : new String[][] {{"videoId", "video7"}, {"title", "Töne 7"}, {"artist", "A & B"},
                {"thumbnailUrl", "https://img/7"}, {"durationText", "3:05"}, {"albumName", "Album"}})
            say(want[1].equals(field(song.getClass(), song, want[0])), want[0]);
        // BitChord compares, prints and sorts songs. A field that may not be null and is, fails here.
        say(song.hashCode() != 0 && song.toString().contains("video7") && song.equals(song), "BitChord's own methods work with it");
    }

    static Object field(Class<?> type, Object of, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    static void say(boolean ok, String what) {
        System.out.println((ok ? "ok     " : "WRONG  ") + what);
    }
}
