package app.bitchord.telegram;

import com.music.bitchord.data.model.Song;
import com.music.bitchord.data.sources.TrackMatcher;

import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Titles of one song as BitChord, the archiver and the files write them. A Japanese song often has
 * three: in Japanese, in romaji and in English.
 */
final class Titles {
    private static final Pattern BRACKETS = Pattern.compile("[(\\[{「『【〈《〔]([^)\\]}」』】〉》〕]*)[)\\]}」』】〉》〕]");
    private static final Pattern DASH = Pattern.compile("\\s+[-–—|/~〜]+\\s+");
    private static final Pattern GUESTS = Pattern.compile("\\b(feat|ft|featuring)\\b.*");

    /** '-Reload-' or '~Piano Ver.~': in Japanese titles this names a version. */
    private static final Pattern VERSION = Pattern.compile("(?<=\\s)([-~〜―])(?=\\S)([^-~〜―]+?)\\s?\\1(?=[\\s)\\]]|$)");

    /** Where BitChord starts a new word; other signs it leaves out, so 'E-Wa' is 'ewa' to it. */
    private static final Pattern BITCHORD_SPLIT = Pattern.compile("[\\s.·~〜]+");

    private static final Pattern BETWEEN_ARTISTS =
            Pattern.compile("\\s*(?:[,&/;+|×、，]|\\b(?:and|x|vs|feat|ft|featuring|with)\\b\\.?)\\s*");

    /** What some files name instead of an artist. */
    private static final Set<String> NOBODY =
            new HashSet<>(Arrays.asList("tidal", "qobuz", "applemusic", "unknown", "unknownartist", "variousartists"));

    private Titles() {}

    /** Whether BitChord may look at this file for the song that it wants to play. */
    static boolean fits(TrackMatcher.Target wanted, Song file, int seconds) {
        if (!TelegramMatch.accepts(wanted.title, wanted.durationSec, file.title, seconds)) return false;
        TelegramBridge bridge = TelegramBridge.instance;
        boolean archiver = bridge != null && bridge.missingWebhookEnabled();
        if (!byAnother(wanted.title, wanted.artist, file.title, file.artist, archiver)) return true;
        HostLog.d("Unofficial Telegram has '" + file.title + "' by " + file.artist + ", not by " + wanted.artist);
        return false;
    }

    /**
     * BitChord takes a file by any other artist if its length is right, as names can be written in many
     * ways. That may be a cover, or another song: 'Bin Tere' isn't 'Bin Tere Sanam'. Only names in two
     * scripts can't be told apart here. An archiver can, and is asked for the song when none is found.
     */
    static boolean byAnother(
            String title, String artist, String fileTitle, String fileArtist, boolean archiver) {
        Set<String> a = artists(artist), b = artists(fileArtist);
        if (a.isEmpty() || b.isEmpty() || !Collections.disjoint(a, b)) return false;
        return archiver || latin(artist) == latin(fileArtist) || !TelegramMatch.accepts(title, null, fileTitle, 0);
    }

    /**
     * The names, and parts of them that tell enough: 'Kadim Al Sahir' can be 'Kadim Al Saher' elsewhere, and
     * '周杰倫' is '周杰伦' in simplified Chinese.
     */
    private static Set<String> artists(String credit) {
        Set<String> names = new HashSet<>();
        if (credit == null) return names;
        for (String name : BETWEEN_ARTISTS.split(folded(credit))) {
            List<String> words = words(name);
            if (words.isEmpty() || NOBODY.contains(joined(words))) continue;
            names.add(joined(words));
            for (String word : words) {
                if (word.length() > 3) names.add(word);
                for (int i = 0; i + 2 <= word.length(); i++)
                    if (isIn(Character.UnicodeScript.HAN, word.charAt(i)) && isIn(Character.UnicodeScript.HAN, word.charAt(i + 1)))
                        names.add(word.substring(i, i + 2));
            }
        }
        return names;
    }

    private static boolean latin(String text) {
        return folded(text).codePoints().anyMatch(c -> isIn(Character.UnicodeScript.LATIN, c));
    }

    private static boolean isIn(Character.UnicodeScript script, int letter) {
        return Character.isLetter(letter) && Character.UnicodeScript.of(letter) == script;
    }

