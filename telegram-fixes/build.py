#!/usr/bin/env python3
"""Make bitchord-patches-v2.7.mpp from bitchord-patches-v2.2.mpp.

The Telegram patch and its extension only exist in compiled form in this repository, so v2.7 edits them:
EditExtension.java changes ten methods of the extension; HeadStart.java, Preload.java, PieceOrder.java,
Titles.java and Picks.java are added to it. EditPatch.java makes both patches also call PlaybackHooks.java, which adds one
hook to BitChord's player.

Needs JDK 21, and these jars:
  --morphe   morphe-desktop-*-all.jar   https://github.com/MorpheApp/morphe-desktop/releases
  --r8       r8.jar                     https://maven.google.com/web/index.html#com.android.tools:r8
  --android  android.jar                from an Android SDK platform
  --json     json.jar                   https://central.sonatype.com/artifact/org.json/json, for the test
"""

import argparse
import copy
import hashlib
import os
import subprocess
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
EXTENSION = "extensions/telegram.mpe"
MANIFEST = "META-INF/MANIFEST.MF"
PATCHES = "classes.dex"
PATCH = "app/bitchord/patches/TelegramPatchKt.class"
UNIVERSAL = "app/bitchord/patches/UniversalTelegram.class"
HOOKS = "app/bitchord/patches/PlaybackHooks.class"
ASM = ("--add-exports", "java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED")

# Just enough of the classes around HeadStart and Preload to compile them.
STUBS = {
    "androidx/media3/common/MediaMetadata": """
        public final class MediaMetadata { public CharSequence title, artist; }""",
    "androidx/media3/common/MediaItem": """
        public final class MediaItem {
            public final String mediaId;
            public MediaMetadata mediaMetadata = new MediaMetadata();
            public MediaItem(String id) { mediaId = id; mediaMetadata.title = id; }
        }""",
    "androidx/media3/common/Player": """
        public interface Player {
            MediaItem getCurrentMediaItem();
            default MediaItem getMediaItemAt(int index) { return null; }
            default int getNextMediaItemIndex() { return -1; }
            default boolean isPlaying() { return false; }
        }""",
    "kotlinx/coroutines/Job": "public interface Job { boolean isActive(); }",
    "org/drinkless/tdlib/TdApi": """
        public class TdApi {
            public static class File {}
            public static class DownloadFile {
                public int fileId, priority;
                public long offset, limit;
                public boolean synchronous;
                public DownloadFile(int f, int p, long o, long l, boolean s) {
                    fileId = f; priority = p; offset = o; limit = l; synchronous = s;
                }
            }
        }""",
    "app/bitchord/telegram/TelegramStreamCoordinator": """
        final class TelegramStreamCoordinator {
            enum Consumer { PREVIEW, DOWNLOAD }
            static final class State {
                final long prefix;
                String path;
                State(long prefix) { this.prefix = prefix; }
                long prefixAt(long at) { return prefix - at; }
            }
            final class Registration { long at, id; }
            final java.util.Map<Integer, State> states =
                    new java.util.concurrent.ConcurrentHashMap<>();
            State state(int file) { return states.get(file); }
        }""",
    "app/bitchord/telegram/TelegramStreams": """
        class TelegramStreams {
            interface Fake { void run(org.drinkless.tdlib.TdApi.DownloadFile r, long t) throws Exception; }
            final TelegramStreamCoordinator coordinator = new TelegramStreamCoordinator();
            Fake fake;
            org.drinkless.tdlib.TdApi.DownloadFile last;
            org.drinkless.tdlib.TdApi.File download(
                    org.drinkless.tdlib.TdApi.DownloadFile r,
                    TelegramStreamCoordinator.Consumer c, long t) throws Exception {
                last = r; fake.run(r, t); return null;
            }
        }""",
    "app/bitchord/telegram/FormatProbe": """
        class FormatProbe {
            volatile org.json.JSONObject h;
            org.json.JSONObject get(String id) { return h; }
        }""",
    "app/bitchord/telegram/TelegramBridge": """
        public final class TelegramBridge {
            static volatile TelegramBridge instance;
            public final android.content.Context context = null;
            final java.io.File home = new java.io.File(System.getProperty("java.io.tmpdir"), "picks-test");
            final MissingWebhook missingWebhook = new MissingWebhook();
            TelegramStreams streams = new TelegramStreams();
            FormatProbe formats = new FormatProbe();
            final ArchiveMappings archiveMappings = new ArchiveMappings();
            int warmed;
            void warmTrack(org.json.JSONObject row) { warmed++; }
            public boolean ready() { return false; }
            public boolean missingWebhookEnabled() { return false; }
            public java.util.List<org.json.JSONObject> searchTracks(String query, boolean background)
                    throws Exception { return null; }
            public org.json.JSONObject resolveTrack(String id) throws Exception { return null; }
        }""",
    "com/music/bitchord/data/model/Song": "public final class Song { public String title, artist; }",
    "com/music/bitchord/data/sources/TrackMatcher": """
        public final class TrackMatcher {
            public static final class Target { public String title, artist; public Integer durationSec; }
        }""",
    "app/bitchord/telegram/ArchiveMappings": """
        final class ArchiveMappings {
            static final class Entry {
                private final String track;
                final String title, artists;
                Entry(String track, String title, String artists) {
                    this.track = track; this.title = title; this.artists = artists;
                }
                String trackId() { return track; }
            }
            final java.util.Map<String, Entry> byMediaId = new java.util.concurrent.ConcurrentHashMap<>();
            Entry get(String mediaId) { return mediaId == null ? null : byMediaId.get(mediaId); }
            final java.util.List<Entry> put = new java.util.ArrayList<>();
            int putAll(java.util.Collection<Entry> entries) { put.addAll(entries); return entries.size(); }
        }""",
    "app/bitchord/telegram/ArchiveEventStream": """
        final class ArchiveEventStream {
            static final class ArchiveEvent {
                private final org.json.JSONObject from;
                private ArchiveEvent(org.json.JSONObject from) { this.from = from; }
                static ArchiveEvent fromJson(org.json.JSONObject o) {
                    return o.optString("media_id").isEmpty() ? null : new ArchiveEvent(o);
                }
                ArchiveMappings.Entry toMappingEntry() {
                    return from.optLong("tdlib_msg_id") == 0 ? null
                            : new ArchiveMappings.Entry(from.optString("media_id"), from.optString("title"),
                                    from.optString("artists"));
                }
            }
        }""",
    "app/bitchord/telegram/MissingWebhook": """
        final class MissingWebhook {
            String url = "", token = "";
            boolean enabled() { return !url.isEmpty(); }
            String url() { return url; }
            String token() { return token; }
            static String mappingsUrl(String url) { return url + "/mappings"; }
        }""",
    "app/bitchord/telegram/TrackNames": """
        public final class TrackNames {
            static String primaryArtist(String artist) { return artist; }
            static java.util.List<String> words(String text) {
                String plain = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC);
                return java.util.Arrays.asList(plain.toLowerCase().trim().split("[^\\\\p{L}\\\\p{M}\\\\p{N}]+"));
            }
        }""",
    "app/bitchord/telegram/TelegramMatch": """
        public final class TelegramMatch {
            static boolean accepts(String wanted, Integer seconds, String got, int length) { return false; }
        }""",
    "app/bitchord/telegram/HostLog": """
        class HostLog {
            static volatile String last = "";
            static void d(String s) { last = s; }
        }""",
}

