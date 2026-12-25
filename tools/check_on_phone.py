#!/usr/bin/env python3
"""Lets Android's own verifier read a patched BitChord on a connected phone.

check_on_phone.py patched.apk --r8 r8.jar --android android.jar [--java-home JDK] [--serial ID]

Installs nothing and needs no root. Anything but "Verified" in the classes that the patch adds or changes
can crash the app or slow it down, for example "VerifiedNeedsAccessChecks" when BitChord's code calls a
class of the patch that isn't public.
"""
import re
import sys

from phone import ART, TMP, Phone

CHANGED = r"L(app/bitchord/[^ ]*|com/music/bitchord/(?:playback|data/sources)/[^ ]*);"

phone = Phone(__doc__)
phone.push()
phone.shell(f"{ART}/dex2oat64 --dex-file={TMP}/check.apk --oat-file={TMP}/check.odex --compiler-filter=verify --android-root=/system")
dump = phone.shell(f"{ART}/oatdump --oat-file={TMP}/check.odex --no-disassemble 2>/dev/null | grep -E '^ *[0-9]+: L.*\\(offset'")
phone.shell(f"rm -f {TMP}/check.apk {TMP}/check.odex {TMP}/check.vdex")
classes = re.findall(CHANGED + r".*?\((Verified\w*|[A-Z]\w+)\) \(", dump)
ours = sum(name.startswith("app/bitchord/telegram") for name, _ in classes)
wrong = [f"{name}: {status}" for name, status in classes if status != "Verified"]
print(f"{len(classes)} classes read, {ours} of them of the Telegram extension, {len(wrong)} with a problem", *wrong, sep="\n  ")
if not ours:
    sys.exit(f"The verifier read nothing. Is a phone connected, and does it have {ART}?")
sys.exit(1 if wrong else 0)