    /**
     * Whether a file with this title can be the song with that one: 'Koino Uta (feat. X)' and 'Koino Uta',
     * or '踊り子 - Odoriko' and 'Odoriko'. Whole words count, so '花' isn't '花占い'.
     */
    static boolean same(String wanted, String file) {
        String a = joined(words(wanted)), b = joined(words(file));
        if (a.isEmpty() || b.isEmpty()) return !wanted.trim().isEmpty() && wanted.trim().equals(file.trim());
        if (a.equals(b)) return true;
        if (differ(wanted, file)) return false;
        if (parts(wanted).contains(b) || parts(file).contains(a)) return true;
        String plain = joined(words(plain(wanted)));
        return !plain.isEmpty() && plain.equals(joined(words(plain(file))))
                || startsWith(words(wanted), words(file))
                || startsWith(words(file), words(wanted))
                || TelegramMatch.accepts(wanted, null, file, 0);
    }

    /**
     * Whether these are two recordings that TelegramMatch.accepts() would mix up. It takes a title that
     * is contained in the other one, although '-Rain-' behind it means another version. And it takes
     * what stands in brackets for a translation, although '(P3R ver.)' can stand behind any title.
     */
    static boolean differ(String wanted, String file) {
        if (wanted == null || file == null) return false;
        if (missesVersion(wanted, file) || missesVersion(file, wanted)) return true;
        List<String> shared = inBrackets(wanted);
        shared.retainAll(inBrackets(file));
        if (shared.isEmpty()) return false;
        String a = plain(wanted), b = plain(file);
        List<String> one = words(a), other = words(b);
        return Collections.disjoint(parts(a), parts(b))
                && Collections.indexOfSubList(one, other) < 0
                && Collections.indexOfSubList(other, one) < 0
                && !TelegramMatch.accepts(a, null, b, 0);
    }

    private static boolean missesVersion(String title, String other) {
        List<String> there = words(other);
        for (Matcher m = VERSION.matcher(folded(title)); m.find(); )
            if (!there.containsAll(words(m.group(2)))) return true;
        return false;
    }

    /**
     * Whether a file that the archiver linked to a song already goes by BitChord's title and artist for
     * it. If not, it gets them, as BitChord would refuse it under other ones.
     */
    static boolean named(JSONObject file, ArchiveMappings.Entry song) {
        return words(file.optString("title")).equals(words(song.title))
                && (song.artists.isEmpty()
                        || words(file.optString("artist")).equals(words(song.artists)));
    }

    /** The words that BitChord may search a title or an artist by. */
    static List<String> searched(String text) {
        List<String> found = new ArrayList<>(words(text));
        for (String part : BITCHORD_SPLIT.split(plain(text) + " " + folded(text))) {
            String word = joined(words(part));
            if (!word.isEmpty() && !found.contains(word)) found.add(word);
        }
        return found;
    }

    private static boolean startsWith(List<String> title, List<String> start) {
        return start.size() > 1 && start.size() < title.size() && title.subList(0, start.size()).equals(start);
    }

    /** What stands inside and outside of brackets, and on both sides of a dash. */
    private static List<String> parts(String title) {
        List<String> parts = inBrackets(title);
        for (String side : DASH.split(BRACKETS.matcher(folded(title)).replaceAll(" "))) {
            parts.add(joined(words(side)));
            parts.add(joined(words(GUESTS.matcher(side).replaceAll(""))));
        }
        return parts;
    }

    private static List<String> inBrackets(String title) {
        List<String> found = new ArrayList<>();
        for (Matcher m = BRACKETS.matcher(folded(title)); m.find(); ) found.add(joined(words(m.group(1))));
        found.removeIf(String::isEmpty);
        return found;
    }

    /** Without brackets and guests. */
    private static String plain(String title) {
        return GUESTS.matcher(BRACKETS.matcher(folded(title)).replaceAll(" ")).replaceAll("");
    }

    private static List<String> words(String text) {
        List<String> words = new ArrayList<>(TrackNames.words(text));
        words.removeIf(String::isEmpty);
        return words;
    }

    private static String joined(List<String> words) {
        return String.join("", words);
    }

    /** Full-width letters, half-width kana and separate voicing marks become the usual ones. */
    private static String folded(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }
}