# The parts of Android and of the extension that only the test replaces, and only Preload needs.
FOR_TEST = {
    "android/os/SystemClock": """
        public class SystemClock {
            public static long elapsedRealtime() { return System.nanoTime() / 1000000; }
        }""",
    "android/os/Looper": """
        public class Looper {
            private static final Looper MAIN = new Looper();
            public static Looper myLooper() { return null; }
            public static Looper getMainLooper() { return MAIN; }
        }""",
    "android/content/Context": """
        public class Context {
            public static final int MODE_PRIVATE = 0;
            public final java.util.Map<String, String> saved = new java.util.concurrent.ConcurrentHashMap<>();
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return new SharedPreferences() {
                    public String getString(String key, String other) { return saved.getOrDefault(name + "/" + key, other); }
                    public Editor edit() {
                        return new Editor() {
                            public Editor putString(String key, String value) { saved.put(name + "/" + key, value); return this; }
                            public void apply() {}
                        };
                    }
                };
            }
        }""",
    "android/content/SharedPreferences": """
        public interface SharedPreferences {
            String getString(String key, String other);
            Editor edit();
            interface Editor { Editor putString(String key, String value); void apply(); }
        }""",
    "app/bitchord/telegram/Preload": """
        class Preload {
            static void giveWay(int file) {}
            static void next(androidx.media3.common.Player player) {}
        }""",
}
BRIDGE = "app/bitchord/telegram/TelegramBridge"
FOR_TEST[BRIDGE] = STUBS[BRIDGE].replace("context = null", "context = new android.content.Context()")
FOR_PRELOAD = {
    "app/bitchord/telegram/LegendMatch": """
        final class LegendMatch {
            static org.json.JSONObject match(String title, String artist, String length,
                    java.util.List<org.json.JSONObject> rows) { return null; }
        }""",
    "app/bitchord/telegram/PlaybackPolicy": """
        public final class PlaybackPolicy { static String text(CharSequence value) { return ""; } }""",
}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("source", type=Path, help="bitchord-patches-v2.2.mpp")
    parser.add_argument("output", type=Path, nargs="?", default=Path("bitchord-patches-v2.7.mpp"))
    for name in ("morphe", "r8", "android", "json"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--java-home", type=Path, default=os.environ.get("JAVA_HOME"))
    args = parser.parse_args()
    java_bin = (Path(args.java_home) / "bin") if args.java_home else Path()

    def run(tool, *arguments):
        subprocess.run([str(java_bin / tool), *map(str, arguments)], check=True)

    def classpath(*entries):
        return os.pathsep.join(map(str, entries))

    with tempfile.TemporaryDirectory() as temporary:
        work = Path(temporary)
        tool = work / "tool"

        def compile_with(stubs, folder, names, *jars):
            sources = [HERE / (name + ".java") for name in names]
            for name, body in stubs.items():
                path = work / (folder + "-stubs") / (name + ".java")
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(f"package {name.rpartition('/')[0].replace('/', '.')};\n{body}\n", "utf-8")
                sources.append(path)
            run("javac", "--release", "17", "-d", work / folder, "-cp", classpath(*jars), *sources)
            return work / folder

        def dex(folder, classes, library):
            out = work / (folder + "-dex")
            out.mkdir()
            run("java", "-cp", args.r8, "com.android.tools.r8.D8", "--release", "--min-api", "26",
                "--lib", args.android, "--classpath", library, "--output", out, *classes)
            return out / "classes.dex"

        tested = compile_with(STUBS | FOR_TEST, "test", ("HeadStart", "PieceOrder", "Titles", "Picks", "HeadStartTest", "PicksTest"), args.json)
        run("java", "-cp", classpath(tested, args.json), "app.bitchord.telegram.PicksTest")
        run("java", "-cp", classpath(tested, args.json), "app.bitchord.telegram.HeadStartTest")

        ours = ("HeadStart", "PieceOrder", "Picks", "Preload", "Titles")
        built = compile_with(STUBS | FOR_PRELOAD, "app", ours, args.android, args.json)
        added = sorted(
            c for c in (built / "app/bitchord/telegram").glob("*.class") if c.stem.split("$")[0] in ours
        )
        extension = dex("app", added, built)
        hooks = compile_with({}, "patch", ("PlaybackHooks",), args.morphe)
        hook_class = hooks / HOOKS
        patch = dex("patch", [hook_class], args.morphe)

        with zipfile.ZipFile(args.source) as bundle:
            for name, file in ((EXTENSION, "in.dex"), (PATCHES, "patches.dex"), (PATCH, "in.class"),
                               (UNIVERSAL, "in2.class")):
                (work / file).write_bytes(bundle.read(name))
        run("javac", *ASM, "-d", tool, "-cp", args.morphe, HERE / "EditExtension.java", HERE / "EditPatch.java")
        tools = classpath(tool, args.morphe)
        run("java", "-cp", tools, "EditExtension", work / "in.dex", extension, work / "out.dex")
        run("java", *ASM, "-cp", tools, "EditPatch",
            work / "patches.dex", patch, work / "patches-out.dex", work / "in.class", work / "out.class",
            work / "in2.class", work / "out2.class")
        changed = {EXTENSION: "out.dex", PATCHES: "patches-out.dex", PATCH: "out.class", UNIVERSAL: "out2.class"}

        with zipfile.ZipFile(args.source) as bundle, zipfile.ZipFile(args.output, "w") as out:
            for item in bundle.infolist():
                data = bundle.read(item)
                if item.filename in changed:
                    data = (work / changed[item.filename]).read_bytes()
                elif item.filename == MANIFEST:
                    assert data.count(b"Version: v2.2\r\n") == 1, "not v2.2"
                    data = data.replace(b"Version: v2.2\r\n", b"Version: v2.7\r\n")
                out.writestr(copy.copy(item), data, compress_type=item.compress_type)
                if item.filename == PATCH:
                    also = copy.copy(item)
                    also.filename = also.orig_filename = HOOKS
                    out.writestr(also, hook_class.read_bytes(), compress_type=item.compress_type)
    print(args.output, hashlib.sha256(args.output.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
