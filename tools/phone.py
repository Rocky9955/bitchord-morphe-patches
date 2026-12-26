"""Runs code of a patched BitChord on a connected Android phone without installing it. Used by the other tools."""
import argparse
import os
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
TMP = "/data/local/tmp"
ART = "/apex/com.android.art/bin"

# Just enough of the patch's classes to compile TitleTest. On the phone it meets the real ones.
STUBS = """package app.bitchord.telegram;
import java.util.*;
import org.json.JSONObject;
final class TelegramMatch { static boolean accepts(String a, Integer b, String c, int d) { return false; } }
final class Titles { static boolean same(String a, String b) { return false; } }
final class TrackNames { static List<String> words(String a) { return null; } }
final class Picks {
    static final String ID = "", STORE = "";
    static JSONObject forBitChord(JSONObject a) { return null; }
    static boolean show(String a, org.json.JSONArray b) { return false; }
}
interface IndexStore {
    static String text(JSONObject a) { return null; }
    static boolean matches(String a, List<String> b) { return false; }
}
final class ArchiveMappings {
    static final class Entry {}
    ArchiveMappings(java.io.File a) {}
    boolean put(String a, long b, long c, String d, String e, int f, String g) { return false; }
    List<Entry> matchingQuery(String a, Collection<Long> b) { return null; }
    static JSONObject apply(JSONObject a, Entry b) { return null; }
}
"""


class Phone:
    def __init__(self, doc):
        parser = argparse.ArgumentParser(description=doc, formatter_class=argparse.RawDescriptionHelpFormatter)
        parser.add_argument("apk", type=Path)
        parser.add_argument("--r8", required=True)
        parser.add_argument("--android", required=True)
        parser.add_argument("--java-home", default=os.environ.get("JAVA_HOME", ""))
        parser.add_argument("--serial")
        self.args = parser.parse_args()
        self.adb = ["adb", *(["-s", self.args.serial] if self.args.serial else [])]
        self.java = str(Path(self.args.java_home, "bin", "java")) if self.args.java_home else "java"
        sys.stdout.reconfigure(encoding="utf-8")

    def shell(self, command):
        run = subprocess.run([*self.adb, "shell", command], capture_output=True, timeout=600)
        return run.stdout.decode("utf-8", "replace").replace("\r", "")

    def push(self, dex=()):
        """The code of the app, and more of it, without the 50 MB of everything else."""
        with tempfile.TemporaryDirectory() as folder:
            apk = Path(folder, "check.apk")
            with zipfile.ZipFile(self.args.apk) as source, zipfile.ZipFile(apk, "w") as out:
                names = [n for n in source.namelist() if re.fullmatch(r"classes\d*\.dex", n)]
                for name in sorted(names, key=lambda n: int(n[7:-4] or 1)):
                    out.writestr(name, source.read(name))
                for i, file in enumerate(dex, len(names) + 1):
                    out.write(file, f"classes{i}.dex")
            subprocess.run([*self.adb, "push", apk, f"{TMP}/check.apk"], check=True, capture_output=True)

    def run(self, test, text):
        """Runs tools/<test>.java inside the app's code with this text as its file."""
        with tempfile.TemporaryDirectory() as folder:
            work = Path(folder)
            (work / "Stubs.java").write_text(STUBS, "utf-8")
            (work / "input.txt").write_bytes(text.encode("utf-8"))
            javac = [self.java + "c", "-encoding", "UTF-8", "--release", "17", "-cp"]
            subprocess.run([*javac, self.args.android, "-d", work / "stubs", work / "Stubs.java"], check=True)
            subprocess.run([*javac, os.pathsep.join([str(work / "stubs"), self.args.android]), "-d", work / "test",
                            HERE / f"{test}.java"], check=True)
            subprocess.run([self.java, "-cp", self.args.r8, "com.android.tools.r8.D8", "--min-api", "26", "--lib", self.args.android,
                            "--classpath", work / "stubs", "--output", work, *(work / "test").rglob("*.class")], check=True)
            self.push([work / "classes.dex"])
            subprocess.run([*self.adb, "push", work / "input.txt", f"{TMP}/check.txt"], check=True, capture_output=True)
        out = self.shell(f"CLASSPATH={TMP}/check.apk app_process /system/bin app.bitchord.telegram.{test} {TMP}/check.txt")
        self.shell(f"rm -f {TMP}/check.apk {TMP}/check.txt")
        return out
