#!/usr/bin/env python3
"""Does this BitChord take the "Picked for you" playlist while it runs?

playlist_test.py patched.apk --r8 r8.jar --android android.jar [--java-home JDK] [--serial ID]

Runs the code of a patched BitChord on a connected Android phone. Installs nothing and needs no root.
If it says no, the playlist still appears, but only after BitChord's next start: see Picks.java.
"""
import sys

from phone import Phone

out = Phone(__doc__).run("PlaylistTest", "")
print(out)
wrong = "WRONG" in out or out.count("ok  ") != 13
print("Something is wrong." if wrong else "All 13 checks ok.")
sys.exit(wrong)
