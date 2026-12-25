#!/usr/bin/env python3
"""Make bitchord-patches-v2.4.mpp from bitchord-patches-v2.2.mpp.

The Telegram extension only exists in compiled form in this repository, so v2.4 edits it:
EditExtension.java changes four methods, HeadStart.java and PieceOrder.java are added.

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

# Just enough of the classes around HeadStart to compile and test it.
STUBS = {
    "android/os/SystemClock": """
        public class SystemClock {
            public static long elapsedRealtime() { return System.nanoTime() / 1000000; }
        }""",
    "androidx/media3/common/MediaItem": """
        public final class MediaItem {
            public final String mediaId;
            public MediaItem(String id) { mediaId = id; }
        }""",
    "androidx/media3/common/Player": """
        public interface Player { MediaItem getCurrentMediaItem(); }""",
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
            enum Consumer { PREVIEW }
            static final class State {
                final long prefix;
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
        class TelegramBridge {
            TelegramStreams streams = new TelegramStreams();
            FormatProbe formats = new FormatProbe();
            int warmed;
            void warmTrack(org.json.JSONObject row) { warmed++; }
        }""",
    "app/bitchord/telegram/HostLog": """
        class HostLog {
            static String last = "";
            static void d(String s) { last = s; }
        }""",
}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("source", type=Path, help="bitchord-patches-v2.2.mpp")
    parser.add_argument("output", type=Path, nargs="?", default=Path("bitchord-patches-v2.4.mpp"))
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
        sources = []
        for name, body in STUBS.items():
            path = work / "stubs" / (name + ".java")
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"package {name.rpartition('/')[0].replace('/', '.')};\n{body}\n", "utf-8")
            sources.append(path)
        classes, tool = work / "classes", work / "tool"
        sources += [HERE / (n + ".java") for n in ("HeadStart", "PieceOrder", "HeadStartTest")]
        run("javac", "--release", "17", "-d", classes, "-cp", args.json, *sources)
        run("java", "-cp", classpath(classes, args.json), "app.bitchord.telegram.HeadStartTest")

        added = sorted((classes / "app/bitchord/telegram").glob("HeadStart*.class"))
        added = [c for c in added if not c.name.startswith("HeadStartTest")]
        added.append(classes / "app/bitchord/telegram/PieceOrder.class")
        run("java", "-cp", args.r8, "com.android.tools.r8.D8", "--release", "--min-api", "26",
            "--lib", args.android, "--classpath", classes, "--output", work, *added)

        with zipfile.ZipFile(args.source) as bundle:
            (work / "in.dex").write_bytes(bundle.read(EXTENSION))
        run("javac", "-d", tool, "-cp", args.morphe, HERE / "EditExtension.java")
        run("java", "-cp", classpath(tool, args.morphe), "EditExtension",
            work / "in.dex", work / "classes.dex", work / "out.dex")

        with zipfile.ZipFile(args.source) as bundle, zipfile.ZipFile(args.output, "w") as out:
            for item in bundle.infolist():
                data = bundle.read(item)
                if item.filename == EXTENSION:
                    data = (work / "out.dex").read_bytes()
                elif item.filename == MANIFEST:
                    assert data.count(b"Version: v2.2\r\n") == 1, "not v2.2"
                    data = data.replace(b"Version: v2.2\r\n", b"Version: v2.4\r\n")
                out.writestr(copy.copy(item), data, compress_type=item.compress_type)
    print(args.output, hashlib.sha256(args.output.read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
